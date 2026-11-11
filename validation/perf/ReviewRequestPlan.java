import com.sun.net.httpserver.HttpServer;
import dev.tachyonscript.compiler.Compiler;
import dev.tachyonscript.language.source.SourceFile;
import dev.tachyonscript.security.QwenSecurityProvider;
import dev.tachyonscript.security.SecurityAnalyzer;
import dev.tachyonscript.security.SecurityJson;
import dev.tachyonscript.security.SecurityOptions;
import dev.tachyonscript.stdlib.StandardLibrary;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipFile;

/**
 * The requests a full AI review of an archive's scripts would send for each candidate
 * {@code max-request-bytes}, written to files so that their tokens can be counted with the
 * provider's tokenizer. A loopback stand-in answers ALLOW: nothing leaves the machine and no
 * script runs.
 *
 * <p>Usage: java -cp ... ReviewRequestPlan.java archive.zip output-folder bytes...
 */
public class ReviewRequestPlan {
    public static void main(String[] args) throws Exception {
        List<SourceFile> sources = new ArrayList<>();
        try (ZipFile archive = new ZipFile(args[0])) {
            var entries = archive.stream().filter(e -> e.getName().startsWith("scripts/") && e.getName().endsWith(".tys"))
                    .sorted(Comparator.comparing(e -> e.getName())).toList();
            for (var entry : entries) {
                String path = entry.getName().substring("scripts/".length());
                if (Arrays.stream(path.split("/")).anyMatch(p -> p.startsWith("-"))) continue;
                try (var stream = archive.getInputStream(entry)) {
                    sources.add(new SourceFile(path, new String(stream.readAllBytes(), StandardCharsets.UTF_8)));
                }
            }
        }
        Path output = Path.of(args[1]);
        var result = new Compiler(StandardLibrary.registry()).compile(sources);
        for (int index = 2; index < args.length; index++) {
            int limit = Integer.parseInt(args[index]);
            Path folder = Files.createDirectories(output.resolve(Integer.toString(limit)));
            AtomicInteger sequence = new AtomicInteger();
            String[] current = {""};
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/openai/v1/chat/completions", exchange -> {
                byte[] request = exchange.getRequestBody().readAllBytes();
                String name = String.format(Locale.ROOT, "%04d-%s.json", sequence.incrementAndGet(),
                        current[0].replace('/', '_'));
                Files.write(folder.resolve(name), request);
                var message = SecurityJson.object(SecurityJson.array(SecurityJson.object(SecurityJson.parse(
                        new String(request, StandardCharsets.UTF_8))).get("messages")).get(1));
                var view = SecurityJson.object(SecurityJson.parse(SecurityJson.string(message, "content")));
                String content = SecurityJson.write(Map.of("scriptId", view.get("scriptId"), "sha256", view.get("sha256"),
                        "decision", "ALLOW", "severity", "INFO", "confidence", .99, "summary", "Reviewed", "findings", List.of()));
                byte[] response = SecurityJson.write(Map.of("choices", List.of(Map.of("finish_reason", "stop",
                        "message", Map.of("content", content))))).getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, response.length);
                exchange.getResponseBody().write(response);
                exchange.close();
            });
            server.start();
            try {
                var ai = new SecurityOptions.Ai(true, URI.create("http://127.0.0.1:" + server.getAddress().getPort()
                        + "/openai/v1/chat/completions"), "openai/gpt-oss-120b", "local", Duration.ofSeconds(2),
                        Duration.ofSeconds(30), 0, .8, .95, false, limit, 262_144, 128, 3072, true, 1);
                var options = new SecurityOptions(true, ai, SecurityOptions.Discord.disabled(), Set.of(), Map.of(), 25_000, 500);
                var manifests = new SecurityAnalyzer(options).analyze(result.modules().stream().map(m -> m.bound()).toList());
                List<String> failures = new ArrayList<>();
                int reviewed = 0;
                try (var provider = new QwenSecurityProvider(options)) {
                    for (var entry : new TreeMap<>(manifests).entrySet()) {
                        if (!QwenSecurityProvider.needsReview(entry.getValue())) continue;
                        reviewed++;
                        current[0] = entry.getKey();
                        SourceFile source = sources.stream().filter(s -> s.path().equals(entry.getKey())).findFirst().orElseThrow();
                        try {
                            provider.review(entry.getValue(), source);
                        } catch (java.io.IOException e) {
                            failures.add(entry.getKey() + ": " + e.getMessage());
                        }
                    }
                }
                System.out.printf(Locale.ROOT, "limit %d: %d scripts need review, %d requests, %d failed%n", limit, reviewed,
                        sequence.get(), failures.size());
                failures.forEach(failure -> System.out.println("  FAILED " + failure));
            } finally {
                server.stop(0);
            }
        }
    }
}
