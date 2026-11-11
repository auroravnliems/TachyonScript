package dev.tachyonscript.security;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Immutable policy. Secret-bearing configurations deliberately have redacted toString methods. */
public record SecurityOptions(boolean enabled, Ai ai, Discord discord, Set<String> allowedNetworkHosts,
                              Map<String, Capability> additionalCapabilities, int maxNodes, int maxFindings, int maxPendingTasks,
                              Set<String> ignoredRules) {
    public SecurityOptions {
        require(ai != null && discord != null, "security.ai and security.discord are required");
        require(maxNodes >= 100 && maxNodes <= 100_000, "security.max-source-nodes must be between 100 and 100000");
        require(maxFindings >= 10 && maxFindings <= 5_000, "security.max-findings must be between 10 and 5000");
        require(maxPendingTasks >= 1 && maxPendingTasks <= 100_000, "security.max-pending-tasks must be between 1 and 100000");
        allowedNetworkHosts = Set.copyOf(allowedNetworkHosts);
        additionalCapabilities = Map.copyOf(additionalCapabilities);
        ignoredRules = Set.copyOf(ignoredRules);
        for (String rule : ignoredRules)
            require(SecurityPolicyEngine.STATIC_RULES.contains(rule) || java.util.Arrays.stream(SecurityCategory.values())
                    .anyMatch(category -> category.name().equals(rule)),
                    "security.ignored-rules accepts rule IDs (such as DYNAMIC_COMMAND) and categories (such as EVENT_SPAM)");
    }

    public SecurityOptions(boolean enabled, Ai ai, Discord discord, Set<String> allowedNetworkHosts,
                           Map<String, Capability> additionalCapabilities, int maxNodes, int maxFindings, int maxPendingTasks) {
        this(enabled, ai, discord, allowedNetworkHosts, additionalCapabilities, maxNodes, maxFindings, maxPendingTasks, Set.of());
    }

    public SecurityOptions(boolean enabled, Ai ai, Discord discord, Set<String> allowedNetworkHosts,
                           Map<String, Capability> additionalCapabilities, int maxNodes, int maxFindings) {
        this(enabled, ai, discord, allowedNetworkHosts, additionalCapabilities, maxNodes, maxFindings, 1024);
    }

    public static SecurityOptions defaults() {
        return new SecurityOptions(true, Ai.disabled(), Discord.disabled(), Set.of(), Map.of(), 25_000, 500);
    }

    public static SecurityOptions disabled() {
        SecurityOptions defaults = defaults();
        return new SecurityOptions(false, defaults.ai(), defaults.discord(), Set.of(), Map.of(), 25_000, 500);
    }

    public SecretRedactor redactor() { return new SecretRedactor(List.of(ai.apiKey(), discord.webhook())); }

    /**
     * A setting outside its allowed form or range. The message names the setting and what it
     * accepts, never the configured value: endpoints, keys and webhooks are secrets.
     */
    public static final class InvalidSetting extends IllegalArgumentException {
        public InvalidSetting(String message) { super(message); }
    }

    static void require(boolean valid, String message) {
        if (!valid) throw new InvalidSetting(message);
    }

    /**
     * @param background           review in the background: loading never waits for the provider; a new or
     *                             changed revision waits for its review (the previous version keeps running)
     *                             and activates by itself when the review is done. When {@code false}, every
     *                             load waits for its reviews before activating anything.
     * @param maxConcurrentReviews background reviews sent to the provider at the same time
     */
    public record Ai(boolean enabled, URI endpoint, String model, String apiKey, Duration connectTimeout,
                     Duration readTimeout, int maxRetries, double warnConfidence, double disableConfidence,
                     boolean required, int maxRequestBytes, int maxResponseBytes, int maxReviewParts,
                     int maxOutputTokens, boolean background, int maxConcurrentReviews) {
        public Ai {
            require(model != null && apiKey != null && connectTimeout != null && readTimeout != null, "security.ai is incomplete");
            require(!connectTimeout.isNegative() && !connectTimeout.isZero() && connectTimeout.toMillis() <= 60_000,
                    "security.ai.connect-timeout-ms must be between 1 and 60000");
            require(!readTimeout.isNegative() && !readTimeout.isZero() && readTimeout.toMillis() <= 120_000,
                    "security.ai.read-timeout-ms must be between 1 and 120000");
            require(maxRetries >= 0 && maxRetries <= 5, "security.ai.max-retries must be between 0 and 5");
            require(Double.isFinite(warnConfidence) && Double.isFinite(disableConfidence) && warnConfidence >= 0
                    && disableConfidence >= warnConfidence && disableConfidence <= 1,
                    "security.ai.confidence needs 0 <= warn <= auto-disable <= 1");
            require(maxRequestBytes >= 1024 && maxRequestBytes <= 4_194_304, "security.ai.max-request-bytes must be between 1024 and 4194304");
            require(maxResponseBytes >= 1024 && maxResponseBytes <= 1_048_576, "security.ai.max-response-bytes must be between 1024 and 1048576");
            require(maxReviewParts >= 1 && maxReviewParts <= 128, "security.ai.max-review-parts must be between 1 and 128");
            require(maxOutputTokens >= 128 && maxOutputTokens <= 65_536, "security.ai.max-output-tokens must be between 128 and 65536");
            require(maxConcurrentReviews >= 1 && maxConcurrentReviews <= 8, "security.ai.max-concurrent-reviews must be between 1 and 8");
            if (enabled) {
                require(endpoint != null && endpoint.getHost() != null && endpoint.getUserInfo() == null && endpoint.getFragment() == null
                        && ("https".equalsIgnoreCase(endpoint.getScheme()) || isLocalTestEndpoint(endpoint)),
                        "security.ai.endpoint must be an https:// URL (http:// only on this machine: localhost or 127.0.0.1)");
                require(!model.isBlank(), "security.ai.model is empty");
                require(!apiKey.isBlank(), "security.ai.api-key is empty");
            }
        }
        /** Reviews that finish before activation (the behaviour before background reviews existed). */
        public Ai(boolean enabled, URI endpoint, String model, String apiKey, Duration connectTimeout,
                  Duration readTimeout, int maxRetries, double warnConfidence, double disableConfidence,
                  boolean required, int maxRequestBytes, int maxResponseBytes, int maxReviewParts,
                  int maxOutputTokens) {
            this(enabled, endpoint, model, apiKey, connectTimeout, readTimeout, maxRetries, warnConfidence,
                    disableConfidence, required, maxRequestBytes, maxResponseBytes, maxReviewParts, maxOutputTokens,
                    false, 2);
        }
        public Ai(boolean enabled, URI endpoint, String model, String apiKey, Duration connectTimeout,
                  Duration readTimeout, int maxRetries, double warnConfidence, double disableConfidence,
                  boolean required, int maxRequestBytes, int maxResponseBytes, int maxReviewParts) {
            this(enabled, endpoint, model, apiKey, connectTimeout, readTimeout, maxRetries, warnConfidence,
                    disableConfidence, required, maxRequestBytes, maxResponseBytes, maxReviewParts, 4096);
        }
        public Ai(boolean enabled, URI endpoint, String model, String apiKey, Duration connectTimeout,
                  Duration readTimeout, int maxRetries, double warnConfidence, double disableConfidence,
                  boolean required, int maxRequestBytes, int maxResponseBytes) {
            this(enabled, endpoint, model, apiKey, connectTimeout, readTimeout, maxRetries, warnConfidence,
                    disableConfidence, required, maxRequestBytes, maxResponseBytes, 32);
        }
        public static Ai disabled() {
            return new Ai(false, null, "", "", Duration.ofSeconds(5), Duration.ofSeconds(15), 2,
                    .80, .95, true, 1_048_576, 262_144);
        }
        /** The same settings with reviews in the background (or not). */
        public Ai withBackground(boolean value) {
            return new Ai(enabled, endpoint, model, apiKey, connectTimeout, readTimeout, maxRetries, warnConfidence,
                    disableConfidence, required, maxRequestBytes, maxResponseBytes, maxReviewParts, maxOutputTokens,
                    value, maxConcurrentReviews);
        }
        @Override public String toString() { return "Ai[enabled=" + enabled + ", required=" + required + ", background=" + background + "]"; }
    }

    public record Discord(boolean enabled, String webhook, boolean snippets, Duration timeout, int maxRetries) {
        public Discord {
            require(webhook != null && timeout != null, "security.discord is incomplete");
            require(!timeout.isZero() && !timeout.isNegative() && timeout.toMillis() <= 120_000,
                    "security.discord.timeout-ms must be between 1 and 120000");
            require(maxRetries >= 0 && maxRetries <= 5, "security.discord.max-retries must be between 0 and 5");
            if (enabled) {
                URI uri;
                // URI errors quote the input, and a webhook URL is a secret.
                try { uri = URI.create(webhook); }
                catch (IllegalArgumentException e) { throw new InvalidSetting("security.discord.webhook is not a valid URL"); }
                require(("https".equalsIgnoreCase(uri.getScheme()) || isLocalTestEndpoint(uri))
                        && uri.getHost() != null && uri.getUserInfo() == null && uri.getFragment() == null,
                        "security.discord.webhook must be an https:// URL");
            }
        }
        public static Discord disabled() { return new Discord(false, "", true, Duration.ofSeconds(10), 2); }
        @Override public String toString() { return "Discord[enabled=" + enabled + "]"; }
    }

    private static boolean isLocalTestEndpoint(URI uri) {
        return "http".equalsIgnoreCase(uri.getScheme()) && Set.of("127.0.0.1", "[::1]", "localhost").contains(uri.getHost());
    }
}
