package dev.tachyonscript.security;

import dev.tachyonscript.api.declaration.Effect;
import dev.tachyonscript.language.semantic.BoundModule;
import dev.tachyonscript.language.source.Span;
import dev.tachyonscript.security.Flow.Trail;
import dev.tachyonscript.security.Flow.Typed;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What a scan has to show for itself: the operations it passed (nodes) and what is wrong with them (findings). The same code
 * is visited many times, so visits only note what they saw; positions, excerpts and IDs are worked out once, at the end.
 */
final class Evidence {
    /**
     * The code being scanned.
     *
     * @param handler    what runs it, such as {@code event player.chat}
     * @param permission what its caller needs, or that the script checked one
     * @param looping    inside a loop whose length is typed, received or very large
     * @param scheduled  in a task that runs later or repeatedly
     */
    record Context(BoundModule module, String function, String handler, String permission, boolean looping, boolean scheduled) {
        Context(BoundModule module, String function, String handler) { this(module, function, handler, "", false, false); }
        Context inLoop() { return new Context(module, function, handler, permission, true, scheduled); }
        Context in(BoundModule module, String function) { return new Context(module, function, handler, permission, looping, scheduled); }
        Context guarded() {
            return permission.isBlank() ? new Context(module, function, handler, "validated permission check", looping, scheduled) : this;
        }
        /** A callback that runs after the code registering it, so not inside that code's loops. */
        Context later(boolean task) { return new Context(module, function, handler, permission, false, scheduled || task); }
        /** A callback for what any player does, whatever the code registering it had checked. */
        Context listening() { return new Context(module, function, handler, "", false, scheduled); }
    }

    /** A limit was reached: this scan of a module is incomplete, and the rest of the batch is still scanned. */
    static final class BudgetExceeded extends IllegalStateException {
        /** The module that has too many operations or findings (perhaps a library another one was calling), or null. */
        final String module;

        BudgetExceeded(String message, String module) {
            super(message);
            this.module = module;
        }
    }

    private record Key(String function, String handler, int start, int end, String id) {
        static Key of(Context context, Span span, String id) {
            return new Key(context.function(), context.handler(), span.start(), span.end(), id);
        }
    }

    private static final class Node {
        Context context;
        Span span;
        String kind, nativeId;
        Capability capability;
        Set<Effect> effects;
        List<Flow> arguments;
        Flow flow;
        boolean danger;
    }

    private record Finding(Context context, Span span, String rule, SecurityCategory category, SecuritySeverity severity,
                           String explanation, Flow flow, String sink, Capability capability, boolean concrete) { }

    private static final class Bucket {
        final Map<Key, Node> nodes = new LinkedHashMap<>();
        final Map<Key, Finding> findings = new LinkedHashMap<>();
    }

    private final SecurityOptions options;
    private final SecretRedactor redactor;
    private final Map<String, Bucket> buckets = new HashMap<>();
    private final Map<String, String> redactions = new HashMap<>();

    Evidence(SecurityOptions options, SecretRedactor redactor) {
        this.options = options;
        this.redactor = redactor;
    }

    /** Each pass knows more than the one before it, so only the last one counts. */
    void forget(BoundModule module) { buckets.put(module.name(), new Bucket()); }

    void node(Context context, Span span, String kind, String nativeId, Capability capability, Set<Effect> effects,
              List<Flow> arguments, Flow flow, boolean danger) {
        Bucket bucket = buckets.get(context.module().name());
        Node node = bucket.nodes.computeIfAbsent(Key.of(context, span, kind + nativeId), ignored -> new Node());
        List<Flow> seen = node.arguments;
        if (seen == null || seen.size() != arguments.size()) {
            node.arguments = arguments;
            node.flow = flow;
        } else {
            List<Flow> joined = new ArrayList<>(seen.size());
            for (int i = 0; i < seen.size(); i++) joined.add(seen.get(i).join(arguments.get(i)));
            node.arguments = joined;
            node.flow = node.flow.join(flow);
        }
        node.context = context; node.span = span; node.kind = kind; node.nativeId = nativeId;
        node.capability = capability; node.effects = effects; node.danger |= danger;
        if (bucket.nodes.size() > options.maxNodes()) throw new BudgetExceeded("node budget exceeded", context.module().name());
    }

    void finding(Context context, Span span, String rule, SecurityCategory category, SecuritySeverity severity, String explanation,
                 Flow flow, String sink, Capability capability, boolean concrete) {
        Bucket bucket = buckets.get(context.module().name());
        // One finding per rule, place and handler: the function around it does not make it another problem.
        Key key = Key.of(context.in(context.module(), ""), span, rule);
        Finding previous = bucket.findings.get(key);
        if (previous == null || severity.compareTo(previous.severity) >= 0)
            bucket.findings.put(key, new Finding(context, span, rule, category, severity, explanation, flow, sink, capability, concrete));
        if (bucket.findings.size() > options.maxFindings()) throw new BudgetExceeded("finding budget exceeded", context.module().name());
    }

    List<SecurityNode> nodes(BoundModule module) {
        return buckets.get(module.name()).nodes.values().stream().map(node -> new SecurityNode(
                nodeId(node.context, node.span, node.kind + node.nativeId), node.kind, SourceSpan.from(module.file(), node.span),
                node.context.function(), node.context.handler(), node.nativeId, node.capability, node.effects.stream().map(Enum::name).sorted().toList(),
                code(node.context, node.span), node.arguments.stream().map(this::argument).toList(), steps(node.flow.trail()),
                node.danger, node.context.permission())).toList();
    }

    private Map<String, Object> argument(Flow argument) {
        Flow flow = argument.contents(0);
        Object constant = flow.constant();
        return Map.of("tainted", flow.tainted(), "unsafeText", flow.typed().compareTo(Typed.WORD) > 0, "secret", flow.secret(),
                "constant", flow.secret() ? "[REDACTED]" : constant == null ? "UNKNOWN" : redact(String.valueOf(constant)),
                "source", source(flow));
    }

    List<SecurityFinding> findings(BoundModule module) {
        Bucket bucket = buckets.get(module.name());
        return bucket.findings.values().stream().map(finding -> {
            Context context = finding.context;
            Span span = finding.span;
            SourceSpan location = SourceSpan.from(module.file(), span);
            String operation = bucket.nodes.values().stream().filter(node -> node.span.equals(span)
                    && CapabilityCatalog.name(node.nativeId).equals(finding.sink)).map(node -> node.nativeId).findFirst().orElse(finding.sink);
            return new SecurityFinding("ST-" + ScriptIdentity.hash(module.file().hash() + ":" + span.start() + ":" + span.end() + ":"
                    + finding.rule + ":" + context.handler()).substring(0, 24), finding.rule, finding.category, finding.severity, 1,
                    ScriptIdentity.of(module.file().path()), module.file().hash(), nodeId(context, span, "NativeCall" + operation), location,
                    context.function(), context.handler(), SourceSnippets.context(module.file(), location, redactor), source(finding.flow),
                    finding.sink, finding.capability.name(), finding.explanation, code(context, span), recommendation(finding.category),
                    SecurityFinding.Origin.STATIC, finding.concrete, steps(finding.flow.trail()));
        }).toList();
    }

    /** Where a value from outside the script came from: the first step of its way. */
    private String source(Flow flow) {
        if (!flow.tainted()) return "";
        Trail first = flow.trail();
        while (first.previous() != null) first = first.previous();
        return expression(first);
    }

    private String expression(Trail step) {
        return step.expression() == null ? code(step.context(), step.span()) : redact(step.expression());
    }

    private List<TaintStep> steps(Trail trail) {
        Deque<TaintStep> steps = new ArrayDeque<>();
        for (Trail step = trail; step != null; step = step.previous())
            steps.addFirst(new TaintStep(nodeId(step.context(), step.span(), step.kind().equals("SOURCE") ? "Source" : step.kind()),
                    SourceSpan.from(step.context().module().file(), step.span()), expression(step), step.kind()));
        return List.copyOf(steps);
    }

    private static String nodeId(Context context, Span span, String kind) {
        return "node-" + ScriptIdentity.hash(context.module().file().hash() + ":" + context.module().file().path() + ":" + span.start() + ":"
                + span.end() + ":" + kind + ":" + context.function() + ":" + context.handler()).substring(0, 32);
    }

    String code(Context context, Span span) {
        String text = context.module().file().text(span);
        return redact(text.length() > 1500 ? text.substring(0, 1500) + " [truncated]" : text);
    }

    private String redact(String text) { return redactions.computeIfAbsent(text, redactor::redact); }

    private static String recommendation(SecurityCategory category) {
        return switch (category) {
            case COMMAND_INJECTION, PERMISSION_BYPASS -> "Require an administrator permission and use fixed commands with validated typed arguments.";
            case SSRF, DYNAMIC_URL, UNSAFE_REDIRECT -> "Use fixed allowlisted HTTPS destinations; validate resolved addresses and every redirect.";
            case SQL_INJECTION, DYNAMIC_SQL -> "Use constant SQL with bound parameters.";
            case CREDENTIAL_EXPOSURE, DATA_EXFILTRATION -> "Remove credentials from source and rotate exposed secrets.";
            case UNBOUNDED_LOOP, TASK_EXPLOSION, RECURSIVE_SCHEDULING, EVENT_SPAM -> "Bound work, rate-limit events and use one cancellable scheduled task.";
            default -> "Review this exact source expression and restrict the native capability.";
        };
    }
}
