package dev.tachyonscript.security;

import dev.tachyonscript.language.diagnostic.DiagnosticCollector;
import dev.tachyonscript.language.lexer.Lexer;
import dev.tachyonscript.language.parser.Parser;
import dev.tachyonscript.language.semantic.BoundModule;
import dev.tachyonscript.language.source.Span;

import java.net.URI;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Bounded, context-sensitive semantic traversal with conservative branch/global joins.
 * Unanalysable behavior is reported as uncertainty; it is never claimed to be proven safe. */
public final class SecurityAnalyzer {
    private final SecurityOptions options;
    private final Map<String, BoundModule> modules = new LinkedHashMap<>();

    public SecurityAnalyzer(SecurityOptions options) {
        this.options = options;
    }

    public Map<String, SecurityManifest> analyze(List<BoundModule> input) {
        if (!modules.isEmpty()) throw new IllegalStateException("An analyzer processes one immutable source snapshot");
        SecretRedactor redactor = options.redactor();
        for (BoundModule module : input) {
            ScriptIdentity.of(module.file().path());
            modules.put(module.name(), module);
            redactor = redactor.withSource(module.file());
        }
        Evidence evidence = new Evidence(options, redactor);
        // A module that overruns a budget is reported as ANALYSIS_INCOMPLETE and quarantined ON ITS OWN (fail closed: code
        // after the stop point was never scanned, so padding a script must not turn into a pass); the other modules are
        // analysed normally, and modules importing a quarantined one are denied by the service's dependency gate. An
        // administrator can approve the exact revision.
        new Scan(options, redactor, evidence, input).run().forEach((name, reason) -> reportIncomplete(evidence, modules.get(name), reason));
        Map<String, SecurityManifest> result = new LinkedHashMap<>();
        for (BoundModule module : input) {
            Map<String, String> dependencies = new LinkedHashMap<>();
            dependencyHashes(module, dependencies, new HashSet<>());
            result.put(module.file().path(), SecurityManifest.of(module, evidence.nodes(module), evidence.findings(module), dependencies));
        }
        return result;
    }

    private void dependencyHashes(BoundModule module, Map<String, String> result, Set<String> seen) {
        if (!seen.add(module.name())) return;
        for (String name : module.imports()) {
            BoundModule dependency = modules.get(name);
            if (dependency != null) {
                result.put(dependency.file().path(), dependency.file().hash());
                dependencyHashes(dependency, result, seen);
            }
        }
    }

    public static SourceSpan importLocation(BoundModule module, String dependency) {
        DiagnosticCollector diagnostics = new DiagnosticCollector();
        var syntax = Parser.parse(Lexer.lex(module.file(), diagnostics), diagnostics);
        return syntax.imports().stream().filter(i -> i.module().text().equals(dependency)).findFirst()
                .map(i -> SourceSpan.from(module.file(), i.span())).orElse(SourceSpan.unknown(module.file().path()));
    }

    /**
     * A module whose scan stopped at a budget: one CRITICAL finding with concrete evidence (the scanner itself could not finish)
     * at the top of the file, so the policy quarantines this module alone until an administrator approves the exact revision.
     */
    private static void reportIncomplete(Evidence evidence, BoundModule module, String reason) {
        try {
            evidence.finding(new Evidence.Context(module, "", "security scan"), Span.at(0), "ANALYSIS_INCOMPLETE", SecurityCategory.UNKNOWN_CAPABILITY,
                    SecuritySeverity.CRITICAL, "The security scan stopped early (" + reason + "); the rest of this script was never checked, so it is held "
                            + "until an administrator approves this exact revision. Splitting it into smaller modules avoids this.",
                    Flow.NOTHING, "scanner", Capability.UNKNOWN, true);
        } catch (Evidence.BudgetExceeded ignored) {
            // The finding is stored before the finding budget is checked; a full bucket still keeps it.
        }
    }

    /**
     * The command a text runs: its first word without "/" or a namespace, following
     * {@code execute ... run}. Null while the text could still continue that word.
     */
    static String verb(String command) {
        String normalized = command.stripLeading().replaceFirst("^/", "").toLowerCase(Locale.ROOT);
        String[] words = normalized.split("\\s+", -1);
        if (words.length < 2) return null;
        String verb = words[0];
        int namespace = verb.indexOf(':');
        if (namespace >= 0) verb = verb.substring(namespace + 1);
        if (verb.equals("execute")) {
            int run = normalized.indexOf(" run ");
            return run < 0 ? null : verb(normalized.substring(run + 5));
        }
        return verb;
    }

    /** Commands that change who may do what. */
    static boolean privilegeCommand(String verb) {
        return verb != null && Set.of("op", "deop", "lp", "luckperms", "pex", "permissions", "perm", "perms",
                "manuadd", "manpromote", "mandemote", "manuaddp").contains(verb);
    }

    public static boolean unsafePath(String path) {
        String normalized = path.replace('\\', '/');
        return normalized.startsWith("/") || normalized.indexOf(':') >= 0 || normalized.indexOf('\0') >= 0
                || List.of(normalized.split("/", -1)).contains("..");
    }

    public static boolean unsafeUrl(String url, Set<String> allowed) {
        try {
            URI uri = URI.create(url);
            if (!Set.of("http", "https").contains(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null) return true;
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            if (allowed.contains(host)) return false;
            return NetworkPolicy.privateHost(host);
        } catch (IllegalArgumentException e) { return true; }
    }
}
