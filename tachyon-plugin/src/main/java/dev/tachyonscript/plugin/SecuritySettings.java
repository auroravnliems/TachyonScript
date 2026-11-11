package dev.tachyonscript.plugin;

import dev.tachyonscript.security.Capability;
import dev.tachyonscript.security.SecurityOptions;
import dev.tachyonscript.security.SecurityOptions.InvalidSetting;
import org.bukkit.configuration.ConfigurationSection;

import java.net.URI;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Invalid security configuration fails closed. The error names the setting and what it accepts;
 * secrets and endpoints never appear in exceptions.
 */
final class SecuritySettings {
    private static final Pattern ENV = Pattern.compile("\\$\\{([A-Za-z_][A-Za-z0-9_]*)}");
    /** A name shown in errors only when it looks like a variable: a key wrapped in ${...} must not leak. */
    private static final Pattern VARIABLE_NAME = Pattern.compile("[A-Z][A-Z0-9_]{0,63}");
    /** Names of the one built-in reviewer, which speaks the OpenAI chat-completions protocol to any service. */
    static final Set<String> PROVIDERS = Set.of("qwen", "openai", "openai-compatible");
    private SecuritySettings() { }
    static SecurityOptions from(ConfigurationSection config) { return from(config, System::getenv); }
    static SecurityOptions from(ConfigurationSection config, Function<String, String> environment) {
        try {
            boolean aiEnabled = config.getBoolean("security.ai.enabled", false);
            String failurePolicy = config.getString("security.ai.failure-policy", "warn").toLowerCase(Locale.ROOT);
            if (!failurePolicy.equals("warn") && !failurePolicy.equals("keep-pending"))
                throw new InvalidSetting("security.ai.failure-policy must be warn or keep-pending");
            String reviewMode = config.getString("security.ai.review-mode", "background").toLowerCase(Locale.ROOT);
            if (!reviewMode.equals("background") && !reviewMode.equals("blocking"))
                throw new InvalidSetting("security.ai.review-mode must be background or blocking");
            var ai = new SecurityOptions.Ai(aiEnabled, aiEnabled ? endpoint(config) : null,
                    aiEnabled ? config.getString("security.ai.model", "") : "",
                    aiEnabled ? secret("security.ai.api-key", config.getString("security.ai.api-key", "${QWEN_API_KEY}"), environment) : "",
                    Duration.ofMillis(config.getLong("security.ai.connect-timeout-ms", 5000)),
                    Duration.ofMillis(config.getLong("security.ai.read-timeout-ms", 15000)),
                    config.getInt("security.ai.max-retries", 2), config.getDouble("security.ai.confidence.warn", .80),
                    config.getDouble("security.ai.confidence.auto-disable", .95), failurePolicy.equals("keep-pending"),
                    config.getInt("security.ai.max-request-bytes", 1_048_576), config.getInt("security.ai.max-response-bytes", 262_144),
                    config.getInt("security.ai.max-review-parts", 32), config.getInt("security.ai.max-output-tokens", 4096),
                    reviewMode.equals("background"), config.getInt("security.ai.max-concurrent-reviews", 2));
            boolean discordEnabled = config.getBoolean("security.discord.enabled", false);
            var discord = new SecurityOptions.Discord(discordEnabled,
                    discordEnabled ? secret("security.discord.webhook",
                            config.getString("security.discord.webhook", "${TACHYON_SECURITY_DISCORD_WEBHOOK}"), environment) : "",
                    config.getBoolean("security.discord.include-source-snippets", true),
                    Duration.ofMillis(config.getLong("security.discord.timeout-ms", 10_000)), config.getInt("security.discord.max-retries", 2));
            Map<String, Capability> additional = new HashMap<>();
            ConfigurationSection natives = config.getConfigurationSection("security.native-capabilities");
            if (natives != null) for (var entry : natives.getValues(false).entrySet()) {
                try { additional.put(entry.getKey(), Capability.valueOf(String.valueOf(entry.getValue()).toUpperCase(Locale.ROOT))); }
                catch (IllegalArgumentException e) {
                    throw new InvalidSetting("security.native-capabilities has an unknown capability; use one of "
                            + Arrays.toString(Capability.values()));
                }
            }
            var hosts = new HashSet<String>();
            for (String host : config.getStringList("security.allowed-network-hosts")) {
                String normalized = host.toLowerCase(Locale.ROOT);
                if (normalized.isBlank() || normalized.contains("/") || normalized.contains("*") || normalized.contains("@"))
                    throw new InvalidSetting("security.allowed-network-hosts needs exact host names (no '/', '*' or '@')");
                hosts.add(normalized);
            }
            var ignored = new HashSet<String>();
            for (String rule : config.getStringList("security.ignored-rules")) ignored.add(rule.trim().toUpperCase(Locale.ROOT));
            return new SecurityOptions(config.getBoolean("security.enabled", true), ai, discord, hosts, additional,
                    config.getInt("security.max-source-nodes", 25_000), config.getInt("security.max-findings", 500),
                    config.getInt("security.max-pending-tasks", 1024), ignored);
        } catch (InvalidSetting e) {
            throw new IllegalArgumentException("Invalid security configuration: " + e.getMessage() + ". Values withheld.");
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new IllegalArgumentException("Invalid security configuration; check provider, HTTPS endpoints, environment secrets, thresholds and limits. Values withheld.");
        }
    }
    /** URI errors quote their input, and an endpoint may carry a secret. */
    private static URI endpoint(ConfigurationSection config) {
        try { return URI.create(config.getString("security.ai.endpoint", "")); }
        catch (IllegalArgumentException e) { throw new InvalidSetting("security.ai.endpoint is not a valid URL"); }
    }
    static String migrationNotice(ConfigurationSection config) {
        return config.getBoolean("security.ai.enabled", false) && config.isSet("security.ai.required")
                && !config.isSet("security.ai.failure-policy")
                ? "TachyonSecurity: legacy ai.required is replaced by ai.failure-policy (default: warn). "
                    + "AI outages no longer block scripts that pass deterministic checks. "
                    + "Set security.ai.failure-policy: keep-pending to require a successful AI review."
                : "";
    }
    /** A warning for a provider name that is not the built-in reviewer's: the reviewer is used anyway. */
    static String providerNotice(ConfigurationSection config) {
        String provider = config.getString("security.provider", "qwen");
        return PROVIDERS.contains(provider.toLowerCase(Locale.ROOT)) ? ""
                : "TachyonSecurity: security.provider names TachyonScript's built-in reviewer, not the AI service, and accepts "
                    + "qwen or openai-compatible; the built-in reviewer is used. The AI service and model are chosen by "
                    + "security.ai.endpoint and security.ai.model.";
    }
    private static String secret(String key, String value, Function<String, String> environment) {
        Matcher matcher = ENV.matcher(value);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String name = matcher.group(1);
            String expanded = environment.apply(name);
            if (expanded == null || expanded.isBlank()) {
                throw new InvalidSetting(key + (VARIABLE_NAME.matcher(name).matches()
                        ? " uses the environment variable " + name + ", which is not set on this server; set it, or write the value itself in config.yml"
                        : " uses ${...}, but no environment variable of that name is set; to write the value itself, remove ${ and }"));
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement(expanded));
        }
        matcher.appendTail(out);
        return out.toString();
    }
}
