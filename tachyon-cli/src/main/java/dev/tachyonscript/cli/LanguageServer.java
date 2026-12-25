package dev.tachyonscript.cli;

import dev.tachyonscript.api.registry.SymbolRegistry;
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
import java.util.function.BiFunction;
import java.util.stream.Stream;

/**
 * {@code tys lsp}: a Language Server Protocol server on stdin/stdout. It compiles the scripts
 * folder the editor opened the way the plugin does (paths relative to it, names starting with
 * '-' skipped unless open) and reports compiler errors and the plugin's security findings as
 * diagnostics. It also offers completion, hover, an outline and {@code tys fmt} formatting.
 */
final class LanguageServer {
    private final InputStream input;
    private final OutputStream output;
    private final EditorSupport editor;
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
        this.editor = new EditorSupport(registry);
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
            case "textDocument/completion" -> atCursor(params, editor::completion);
            case "textDocument/hover" -> atCursor(params, editor::hover);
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

    /** The open document and offset a request points at, or null for a document that is not open. */
    private <T> T atCursor(Map<String, Object> params, BiFunction<String, Integer, T> request) {
        Path path = remember(SecurityJson.string(SecurityJson.object(params.get("textDocument")), "uri"));
        String text = open.get(path);
        if (text == null) return null;
        var position = SecurityJson.object(params.get("position"));
        SourceFile file = new SourceFile(path.getFileName().toString(), text);
        return request.apply(text, offset(file, SecurityJson.integer(position, "line"), SecurityJson.integer(position, "character")));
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
