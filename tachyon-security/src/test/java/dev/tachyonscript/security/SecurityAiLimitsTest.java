package dev.tachyonscript.security;

import com.sun.net.httpserver.HttpServer;
import dev.tachyonscript.language.source.SourceFile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Small request limits (providers with per-minute token budgets) must review every script that
 * can be reviewed: findings travel with their code, one script too large for the limits is skipped
 * on its own, and a provider's requested pause is waited out or respected.
 */
class SecurityAiLimitsTest {

    /**
     * A loopback chat-completions endpoint answering ALLOW. It can refuse the next requests
     * ({@code throttle}) with 429 and Retry-After or another status, and answer 413 for files.
     */
    private static final class Reviewer implements AutoCloseable {
        final List<String> requests = new CopyOnWriteArrayList<>();
        final AtomicInteger throttled = new AtomicInteger();
        final AtomicInteger throttle = new AtomicInteger();
        final Set<String> tooLarge = ConcurrentHashMap.newKeySet();
        volatile String retryAfter = "1";
        volatile int throttleStatus = 429;
        private final HttpServer server;

        Reviewer() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/v1/chat/completions", exchange -> {
                String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                var view = view(request);
                if (tooLarge.contains(String.valueOf(view.get("file")))) {
                    exchange.sendResponseHeaders(413, -1);
                    exchange.close();
                    return;
                }
                if (throttle.getAndDecrement() > 0) {
                    throttled.incrementAndGet();
                    exchange.getResponseHeaders().add("Retry-After", retryAfter);
                    exchange.sendResponseHeaders(throttleStatus, -1);
                    exchange.close();
                    return;
                }
                requests.add(request);
                String content = SecurityJson.write(Map.of("scriptId", view.get("scriptId"), "sha256", view.get("sha256"),
                        "decision", "ALLOW", "severity", "INFO", "confidence", .9, "summary", "Reviewed", "findings", List.of()));
                byte[] response = SecurityJson.write(Map.of("choices", List.of(Map.of("finish_reason", "stop",
                        "message", Map.of("content", content))))).getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, response.length);
                exchange.getResponseBody().write(response);
                exchange.close();
            });
            server.start();
        }

        URI endpoint() {
            return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/chat/completions");
        }

        SecurityOptions options(int maxRequestBytes, boolean background) {
            var ai = new SecurityOptions.Ai(true, endpoint(),
                    "local-test", "local-key", Duration.ofSeconds(2), Duration.ofSeconds(10), 2, .8, .95, false,
                    maxRequestBytes, 262_144, 32, 1024, background, 1);
            return new SecurityOptions(true, ai, SecurityOptions.Discord.disabled(), Set.of(), Map.of(), 25_000, 500);
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }

    private final List<AutoCloseable> closing = new ArrayList<>();

    @AfterEach
    void close() throws Exception {
        for (AutoCloseable resource : closing) resource.close();
    }

    private Reviewer reviewer() throws IOException {
        Reviewer reviewer = new Reviewer();
        closing.add(reviewer);
        return reviewer;
    }

    private static Map<String, Object> view(String request) {
        var message = SecurityJson.object(SecurityJson.array(SecurityJson.object(SecurityJson.parse(request)).get("messages")).get(1));
        return SecurityJson.object(SecurityJson.parse(SecurityJson.string(message, "content")));
    }

    private static List<String> ids(Map<String, Object> view, String list, String key) {
        return SecurityJson.array(view.get(list)).stream().map(item -> SecurityJson.string(SecurityJson.object(item), key)).toList();
    }

    /** Guarded console commands with player input: one finding and one reviewable node each. */
    private static SourceFile commands(String path, int count) {
        StringBuilder source = new StringBuilder();
        for (int i = 0; i < count; i++) {
            source.append("@permission(\"admin.run").append(i).append("\")\ncommand run").append(i)
                    .append("(value: string) {\n    server.dispatch(\"say \" + value)\n}\n");
        }
        return new SourceFile(path, source.toString());
    }

    @Test
    void findingsTravelWithTheirCodeSoAScriptWithManyFindingsFitsSmallRequests() throws Exception {
        Reviewer reviewer = reviewer();
        SourceFile source = commands("many.tys", 40);
        SecurityManifest manifest = SecurityAnalyzerTest.analyze(source);
        assertTrue(manifest.findings().size() >= 40, manifest.findings()::toString);
        int limit = 10_240;
        try (var provider = new QwenSecurityProvider(reviewer.options(limit, false))) {
            provider.review(manifest, source);
        }
        assertTrue(reviewer.requests.size() > 1, "the review is split");
        Map<String, Integer> sentFindings = new HashMap<>();
        Set<String> sentNodes = new HashSet<>();
        for (String request : reviewer.requests) {
            assertTrue(request.getBytes(StandardCharsets.UTF_8).length <= limit, "every request respects max-request-bytes");
            var view = view(request);
            List<String> nodes = ids(view, "nodes", "nodeId");
            sentNodes.addAll(nodes);
            for (var item : SecurityJson.array(view.get("deterministicFindings"))) {
                var finding = SecurityJson.object(item);
                sentFindings.merge(SecurityJson.string(finding, "id"), 1, Integer::sum);
                String node = SecurityJson.string(finding, "nodeId");
                if (manifest.nodes().stream().anyMatch(n -> n.id().equals(node) && QwenSecurityProvider.reviewable(n))
                        && sentNodesOfOtherRequests(reviewer.requests, request).contains(node)) {
                    throw new AssertionError("finding " + finding + " is not sent with its code");
                }
            }
        }
        assertEquals(manifest.findings().stream().map(SecurityFinding::id).collect(java.util.stream.Collectors.toSet()),
                sentFindings.keySet(), "every finding is sent");
        assertTrue(sentFindings.values().stream().allMatch(count -> count == 1), "and only once: " + sentFindings);
        assertTrue(manifest.nodes().stream().filter(QwenSecurityProvider::reviewable)
                .allMatch(node -> sentNodes.contains(node.id()) || sentNodes.stream().anyMatch(id -> sameCode(manifest, id, node))),
                "every reviewable code location is sent");
    }

    private static Set<String> sentNodesOfOtherRequests(List<String> requests, String request) {
        Set<String> nodes = new HashSet<>();
        for (String other : requests) if (!other.equals(request)) nodes.addAll(ids(view(other), "nodes", "nodeId"));
        return nodes;
    }

    private static boolean sameCode(SecurityManifest manifest, String sentId, SecurityNode node) {
        SecurityNode sent = manifest.node(sentId);
        return sent != null && sent.span().equals(node.span()) && sent.kind().equals(node.kind()) && sent.nativeId().equals(node.nativeId());
    }

    @Test
    void aReviewThatFitsOneRequestSendsEveryFindingInItsOriginalOrder() throws Exception {
        Reviewer reviewer = reviewer();
        SourceFile source = commands("few.tys", 5);
        SecurityManifest manifest = SecurityAnalyzerTest.analyze(source);
        try (var provider = new QwenSecurityProvider(reviewer.options(1_048_576, false))) {
            provider.review(manifest, source);
        }
        assertEquals(1, reviewer.requests.size());
        assertEquals(manifest.findings().stream().map(SecurityFinding::id).toList(),
                ids(view(reviewer.requests.getFirst()), "deterministicFindings", "id"));
    }

    @Test
    void aScriptTooLargeForTheLimitsIsSkippedWithoutPausingTheReviewsOfOthers() throws Exception {
        Reviewer reviewer = reviewer();
        // "a-" sorts first: before this fix its failure paused the reviews of every script after it.
        SourceFile big = commands("a-big.tys", 150);
        SourceFile small = commands("b-small.tys", 1);
        var modules = SecurityAnalyzerTest.compile(big, small);
        List<SecurityIncident> incidents = new CopyOnWriteArrayList<>();
        try (var service = new SecurityService(reviewer.options(6_144, false), new SecurityAuditStore(null), incidents::add,
                failure -> { throw new AssertionError(failure); })) {
            service.register(List.of(big, small));
            var batch = service.review(modules);
            assertTrue(batch.reviews().get(big.path()).failure().startsWith(SecurityService.SKIPPED), batch.reviews().get(big.path())::failure);
            assertTrue(batch.reviews().get(big.path()).failure().contains("security.ai.max-request-bytes"));
            assertEquals("", batch.reviews().get(small.path()).failure(), "the next script is still reviewed");
            assertTrue(reviewer.requests.stream().anyMatch(request -> view(request).get("file").equals(small.path())));
            assertTrue(batch.pending().isEmpty() && batch.denied().isEmpty());
            service.commit(batch, modules);
            assertTrue(incidents.stream().noneMatch(incident -> incident.action().equals("API_FAILURE")), "not an outage");
            SecurityIncident skipped = incidents.stream().filter(incident -> incident.action().equals("AI_SKIPPED")).findFirst().orElseThrow();
            assertEquals(big.path(), skipped.file());
            String console = SecurityMessages.console(skipped);
            assertTrue(console.contains("AI review skipped for this revision"), console);

            int requests = reviewer.requests.size();
            service.commit(service.review(modules), modules);
            assertEquals(requests, reviewer.requests.size(), "the skipped revision is not sent again, the reviewed one is stored");
            assertEquals(1, incidents.stream().filter(incident -> incident.action().equals("AI_SKIPPED")).count(), "reported once");
        }
    }

    @Test
    void inTheBackgroundTooTheScriptsAfterASkippedOneAreReviewed() throws Exception {
        Reviewer reviewer = reviewer();
        SourceFile big = commands("a-big.tys", 150);
        SourceFile small = commands("b-small.tys", 1);
        var modules = SecurityAnalyzerTest.compile(big, small);
        try (var service = new SecurityService(reviewer.options(6_144, true), new SecurityAuditStore(null), ignored -> { },
                failure -> { throw new AssertionError(failure); })) {
            CountDownLatch finished = new CountDownLatch(2);
            service.onReviewed(paths -> paths.forEach(path -> finished.countDown()));
            service.register(List.of(big, small));
            assertEquals(Set.of(big.path(), small.path()), service.review(modules).awaiting());
            assertTrue(finished.await(15, TimeUnit.SECONDS));
            var decided = service.review(modules);
            assertTrue(decided.awaiting().isEmpty());
            assertTrue(decided.reviews().get(big.path()).failure().startsWith(SecurityService.SKIPPED));
            assertEquals("", decided.reviews().get(small.path()).failure());
            assertEquals(1, service.storedReviews());
        }
    }

    @Test
    void aProvidersPerMinuteLimitIsWaitedOutInTheBackground() throws Exception {
        Reviewer reviewer = reviewer();
        reviewer.throttle.set(1);
        reviewer.retryAfter = "1";
        SourceFile source = commands("limited.tys", 1);
        var modules = SecurityAnalyzerTest.compile(source);
        try (var service = new SecurityService(reviewer.options(1_048_576, true), new SecurityAuditStore(null), ignored -> { },
                failure -> { throw new AssertionError(failure); })) {
            CountDownLatch finished = new CountDownLatch(1);
            service.onReviewed(paths -> finished.countDown());
            service.register(List.of(source));
            service.review(modules);
            assertTrue(finished.await(15, TimeUnit.SECONDS));
            assertEquals(1, reviewer.throttled.get());
            assertEquals(1, reviewer.requests.size(), "retried after the requested second");
            assertEquals("", service.review(modules).reviews().get(source.path()).failure());
            assertEquals(1, service.storedReviews());
        }
    }

    @Test
    void aLongerRequestedPauseIsNotWaitedButRespected() throws Exception {
        Reviewer reviewer = reviewer();
        reviewer.throttle.set(1);
        reviewer.retryAfter = "600";
        SourceFile source = commands("quota.tys", 1);
        var modules = SecurityAnalyzerTest.compile(source);
        AtomicLong now = new AtomicLong(1);
        List<SecurityIncident> incidents = new CopyOnWriteArrayList<>();
        try (var service = new SecurityService(reviewer.options(1_048_576, false), new SecurityAuditStore(null), incidents::add,
                failure -> { throw new AssertionError(failure); }, now::get)) {
            service.register(List.of(source));
            long started = System.nanoTime();
            var batch = service.review(modules);
            assertTrue(System.nanoTime() - started < TimeUnit.SECONDS.toNanos(5), "no retry inside a 10-minute pause");
            assertTrue(batch.reviews().get(source.path()).failure().contains("HTTP 429"));
            service.commit(batch, modules);
            assertTrue(incidents.stream().anyMatch(incident -> incident.summary().contains("pause for 10 minutes")),
                    incidents::toString);
            now.addAndGet(TimeUnit.SECONDS.toNanos(61));
            service.review(modules);
            assertEquals(1, reviewer.throttled.get(), "still paused after a minute");
            assertEquals(0, reviewer.requests.size());
            now.addAndGet(TimeUnit.SECONDS.toNanos(540));
            assertEquals("", service.review(modules).reviews().get(source.path()).failure(), "asked again after the pause");
            assertEquals(1, reviewer.requests.size());
        }
    }

    @Test
    void anApprovedRevisionWithNothingFoundIsNotReportedAsAWarning() throws Exception {
        SourceFile source = new SourceFile("quiet.tys", "on load { log(\"quiet\") }\n");
        var modules = SecurityAnalyzerTest.compile(source);
        List<SecurityIncident> incidents = new CopyOnWriteArrayList<>();
        try (var service = new SecurityService(SecurityOptions.defaults(), new SecurityAuditStore(null), incidents::add,
                failure -> { throw new AssertionError(failure); })) {
            service.register(List.of(source));
            service.commit(service.review(modules), modules);
            service.approve(source.path(), "admin");
            var batch = service.review(modules);
            assertEquals(SecurityDecision.ALLOW, batch.reviews().get(source.path()).decision());
            service.commit(batch, modules);
            assertTrue(incidents.stream().noneMatch(incident -> incident.action().equals("WARN")), incidents::toString);
        }
    }

    @Test
    void aRequestedWaitIsWaitedOnlyUpToWhatTheCallerAllows() throws Exception {
        Reviewer reviewer = reviewer();
        reviewer.retryAfter = "2";
        String body = SecurityJson.write(Map.of("messages", List.of(Map.of("role", "system", "content", ""),
                Map.of("role", "user", "content", SecurityJson.write(Map.of("scriptId", "s", "sha256", "h"))))));
        try (HttpClient client = HttpClient.newHttpClient()) {
            reviewer.throttle.set(1);
            long started = System.nanoTime();
            // A load waiting for its reviews (at most 5 seconds) does not sleep through a longer pause.
            ReviewFailure failure = assertThrows(ReviewFailure.class, () -> BoundedHttp.post(client, reviewer.endpoint(), Map.of(),
                    body, Duration.ofSeconds(10), 262_144, 2, Duration.ofSeconds(1)));
            assertTrue(System.nanoTime() - started < TimeUnit.SECONDS.toNanos(1), "failed at once");
            assertEquals(Duration.ofSeconds(2), failure.retryAfter());
            assertTrue(failure.rateLimited() && !failure.oversized());
            // A background review (up to a minute) waits it out.
            reviewer.throttle.set(1);
            started = System.nanoTime();
            BoundedHttp.post(client, reviewer.endpoint(), Map.of(), body, Duration.ofSeconds(10), 262_144, 2, Duration.ofSeconds(3));
            assertTrue(System.nanoTime() - started >= TimeUnit.SECONDS.toNanos(2), "waited the requested 2 seconds");
            assertEquals(2, reviewer.throttled.get());
            assertEquals(1, reviewer.requests.size());
        }
    }

    @Test
    void aRequestTheProviderRejectsAsTooLargeSkipsOnlyThatScript() throws Exception {
        Reviewer reviewer = reviewer();
        SourceFile large = commands("a-large.tys", 1);
        SourceFile other = commands("b-other.tys", 1);
        // HTTP 413: Groq answers so when one request alone exceeds the tokens-per-minute limit.
        reviewer.tooLarge.add(large.path());
        var modules = SecurityAnalyzerTest.compile(large, other);
        List<SecurityIncident> incidents = new CopyOnWriteArrayList<>();
        try (var service = new SecurityService(reviewer.options(1_048_576, false), new SecurityAuditStore(null), incidents::add,
                failure -> { throw new AssertionError(failure); })) {
            service.register(List.of(large, other));
            var batch = service.review(modules);
            assertTrue(batch.reviews().get(large.path()).failure().startsWith(SecurityService.SKIPPED + "HTTP 413"),
                    batch.reviews().get(large.path())::failure);
            assertEquals("", batch.reviews().get(other.path()).failure(), "not an outage for the others");
            service.commit(batch, modules);
            assertTrue(incidents.stream().noneMatch(incident -> incident.action().equals("API_FAILURE")));
            assertEquals(1, incidents.stream().filter(incident -> incident.action().equals("AI_SKIPPED")).count());
        }
    }

    @Test
    void reviewsDeferredByARateLimitResumeByThemselvesAfterThePause() throws Exception {
        Reviewer reviewer = reviewer();
        reviewer.throttle.set(1);
        reviewer.retryAfter = "600"; // an exhausted daily quota: longer than a background review waits
        SourceFile first = commands("a-first.tys", 1);
        SourceFile second = commands("b-second.tys", 1);
        var modules = SecurityAnalyzerTest.compile(first, second);
        AtomicLong now = new AtomicLong(1);
        List<Map.Entry<Long, Runnable>> scheduled = new CopyOnWriteArrayList<>();
        List<SecurityIncident> incidents = new CopyOnWriteArrayList<>();
        try (var service = new SecurityService(reviewer.options(1_048_576, true), new SecurityAuditStore(null), incidents::add,
                failure -> { throw new AssertionError(failure); }, now::get, (task, delay) -> scheduled.add(Map.entry(delay, task)))) {
            BlockingQueue<String> finished = new LinkedBlockingQueue<>();
            service.onReviewed(finished::addAll);
            service.register(List.of(first, second));
            assertEquals(Set.of(first.path(), second.path()), service.review(modules).awaiting());
            assertEquals(Set.of(first.path(), second.path()), take(finished, 2));
            // What the engine does next: both activate without their review (the first met the
            // limit, the second was not sent during the pause).
            var decided = service.review(modules);
            assertTrue(decided.awaiting().isEmpty());
            assertTrue(decided.reviews().get(first.path()).failure().contains("HTTP 429"), decided.reviews().get(first.path())::failure);
            assertTrue(decided.reviews().get(second.path()).failure().contains("HTTP 429"));
            service.commit(decided, modules);
            assertTrue(incidents.stream().anyMatch(incident -> incident.summary()
                    .contains("pause for 10 minutes, then the deferred reviews resume by themselves")), incidents::toString);
            assertEquals(1, scheduled.size(), "one resume");
            assertTrue(scheduled.getFirst().getKey() >= TimeUnit.SECONDS.toNanos(600));
            assertEquals(0, reviewer.requests.size());

            now.addAndGet(TimeUnit.SECONDS.toNanos(601));
            scheduled.getFirst().getValue().run();
            assertEquals(Set.of(first.path(), second.path()), take(finished, 2), "handed back to the engine");
            // The engine re-checks the active scripts: their reviews are queued again and the quota is back.
            assertEquals(Set.of(first.path(), second.path()), service.review(modules).awaiting());
            assertEquals(Set.of(first.path(), second.path()), take(finished, 2));
            var reviewed = service.review(modules);
            assertEquals("", reviewed.reviews().get(first.path()).failure());
            assertEquals("", reviewed.reviews().get(second.path()).failure());
            assertEquals(2, reviewer.requests.size());
            assertEquals(2, service.storedReviews());
            assertEquals(1, scheduled.size(), "nothing left to resume");
        }
    }

    @Test
    void anEditThatNeverActivatesDuringThePauseDoesNotCancelTheResume() throws Exception {
        Reviewer reviewer = reviewer();
        reviewer.throttle.set(1);
        reviewer.retryAfter = "600";
        SourceFile active = commands("a-active.tys", 1);
        var modules = SecurityAnalyzerTest.compile(active);
        AtomicLong now = new AtomicLong(1);
        List<Runnable> scheduled = new CopyOnWriteArrayList<>();
        try (var service = new SecurityService(reviewer.options(1_048_576, true), new SecurityAuditStore(null), ignored -> { },
                failure -> { throw new AssertionError(failure); }, now::get, (task, delay) -> scheduled.add(task))) {
            BlockingQueue<String> finished = new LinkedBlockingQueue<>();
            service.onReviewed(finished::addAll);
            service.register(List.of(active));
            service.review(modules);
            assertEquals(Set.of(active.path()), take(finished, 1));
            assertTrue(service.review(modules).reviews().get(active.path()).failure().contains("HTTP 429"));
            // During the pause a load reviews an edit of the same file that the engine does not
            // activate (in the live probe: one that does not compile). It needs no AI review, but the
            // revision that keeps running still has none.
            SourceFile edit = new SourceFile(active.path(), "function quiet(): int { return 1 }\n");
            service.register(List.of(edit));
            assertEquals("", service.review(SecurityAnalyzerTest.compile(edit)).reviews().get(edit.path()).failure());
            service.register(List.of(active));
            now.addAndGet(TimeUnit.SECONDS.toNanos(601));
            scheduled.getFirst().run();
            assertEquals(Set.of(active.path()), take(finished, 1), "still handed back after the pause");
            assertEquals(Set.of(active.path()), service.review(modules).awaiting());
            assertEquals(Set.of(active.path()), take(finished, 1));
            assertEquals("", service.review(modules).reviews().get(active.path()).failure());
            assertEquals(1, reviewer.requests.size());
        }
    }

    @Test
    void otherProviderFailuresDoNotRetryByThemselves() throws Exception {
        Reviewer reviewer = reviewer();
        reviewer.throttle.set(1);
        reviewer.throttleStatus = 402; // no credits: waiting does not help, the next load retries
        SourceFile source = commands("credits.tys", 1);
        var modules = SecurityAnalyzerTest.compile(source);
        List<Runnable> scheduled = new CopyOnWriteArrayList<>();
        try (var service = new SecurityService(reviewer.options(1_048_576, true), new SecurityAuditStore(null), ignored -> { },
                failure -> { throw new AssertionError(failure); }, System::nanoTime, (task, delay) -> scheduled.add(task))) {
            BlockingQueue<String> finished = new LinkedBlockingQueue<>();
            service.onReviewed(finished::addAll);
            service.register(List.of(source));
            service.review(modules);
            assertEquals(Set.of(source.path()), take(finished, 1));
            assertTrue(service.review(modules).reviews().get(source.path()).failure().contains("HTTP 402"));
            assertTrue(scheduled.isEmpty(), "no automatic retries");
        }
    }

    private static Set<String> take(BlockingQueue<String> finished, int count) throws InterruptedException {
        Set<String> paths = new HashSet<>();
        for (int i = 0; i < count; i++) {
            String path = finished.poll(15, TimeUnit.SECONDS);
            if (path == null) throw new AssertionError("only " + paths + " finished");
            paths.add(path);
        }
        return paths;
    }
}
