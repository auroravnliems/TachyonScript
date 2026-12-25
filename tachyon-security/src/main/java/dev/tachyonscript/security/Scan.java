package dev.tachyonscript.security;

import dev.tachyonscript.api.declaration.NativeDeclaration;
import dev.tachyonscript.api.intrinsic.Intrinsics;
import dev.tachyonscript.api.type.ClassType;
import dev.tachyonscript.api.type.PrimitiveType;
import dev.tachyonscript.api.type.Type;
import dev.tachyonscript.language.diagnostic.DiagnosticCollector;
import dev.tachyonscript.language.lexer.Lexer;
import dev.tachyonscript.language.parser.Parser;
import dev.tachyonscript.language.semantic.BoundCommand;
import dev.tachyonscript.language.semantic.BoundEventHandler;
import dev.tachyonscript.language.semantic.BoundExpression;
import dev.tachyonscript.language.semantic.BoundFunction;
import dev.tachyonscript.language.semantic.BoundModule;
import dev.tachyonscript.language.semantic.BoundPlaceholder;
import dev.tachyonscript.language.semantic.BoundStatement;
import dev.tachyonscript.language.semantic.BoundTask;
import dev.tachyonscript.language.semantic.GlobalSymbol;
import dev.tachyonscript.language.semantic.LocalSymbol;
import dev.tachyonscript.language.source.Span;
import dev.tachyonscript.language.syntax.Declaration;
import dev.tachyonscript.security.Evidence.BudgetExceeded;
import dev.tachyonscript.security.Evidence.Context;
import dev.tachyonscript.security.Flow.Cell;
import dev.tachyonscript.security.Flow.Part;
import dev.tachyonscript.security.Flow.Proof;
import dev.tachyonscript.security.Flow.Site;
import dev.tachyonscript.security.Flow.Trail;
import dev.tachyonscript.security.Flow.Typed;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Runs scripts with what is known about values ({@link Flow}) in place of the values: both ways of every branch, loops until
 * another turn adds nothing, and a function once for each kind of arguments it is given. What code leaves for other code
 * (globals, player data, the contents of lists and maps) builds up over passes. The last pass finds nothing new, and only what
 * that one reports counts.
 */
final class Scan {
    private static final int MAX_PASSES = 16, MAX_TURNS = 32, MAX_DEPTH = 64, MAX_STEPS = 64;
    /** Iterations of a fixed range that may each schedule work without a finding. */
    private static final int LOOP_SCHEDULING_LIMIT = 100;
    /** What the server and its administrators wrote, as opposed to a player. */
    private static final Set<String> SERVER_DATA = Set.of("files.read", "files.lines", "files.list", "ServerCommandEvent.command:get");
    /** The player who clicked, or whose connection the packet is on. */
    private static final Set<String> ACTING = Set.of("MenuClick.player:get", "VirtualClick.player:get", "PacketView.player:get");
    /** Library functions and those of addons that call a function whenever something happens. */
    private static final Pattern LISTENER = Pattern.compile(".*\\.on[A-Z]\\w*");

    /** A function, handler or lambda. The values a lambda captured are its first parameters. */
    private record Code(BoundModule module, String id, String name, List<LocalSymbol> parameters, BoundStatement body) { }

    /** What a scan of a function depends on, besides what other code left for it. */
    private record Call(String code, List<Flow> arguments, boolean guarded, boolean looping, boolean scheduled) { }

    /** A function value, with what it took from the code around it. */
    private static final class Closure extends Site {
        final Code code;
        private final Closure made;
        private Closure kept;
        private List<Flow> captures;
        /** Only staff reach the code that makes it. */
        private boolean guarded;

        Closure(int id, Code code, List<Flow> captures, boolean guarded) {
            super(id, code);
            this.code = code;
            this.made = this;
            this.captures = captures;
            this.guarded = guarded;
        }

        private Closure(int id, Closure made) {
            super(id, made.code);
            this.code = made.code;
            this.made = made;
        }

        /** It may now be called for someone else than the player, or the staff, it was made for. */
        @Override
        Closure kept() {
            if (kept == null) kept = made == this ? new Closure(hashCode(), this) : this;
            return kept;
        }

        List<Flow> captures() { return made == this ? captures : made.captures.stream().map(value -> value.kept(made.guarded)).toList(); }
        boolean guarded() { return made == this && guarded; }
    }

    private static final class Summary {
        Flow returned = Flow.NOTHING, thrown = Flow.NOTHING;
        int pass;
        /** The function is being scanned; and it called itself, relying on what an earlier pass found it to return. */
        boolean running, assumed;
    }

    private final SecurityOptions options;
    private final SecretRedactor redactor;
    private final Evidence evidence;
    private final List<BoundModule> modules;
    private final Map<String, Code> functions = new HashMap<>();
    private final Map<String, List<Declaration.Import>> imports = new HashMap<>();
    private final Map<String, Cell> globals = new HashMap<>();
    private final Map<Object, Site> sites = new IdentityHashMap<>();
    private final Map<String, List<Closure>> closures = new LinkedHashMap<>();
    /** Variables that hold the same text as another one, such as the subject of a {@code switch}. */
    private final Map<LocalSymbol, LocalSymbol> copies = new HashMap<>();
    private final Map<Call, Summary> summaries = new HashMap<>();
    private final Map<String, Integer> running = new HashMap<>();
    private final Set<String> reached = new HashSet<>();
    private final Deque<Runnable> callbacks = new ArrayDeque<>();
    private int pass, visits, depth, siteCount;
    private boolean again;

    Scan(SecurityOptions options, SecretRedactor redactor, Evidence evidence, List<BoundModule> modules) {
        this.options = options;
        this.redactor = redactor;
        this.evidence = evidence;
        this.modules = modules;
        for (BoundModule module : modules) {
            imports.put(module.name(), Parser.parse(Lexer.lex(module.file(), new DiagnosticCollector()), new DiagnosticCollector()).imports());
            for (BoundFunction function : module.functions()) functions.put(module.name() + "::" + function.key(), code(module, function));
        }
    }

    /** Scans every module. Returns those that could not be scanned completely, and why. */
    Map<String, String> run() {
        Map<String, String> incomplete = new LinkedHashMap<>();
        List<Consumer<BoundModule>> parts = List.of(this::initialValues, this::entryPoints, this::unusedCode);
        do {
            if (++pass > MAX_PASSES) {
                for (BoundModule module : modules) incomplete.putIfAbsent(module.name(), "global taint fixed point did not converge");
                break;
            }
            again = false;
            reached.clear();
            for (BoundModule module : modules) if (!incomplete.containsKey(module.name())) evidence.forget(module);
            for (Consumer<BoundModule> part : parts) for (BoundModule module : modules) {
                if (incomplete.containsKey(module.name())) continue;
                visits = 0;
                try {
                    part.accept(module);
                } catch (BudgetExceeded e) {
                    callbacks.clear();
                    incomplete.put(module.name(), e.getMessage());
                    if (e.module != null) incomplete.putIfAbsent(e.module, e.getMessage());
                }
            }
        } while (again);
        return incomplete;
    }

    private void initialValues(BoundModule module) {
        if (module.initializer() != null) start(module, module.initializer(), "on load");
        module.defaults().forEach((global, function) -> write(cell(global), start(module, function, "playerdata default").kept(false)));
        for (BoundFunction function : module.fieldDefaults().values()) start(module, function, "record default");
    }

    private void entryPoints(BoundModule module) {
        for (Declaration.Import imported : imports.get(module.name()))
            evidence.node(new Context(module, "", "module imports"), imported.span(), "Import", imported.module().text(), Capability.UNKNOWN,
                    Set.of(), List.of(), Flow.NOTHING, false);
        for (BoundFunction function : module.loadHooks()) start(module, function, "on load");
        for (BoundFunction function : module.unloadHooks()) start(module, function, "on unload");
        for (BoundEventHandler handler : module.handlers())
            start(new Code(module, module.name() + "::event " + handler.span().start(), "", List.of(), handler.body()), List.of(),
                    new Context(module, "", "event " + handler.event().name()));
        for (BoundCommand command : module.commands()) for (BoundFunction function : command.functions()) {
            Context context = new Context(module, function.displayName(), "command /" + String.join(" ", command.path()),
                    command.options().permission(), false, false);
            start(code(module, function), function.parameters().stream().map(parameter ->
                    parameter.kind() == LocalSymbol.Kind.IMPLICIT && !Flow.holdsText(parameter.type()) ? Flow.UNKNOWN.asActor()
                            : source(context, parameter.declaration(), "command argument " + parameter.name(), parameter.type(), parameter)).toList(), context);
        }
        for (BoundPlaceholder placeholder : module.placeholders()) {
            BoundFunction function = placeholder.function();
            Context context = new Context(module, function.displayName(), "placeholder " + placeholder.name());
            start(code(module, function), function.parameters().stream().map(parameter -> !parameter.name().equals("argument") ? Flow.UNKNOWN
                    : source(context, parameter.declaration(), "placeholder argument", parameter.type(), parameter)).toList(), context);
        }
        for (BoundTask task : module.tasks()) {
            Context context = new Context(module, task.function().displayName(), "scheduled task", "", false, true);
            if (module.tasks().size() > options.maxPendingTasks())
                evidence.finding(context, task.span(), "TASK_QUOTA", SecurityCategory.TASK_EXPLOSION, SecuritySeverity.CRITICAL,
                        "Declared repeating tasks exceed the configured per-script task quota.", Flow.NOTHING, "scheduler", Capability.SCHEDULE, true);
            if (task.intervalMillis() > 0 && task.intervalMillis() < 50)
                evidence.finding(context, task.span(), "TASK_INTERVAL", SecurityCategory.TASK_EXPLOSION, SecuritySeverity.HIGH,
                        "A task repeats more often than one server tick.", Flow.NOTHING, "scheduler", Capability.SCHEDULE, true);
            start(code(module, task.function()), List.of(), context);
        }
    }

    /** Functions nothing in these modules calls, for example a library read without the scripts that import it. */
    private void unusedCode(BoundModule module) {
        for (BoundFunction function : module.functions()) {
            Code code = functions.get(module.name() + "::" + function.key());
            if (!reached.contains(code.id())) start(code, function.parameters().stream().map(ignored -> Flow.UNKNOWN).toList(),
                    new Context(module, function.displayName(), ""));
        }
        for (boolean found = true; found; ) {
            found = false;
            for (List<Closure> made : List.copyOf(closures.values())) {
                Code code = made.getFirst().code;
                if (code.module() != module || reached.contains(code.id())) continue;
                found = true;
                Context context = new Context(module, code.name(), "");
                for (Closure function : List.copyOf(made)) start(code, received(function, context), context);
            }
        }
    }

    private void start(Code code, List<Flow> arguments, Context context) {
        run(code, arguments, !context.permission().isBlank(), context);
        while (!callbacks.isEmpty()) callbacks.remove().run();
    }

    private Flow start(BoundModule module, BoundFunction function, String handler) {
        Code code = code(module, function);
        Context context = new Context(module, function.displayName(), handler);
        start(code, List.of(), context);
        return run(code, List.of(), false, context).returned;
    }

    private static Code code(BoundModule module, BoundFunction function) {
        return new Code(module, module.name() + "::" + function.key(), function.displayName(), function.parameters(), function.body());
    }

    /** New constants stop counting after two passes, so that code which keeps building new texts does not need a pass for each. */
    private int alternatives() { return pass <= 2 ? Flow.ALTERNATIVES : 0; }

    /** Scans a function unless this pass already has with the same kind of arguments. */
    private Summary run(Code code, List<Flow> values, boolean guarded, Context context) {
        boolean recursive = running.getOrDefault(code.id(), 0) >= 3;
        List<Flow> arguments = new ArrayList<>();
        for (int i = 0; i < values.size(); i++) {
            Flow value = as(code.parameters().get(i).type(), values.get(i).passed());
            arguments.add(recursive ? value.generalized() : value);
        }
        Call call = new Call(code.id(), arguments, guarded, context.looping(), context.scheduled());
        Summary summary = summaries.computeIfAbsent(call, ignored -> new Summary());
        if (summary.running) summary.assumed = true;
        if (summary.running || summary.pass == pass) return summary;
        if (depth == MAX_DEPTH) throw new BudgetExceeded("interprocedural depth exceeded", null);
        Context inside = context.in(code.module(), code.name());
        State state = new State(new Frame());
        state.guarded = guarded;
        for (int i = 0; i < arguments.size(); i++) {
            LocalSymbol parameter = code.parameters().get(i);
            state.values.put(parameter, step(arguments.get(i), inside, parameter.declaration(), "PARAMETER", "parameter " + parameter.name()));
        }
        state.frame.arguments.putAll(state.values);
        summary.running = true;
        running.merge(code.id(), 1, Integer::sum);
        depth++;
        boolean complete = false;
        try {
            statement(code.body(), state, inside);
            complete = true;
        } finally {
            summary.running = false;
            running.merge(code.id(), -1, Integer::sum);
            depth--;
            if (!complete) summaries.remove(call);
        }
        if (!state.dead) state.frame.returned = state.frame.returned.join(Flow.constant(null));
        Flow returned = summary.returned.join(state.frame.returned, alternatives()), thrown = summary.thrown.join(state.frame.thrown, alternatives());
        again |= summary.assumed && !(returned.equals(summary.returned) && thrown.equals(summary.thrown));
        summary.returned = returned;
        summary.thrown = thrown;
        summary.pass = pass;
        summary.assumed = false;
        reached.add(code.id());
        return summary;
    }

    private void budget() {
        if (++visits > options.maxNodes() * 32) throw new BudgetExceeded("traversal budget exceeded", null);
        if (Thread.currentThread().isInterrupted()) throw new IllegalStateException("Security scan interrupted");
    }

    private void statement(BoundStatement statement, State state, Context context) {
        if (statement == null || state.dead) return;
        budget();
        switch (statement) {
            case BoundStatement.Block block -> block.statements().forEach(child -> statement(child, state, context));
            case BoundStatement.LocalDeclaration declaration -> assign(declaration.local(), declaration.initializer(), declaration.span(), state, context);
            case BoundStatement.LocalAssignment assignment -> assign(assignment.local(), assignment.value(), assignment.span(), state, context);
            case BoundStatement.GlobalStore store -> keep(store.global(), expression(store.value(), state, context), store.span(), state, context);
            case BoundStatement.GlobalAdd add -> keep(add.global(), expression(add.delta(), state, context).computed(), add.span(), state, context);
            case BoundStatement.PlayerDataStore store -> {
                expression(store.owner(), state, context);
                keep(store.global(), expression(store.value(), state, context), store.span(), state, context);
            }
            case BoundStatement.PlayerDataAdd add -> {
                expression(add.owner(), state, context);
                keep(add.global(), expression(add.delta(), state, context).computed(), add.span(), state, context);
            }
            case BoundStatement.PropertyAssignment assignment -> library(assignment, assignment.setter(), assignment.receiver() == null
                    ? List.of(assignment.value()) : List.of(assignment.receiver(), assignment.value()), PrimitiveType.VOID, assignment.span(), state, context);
            case BoundStatement.ListSet set -> {
                Flow list = expression(set.list(), state, context);
                expression(set.index(), state, context);
                store(list, Part.VALUES, expression(set.value(), state, context), state);
            }
            case BoundStatement.ExpressionStatement evaluated -> expression(evaluated.expression(), state, context);
            case BoundStatement.If branch -> {
                Flow condition = expression(branch.condition(), state, context);
                State otherwise = state.copy();
                state.learn(condition.whenTrue());
                otherwise.learn(condition.whenFalse());
                statement(branch.thenBranch(), state, context);
                statement(branch.elseBranch(), otherwise, context);
                state.join(otherwise, Flow.ALTERNATIVES);
            }
            case BoundStatement.While loop -> {
                Frame frame = state.frame;
                boolean left = frame.left;
                frame.left = false;
                // The loop that "for key, value in map" becomes is as long as the map; nothing bounds any other.
                boolean map = loop.condition() instanceof BoundExpression.Compare compare && compare.right() instanceof BoundExpression.ListSize
                        && compare.left() instanceof BoundExpression.LocalLoad position && position.local().kind() == LocalSymbol.Kind.TEMPORARY;
                loop(loop.body(), turn -> {
                    Flow condition = expression(loop.condition(), turn, context);
                    evidence.node(context, loop.span(), "Loop", "while", Capability.PURE, Set.of(), List.of(condition), condition, false);
                    return condition;
                }, state, map ? context : context.inLoop());
                if (state.dead && !frame.left)
                    evidence.finding(context, loop.span(), "LOOP_NO_EXIT", SecurityCategory.UNBOUNDED_LOOP, SecuritySeverity.CRITICAL,
                            "A constant-true loop has no reachable break, return or throw.", Flow.NOTHING, "interpreter loop", Capability.PURE, true);
                frame.left |= left;
            }
            case BoundStatement.ForRange loop -> {
                Flow start = expression(loop.start(), state, context), end = expression(loop.end(), state, context), bounds = start.join(end).computed();
                evidence.node(context, loop.span(), "Loop", "range", Capability.PURE, Set.of(), List.of(bounds), bounds, false);
                boolean large = bounds.tainted() || start.constant() instanceof Number from && end.constant() instanceof Number to
                        && Math.abs(to.doubleValue() - from.doubleValue()) > LOOP_SCHEDULING_LIMIT;
                loop(loop.body(), turn -> {
                    turn.values.put(loop.variable(), bounds);
                    return Flow.UNKNOWN;
                }, state, large ? context.inLoop() : context);
            }
            case BoundStatement.ForEach loop -> {
                Flow list = expression(loop.iterable(), state, context);
                evidence.node(context, loop.span(), "Loop", "foreach", Capability.PURE, Set.of(), List.of(list), list, false);
                // A collection holds as many elements as already exist (players, items, configured entries): work for each of
                // them is proportional to real data, not to a number someone typed.
                loop(loop.body(), turn -> {
                    turn.values.put(loop.variable(), as(loop.variable().type(), list.held(Part.VALUES, pass)));
                    return Flow.UNKNOWN;
                }, state, context);
            }
            case BoundStatement.Return returned -> {
                Flow value = returned.value() == null ? Flow.constant(null) : expression(returned.value(), state, context);
                Proof here = state.proved();
                Frame frame = state.frame;
                frame.returned = frame.returned.join(value.proving(here.and(value.whenTrue()), here.and(value.whenFalse())));
                state.dead = frame.left = true;
            }
            case BoundStatement.Throw thrown -> {
                Frame frame = state.frame;
                frame.thrown = frame.thrown.join(expression(thrown.value(), state, context));
                state.dead = frame.left = true;
            }
            case BoundStatement.Break ignored -> {
                state.frame.loop.exits().join(state, Flow.ALTERNATIVES);
                state.dead = true;
            }
            case BoundStatement.Continue ignored -> {
                state.frame.loop.next().join(state, Flow.ALTERNATIVES);
                state.dead = true;
            }
            case BoundStatement.Try tried -> attempt(tried, state, context);
        }
    }

    /**
     * Runs a loop until another turn adds nothing: what one turn leaves can be used by code before it in the next.
     *
     * @param next works out what a turn starts with, and returns the condition it depends on
     */
    private void loop(BoundStatement body, Function<State, Flow> next, State state, Context context) {
        Frame frame = state.frame;
        Loop outer = frame.loop;
        for (int turn = 1; turn <= MAX_TURNS; turn++) {
            frame.loop = new Loop(State.dead(frame), State.dead(frame));
            State inside = state.copy();
            Flow condition = next.apply(inside);
            State after = inside.copy();
            after.learn(condition.whenFalse());
            inside.learn(condition.whenTrue());
            statement(body, inside, context);
            inside.join(frame.loop.next(), Flow.ALTERNATIVES);
            after.join(frame.loop.exits(), Flow.ALTERNATIVES);
            if (!state.join(inside, turn <= 2 ? Flow.ALTERNATIVES : 0)) {
                frame.loop = outer;
                state.become(after);
                return;
            }
        }
        throw new BudgetExceeded("loop-carried data flow did not reach a fixed point", null);
    }

    private void attempt(BoundStatement.Try tried, State state, Context context) {
        Frame frame = state.frame;
        Flow outside = frame.thrown;
        // A library function in the block can throw its own error.
        frame.thrown = Flow.UNKNOWN;
        frame.attempt = new Attempt(state.copy(), frame.attempt);
        State seen = frame.attempt.seen();
        statement(tried.body(), state, context);
        if (tried.catchBody() == null) frame.thrown = outside.join(frame.thrown);
        else {
            State caught = seen.copy();
            caught.values.put(tried.catchLocal(), frame.thrown);
            frame.thrown = outside;
            statement(tried.catchBody(), caught, context);
            state.join(caught, Flow.ALTERNATIVES);
        }
        frame.attempt = frame.attempt.outer();
        if (tried.finallyBody() == null) return;
        boolean dead = state.dead;
        state.join(seen, Flow.ALTERNATIVES);
        statement(tried.finallyBody(), state, context);
        state.dead |= dead;
    }

    private void assign(LocalSymbol local, BoundExpression initializer, Span span, State state, Context context) {
        Flow value = expression(initializer, state, context);
        if (value.constant() instanceof String text && text.length() >= 4 && SecretRedactor.secretName(local.name())) {
            value = value.asSecret();
            evidence.finding(context, initializer.span(), "SECRET_LITERAL", SecurityCategory.CREDENTIAL_EXPOSURE, SecuritySeverity.HIGH,
                    "A credential is embedded in source; move it to server configuration or a secret provider.", value, local.name(), Capability.IO, true);
        }
        boolean temporary = local.kind() == LocalSymbol.Kind.TEMPORARY;
        if (!temporary) value = step(value, context, span, "ASSIGNMENT", local.name());
        state.assign(local, value.proving(value.whenTrue().savedIn(local), value.whenFalse().savedIn(local)));
        LocalSymbol origin = variable(initializer);
        if (origin != null && (temporary || !local.isMutable() && !origin.isMutable())) copies.put(local, origin);
    }

    /** Evaluates into a variable the compiler added to one expression. */
    private Flow bind(LocalSymbol temporary, BoundExpression value, State state, Context context) {
        Flow bound = expression(value, state, context);
        state.values.put(temporary, bound);
        LocalSymbol origin = variable(value);
        if (origin != null) copies.put(temporary, origin);
        return bound;
    }

    private Cell cell(GlobalSymbol global) { return globals.computeIfAbsent(global.key(), ignored -> new Cell()); }

    private void keep(GlobalSymbol global, Flow value, Span span, State state, Context context) {
        boolean secret = SecretRedactor.secretName(global.name());
        if (secret && value.constant() instanceof String text && text.length() >= 4)
            evidence.finding(context, span, "SECRET_GLOBAL", SecurityCategory.CREDENTIAL_EXPOSURE, SecuritySeverity.HIGH,
                    "A source credential is stored in a script global.", value.asSecret(), global.name(), Capability.IO, true);
        write(cell(global), step(secret ? value.asSecret() : value, context, span, "GLOBAL_STORE", global.name()).kept(state.guarded));
    }

    /** What a global or player data can hold. Saved values can come from an earlier revision of the script. */
    private Flow read(GlobalSymbol global) {
        Flow held = cell(global).read(pass);
        return global.storage() == Declaration.Storage.SCRIPT && !held.isNothing() ? held : Flow.UNKNOWN.join(held);
    }

    private void write(Cell cell, Flow value) { again |= cell.write(value, alternatives(), pass); }

    private void store(Flow container, Object part, Flow value, State state) {
        for (Site site : container.sites()) write(site.cell(part), value.kept(state.guarded));
    }

    private Site site(Object creator) { return sites.computeIfAbsent(creator, ignored -> new Site(siteCount++, creator)); }

    /** A list or map made here. */
    private Flow made(Object creator, Flow keys, Flow values, State state) {
        Flow made = Flow.NOTHING.at(site(creator));
        store(made, Part.KEYS, keys, state);
        store(made, Part.VALUES, values, state);
        return made;
    }

    /** A value of this type from outside the script. The lists and maps inside a list or map from there are like it. */
    private Flow whole(Flow value, Type type, Object creator) {
        if (!Flow.isContainer(type)) return value;
        Site site = site(creator);
        write(site.cell(Part.VALUES), Flow.NOTHING.at(site));
        return value.at(site);
    }

    /** What is left of a value in this type: a text is no longer the list it was joined from, and players do not type numbers' syntax. */
    private Flow as(Type type, Flow value) {
        Flow plain = value.sites().isEmpty() || Flow.isContainer(type) ? value : value.contents(pass);
        return plain.typed() == Typed.NO || Flow.holdsText(type) ? plain : plain.typed(Typed.NO);
    }

    private Flow expression(BoundExpression expression, State state, Context context) {
        budget();
        return as(expression.type(), value(expression, state, context));
    }

    private List<Flow> expressions(List<BoundExpression> expressions, State state, Context context) {
        return expressions.stream().map(expression -> expression(expression, state, context)).toList();
    }

    private Flow value(BoundExpression expression, State state, Context context) {
        return switch (expression) {
            case BoundExpression.Literal literal -> {
                Flow value = Flow.constant(literal.value());
                if (!(literal.value() instanceof String text) || !redactor.containsSecret(text)) yield value;
                evidence.finding(context, literal.span(), "SECRET_LITERAL", SecurityCategory.CREDENTIAL_EXPOSURE, SecuritySeverity.HIGH,
                        "A recognizable secret is embedded in script source.", value.asSecret(), "source literal", Capability.IO, true);
                yield value.asSecret();
            }
            case BoundExpression.LocalLoad load -> {
                LocalSymbol local = load.local();
                Flow known = state.values.get(local);
                if (known == null) {
                    Flow given = source(context, load.span(), local.name(), local.type(), local);
                    yield local.name().equals("player") ? given.asActor() : given;
                }
                yield local.kind() == LocalSymbol.Kind.TEMPORARY ? known : step(known, context, load.span(), "READ", local.name());
            }
            case BoundExpression.GlobalLoad load -> step(read(load.global()), context, load.span(), "GLOBAL_READ", load.global().name());
            case BoundExpression.PlayerDataLoad load -> {
                expression(load.owner(), state, context);
                yield step(read(load.global()), context, load.span(), "GLOBAL_READ", "playerdata " + load.global().name());
            }
            case BoundExpression.NativeCall call -> library(call, call.target(), call.arguments(), call.type(), call.span(), state, context);
            case BoundExpression.FunctionCall call -> {
                String id = call.function().module() + "::" + call.function().key();
                Code function = functions.get(id);
                List<Flow> arguments = expressions(call.arguments(), state, context);
                Flow all = Flow.join(arguments);
                evidence.node(context, call.span(), "FunctionCall", id, Capability.PURE, Set.of(), arguments, all, false);
                // The module it is in may have failed to compile, and is not part of this scan.
                yield step(function == null ? all.computed() : call(function, arguments, call.arguments(), state.guarded, state, context, call.span()),
                        context, call.span(), "FUNCTION_RETURN", id + " return");
            }
            case BoundExpression.Lambda lambda -> {
                List<LocalSymbol> parameters = new ArrayList<>(lambda.captures());
                parameters.addAll(lambda.parameters());
                yield function(new Code(context.module(), context.module().name() + "::" + lambda.key(), lambda.displayName(), parameters, lambda.body()),
                        expressions(lambda.captureValues(), state, context).stream().map(Flow::passed).toList(), state);
            }
            case BoundExpression.FunctionReference reference -> {
                Code function = functions.get(reference.function().module() + "::" + reference.function().key());
                yield function == null ? Flow.UNKNOWN : function(function, List.of(), state);
            }
            case BoundExpression.ClosureCall call -> {
                Flow function = expression(call.callee(), state, context);
                yield step(apply(function, expressions(call.arguments(), state, context), call.arguments(), state, context, call.span()),
                        context, call.span(), "CALL", "closure invocation");
            }
            case BoundExpression.Arithmetic arithmetic ->
                    expression(arithmetic.left(), state, context).join(expression(arithmetic.right(), state, context)).computed();
            case BoundExpression.Negate negate -> expression(negate.operand(), state, context).computed();
            case BoundExpression.Not not -> opposite(expression(not.operand(), state, context));
            case BoundExpression.Compare compare -> {
                Flow left = expression(compare.left(), state, context), right = expression(compare.right(), state, context);
                yield switch (compare.op()) {
                    case EQUAL -> equal(compare.left(), left, compare.right(), right);
                    case NOT_EQUAL -> opposite(equal(compare.left(), left, compare.right(), right));
                    default -> Flow.UNKNOWN;
                };
            }
            case BoundExpression.NullCheck check -> {
                Flow present = present(check.operand(), expression(check.operand(), state, context));
                yield check.isNull() ? opposite(present) : present;
            }
            case BoundExpression.Logical logical -> {
                Function<State, Flow> right = inside -> expression(logical.right(), inside, context);
                Flow left = expression(logical.left(), state, context);
                yield logical.and() ? choice(left, state, right, ignored -> Flow.constant(false)) : choice(left, state, ignored -> Flow.constant(true), right);
            }
            case BoundExpression.Conditional conditional -> choice(expression(conditional.condition(), state, context), state,
                    inside -> expression(conditional.whenTrue(), inside, context), inside -> expression(conditional.whenFalse(), inside, context));
            case BoundExpression.SafeAccess access -> choice(present(access.receiver(), bind(access.temporary(), access.receiver(), state, context)), state,
                    inside -> expression(access.access(), inside, context), ignored -> Flow.constant(null));
            case BoundExpression.Coalesce coalesce -> choice(present(coalesce.left(), bind(coalesce.temporary(), coalesce.left(), state, context)), state,
                    inside -> expression(coalesce.nonNullValue(), inside, context), inside -> expression(coalesce.fallback(), inside, context));
            case BoundExpression.Let let -> {
                bind(let.local(), let.value(), state, context);
                yield expression(let.body(), state, context);
            }
            case BoundExpression.Concat concat -> step(Flow.concat(expressions(concat.parts(), state, context)), context, concat.span(), "CONCAT", "string concatenation");
            case BoundExpression.ComponentTemplate template ->
                    step(Flow.join(expressions(template.arguments(), state, context)).computed(), context, template.span(), "TEMPLATE", "message template");
            case BoundExpression.Conversion conversion -> expression(conversion.operand(), state, context);
            case BoundExpression.Cast cast -> expression(cast.operand(), state, context);
            case BoundExpression.TypeTest test -> {
                expression(test.operand(), state, context);
                yield Flow.UNKNOWN;
            }
            case BoundExpression.ListLiteral list -> made(list, Flow.NOTHING, Flow.join(expressions(list.elements(), state, context)), state);
            case BoundExpression.MapLiteral map -> made(map, Flow.join(expressions(map.keys(), state, context)), Flow.join(expressions(map.values(), state, context)), state);
            case BoundExpression.ListGet get -> {
                Flow list = expression(get.list(), state, context);
                expression(get.index(), state, context);
                // The list that "for key, value in map" goes through has every key at the loop's position and its value after it.
                boolean key = !(get.index() instanceof BoundExpression.Arithmetic) && list.sites().stream().anyMatch(site ->
                        site.creator instanceof BoundExpression.NativeCall entries && entries.target() == Intrinsics.MAP_ENTRIES);
                yield list.held(key ? Part.KEYS : Part.VALUES, pass);
            }
            case BoundExpression.ListSize size -> {
                expression(size.list(), state, context);
                yield Flow.UNKNOWN;
            }
            case BoundExpression.ListContains contains -> {
                Flow list = expression(contains.list(), state, context);
                expression(contains.element(), state, context);
                yield Flow.UNKNOWN.proving(holds(contains.element(), list.held(Part.VALUES, pass)), Proof.NONE);
            }
            case BoundExpression.ListAdd add -> {
                store(expression(add.list(), state, context), Part.VALUES, expression(add.element(), state, context), state);
                yield Flow.UNKNOWN;
            }
            case BoundExpression.NewRecord record -> {
                Flow made = Flow.NOTHING.at(site(record));
                for (int i = 0; i < record.fields().size(); i++) store(made, i, expression(record.fields().get(i), state, context), state);
                yield made;
            }
            case BoundExpression.RecordGet get -> step(expression(get.receiver(), state, context).held(get.field().index(), pass), context, get.span(),
                    "FIELD", "record field " + get.field().name());
            case BoundExpression.KeyedConstant ignored -> Flow.UNKNOWN;
            case BoundExpression.GlobalRestore ignored -> Flow.UNKNOWN;
            case BoundExpression.Error ignored -> Flow.UNKNOWN;
        };
    }

    private static Flow opposite(Flow condition) { return Flow.UNKNOWN.proving(condition.whenFalse(), condition.whenTrue()); }

    /** The condition that a value is not null. A bool? says something about true and false instead. */
    private static Flow present(BoundExpression expression, Flow value) {
        return expression.type().nonNullable() == PrimitiveType.BOOL ? Flow.UNKNOWN : Flow.UNKNOWN.proving(value.whenTrue(), value.whenFalse());
    }

    /** One of two values, each worked out where the condition comes out its way. */
    private static Flow choice(Flow condition, State state, Function<State, Flow> yes, Function<State, Flow> no) {
        return choice(condition.whenTrue(), state, yes).join(choice(condition.whenFalse(), state, no));
    }

    private static Flow choice(Proof proof, State state, Function<State, Flow> value) {
        if (proof.never()) return Flow.NOTHING;
        State inside = state.copy();
        inside.learn(proof);
        Flow chosen = value.apply(inside);
        return chosen.proving(proof.and(chosen.whenTrue()), proof.and(chosen.whenFalse()));
    }

    /** What two values being equal says: the one players decide more of is then the other one. */
    private Flow equal(BoundExpression a, Flow left, BoundExpression b, Flow right) {
        if (left.constant() instanceof Boolean value) return is(b, right, value);
        if (right.constant() instanceof Boolean value) return is(a, left, value);
        int more = left.typed().compareTo(right.typed());
        return Flow.UNKNOWN.proving(more > 0 ? holds(a, right) : more < 0 ? holds(b, left) : Proof.NONE, Proof.NONE);
    }

    private static Flow is(BoundExpression expression, Flow condition, boolean value) {
        // Not false is true, unless it is null.
        return value ? Flow.UNKNOWN.proving(condition.whenTrue(), condition.whenFalse())
                : Flow.UNKNOWN.proving(condition.whenFalse(), expression.type() == PrimitiveType.BOOL ? condition.whenTrue() : Proof.NONE);
    }

    /** That the variable this expression reads, and the ones it is a copy of, hold a value. */
    private Proof holds(BoundExpression expression, Flow value) {
        Map<LocalSymbol, Flow> values = new HashMap<>();
        for (LocalSymbol local = variable(expression); local != null; local = copies.get(local)) values.put(local, value.passed());
        return new Proof(false, false, values);
    }

    /** The variable whose text this expression is, except for spaces around it and upper or lower case. */
    private static LocalSymbol variable(BoundExpression expression) {
        return switch (expression) {
            case BoundExpression.LocalLoad load -> load.local();
            case BoundExpression.Conversion conversion -> variable(conversion.operand());
            case BoundExpression.Cast cast -> variable(cast.operand());
            case BoundExpression.NativeCall call when Set.of("string.trim()", "string.lower()", "string.upper()").contains(call.target().key()) ->
                    variable(call.arguments().getFirst());
            default -> null;
        };
    }

    /** The value of a function with what it captured. */
    private Flow function(Code code, List<Flow> captures, State state) {
        List<Closure> made = closures.computeIfAbsent(code.id(), ignored -> new ArrayList<>());
        for (Closure closure : made) if (closure.guarded == state.guarded && closure.captures.equals(captures)) return Flow.NOTHING.at(closure);
        if (made.size() < Flow.ALTERNATIVES) {
            made.add(new Closure(siteCount++, code, captures, state.guarded));
            return Flow.NOTHING.at(made.getLast());
        }
        Closure last = made.getLast();
        List<Flow> all = new ArrayList<>();
        for (int i = 0; i < captures.size(); i++) all.add(last.captures.get(i).join(captures.get(i), alternatives()));
        again |= !all.equals(last.captures) || last.guarded && !state.guarded;
        last.captures = all;
        last.guarded &= state.guarded;
        return Flow.NOTHING.at(last);
    }

    /** Calls whatever functions this value can be. */
    private Flow apply(Flow function, List<Flow> arguments, List<BoundExpression> expressions, State state, Context context, Span span) {
        Flow returned = Flow.NOTHING;
        for (Site site : function.sites()) {
            if (!(site instanceof Closure closure)) continue;
            List<Flow> all = new ArrayList<>(closure.captures());
            all.addAll(arguments);
            returned = returned.join(call(closure.code, all, expressions, closure.guarded() || state.guarded, state, context, span));
        }
        return function.open() ? returned.join(Flow.UNKNOWN) : returned;
    }

    /** Calls a function; {@code expressions} are what the caller wrote for its last arguments. */
    private Flow call(Code code, List<Flow> arguments, List<BoundExpression> expressions, boolean guarded, State state, Context context, Span span) {
        Summary summary = run(code, arguments, guarded, context);
        // A note on how the scan went, not a problem in the script.
        if (summary.running) evidence.finding(context, span, "RECURSIVE_FLOW", SecurityCategory.UNBOUNDED_LOOP, SecuritySeverity.INFO,
                "Recursive data flow is conservatively joined; interpreter recursion limits remain in force.", Flow.join(arguments), code.id(), Capability.PURE, false);
        Frame frame = state.frame;
        frame.thrown = frame.thrown.join(summary.thrown.after(way(summary.thrown.trail(), code, arguments)));
        frame.left |= !summary.thrown.isNothing();
        Flow returned = summary.returned.after(way(summary.returned.trail(), code, arguments));
        return returned.proving(forCaller(returned.whenTrue(), code, expressions), forCaller(returned.whenFalse(), code, expressions));
    }

    /** The way a result took, from where this caller's arguments came: the function may have been scanned for another caller. */
    private static Trail way(Trail step, Code code, List<Flow> arguments) {
        if (step == null) return null;
        Trail before = null;
        if (step.kind().equals("PARAMETER") && step.context().module() == code.module() && step.context().function().equals(code.name())) {
            for (int i = 0; i < arguments.size(); i++)
                if (code.parameters().get(i).declaration().equals(step.span())) before = arguments.get(i).trail();
        } else before = way(step.previous(), code, arguments);
        return before == step.previous() ? step : new Trail(step.context(), step.span(), step.kind(), step.expression(), before, step.tainted(), step.length());
    }

    /** What a function proved about its parameters, said about the variables its caller gave it. */
    private Proof forCaller(Proof proof, Code code, List<BoundExpression> expressions) {
        Proof here = proof.elsewhere();
        int captured = code.parameters().size() - expressions.size();
        for (int i = 0; i < expressions.size(); i++) {
            Flow value = proof.values().get(code.parameters().get(captured + i));
            if (value != null) here = here.and(holds(expressions.get(i), value));
        }
        return here;
    }

    /** What the server gives a function that a script registered with it. */
    private List<Flow> received(Closure function, Context context) {
        Code code = function.code;
        List<Flow> arguments = new ArrayList<>(function.captures());
        for (LocalSymbol parameter : code.parameters().subList(arguments.size(), code.parameters().size())) {
            Flow value = source(context.in(code.module(), code.name()), parameter.declaration(), "callback " + parameter.name(), parameter.type(), parameter);
            // Menus and packet listeners name the player they are about.
            arguments.add(isPlayer(parameter.type()) ? value.asActor() : value);
        }
        return arguments;
    }

    private static boolean isPlayer(Type type) { return type.nonNullable() instanceof ClassType named && named.name().equals("Player"); }

    /** A value from outside the script. Text in it counts as typed by anyone. */
    private Flow source(Context context, Span span, String expression, Type type, Object creator) {
        evidence.node(context, span, "Source", "", Capability.EXTERNAL_DATA, Set.of(), List.of(), Flow.NOTHING, false);
        Flow value = Flow.UNKNOWN.after(new Trail(context, span, "SOURCE", expression, null, true, 1));
        return whole(value.typed(Flow.holdsText(type) ? Typed.FREELY : Typed.NO), type, creator);
    }

    /** Notes a step on the way of a value from outside the script, or of a credential. */
    private static Flow step(Flow value, Context context, Span span, String kind, String expression) {
        Trail before = value.trail();
        int length = before == null ? 0 : before.length();
        if (before == null && !value.secret() || length >= MAX_STEPS && !kind.equals("SINK")) return value;
        return value.after(new Trail(context, span, kind, expression, before, value.tainted(), length + 1));
    }

    private Flow library(Object call, NativeDeclaration target, List<BoundExpression> expressions, Type type, Span span, State state, Context context) {
        String name = CapabilityCatalog.name(target.key());
        List<Flow> arguments = expressions(expressions, state, context);
        Capability capability = name.equals("CommandSender.dispatch") && isPlayer(expressions.getFirst().type()) ? Capability.PLAYER_COMMAND
                : CapabilityCatalog.resolve(target, options);
        List<Flow> reaching = arguments.stream().map(argument -> step(argument, context, span, "SINK", name)).toList();
        int deciding = target.kind() == NativeDeclaration.Kind.METHOD || target.kind() == NativeDeclaration.Kind.SETTER && arguments.size() > 1 ? 1 : 0;
        Flow argument = deciding < reaching.size() ? reaching.get(deciding) : Flow.NOTHING;
        boolean danger = new Sink(evidence, options, context, span, name, capability, reaching, argument, state.guarded).judge();
        evidence.node(state.guarded ? context.guarded() : context, span, "NativeCall", target.key(), capability, target.effects(), arguments, argument, danger);
        if (name.startsWith("$list.") || name.startsWith("$map."))
            return step(collection(call, name, arguments, expressions, state, context, span), context, span, "NATIVE_RETURN", name);
        for (Flow given : arguments) for (Site site : given.sites()) if (site instanceof Closure callback) register(callback, name, capability, state.guarded, context);
        Flow result = result(call, target, name, capability, arguments, type, span, context);
        return result.proving(proved(name, expressions, arguments), result.whenFalse());
    }

    /** Runs a function given to the library, once the code that gives it has been scanned: it can change nothing there but lists and maps. */
    private void register(Closure function, String name, Capability capability, boolean guarded, Context context) {
        // Staff open the menus they make. Any other listener hears everyone, whoever registered it.
        boolean menu = name.startsWith("Menu."), listener = !menu && LISTENER.matcher(name).matches();
        boolean later = menu || Set.of(Capability.SCHEDULE, Capability.NETWORK, Capability.DATABASE_QUERY).contains(capability);
        Context there = listener ? context.listening() : later ? context.later(capability == Capability.SCHEDULE) : context;
        Closure callback = listener ? function.kept() : function;
        callbacks.add(() -> run(callback.code, received(callback, there), !listener && (guarded || callback.guarded()), there));
    }

    private Flow result(Object call, NativeDeclaration target, String name, Capability capability, List<Flow> arguments, Type type, Span span, Context context) {
        if (type == PrimitiveType.VOID) return Flow.UNKNOWN;
        if (ACTING.contains(name) || name.equals("OfflinePlayer.player:get") && arguments.getFirst().actor()) return Flow.UNKNOWN.asActor();
        if (SERVER_DATA.contains(name)) return source(context, span, name, type, call).typed(Typed.NO);
        // A template a player typed keeps their text; the values the server fills in are its own.
        if (name.equals("papi.parse")) return source(context, span, name, type, call).typed(arguments.get(1).typed());
        if (name.contains("Event.") || name.startsWith("PacketView.")) return source(context, span, null, type, call);
        if (capability == Capability.EXTERNAL_DATA || capability == Capability.DATABASE_QUERY) return source(context, span, name, type, call);
        if (name.startsWith("json.as")) return arguments.getFirst();
        List<Flow> contents = arguments.stream().map(argument -> argument.contents(pass)).toList();
        return whole(step(TextChecks.result(name, contents, Flow.join(contents)), context, span, "NATIVE_RETURN", name), type, call);
    }

    /** What it proves that this library function returned true, or something other than null. */
    private Proof proved(String name, List<BoundExpression> expressions, List<Flow> arguments) {
        return switch (name) {
            case "CommandSender.op:get", "OfflinePlayer.isOp" -> arguments.getFirst().actor() ? Proof.STAFF : Proof.NONE;
            case "CommandSender.hasPermission" -> arguments.getFirst().actor() && arguments.get(1).constant() instanceof String permission && !permission.isBlank()
                    ? Proof.STAFF : Proof.NONE;
            case "string.matches" -> arguments.get(1).constant() instanceof String regex && TextChecks.word(regex)
                    ? holds(expressions.getFirst(), arguments.getFirst().asWord()) : Proof.NONE;
            case "string.toInt", "string.toLong", "string.toDouble", "string.toUUID" -> holds(expressions.getFirst(), arguments.getFirst().asWord());
            case "string.equalsIgnoreCase", "$value.equals" -> equal(expressions.get(0), arguments.get(0), expressions.get(1), arguments.get(1)).whenTrue();
            default -> Proof.NONE;
        };
    }

    /** The functions of lists and maps, which hold what other code put into them. */
    private Flow collection(Object call, String name, List<Flow> arguments, List<BoundExpression> expressions, State state, Context context, Span span) {
        Flow subject = arguments.isEmpty() ? Flow.NOTHING : arguments.getFirst();
        Flow keys = subject.held(Part.KEYS, pass), values = subject.held(Part.VALUES, pass);
        List<Flow> given = name.equals("$list.sortWith") ? List.of(values, values) : name.startsWith("$map.") ? List.of(keys, values) : List.of(values);
        Function<Integer, Flow> function = index -> apply(arguments.get(index), given, List.of(), state, context, span);
        return switch (name) {
            case "$list.insert" -> {
                store(subject, Part.VALUES, arguments.get(2), state);
                yield Flow.UNKNOWN;
            }
            case "$list.addAll" -> {
                store(subject, Part.VALUES, arguments.get(1).held(Part.VALUES, pass), state);
                yield Flow.UNKNOWN;
            }
            case "$map.put", "$map.putIfAbsent" -> {
                store(subject, Part.KEYS, arguments.get(1), state);
                store(subject, Part.VALUES, arguments.get(2), state);
                yield values;
            }
            case "$map.addInt", "$map.addLong", "$map.addDouble" -> {
                store(subject, Part.KEYS, arguments.get(1), state);
                store(subject, Part.VALUES, arguments.get(2).computed(), state);
                yield Flow.UNKNOWN;
            }
            case "$map.putAll" -> {
                store(subject, Part.KEYS, arguments.get(1).held(Part.KEYS, pass), state);
                store(subject, Part.VALUES, arguments.get(1).held(Part.VALUES, pass), state);
                yield Flow.UNKNOWN;
            }
            case "$map.new" -> made(call, Flow.NOTHING, Flow.NOTHING, state);
            case "$list.filled" -> made(call, Flow.NOTHING, arguments.get(1), state);
            case "$list.snapshot" -> subject;
            case "$list.copy", "$list.reversed", "$list.sorted", "$list.take", "$list.drop", "$list.subList", "$list.distinct", "$map.values" ->
                    made(call, Flow.NOTHING, values, state);
            case "$map.keys", "$map.keysSortedByValue" -> made(call, Flow.NOTHING, keys, state);
            case "$map.copy", "$map.entries" -> made(call, keys, values, state);
            case "$list.removeAt", "$list.random", "$list.first", "$list.last", "$list.min", "$list.max", "$map.remove" -> values;
            case "$map.get" -> values.proving(holds(expressions.get(1), keys), values.whenFalse());
            case "$map.getOrDefault" -> values.join(arguments.get(2));
            case "$map.containsKey" -> Flow.UNKNOWN.proving(holds(expressions.get(1), keys), Proof.NONE);
            case "$map.containsValue" -> Flow.UNKNOWN.proving(holds(expressions.get(1), values), Proof.NONE);
            case "$list.find", "$list.minBy", "$list.maxBy" -> {
                function.apply(1);
                yield values;
            }
            case "$list.filter", "$list.sortedBy", "$list.sortedByDescending", "$map.filter" -> {
                function.apply(1);
                yield made(call, keys, values, state);
            }
            case "$list.map" -> made(call, Flow.NOTHING, function.apply(1), state);
            case "$list.associateBy" -> made(call, function.apply(1), values, state);
            case "$list.groupBy" -> made(call, function.apply(1), made(expressions, Flow.NOTHING, values, state), state);
            case "$list.join" -> {
                Flow text = arguments.get(2).sites().isEmpty() ? values : function.apply(2);
                yield text.contents(pass).join(arguments.get(1)).computed();
            }
            case "$map.text" -> keys.join(values).contents(pass).computed();
            case "$list.forEach", "$list.any", "$list.all", "$list.none", "$list.count", "$list.findIndex", "$list.sortBy", "$list.sortByDescending",
                 "$list.sortWith", "$map.forEach" -> {
                function.apply(1);
                yield Flow.UNKNOWN;
            }
            default -> Flow.UNKNOWN;
        };
    }

    /** One call of a function while it is scanned. */
    private static final class Frame {
        final Map<LocalSymbol, Flow> arguments = new HashMap<>();
        Flow returned = Flow.NOTHING, thrown = Flow.NOTHING;
        Attempt attempt;
        /** Outside loops, where a script that does not compile can have a {@code break}, it leads nowhere. */
        Loop loop = new Loop(State.dead(this), State.dead(this));
        /** A return or an error leaves the loop being scanned. */
        boolean left;
    }

    /** A {@code try}: its {@code catch} and {@code finally} can find any value that its variables had on the way. */
    private record Attempt(State seen, Attempt outer) { }

    /** Where {@code break} and {@code continue} lead. */
    private record Loop(State exits, State next) { }

    /** What is known at one point of a function. Event variables are absent until a check proves something about them. */
    private static final class State {
        final Frame frame;
        final Map<LocalSymbol, Flow> values = new HashMap<>();
        /** Only someone who passed a permission check gets here. */
        boolean guarded;
        /** Nothing gets here. */
        boolean dead;

        State(Frame frame) { this.frame = frame; }

        static State dead(Frame frame) {
            State state = new State(frame);
            state.dead = true;
            return state;
        }

        State copy() {
            State copy = new State(frame);
            copy.become(this);
            return copy;
        }

        void become(State other) {
            values.clear();
            values.putAll(other.values);
            guarded = other.guarded;
            dead = other.dead;
        }

        void learn(Proof proof) {
            dead |= proof.never();
            guarded |= proof.staff();
            proof.values().forEach((local, value) -> values.merge(local, value, Proof::safer));
        }

        void assign(LocalSymbol local, Flow value) {
            values.put(local, value);
            for (Attempt attempt = frame.attempt; attempt != null; attempt = attempt.outer())
                attempt.seen().values.computeIfPresent(local, (ignored, known) -> known.join(value));
        }

        /** What checks have proved since the function began, for a caller that learns where it returned. */
        Proof proved() {
            Map<LocalSymbol, Flow> proved = new HashMap<>();
            frame.arguments.forEach((parameter, given) -> {
                Flow now = values.get(parameter);
                if (now.typed().compareTo(given.typed()) < 0) proved.put(parameter, now);
            });
            return new Proof(false, guarded, proved);
        }

        /** Gets here on either way. Returns whether that adds anything. */
        boolean join(State other, int alternatives) {
            if (other.dead) return false;
            if (dead) {
                become(other);
                return true;
            }
            boolean changed = values.keySet().retainAll(other.values.keySet()) | guarded && !other.guarded;
            guarded &= other.guarded;
            for (Map.Entry<LocalSymbol, Flow> entry : values.entrySet()) {
                Flow joined = entry.getValue().join(other.values.get(entry.getKey()), alternatives);
                if (joined.equals(entry.getValue())) continue;
                entry.setValue(joined);
                changed = true;
            }
            return changed;
        }
    }
}
