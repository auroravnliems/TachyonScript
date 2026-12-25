package dev.tachyonscript.security;

import dev.tachyonscript.language.source.Span;
import dev.tachyonscript.security.Flow.Typed;

import java.util.List;
import java.util.Set;

/**
 * One call of a library function, judged by the values that reach it.
 *
 * @param arguments every argument, the receiver first
 * @param argument  the one that decides what happens: the command, address, path or statement
 * @param guarded   only reached for someone who passed a permission check
 */
record Sink(Evidence evidence, SecurityOptions options, Evidence.Context context, Span span, String name, Capability capability,
            List<Flow> arguments, Flow argument, boolean guarded) {

    /** Reports what is wrong with the call. Returns whether it is evidence of real danger. */
    boolean judge() {
        boolean danger = switch (capability) {
            case CONSOLE_COMMAND -> command(true);
            // The acting player runs it with their own permissions and could have typed it themselves.
            case PLAYER_COMMAND -> !arguments.getFirst().actor() && command(false);
            case PRIVILEGE -> privilege();
            case SERVER_CONTROL -> report("SERVER_CONTROL", SecurityCategory.PRIVILEGE_ESCALATION, guarded ? SecuritySeverity.LOW : SecuritySeverity.MEDIUM,
                    false, "The script can stop the server (for example a scheduled restart).");
            case NETWORK -> request();
            case FILE_READ, FILE_WRITE, FILE_DELETE, DATABASE_OPEN -> file();
            case DATABASE_QUERY -> statement();
            case SCHEDULE -> schedule();
            case IO -> report("UNCLASSIFIED_IO", SecurityCategory.UNKNOWN_CAPABILITY, SecuritySeverity.LOW, false,
                    "This resolved IO native requires an explicit capability classification in security.native-capabilities.");
            default -> false;
        };
        if (danger && argument.texts().stream().anyMatch(this::reconstructed))
            report("RECONSTRUCTED_COMMAND", SecurityCategory.OBFUSCATION, SecuritySeverity.HIGH, true,
                    "A privileged command is reconstructed from separate source expressions.");
        return danger;
    }

    private boolean report(String rule, SecurityCategory category, SecuritySeverity severity, boolean concrete, String explanation) {
        evidence.finding(context, span, rule, category, severity, explanation, argument, name, capability, concrete);
        return concrete;
    }

    private boolean typedFreely() { return argument.typed().compareTo(Typed.WORD) > 0; }
    private boolean typedByStaff() { return guarded || argument.typed() == Typed.BY_STAFF; }

    /** A command the console runs, or another player with that player's permissions. */
    private boolean command(boolean console) {
        if (typedFreely()) return typedCommand(console);
        boolean danger = false;
        for (Object text : argument.texts()) {
            String command = text + " ", verb = SecurityAnalyzer.verb(command);
            boolean unknown = Flow.open(text) && (verb == null || Flow.open(verb)), privilege = SecurityAnalyzer.privilegeCommand(verb);
            if (command.contains(Flow.WORD_GAP) && (privilege || verb == null || verb.contains(Flow.WORD_GAP))) danger |= typedCommand(console);
            else if (privilege) danger |= privilegeCommand(console, verb, command);
            else if (console && unknown) report("DYNAMIC_COMMAND", SecurityCategory.PERMISSION_BYPASS, SecuritySeverity.LOW, false,
                    "The whole command comes from data (configuration, files or placeholders); review that data.");
            else if (console && verb != null && Set.of("stop", "restart", "reload").contains(verb))
                report("SERVER_CONTROL", SecurityCategory.PRIVILEGE_ESCALATION, SecuritySeverity.LOW, false,
                        "The script can stop or reload the server (for example a scheduled restart).");
        }
        return danger;
    }

    private boolean typedCommand(boolean console) {
        boolean staff = typedByStaff();
        if (!console) return report("COMMAND_TAINT", SecurityCategory.COMMAND_INJECTION, staff ? SecuritySeverity.LOW : SecuritySeverity.HIGH, !staff,
                staff ? "Staff with this command's permission choose what another player runs."
                        : "Untrusted text decides what another player runs, with that player's permissions.");
        return report("COMMAND_TAINT", SecurityCategory.COMMAND_INJECTION, staff ? SecuritySeverity.MEDIUM : SecuritySeverity.CRITICAL, !staff,
                staff ? "Text typed by staff with this command's permission reaches the console; prefer typed arguments (Player, int) to free text."
                        : "Untrusted text reaches " + name + " and can alter console command syntax.");
    }

    private boolean privilegeCommand(boolean console, String verb, String command) {
        boolean operator = verb.equals("op") || verb.equals("deop");
        // Ranks and permissions for a player's name are how quests and shops reward players. Operator status and "*" are not.
        if (console && !operator && Flow.open(command) && !command.contains(" * ")) return !guarded
                && report("DYNAMIC_COMMAND", SecurityCategory.PRIVILEGE_ESCALATION, SecuritySeverity.LOW, false,
                "A permission command with computed values (player names, numbers, script constants).");
        SecuritySeverity severity = guarded ? SecuritySeverity.LOW : console && verb.equals("op") ? SecuritySeverity.CRITICAL : SecuritySeverity.HIGH;
        return report("DANGEROUS_COMMAND", SecurityCategory.PRIVILEGE_ESCALATION, severity, !guarded,
                !console ? "Another player is made to run a permission command; it works only if that player may."
                        : guarded ? "A permission command behind an established permission boundary."
                        : "A command changes administrator privileges without an established permission boundary.");
    }

    private boolean reconstructed(Object text) {
        String code = evidence.code(context, span);
        return TextChecks.privilege(text) != null && code.contains("+") && !code.contains("\"" + text.toString().split("\\s+", 2)[0]);
    }

    private boolean privilege() {
        boolean operator = name.endsWith(".setOp") ? !Boolean.FALSE.equals(argument.constant())
                : arguments.stream().anyMatch(value -> value.texts().contains("*"));
        return report("PRIVILEGED_OPERATION", SecurityCategory.PRIVILEGE_ESCALATION,
                guarded ? operator ? SecuritySeverity.HIGH : SecuritySeverity.LOW : operator ? SecuritySeverity.CRITICAL : SecuritySeverity.HIGH, !guarded,
                guarded ? "A privilege change behind an established permission boundary."
                        : "A privileged native operation requires explicit administrator review or a validated permission boundary.");
    }

    private boolean request() {
        boolean danger = false;
        for (Object text : argument.texts()) {
            if (!(text instanceof String url) || url.isBlank()) continue;
            if (!Flow.open(url)) {
                if (SecurityAnalyzer.unsafeUrl(url, options.allowedNetworkHosts()))
                    danger |= report("NETWORK_PRIVATE_TARGET", SecurityCategory.SSRF, SecuritySeverity.CRITICAL, true,
                            "The request targets a local/private/metadata address or an invalid network scheme.");
            } else if (!url.matches("(?is)https?://[^/?#@\\s" + Flow.GAP + Flow.WORD_GAP + "]+[/?#].*")) danger |= unknownHost();
        }
        if (name.equals("web.post") && arguments.get(1).secret()) {
            danger = true;
            evidence.finding(context, span, "NETWORK_SECRET", SecurityCategory.DATA_EXFILTRATION, SecuritySeverity.CRITICAL,
                    "Source credentials reach an outbound request body.", arguments.get(1), name, capability, true);
        }
        return danger;
    }

    private boolean unknownHost() {
        if (argument.typed() != Typed.NO) return report("NETWORK_DYNAMIC_TARGET", SecurityCategory.SSRF,
                typedByStaff() ? SecuritySeverity.MEDIUM : SecuritySeverity.CRITICAL, !typedByStaff(),
                "Untrusted text selects the request destination; private addresses and redirects are still refused at run time.");
        // A destination read from files, placeholders or a database deserves a look; one built from script constants does not.
        return report("NETWORK_DYNAMIC_TARGET", SecurityCategory.DYNAMIC_URL, argument.tainted() ? SecuritySeverity.MEDIUM : SecuritySeverity.LOW, false,
                argument.tainted() ? "The request destination comes from data (a file, placeholder or database); check where that data points."
                        : "The destination is computed; private addresses and redirects are refused at run time.");
    }

    private boolean file() {
        if (argument.texts().stream().anyMatch(text -> text instanceof String path && SecurityAnalyzer.unsafePath(path)))
            return report("FILES_ESCAPE", SecurityCategory.PATH_TRAVERSAL, SecuritySeverity.CRITICAL, true,
                    "The path attempts to leave TachyonScript's confined data directory.");
        if (!typedFreely()) return false;
        // Paths are confined to the data directory at run time; reading a chosen file there is harmless.
        boolean harmful = capability != Capability.FILE_READ && !typedByStaff();
        return report("FILES_DYNAMIC_PATH", SecurityCategory.UNSAFE_FILE_OPERATION, harmful ? SecuritySeverity.HIGH : SecuritySeverity.LOW, harmful,
                "Untrusted data chooses a file inside TachyonScript's data directory; leaving it is refused at run time.");
    }

    private boolean statement() {
        if (typedFreely()) return report("SQL_TAINT", SecurityCategory.SQL_INJECTION, SecuritySeverity.CRITICAL, true,
                "Untrusted text becomes SQL query syntax; use a constant statement with bound parameters.");
        return argument.open() && report("SQL_DYNAMIC", SecurityCategory.DYNAMIC_SQL, SecuritySeverity.HIGH, false,
                "SQL text is not statically constant. Bind values separately from the statement.");
    }

    /** One bounded task per event, per collection element or per finished task is normal: this needs evidence of growth. */
    private boolean schedule() {
        if (context.looping()) return report("SCHEDULING_IN_LOOP", SecurityCategory.TASK_EXPLOSION, SecuritySeverity.HIGH, true,
                "Scheduling inside a loop whose length is typed, received or very large creates work proportional to it; use one bounded recurring task.");
        return context.scheduled() && name.startsWith("$sched.every") && report("SCHEDULING_FROM_TASK", SecurityCategory.RECURSIVE_SCHEDULING,
                SecuritySeverity.HIGH, true, "A repeating task is started from scheduled work, so repeating tasks can multiply; start it once.");
    }
}
