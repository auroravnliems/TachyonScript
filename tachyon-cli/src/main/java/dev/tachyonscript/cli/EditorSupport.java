package dev.tachyonscript.cli;

import dev.tachyonscript.api.declaration.EventDeclaration;
import dev.tachyonscript.api.declaration.FunctionDeclaration;
import dev.tachyonscript.api.doc.Documentation;
import dev.tachyonscript.api.registry.SymbolRegistry;
import dev.tachyonscript.api.type.ClassType;
import dev.tachyonscript.language.source.SourceFile;
import dev.tachyonscript.language.source.Span;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Completion and hover from the registry, for the language server and the web playground. */
public final class EditorSupport {
    private static final Set<String> KEYWORDS = new LinkedHashSet<>(List.of("let", "var", "const", "function", "return",
            "if", "else", "while", "for", "in", "break", "continue", "true", "false", "null", "is", "as", "try", "catch",
            "finally", "throw", "switch", "case", "default", "event", "command", "every", "after", "on load", "on unload",
            "module", "import", "record", "placeholder", "playerdata var", "persistent var"));

    private final SymbolRegistry registry;

    public EditorSupport(SymbolRegistry registry) {
        this.registry = registry;
    }

    /** LSP completion items for a cursor at {@code offset}. */
    public List<Object> completion(String text, int offset) {
        String line = text.substring(text.lastIndexOf('\n', offset - 1) + 1, offset);
        List<Object> items = new ArrayList<>();
        String receiver = receiverBefore(line);
        if (receiver != null) {
            if (registry.isNamespace(receiver)) {
                for (String member : registry.namespaceMembers(receiver)) items.add(globalItem(receiver + "." + member, member));
            } else {
                // The receiver's type is not known while typing: offer every member, labelled with its owner.
                Map<String, String> members = new TreeMap<>();
                for (ClassType type : registry.types())
                    for (String name : registry.declaredMemberNames(type)) members.merge(name, type.name(), (a, b) -> a.length() <= b.length() ? a : b);
                members.forEach((name, owner) -> items.add(item(name, registry.declaredProperty(registryType(owner), name).isPresent() ? 10 : 2,
                        owner + "." + name, docOf(owner, name))));
            }
            return items;
        }
        if (line.stripLeading().startsWith("event ")) {
            for (String event : registry.eventNames()) items.add(item(event, 23, "event", registry.event(event).map(e -> e.documentation().summary()).orElse("")));
            return items;
        }
        if (line.stripLeading().startsWith("@")) {
            for (String annotation : List.of("permission", "permissionMessage", "playerOnly", "priority", "ignoreCancelled", "async",
                    "cooldown", "cooldownMessage", "cooldownBypass", "aliases", "description", "usage", "suggest"))
                items.add(item(annotation, 14, "annotation", ""));
            return items;
        }
        for (String keyword : KEYWORDS) items.add(item(keyword, 14, "keyword", ""));
        for (String member : registry.namespaceMembers("")) items.add(globalItem(member, member));
        for (ClassType type : registry.types()) items.add(item(type.name(), 7, "type", type.documentation().summary()));
        return items;
    }

    /** An LSP hover for the name around {@code offset}, or null when there is nothing to say about it. */
    public Map<String, Object> hover(String text, int offset) {
        int start = offset, end = offset;
        while (start > 0 && (Character.isJavaIdentifierPart(text.charAt(start - 1)) || text.charAt(start - 1) == '.')) start--;
        while (end < text.length() && Character.isJavaIdentifierPart(text.charAt(end))) end++;
        if (start == end) return null;
        String word = text.substring(start, end).replaceAll("^\\.+", "");
        String simple = word.substring(word.lastIndexOf('.') + 1);
        List<String> parts = new ArrayList<>();
        describeGlobal(word, parts);
        if (parts.isEmpty()) registry.event(word).ifPresent(event -> parts.add(eventDoc(event)));
        if (parts.isEmpty()) registry.type(simple).ifPresent(type -> parts.add("**" + type.name() + "**\n\n" + docText(type.documentation())));
        if (parts.isEmpty()) {
            int shown = 0;
            for (ClassType type : registry.types()) {
                if (!registry.declaredMemberNames(type).contains(simple) || shown++ >= 4) continue;
                parts.add(memberDoc(type, simple));
            }
        }
        if (parts.isEmpty()) return null;
        return Map.of("contents", Map.of("kind", "markdown", "value", String.join("\n\n---\n\n", parts)),
                "range", LanguageServer.range(new SourceFile("hover.tys", text), new Span(start, end)));
    }

    private void describeGlobal(String qualified, List<String> parts) {
        registry.globalProperty(qualified).ifPresent(p -> parts.add("**" + qualified + "**: " + p.type().displayName()
                + (p.isMutable() ? " (read/write)" : "") + "\n\n" + docText(p.documentation())));
        for (FunctionDeclaration function : registry.functions(qualified))
            parts.add("**" + qualified + signature(function) + "**: " + function.returnType().displayName() + "\n\n" + docText(function.documentation()));
    }

    private String memberDoc(ClassType type, String name) {
        StringBuilder text = new StringBuilder();
        registry.declaredProperty(type, name).ifPresent(p -> text.append("**").append(type.name()).append('.').append(name).append("**: ")
                .append(p.type().displayName()).append(p.isMutable() ? " (read/write)" : "").append("\n\n").append(docText(p.documentation())));
        for (FunctionDeclaration method : registry.declaredMethods(type, name)) {
            if (!text.isEmpty()) text.append("\n\n");
            text.append("**").append(type.name()).append('.').append(name).append(signature(method)).append("**: ")
                    .append(method.returnType().displayName()).append("\n\n").append(docText(method.documentation()));
        }
        return text.toString();
    }

    private static String eventDoc(EventDeclaration event) {
        StringBuilder text = new StringBuilder("**event ").append(event.name()).append("**").append(event.isCancellable() ? " (cancellable)" : "")
                .append("\n\n").append(docText(event.documentation()));
        for (var variable : event.variables()) text.append("\n- `").append(variable.name()).append("`: ").append(variable.type().displayName());
        return text.toString();
    }

    private Map<String, Object> globalItem(String qualified, String label) {
        if (registry.isNamespace(qualified)) return item(label, 9, "namespace", "");
        var property = registry.globalProperty(qualified);
        if (property.isPresent()) return item(label, 10, property.get().type().displayName(), property.get().documentation().summary());
        List<FunctionDeclaration> functions = registry.functions(qualified);
        if (!functions.isEmpty()) return item(label, 3, label + signature(functions.getFirst()), functions.getFirst().documentation().summary());
        return item(label, 6, "", "");
    }

    private String docOf(String owner, String name) {
        ClassType type = registryType(owner);
        if (type == null) return "";
        var property = registry.declaredProperty(type, name);
        if (property.isPresent()) return property.get().documentation().summary();
        var methods = registry.declaredMethods(type, name);
        return methods.isEmpty() ? "" : methods.getFirst().documentation().summary();
    }

    private ClassType registryType(String name) { return registry.type(name).orElse(null); }

    private static Map<String, Object> item(String label, int kind, String detail, String documentation) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("label", label);
        item.put("kind", kind);
        if (!detail.isEmpty()) item.put("detail", detail);
        if (!documentation.isEmpty()) item.put("documentation", documentation);
        return item;
    }

    private static String signature(FunctionDeclaration function) {
        List<String> parameters = new ArrayList<>();
        for (var parameter : function.parameters()) parameters.add(parameter.name() + ": " + parameter.type().displayName());
        return "(" + String.join(", ", parameters) + ")";
    }

    private static String docText(Documentation documentation) {
        String details = documentation.details().isBlank() ? "" : "\n\n" + documentation.details();
        String examples = documentation.examples().isEmpty() ? "" : "\n\n```tachyonscript\n" + documentation.examples().getFirst() + "\n```";
        return documentation.summary() + details + examples;
    }

    /** The dotted name before a trailing {@code .partial}, or null when the cursor is not after a dot. */
    static String receiverBefore(String line) {
        int end = line.length();
        while (end > 0 && Character.isJavaIdentifierPart(line.charAt(end - 1))) end--;
        if (end == 0 || line.charAt(end - 1) != '.') return null;
        int start = end - 1;
        while (start > 0 && (Character.isJavaIdentifierPart(line.charAt(start - 1)) || line.charAt(start - 1) == '.')) start--;
        String receiver = line.substring(start, end - 1);
        return receiver.isEmpty() ? null : receiver;
    }
}
