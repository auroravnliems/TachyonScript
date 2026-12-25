package dev.tachyonscript.playground;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.tachyonscript.api.TachyonVersion;
import dev.tachyonscript.cli.EditorSupport;
import dev.tachyonscript.language.source.SourceFile;
import dev.tachyonscript.security.SecurityJson;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

/**
 * The analyzer over HTTP, for learnscript.asgmc.net (docs/playground.md). It listens on 127.0.0.1 behind
 * nginx, which limits how often one visitor may ask. Sources are never logged or stored.
 */
final class PlaygroundServer implements AutoCloseable {
    static final int MAX_SOURCE_BYTES = 64 * 1024;
    static final int MAX_FILES = 8;
    /** JSON may write every source character as six. */
    private static final int MAX_BODY_BYTES = 6 * MAX_SOURCE_BYTES + 16 * 1024;
    private static final int ANSWER_SECONDS = 5;
    private static final int STUCK_SECONDS = 10;
    /** Paths a server would read: no hidden, disabled ('-') or parent folders. */
    private static final Pattern PATH = Pattern.compile("(?:[A-Za-z0-9_][A-Za-z0-9_.-]*/)*[A-Za-z0-9_][A-Za-z0-9_.-]*\\.tys");

    private final Map<String, Analyzer> analyzers = new HashMap<>();
    private final Map<String, EditorSupport> editors = new HashMap<>();
    private final Map<String, Object> info;
    private final HttpServer http;
    private final ExecutorService connections = Executors.newVirtualThreadPerTaskExecutor();
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(32));
    private final ScheduledThreadPoolExecutor watchdog = new ScheduledThreadPoolExecutor(1);

    PlaygroundServer(int port) throws IOException {
        List<Object> profiles = new ArrayList<>();
        for (String id : ServerProfile.IDS) {
            ServerProfile profile = ServerProfile.load(id);
            analyzers.put(id, new Analyzer(profile));
            editors.put(id, new EditorSupport(profile.registry()));
            profiles.add(Map.of("id", id, "minecraft", profile.minecraft(), "build", profile.build()));
        }
        info = Map.of("runtime", TachyonVersion.RUNTIME, "profiles", profiles);
        watchdog.setRemoveOnCancelPolicy(true);
        http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
        http.setExecutor(connections);
        http.createContext("/", this::handle);
    }

    public static void main(String[] args) throws IOException {
        int port = args.length == 2 && args[0].equals("--port") ? Integer.parseInt(args[1]) : 8113;
        PlaygroundServer server = new PlaygroundServer(port);
        server.start();
        System.out.println("TachyonScript " + TachyonVersion.RUNTIME + " playground on http://127.0.0.1:" + server.port());
    }

    void start() {
        http.start();
    }

    int port() {
        return http.getAddress().getPort();
    }

    @Override
    public void close() {
        http.stop(0);
        connections.shutdownNow();
        workers.shutdownNow();
        watchdog.shutdownNow();
    }

    /** A request that gets an error instead of a result. */
    private static final class Refused extends Exception {
        private final int status;

        Refused(int status, String reason) {
            super(reason);
            this.status = status;
        }
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            int status = 200;
            Map<String, Object> answer;
            try {
                answer = answer(exchange);
            } catch (Refused refused) {
                status = refused.status;
                answer = Map.of("error", refused.getMessage());
            }
            byte[] body = SecurityJson.write(answer).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.getResponseHeaders().set("Cache-Control", "no-store");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
        }
    }

    private Map<String, Object> answer(HttpExchange exchange) throws IOException, Refused {
        String path = exchange.getRequestURI().getPath();
        String method = switch (path) {
            case "/api/info" -> "GET";
            case "/api/check", "/api/complete", "/api/hover" -> "POST";
            default -> throw new Refused(404, "not-found");
        };
        if (!exchange.getRequestMethod().equals(method)) throw new Refused(405, "method");
        if (path.equals("/api/info")) return info;
        byte[] body = exchange.getRequestBody().readNBytes(MAX_BODY_BYTES + 1);
        if (body.length > MAX_BODY_BYTES) throw new Refused(413, "too-large");
        try {
            Map<String, Object> request = SecurityJson.object(SecurityJson.parse(new String(body, StandardCharsets.UTF_8)));
            String profile = SecurityJson.string(request, "profile");
            if (!analyzers.containsKey(profile)) throw new Refused(400, "bad-request");
            if (path.equals("/api/check")) {
                List<SourceFile> files = files(request);
                return run(() -> analyzers.get(profile).analyze(files).toJson());
            }
            String text = SecurityJson.string(request, "text");
            limit(text.getBytes(StandardCharsets.UTF_8).length);
            int offset = Math.clamp(SecurityJson.integer(request, "offset"), 0, text.length());
            EditorSupport editor = editors.get(profile);
            if (path.equals("/api/complete")) return Map.of("items", editor.completion(text, offset));
            Map<String, Object> hover = editor.hover(text, offset);
            return hover == null ? Map.of() : Map.of("hover", hover);
        } catch (IllegalArgumentException invalidJson) {
            throw new Refused(400, "bad-request");
        }
    }

    private static List<SourceFile> files(Map<String, Object> request) throws Refused {
        List<Object> entries = SecurityJson.array(request.get("files"));
        if (entries.isEmpty()) throw new Refused(400, "bad-request");
        if (entries.size() > MAX_FILES) throw new Refused(413, "too-large");
        List<SourceFile> files = new ArrayList<>();
        Set<String> paths = new HashSet<>();
        int bytes = 0;
        for (Object entry : entries) {
            Map<String, Object> file = SecurityJson.object(entry);
            String path = SecurityJson.string(file, "path");
            String text = SecurityJson.string(file, "text");
            // Windows and macOS servers do not tell a.tys from A.tys.
            if (path.length() > 100 || !PATH.matcher(path).matches() || !paths.add(path.toLowerCase(Locale.ROOT)))
                throw new Refused(400, "bad-request");
            limit(bytes += text.getBytes(StandardCharsets.UTF_8).length);
            files.add(new SourceFile(path, text));
        }
        return files;
    }

    private static void limit(int bytes) throws Refused {
        if (bytes > MAX_SOURCE_BYTES) throw new Refused(413, "too-large");
    }

    private interface Analysing {
        Map<String, Object> run();
    }

    private Map<String, Object> run(Analysing work) throws Refused {
        Future<Map<String, Object>> result;
        try {
            result = workers.submit(() -> {
                // Java cannot stop a thread that keeps computing, so systemd restarts the whole service.
                ScheduledFuture<?> stuck = watchdog.schedule(() -> {
                    System.err.println("An analysis ran for " + STUCK_SECONDS + " seconds; restarting.");
                    Runtime.getRuntime().halt(70);
                }, STUCK_SECONDS, TimeUnit.SECONDS);
                try {
                    return work.run();
                } finally {
                    stuck.cancel(false);
                }
            });
        } catch (RejectedExecutionException full) {
            throw new Refused(503, "busy");
        }
        try {
            return result.get(ANSWER_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException slow) {
            result.cancel(false);
            throw new Refused(503, "busy");
        } catch (InterruptedException closing) {
            Thread.currentThread().interrupt();
            throw new Refused(503, "busy");
        } catch (ExecutionException failed) {
            // The message could quote the visitor's source; the stack shows where it happened.
            System.err.println("Analysis failed: " + failed.getCause().getClass().getName());
            for (StackTraceElement frame : failed.getCause().getStackTrace()) System.err.println("    at " + frame);
            throw new Refused(500, "internal");
        }
    }
}
