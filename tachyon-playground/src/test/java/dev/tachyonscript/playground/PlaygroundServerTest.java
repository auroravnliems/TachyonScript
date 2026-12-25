package dev.tachyonscript.playground;

import dev.tachyonscript.security.SecurityJson;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlaygroundServerTest {
    private static final HttpClient CLIENT = HttpClient.newHttpClient();
    private static PlaygroundServer server;

    @BeforeAll
    static void start() throws IOException {
        server = new PlaygroundServer(0);
        server.start();
    }

    @AfterAll
    static void stop() {
        server.close();
    }

    private static HttpRequest.Builder to(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path));
    }

    private static HttpRequest post(String path, Object body) {
        return to(path).POST(HttpRequest.BodyPublishers.ofString(body instanceof String text ? text : SecurityJson.write(body))).build();
    }

    private static HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException {
        return CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static Map<String, Object> check(Object... pathsAndTexts) {
        List<Object> files = new ArrayList<>();
        for (int i = 0; i < pathsAndTexts.length; i += 2) files.add(Map.of("path", pathsAndTexts[i], "text", pathsAndTexts[i + 1]));
        return new LinkedHashMap<>(Map.of("profile", "paper-26.3", "files", files));
    }

    private static void assertRefused(int status, String reason, HttpRequest request) throws Exception {
        var response = send(request);
        assertEquals(status, response.statusCode(), response.body());
        assertEquals("{\"error\":\"" + reason + "\"}", response.body());
    }

    @Test
    void answersEveryEndpoint() throws Exception {
        assertTrue(send(to("/api/info").build()).body().contains("paper-26.4.1"));
        var checked = SecurityJson.object(SecurityJson.parse(send(post("/api/check", check("a.tys", "event player.join {\n}\n"))).body()));
        assertEquals(true, checked.get("loads"));
        assertEquals("paper-26.3", checked.get("profile"));
        var editor = Map.of("profile", "paper-26.3", "text", "event player.join", "offset", 8);
        assertTrue(send(post("/api/complete", editor)).body().contains("\"player.join\""));
        assertTrue(send(post("/api/hover", Map.of("profile", "paper-26.3", "text", "event player.join", "offset", 14))).body().contains("**event player.join**"));
        assertEquals("{}", send(post("/api/hover", Map.of("profile", "paper-26.3", "text", "", "offset", 9))).body());
    }

    @Test
    void refusesInvalidRequests() throws Exception {
        for (Object body : List.of("", "{", "[]", "{}", "{\"profile\":\"paper-26.3\"}", check(),
                Map.of("profile", "paper-1.8", "files", List.of(Map.of("path", "a.tys", "text", ""))),
                check("../a.tys", ""), check("/a.tys", ""), check("C:/a.tys", ""), check("a/../b.tys", ""), check("-a.tys", ""),
                check("a.txt", ""), check("a.tys\n", ""), check("a.tys", "", "A.tys", ""))) {
            assertRefused(400, "bad-request", post("/api/check", body));
        }
        assertRefused(404, "not-found", to("/api/nothing").build());
        assertRefused(405, "method", to("/api/check").build());
    }

    @Test
    void limitsTheSource() throws Exception {
        String full = "/".repeat(PlaygroundServer.MAX_SOURCE_BYTES);
        assertEquals(200, send(post("/api/check", check("a.tys", full))).statusCode());
        assertRefused(413, "too-large", post("/api/check", check("a.tys", full, "b.tys", "/")));
        assertRefused(413, "too-large", post("/api/check", check("a.tys", "ư".repeat(PlaygroundServer.MAX_SOURCE_BYTES / 2 + 1))));
        assertRefused(413, "too-large", post("/api/check", "x".repeat(1 << 20)));
        Object[] nine = new Object[18];
        for (int i = 0; i < 9; i++) {
            nine[2 * i] = "f" + i + ".tys";
            nine[2 * i + 1] = "";
        }
        assertRefused(413, "too-large", post("/api/check", check(nine)));
    }

    @Test
    void hostileSourcesAnswerInTime() throws Exception {
        int size = PlaygroundServer.MAX_SOURCE_BYTES;
        StringBuilder calls = new StringBuilder();
        for (int i = 0; calls.length() < size - 60; i++) calls.append("function f").append(i).append("() { f").append(i + 1).append("() }\n");
        Map<String, String> sources = Map.of(
                "open parentheses", "event player.join {\nlet x = " + "(".repeat(size - 100),
                "long sum", "event player.join {\nlet x = 1" + "+1".repeat(size / 2 - 100) + "\n}\n",
                "nested if", "event player.join {\n" + "if true {\n".repeat(2000) + "}\n".repeat(2001),
                "interpolations", "event player.join {\nplayer.send(\"" + "{".repeat(size - 100),
                "call chain", calls.toString(),
                "many variables", "event player.join {\n" + "let a = [1, 2, 3].map(x => x * 2)\n".repeat(size / 34 - 10) + "}\n",
                "nested lambdas", "event player.join {\nlet a = " + "[1].map(x => ".repeat(90) + "1" + ")".repeat(90) + "\n}\n",
                "tags", "event player.join {\nplayer.send(\"" + "<red>".repeat(size / 5 - 20) + "\")\n}\n",
                "comments", "/*".repeat(size / 2));
        for (var source : sources.entrySet()) {
            long start = System.nanoTime();
            var response = send(post("/api/check", check("a.tys", source.getValue())));
            assertEquals(200, response.statusCode(), source.getKey() + ": " + response.body());
            System.out.println(source.getKey() + ": " + (System.nanoTime() - start) / 1_000_000 + " ms, " + response.body().length() + " chars");
        }
        assertEquals(200, send(to("/api/info").build()).statusCode());
    }

    @Test
    void parallelRequests() {
        var request = post("/api/check", check("a.tys", "event player.join {\nplayer.send(\"Hi\")\n}\n"));
        List<CompletableFuture<Integer>> answers = new ArrayList<>();
        for (int i = 0; i < 64; i++) {
            answers.add(CLIENT.sendAsync(request, HttpResponse.BodyHandlers.discarding()).thenApply(HttpResponse::statusCode));
        }
        Set<Integer> statuses = new HashSet<>();
        answers.forEach(answer -> statuses.add(answer.join()));
        assertTrue(Set.of(200, 503).containsAll(statuses) && statuses.contains(200), statuses.toString());
    }
}
