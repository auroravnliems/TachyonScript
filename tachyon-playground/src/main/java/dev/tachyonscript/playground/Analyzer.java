package dev.tachyonscript.playground;

import dev.tachyonscript.api.TachyonVersion;
import dev.tachyonscript.compiler.CompilationResult;
import dev.tachyonscript.compiler.CompiledModule;
import dev.tachyonscript.compiler.Compiler;
import dev.tachyonscript.language.diagnostic.Diagnostic;
import dev.tachyonscript.language.diagnostic.DiagnosticRenderer;
import dev.tachyonscript.language.diagnostic.Severity;
import dev.tachyonscript.language.semantic.BoundCommand;
import dev.tachyonscript.language.semantic.BoundModule;
import dev.tachyonscript.language.semantic.BoundPlaceholder;
import dev.tachyonscript.language.source.SourceFile;
import dev.tachyonscript.language.source.Span;
import dev.tachyonscript.language.syntax.Declaration;
import dev.tachyonscript.security.Capability;
import dev.tachyonscript.security.SecurityAnalyzer;
import dev.tachyonscript.security.SecurityAuditStore;
import dev.tachyonscript.security.SecurityDecision;
import dev.tachyonscript.security.SecurityFinding;
import dev.tachyonscript.security.SecurityIncident;
import dev.tachyonscript.security.SecurityManifest;
import dev.tachyonscript.security.SecurityMessages;
import dev.tachyonscript.security.SecurityOptions;
import dev.tachyonscript.security.SecurityService;
import dev.tachyonscript.security.SecuritySeverity;
import dev.tachyonscript.security.SourceSpan;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Repeats what a server does with scripts up to their activation, in the order of
 * ScriptEngine.loadLocked and TachyonPlugin.logReport, and never runs them. ParityTest compares the
 * outcome with recordings of real servers.
 */
final class Analyzer {
    /** The plugin's default config.yml has the same policy (PluginSupportTest checks it). */
    private static final SecurityOptions OPTIONS = SecurityOptions.defaults();
    private static final Set<Capability> NOT_WORTH_LISTING = EnumSet.of(Capability.PURE, Capability.UNKNOWN,
            Capability.EXTERNAL_DATA);
    /** Any one of the plugins makes the namespace work. */
    private static final Map<String, List<String>> PLUGINS = Map.of(
            "packets", List.of("PacketEvents"),
            "mythic", List.of("MythicMobs"),
            "content", List.of("Nexo", "Oraxen", "ItemsAdder", "MythicMobs"),
            "region", List.of("WorldGuard", "GriefPrevention", "Residence"),
            "regions", List.of("WorldGuard", "GriefPrevention", "Residence"),
            "economy", List.of("Vault"),
            "chat", List.of("Vault"),
            "permissions", List.of("Vault"),
            "papi", List.of("PlaceholderAPI"));

    private final String profile;
    private final Compiler compiler;

    Analyzer(ServerProfile profile) {
        this.profile = profile.id();
        this.compiler = new Compiler(profile.registry());
    }

    Analysis analyze(List<SourceFile> files) {
        CompilationResult result = compiler.compile(files);
        List<BoundModule> modules = result.modules().stream().map(CompiledModule::bound).filter(Objects::nonNull).toList();
        List<SecurityIncident> incidents = new ArrayList<>();
        SecurityService.Batch batch = review(files, modules, incidents);

        Map<String, List<String>> refused = new LinkedHashMap<>();
        List<Analysis.Problem> duplicates = duplicates(link(result, batch, refused));

        List<Analysis.Line> console = new ArrayList<>();
        for (SecurityIncident incident : incidents) {
            console.add(new Analysis.Line(incident.decision().deniesExecution() ? "SEVERE" : "WARNING", SecurityMessages.console(incident)));
        }
        duplicates.forEach(duplicate -> console.add(new Analysis.Line("WARNING", duplicate.message())));
        List<Analysis.Problem> problems = new ArrayList<>();
        DiagnosticRenderer renderer = new DiagnosticRenderer(false, "scripts/");
        for (Diagnostic diagnostic : result.diagnostics().sorted()) {
            if (diagnostic.severity() != Severity.ERROR && diagnostic.severity() != Severity.WARNING) continue;
            problems.add(problem(diagnostic));
            String level = diagnostic.severity() == Severity.ERROR ? "SEVERE" : "WARNING";
            redact(diagnostic.file(), renderer.renderCompact(diagnostic)).lines()
                    .forEach(line -> console.add(new Analysis.Line(level, line)));
        }
        problems.addAll(duplicates);
        refused.forEach((file, reasons) -> reasons.forEach(reason -> {
            problems.add(loadProblem(file, "ERROR", reason));
            console.add(new Analysis.Line("SEVERE", "scripts/" + file + ": " + reason));
        }));
        boolean loads = refused.isEmpty() && result.modules().stream().allMatch(CompiledModule::succeeded);
        return new Analysis(TachyonVersion.RUNTIME, profile, loads, problems, reviews(batch, incidents), scripts(modules), console);
    }

    private static SecurityService.Batch review(List<SourceFile> files, List<BoundModule> modules, List<SecurityIncident> incidents) {
        try (SecurityService service = new SecurityService(OPTIONS, new SecurityAuditStore(null), incidents::add, error -> { })) {
            service.register(files);
            SecurityService.Batch batch = service.review(modules);
            service.commit(batch, modules);
            return batch;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * The modules the server activates, in the order it links them. The others get their reasons in
     * {@code refused}, unless the compiler already reported them.
     */
    private static List<CompiledModule> link(CompilationResult result, SecurityService.Batch batch, Map<String, List<String>> refused) {
        Set<String> ineligible = new HashSet<>(batch.denied());
        ineligible.addAll(batch.pending());
        for (String file : ineligible) {
            refused.put(file, List.of(batch.denied().contains(file)
                    ? "Security denied activation; previous runtime revoked. Use /tys security incidents."
                    : "Required security review is pending; this revision was not activated."));
        }
        Map<String, CompiledModule> eligible = new LinkedHashMap<>();
        for (CompiledModule module : result.modules()) {
            if (module.succeeded() && !ineligible.contains(module.file().path())) eligible.put(module.name(), module);
        }
        List<CompiledModule> order = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        eligible.values().forEach(module -> visit(module, eligible, visited, order));
        ScriptLinker linker = new ScriptLinker();
        order.removeIf(module -> {
            List<String> problems = linker.link(module);
            if (!problems.isEmpty()) refused.put(module.file().path(), problems);
            return !problems.isEmpty();
        });
        return order;
    }

    private static void visit(CompiledModule module, Map<String, CompiledModule> eligible, Set<String> visited, List<CompiledModule> order) {
        if (!visited.add(module.name())) return;
        for (String imported : module.bound().imports()) {
            if (eligible.containsKey(imported)) visit(eligible.get(imported), eligible, visited, order);
        }
        order.add(module);
    }

    /** The warnings of CommandManager.update and ScriptEngine.collectPlaceholders. The first path wins. */
    private static List<Analysis.Problem> duplicates(List<CompiledModule> active) {
        active.sort(Comparator.comparing(module -> module.file().path()));
        List<Analysis.Problem> problems = new ArrayList<>();
        Map<String, String> owners = new HashMap<>();
        for (CompiledModule module : active) {
            for (BoundCommand command : module.bound().commands()) {
                declare("Command /" + String.join(" ", command.path()) + " is", module.file().path(), owners, problems);
            }
        }
        for (CompiledModule module : active) {
            for (BoundPlaceholder placeholder : module.bound().placeholders()) {
                declare("Placeholder '" + placeholder.name() + "' is", module.file().path(), owners, problems);
            }
        }
        return problems;
    }

    private static void declare(String what, String file, Map<String, String> owners, List<Analysis.Problem> problems) {
        String owner = owners.putIfAbsent(what, file);
        if (owner == null) return;
        problems.add(loadProblem(file, "WARNING", what + " declared by both " + owner + " and " + file + "; the one in " + owner + " is used."));
    }

    private static Analysis.Problem loadProblem(String file, String severity, String message) {
        return new Analysis.Problem(file, "load", severity, "", message, List.of(), null, List.of());
    }

    private static Analysis.Problem problem(Diagnostic diagnostic) {
        SourceFile file = diagnostic.file();
        return new Analysis.Problem(file.path(), "compile", diagnostic.severity().name(), diagnostic.code().id(),
                redact(file, diagnostic.message()), diagnostic.notes().stream().map(note -> redact(file, note)).toList(),
                span(file, diagnostic.span()),
                diagnostic.labels().stream().map(label -> Map.<String, Object>of("message", redact(file, label.message()),
                        "span", span(file, label.span()))).toList());
    }

    private static String redact(SourceFile file, String text) {
        return OPTIONS.redactor().withSource(file).redact(text);
    }

    /** Diagnostics at the end of a file may point past its last character. */
    private static Map<String, Object> span(SourceFile file, Span span) {
        int start = Math.min(span.start(), file.length());
        return SourceSpan.from(file, new Span(start, Math.clamp(span.end(), start, file.length()))).toJson();
    }

    private static List<Analysis.Review> reviews(SecurityService.Batch batch, List<SecurityIncident> incidents) {
        Map<String, Analysis.Review> reviews = new LinkedHashMap<>();
        batch.reviews().forEach((file, review) -> reviews.put(file, review(file, review.decision(), review.findings())));
        // A script importing a blocked module is blocked too, which only its incident says.
        for (SecurityIncident incident : incidents) {
            if (incident.decision() == SecurityDecision.DISABLE) {
                reviews.put(incident.file(), review(incident.file(), incident.decision(), incident.findings()));
            }
        }
        return List.copyOf(reviews.values());
    }

    private static Analysis.Review review(String file, SecurityDecision decision, List<SecurityFinding> findings) {
        return new Analysis.Review(file, decision.name(), findings.stream().map(finding -> {
            Map<String, Object> json = finding.toJson();
            json.put("advisory", finding.severity().compareTo(SecuritySeverity.MEDIUM) < 0);
            return json;
        }).toList());
    }

    private static List<Map<String, Object>> scripts(List<BoundModule> modules) {
        Map<String, SecurityManifest> manifests;
        try {
            manifests = new SecurityAnalyzer(OPTIONS).analyze(modules);
        } catch (RuntimeException scannerFailed) {
            // The review above failed the same way, so the files are already refused as pending.
            manifests = new HashMap<>();
        }
        List<Map<String, Object>> scripts = new ArrayList<>();
        for (BoundModule module : modules) {
            SecurityManifest manifest = manifests.get(module.file().path());
            if (manifest != null) scripts.add(script(module, manifest));
        }
        return scripts;
    }

    private static Map<String, Object> script(BoundModule module, SecurityManifest manifest) {
        Set<String> uses = new LinkedHashSet<>();
        Set<String> capabilities = new LinkedHashSet<>();
        Set<List<String>> plugins = new LinkedHashSet<>();
        for (var node : manifest.nodes()) {
            if (!NOT_WORTH_LISTING.contains(node.capability())) capabilities.add(node.capability().name());
            String name = node.nativeId().replaceFirst("[(].*", "");
            if (name.isEmpty() || name.startsWith("$")) continue;
            uses.add(name);
            addPlugins(name, plugins);
        }
        module.handlers().forEach(handler -> addPlugins(handler.event().name(), plugins));
        if (!module.placeholders().isEmpty()) plugins.add(PLUGINS.get("papi"));
        Map<String, Object> script = new LinkedHashMap<>();
        script.put("file", manifest.file());
        script.put("module", manifest.module());
        script.put("imports", manifest.imports());
        script.put("events", manifest.handlers().stream().map(h -> Map.of("name", h.get("event"), "span", h.get("span"))).toList());
        script.put("commands", manifest.commands());
        script.put("tasks", manifest.tasks());
        script.put("placeholders", module.placeholders().stream().map(placeholder -> placeholder.name()).toList());
        script.put("saved", Map.of("persistent", saved(module, Declaration.Storage.PERSISTENT),
                "playerdata", saved(module, Declaration.Storage.PLAYERDATA)));
        script.put("onLoad", !module.loadHooks().isEmpty());
        script.put("onUnload", !module.unloadHooks().isEmpty());
        script.put("capabilities", List.copyOf(capabilities));
        script.put("uses", List.copyOf(uses));
        script.put("plugins", List.copyOf(plugins));
        return script;
    }

    private static void addPlugins(String name, Set<List<String>> plugins) {
        List<String> needed = PLUGINS.get(name.replaceFirst("[.:].*", ""));
        if (needed != null) plugins.add(needed);
    }

    private static long saved(BoundModule module, Declaration.Storage storage) {
        return module.globals().stream().filter(global -> global.storage() == storage).count();
    }
}
