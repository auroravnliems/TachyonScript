package dev.tachyonscript.cli;

import dev.tachyonscript.api.declaration.EventDeclaration;
import dev.tachyonscript.api.declaration.FunctionDeclaration;
import dev.tachyonscript.api.doc.Documentation;
import dev.tachyonscript.api.registry.SymbolRegistry;
import dev.tachyonscript.api.type.ClassType;
import dev.tachyonscript.compiler.CompilationResult;
import dev.tachyonscript.compiler.CompiledModule;
import dev.tachyonscript.compiler.Compiler;
import dev.tachyonscript.language.diagnostic.Diagnostic;
import dev.tachyonscript.language.diagnostic.DiagnosticCollector;
import dev.tachyonscript.language.diagnostic.Severity;
import dev.tachyonscript.language.format.Formatter;
import dev.tachyonscript.language.lexer.Lexer;
import dev.tachyonscript.language.parser.Parser;
import dev.tachyonscript.language.source.SourceFile;
import dev.tachyonscript.language.source.Span;
import dev.tachyonscript.language.syntax.Declaration;
import dev.tachyonscript.security.SecurityAnalyzer;
import dev.tachyonscript.security.SecurityFinding;
import dev.tachyonscript.security.SecurityJson;
import dev.tachyonscript.security.SecurityManifest;
import dev.tachyonscript.security.SecurityOptions;
import dev.tachyonscript.security.SecurityPolicyEngine;
import dev.tachyonscript.security.SecuritySeverity;
import dev.tachyonscript.stdlib.StandardLibrary;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * {@code tys lsp}: a Language Server Protocol server on stdin/stdout. It compiles the scripts
 * folder the editor opened the way the plugin does (paths relative to it, names starting with
 * '-' skipped unless open) and reports compiler errors and the plugin's security findings as
 * diagnostics. It also offers completion, hover, an outline and {@code tys fmt} formatting.
 */
final class LanguageServer {
    private static final Set<String> KEYWORDS = new LinkedHashSet<>(List.of("let", "var", "const", "function", "return",
            "if", "else", "while", "for", "in", "break", "continue", "true", "false", "null", "is", "as", "try", "catch",
            "finally", "throw", "switch", "case", "default", "event", "command", "every", "after", "on load", "on unload",
            "module", "import", "record", "placeholder", "playerdata var", "persistent var"));

    private final InputStream input;
    private final OutputStream output;
    private final SymbolRegistry registry;
    private final Compiler compiler;
    // Written by the request loop, read by the background check.
    private final Map<Path, String> open = new ConcurrentHashMap<>();
    private final Map<Path, String> uris = new ConcurrentHashMap<>();
    private final Set<Path> published = new LinkedHashSet<>();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "tys-lsp-check");
        thread.setDaemon(true);
        return thread;
    });
    private ScheduledFuture<?> pending;
    private volatile Path root;
    private boolean shutdown;

    LanguageServer(InputStream input, OutputStream output, SymbolRegistry registry) {
        this.input = input;
        this.output = output;
        this.registry = registry;
        this.compiler = new Compiler(registry);
    }

    LanguageServer(InputStream input, OutputStream output) {
        this(input, output, StandardLibrary.registry());
    }

    /** Serves until the client sends {@code exit}; returns the process exit code. */
    int run() {
        try {
            while (true) {
                String body = read();
                if (body == null) return shutdown ? Cli.OK : 1;
                Map<String, Object> message = SecurityJson.object(SecurityJson.parse(body));
                Object id = message.get("id");
                String method = message.get("method") instanceof String text ? text : "";
                Map<String, Object> params = message.get("params") instanceof Map<?, ?> ? SecurityJson.object(message.get("params")) : Map.of();
                if (method.equals("exit")) return shutdown ? Cli.OK : 1;
                try {
                    Object result = handle(method, params);
                    if (id != null && !method.isEmpty()) respond(id, result, null);
                } catch (RuntimeException e) {
                    if (id != null) respond(id, null, Map.of("code", -32603, "message", String.valueOf(e.getMessage())));
                }
            }
        } catch (IOException e) {
            return 1;
        } finally {
            scheduler.shutdownNow();
        }
    }

    private Object handle(String method, Map<String, Object> params) {
        return switch (method) {
            case "initialize" -> {
                root = rootOf(params);
                yield Map.of("capabilities", Map.of(
                        "textDocumentSync", Map.of("openClose", true, "change", 1, "save", Map.of("includeText", false)),
                        "completionProvider", Map.of("triggerCharacters", List.of(".", "@")),
                        "hoverProvider", true,
                        "documentSymbolProvider", true,
                        "documentFormattingProvider", true),
                        "serverInfo", Map.of("name", "tys", "version", dev.tachyonscript.api.TachyonVersion.RUNTIME));
            }
            case "initialized", "workspace/didChangeConfiguration", "$/cancelRequest", "$/setTrace" -> null;
            case "shutdown" -> { shutdown = true; yield null; }
            case "textDocument/didOpen" -> {
                var document = SecurityJson.object(params.get("textDocument"));
                Path path = remember(SecurityJson.string(document, "uri"));
                open.put(path, SecurityJson.string(document, "text"));
                schedule(0);
                yield null;
            }
            case "textDocument/didChange" -> {
                Path path = remember(SecurityJson.string(SecurityJson.object(params.get("textDocument")), "uri"));
                List<Object> changes = SecurityJson.array(params.get("contentChanges"));
                if (!changes.isEmpty()) open.put(path, SecurityJson.string(SecurityJson.object(changes.getLast()), "text"));
                schedule(250);
                yield null;
            }
            case "textDocument/didClose" -> {
                open.remove(remember(SecurityJson.string(SecurityJson.object(params.get("textDocument")), "uri")));
                schedule(0);
                yield null;
            }
            case "textDocument/didSave", "workspace/didChangeWatchedFiles" -> { schedule(0); yield null; }
            case "textDocument/formatting" -> formatting(params);
            case "textDocument/completion" -> completion(params);
            case "textDocument/hover" -> hover(params);
            case "textDocument/documentSymbol" -> symbols(params);
            default -> null;
        };
    }

    // ------------------------------------------------------------------ diagnostics

    private synchronized void schedule(long delayMillis) {
        if (pending != null) pending.cancel(false);
        pending = scheduler.schedule(this::check, delayMillis, TimeUnit.MILLISECONDS);
    }

    /** Compiles the scripts folder with the open documents and publishes every file's diagnostics. */
    void check() {
        Map<Path, String> texts = new HashMap<>(open);
        Map<String, Path> paths = new LinkedHashMap<>();
        List<SourceFile> files = new ArrayList<>();
        Path base = root != null ? root : texts.keySet().stream().map(Path::getParent).findFirst().orElse(null);
        if (base == null) return;
        try (Stream<Path> walk = Files.isDirectory(base) ? Files.walk(base) : Stream.empty()) {
            walk.filter(Files::isRegularFile).filter(p -> p.getFileName().toString().endsWith(".tys"))
                    .filter(p -> enabled(base, p) || texts.containsKey(normalize(p))).sorted()
                    .forEach(p -> paths.put(relative(base, p), normalize(p)));
        } catch (IOException | RuntimeException e) {
            // An unreadable folder still lets the open documents be checked.
        }
        for (Path path : texts.keySet()) if (path.startsWith(base)) paths.putIfAbsent(relative(base, path), path);
        for (var entry : paths.entrySet()) {
            String text = texts.get(entry.getValue());
            try {
                files.add(new SourceFile(entry.getKey(), text != null ? text : Files.readString(entry.getValue())));
            } catch (IOException e) {
                // Deleted while checking: the next change checks again.
            }
        }
        Map<String, List<Object>> diagnostics = new TreeMap<>();
        for (SourceFile file : files) diagnostics.put(file.path(), new ArrayList<>());
        CompilationResult result = compiler.compile(files);
        for (Diagnostic diagnostic : result.diagnostics().sorted()) {
            List<Object> list = diagnostics.get(diagnostic.file().path());
            if (list != null) list.add(diagnostic(diagnostic));
        }
        try {
            var modules = result.modules().stream().map(CompiledModule::bound).filter(java.util.Objects::nonNull).toList();
            var options = SecurityOptions.defaults();
            Map<String, SecurityManifest> manifests = new SecurityAnalyzer(options).analyze(modules);
            for (var entry : manifests.entrySet()) {
                List<Object> list = diagnostics.get(entry.getKey());
                SourceFile file = files.stream().filter(f -> f.path().equals(entry.getKey())).findFirst().orElse(null);
                if (list == null || file == null) continue;
                boolean blocked = SecurityPolicyEngine.decide(entry.getValue().findings(), options).deniesExecution();
                Set<String> seen = new java.util.HashSet<>();
                for (SecurityFinding finding : entry.getValue().findings()) {
                    if (!finding.location().known() || !seen.add(finding.ruleId() + "@" + finding.location().startOffset())) continue;
                    list.add(securityDiagnostic(file, finding, blocked));
                }
            }
        } catch (RuntimeException e) {
            // A security scan over budget leaves the compiler diagnostics.
        }
        Set<Path> now = new LinkedHashSet<>();
        for (var entry : diagnostics.entrySet()) {
            Path path = paths.get(entry.getKey());
            if (path == null) continue;
            if (entry.getValue().isEmpty() && !published.contains(path)) continue;
            notify("textDocument/publishDiagnostics", Map.of("uri", uri(path), "diagnostics", entry.getValue()));
            if (!entry.getValue().isEmpty()) now.add(path);
        }
        for (Path path : published) if (!now.contains(path) && !paths.containsValue(path))
            notify("textDocument/publishDiagnostics", Map.of("uri", uri(path), "diagnostics", List.of()));
        published.clear();
        published.addAll(now);
    }

    private static Map<String, Object> diagnostic(Diagnostic diagnostic) {
        StringBuilder message = new StringBuilder(diagnostic.message());
        for (String note : diagnostic.notes()) message.append('\n').append(note);
        int severity = diagnostic.severity() == Severity.ERROR ? 1 : diagnostic.severity() == Severity.WARNING ? 2 : 3;
        return Map.of("range", range(diagnostic.file(), diagnostic.span()), "severity", severity,
                "code", diagnostic.code().id(), "source", "tys", "message", message.toString());
    }

    private static Map<String, Object> securityDiagnostic(SourceFile file, SecurityFinding finding, boolean blocked) {
        int start = Math.max(0, Math.min(file.length(), finding.location().startOffset()));
        int end = Math.max(start, Math.min(file.length(), finding.location().endOffset()));
        boolean serious = finding.severity().compareTo(SecuritySeverity.MEDIUM) >= 0;
        int severity = blocked && finding.severity() == SecuritySeverity.CRITICAL ? 1 : serious ? 2 : 4;
        String message = (blocked && finding.severity() == SecuritySeverity.CRITICAL ? "Blocked by TachyonScript security: " : "")
                + finding.explanation() + (finding.source().isBlank() ? "" : " (from: " + finding.source() + ")");
        return Map.of("range", range(file, new Span(start, end)), "severity", severity,
                "code", finding.ruleId(), "source", "tys security", "message", message);
    }

    // ------------------------------------------------------------------ requests

    private Object formatting(Map<String, Object> params) {
        Path path = remember(SecurityJson.string(SecurityJson.object(params.get("textDocument")), "uri"));
        String text = open.get(path);
        if (text == null) return List.of();
        SourceFile file = new SourceFile(path.getFileName().toString(), text);
        String formatted;
        try { formatted = Formatter.format(file); } catch (IllegalStateException e) { return List.of(); }
        if (formatted.equals(text)) return List.of();
        return List.of(Map.of("range", range(file, new Span(0, text.length())), "newText", formatted));
    }

    private Object completion(Map<String, Object> params) {
        String line = lineBefore(params);
        if (line == null) return List.of();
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

    private Object hover(Map<String, Object> params) {
        Path path = remember(SecurityJson.string(SecurityJson.object(params.get("textDocument")), "uri"));
        String text = open.get(path);
        if (text == null) return null;
        var position = SecurityJson.object(params.get("position"));
        SourceFile file = new SourceFile(path.getFileName().toString(), text);
        int offset = offset(file, SecurityJson.integer(position, "line"), SecurityJson.integer(position, "character"));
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
                "range", range(file, new Span(start, end)));
    }

    private Object symbols(Map<String, Object> params) {
        Path path = remember(SecurityJson.string(SecurityJson.object(params.get("textDocument")), "uri"));
        String text = open.get(path);
        if (text == null) return List.of();
        SourceFile file = new SourceFile(path.getFileName().toString(), text);
        DiagnosticCollector ignored = new DiagnosticCollector();
        var unit = Parser.parse(Lexer.lex(file, ignored), ignored);
        List<Object> symbols = new ArrayList<>();
        for (Declaration declaration : unit.declarations()) {
            switch (declaration) {
                case Declaration.Event event -> symbols.add(symbol(file, "event " + event.name().text(), 24, event.span()));
                case Declaration.Function function -> symbols.add(symbol(file, function.name().name() + "()", 12, function.span()));
                case Declaration.Command command -> symbols.add(symbol(file, "/" + command.path().text().replace('.', ' '), 6, command.span()));
                case Declaration.Const constant -> symbols.add(symbol(file, constant.name().name(), 14, constant.span()));
                case Declaration.Global global -> symbols.add(symbol(file, global.name().name(), 13, global.span()));
                case Declaration.Record record -> symbols.add(symbol(file, record.name().name(), 23, record.span()));
                case Declaration.Placeholder placeholder -> symbols.add(symbol(file, "%" + placeholder.name().name() + "%", 7, placeholder.span()));
                case Declaration.Task task -> symbols.add(symbol(file, file.text(task.span()).lines().findFirst().orElse("every").replace("{", "").strip(), 12, task.span()));
                case Declaration.Lifecycle lifecycle -> symbols.add(symbol(file, lifecycle.load() ? "on load" : "on unload", 12, lifecycle.span()));
                default -> { }
            }
        }
        return symbols;
    }

    // ------------------------------------------------------------------ registry text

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

    private static Map<String, Object> symbol(SourceFile file, String name, int kind, Span span) {
        var range = range(file, span);
        return Map.of("name", name, "kind", kind, "range", range, "selectionRange", range);
    }

    // ------------------------------------------------------------------ positions and paths

    /** LSP positions count UTF-16 code units from 0, like Java string offsets. */
    static Map<String, Object> range(SourceFile file, Span span) {
        return Map.of("start", position(file, span.start()), "end", position(file, Math.max(span.start(), span.end())));
    }

    private static Map<String, Object> position(SourceFile file, int offset) {
        int clamped = Math.max(0, Math.min(file.length(), offset));
        int line = file.lineOf(clamped);
        return Map.of("line", line - 1, "character", clamped - file.lineStart(line));
    }

    private static int offset(SourceFile file, int line, int character) {
        if (line + 1 > file.lineCount()) return file.length();
        return Math.min(file.length(), file.lineStart(line + 1) + character);
    }

    private String lineBefore(Map<String, Object> params) {
        Path path = remember(SecurityJson.string(SecurityJson.object(params.get("textDocument")), "uri"));
        String text = open.get(path);
        if (text == null) return null;
        var position = SecurityJson.object(params.get("position"));
        SourceFile file = new SourceFile(path.getFileName().toString(), text);
        int offset = offset(file, SecurityJson.integer(position, "line"), SecurityJson.integer(position, "character"));
        int line = file.lineOf(offset);
        return text.substring(file.lineStart(line), offset);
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

    private Path remember(String uri) {
        Path path = normalize(Path.of(URI.create(uri)));
        uris.put(path, uri);
        return path;
    }

    private String uri(Path path) {
        return uris.computeIfAbsent(path, p -> p.toUri().toString());
    }

    private static Path normalize(Path path) {
        return path.toAbsolutePath().normalize();
    }

    private static Path rootOf(Map<String, Object> params) {
        try {
            if (params.get("workspaceFolders") instanceof List<?> folders && !folders.isEmpty())
                return normalize(Path.of(URI.create(SecurityJson.string(SecurityJson.object(folders.getFirst()), "uri"))));
            if (params.get("rootUri") instanceof String uri) return normalize(Path.of(URI.create(uri)));
        } catch (RuntimeException e) {
            // Without a folder, each open document's own folder is used.
        }
        return null;
    }

    private static String relative(Path base, Path path) {
        return base.relativize(path).toString().replace('\\', '/');
    }

    private static boolean enabled(Path root, Path file) {
        for (Path part : root.relativize(file)) if (part.toString().startsWith("-")) return false;
        return true;
    }

    // ------------------------------------------------------------------ JSON-RPC framing

    private String read() throws IOException {
        int length = -1;
        ByteArrayOutputStream header = new ByteArrayOutputStream();
        while (true) {
            int c = input.read();
            if (c < 0) return null;
            if (c == '\n') {
                String line = header.toString(StandardCharsets.US_ASCII).strip();
                header.reset();
                if (line.isEmpty()) {
                    if (length >= 0) break;
                    continue;
                }
                if (line.toLowerCase(Locale.ROOT).startsWith("content-length:"))
                    length = Integer.parseInt(line.substring("content-length:".length()).strip());
            } else {
                header.write(c);
            }
        }
        byte[] body = input.readNBytes(length);
        if (body.length < length) return null;
        return new String(body, StandardCharsets.UTF_8);
    }

    private void respond(Object id, Object result, Object error) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("jsonrpc", "2.0");
        message.put("id", id instanceof Double number && number == Math.rint(number) ? (Object) number.longValue() : id);
        if (error != null) message.put("error", error);
        else message.put("result", result);
        send(message);
    }

    private void notify(String method, Object params) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("jsonrpc", "2.0");
        message.put("method", method);
        message.put("params", params);
        send(message);
    }

    private synchronized void send(Map<String, Object> message) {
        byte[] body = SecurityJson.write(message).getBytes(StandardCharsets.UTF_8);
        try {
            output.write(("Content-Length: " + body.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            output.write(body);
            output.flush();
        } catch (IOException e) {
            // The client went away; the read loop ends on the closed input.
        }
    }
}
