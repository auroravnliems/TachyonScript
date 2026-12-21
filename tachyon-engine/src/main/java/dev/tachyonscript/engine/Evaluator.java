package dev.tachyonscript.engine;

import dev.tachyonscript.api.type.PrimitiveType;
import dev.tachyonscript.compiler.CompilationResult;
import dev.tachyonscript.compiler.CompiledModule;
import dev.tachyonscript.compiler.Compiler;
import dev.tachyonscript.language.diagnostic.Diagnostic;
import dev.tachyonscript.language.semantic.BoundFunction;
import dev.tachyonscript.language.semantic.BoundModule;
import dev.tachyonscript.language.semantic.BoundStatement;
import dev.tachyonscript.language.source.SourceFile;
import dev.tachyonscript.runtime.error.ScriptRuntimeException;
import dev.tachyonscript.runtime.interpreter.Interpreter;
import dev.tachyonscript.runtime.link.LinkException;
import dev.tachyonscript.security.ScriptRevocation;
import dev.tachyonscript.security.SecurityFinding;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Runs a line of script code an operator typed ({@code /tys eval}). The line is compiled like a
 * script of its own that imports the active modules it names, passes the same static security
 * checks, and stays loaded until the next line, so that its {@code after} blocks still run.
 */
public final class Evaluator {

    /** Not a name a file can have on Windows or Linux by accident, so it does not hide a real script. */
    private static final String PATH = "(eval).tys";

    /** Compiled code ready to run, or the reasons why it cannot. */
    public static final class Prepared {
        private final LoadedScript script;
        private final List<Diagnostic> diagnostics;
        private final List<String> problems;

        private Prepared(LoadedScript script, List<Diagnostic> diagnostics, List<String> problems) {
            this.script = script;
            this.diagnostics = diagnostics;
            this.problems = problems;
        }

        public boolean ready() {
            return script != null;
        }

        /** Compile errors. */
        public List<Diagnostic> diagnostics() {
            return diagnostics;
        }

        /** Why code without compile errors may not or cannot run. */
        public List<String> problems() {
            return problems;
        }
    }

    /**
     * @param type  the type of the value, or null when the code has none
     * @param value the value as text; an error message if {@code failed}
     */
    public record Outcome(boolean failed, String type, String value) {
    }

    private final ScriptEngine engine;
    private final Compiler compiler;
    private LoadedScript last;

    Evaluator(ScriptEngine engine, Compiler compiler) {
        this.engine = engine;
        this.compiler = compiler;
    }

    /** Compiles and checks {@code code}, which sees {@code sender} and {@code player}. Any thread. */
    public Prepared prepare(String code, boolean byPlayer) {
        Map<String, BoundModule> modules = new HashMap<>();
        StringBuilder imports = new StringBuilder();
        Map<String, LoadedScript> scripts = new HashMap<>();
        for (LoadedScript script : engine.generation().scripts().values()) {
            if (script.isActive()) {
                modules.put(script.module(), script.compiled().bound());
                scripts.put(script.module(), script);
                if (Pattern.compile("(?<![\\w.])" + Pattern.quote(script.module()) + "\\.").matcher(code).find()) {
                    imports.append("import ").append(script.module()).append('\n');
                }
            }
        }
        String start = imports + "function evaluate(sender: CommandSender, player: Player" + (byPlayer ? "" : "?") + ")";
        // Try it as a value first; void calls and statements such as "for" are none.
        CompilationResult result = compile(start + ": string {\nlet value =\n" + code + "\nreturn \"\" + value\n}", modules);
        if (!result.modules().getFirst().succeeded()) {
            result = compile(start + " {\n" + code + "\n}", modules);
        }
        CompiledModule module = result.modules().getFirst();
        if (!module.succeeded()) {
            return new Prepared(null, result.diagnostics().sorted().stream().filter(Diagnostic::isError).toList(), List.of());
        }
        List<SecurityFinding> refused = engine.security().refusals(module.bound(), List.copyOf(modules.values()));
        if (!refused.isEmpty()) {
            return new Prepared(null, List.of(), refused.stream()
                    .map(finding -> "Security refused it: " + finding.explanation() + " (" + finding.ruleId() + ")").toList());
        }
        LoadedScript script = new LoadedScript(PATH, module.file().hash(), module, new ScriptRevocation(false),
                () -> engine.security().options().maxPendingTasks(), engine.controls().allowance(PATH));
        try {
            engine.link(script, scripts::get);
        } catch (LinkException e) {
            return new Prepared(null, List.of(), e.problems());
        }
        return new Prepared(script, List.of(), List.of());
    }

    private CompilationResult compile(String source, Map<String, BoundModule> modules) {
        return compiler.compile(List.of(new SourceFile(PATH, source)), modules);
    }

    /** Runs prepared code on the calling thread, which must own the sender. The previous line's timers stop. */
    public Outcome run(Prepared prepared, Object sender) {
        LoadedScript script = prepared.script;
        synchronized (this) {
            if (last != null) {
                engine.retire(last);
            }
            last = script;
            try {
                script.activate();
            } catch (IllegalStateException disabled) {
                return new Outcome(true, null, "Scripts are disabled. Use /tys enable all first.");
            }
        }
        BoundFunction function = script.compiled().bound().functions().getFirst();
        try {
            Object value = Interpreter.call(script.linked().function(function.key()).orElseThrow(), sender,
                    engine.platform().commands().asPlayer(sender));
            return function.returnType() != PrimitiveType.VOID && function.body().statements().getFirst() instanceof BoundStatement.LocalDeclaration declared
                    ? new Outcome(false, declared.local().type().displayName(), (String) value) : new Outcome(false, null, "");
        } catch (ScriptRuntimeException error) {
            return new Outcome(true, null, error.getMessage());
        }
    }

    /** Stops what the last line started (plugin shutdown). */
    synchronized void close() {
        if (last != null) {
            engine.retire(last);
            last = null;
        }
    }
}
