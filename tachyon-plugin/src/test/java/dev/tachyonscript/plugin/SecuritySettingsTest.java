package dev.tachyonscript.plugin;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SecuritySettingsTest {
    @Test void defaultsEnableDeterministicGateWithoutInventingAiCredentials() {
        var options = SecuritySettings.from(new YamlConfiguration(), ignored -> null);
        assertTrue(options.enabled()); assertFalse(options.ai().enabled()); assertFalse(options.discord().enabled());
        assertEquals(4096, options.ai().maxOutputTokens());
        assertFalse(options.ai().required());
    }
    @Test void legacyRequiredDoesNotTurnProviderOutagesIntoAServerWideStop() {
        var config = new YamlConfiguration();
        config.set("security.ai.required", true);
        assertFalse(SecuritySettings.from(config).ai().required());
        config.set("security.ai.failure-policy", "keep-pending");
        assertTrue(SecuritySettings.from(config).ai().required());
        config.set("security.ai.failure-policy", "warn");
        assertFalse(SecuritySettings.from(config).ai().required());
        config.set("security.ai.failure-policy", "typo");
        assertThrows(IllegalArgumentException.class, () -> SecuritySettings.from(config));
    }
    @Test void configuredProviderExpandsEnvironmentAndRedactsAllSecretBearingViews() {
        var config = new YamlConfiguration();
        config.set("security.ai.enabled", true); config.set("security.ai.endpoint", "https://provider.example/chat/completions");
        config.set("security.ai.model", "configured-model"); config.set("security.ai.api-key", "${QWEN_API_KEY}");
        config.set("security.ai.max-output-tokens", 2048);
        var options = SecuritySettings.from(config, name -> "fake-secret-KeyOnlyForTests");
        assertEquals("fake-secret-KeyOnlyForTests", options.ai().apiKey());
        assertEquals(2048, options.ai().maxOutputTokens());
        assertFalse(options.toString().contains("fake-secret-KeyOnlyForTests"));
        assertFalse(options.redactor().redact("fake-secret-KeyOnlyForTests").contains("fake-secret-KeyOnlyForTests"));
        assertThrows(IllegalArgumentException.class, () -> SecuritySettings.from(config, ignored -> null));
    }
    @Test void invalidProviderConfigurationFailsClosedWithoutEchoingSecretValues() {
        var config = new YamlConfiguration(); config.set("security.ai.enabled", true);
        config.set("security.ai.endpoint", "https://key-is-secret@provider.example/chat"); config.set("security.ai.api-key", "secret-key");
        config.set("security.ai.model", "configured-model");
        var exception = assertThrows(IllegalArgumentException.class, () -> SecuritySettings.from(config));
        assertFalse(exception.getMessage().contains("secret-key")); assertFalse(exception.getMessage().contains("key-is-secret"));
    }
    @Test void ignoredRulesAcceptRuleIdsAndCategoriesInAnyCase() {
        var config = new YamlConfiguration();
        assertTrue(SecuritySettings.from(config, ignored -> null).ignoredRules().isEmpty());
        config.set("security.ignored-rules", java.util.List.of("dynamic_command", " EVENT_SPAM "));
        assertEquals(java.util.Set.of("DYNAMIC_COMMAND", "EVENT_SPAM"), SecuritySettings.from(config, ignored -> null).ignoredRules());
        config.set("security.ignored-rules", java.util.List.of("NOT_A_RULE"));
        var error = assertThrows(IllegalArgumentException.class, () -> SecuritySettings.from(config, ignored -> null));
        assertTrue(error.getMessage().contains("security.ignored-rules"), error.getMessage());
    }
    @Test void reviewsRunInTheBackgroundUnlessBlockingIsChosen() {
        var config = new YamlConfiguration();
        var defaults = SecuritySettings.from(config, ignored -> null).ai();
        assertTrue(defaults.background()); assertEquals(2, defaults.maxConcurrentReviews());
        config.set("security.ai.review-mode", "blocking"); config.set("security.ai.max-concurrent-reviews", 4);
        var blocking = SecuritySettings.from(config, ignored -> null).ai();
        assertFalse(blocking.background()); assertEquals(4, blocking.maxConcurrentReviews());
        config.set("security.ai.max-concurrent-reviews", 9);
        assertThrows(IllegalArgumentException.class, () -> SecuritySettings.from(config, ignored -> null));
        config.set("security.ai.max-concurrent-reviews", 2); config.set("security.ai.review-mode", "eventually");
        assertThrows(IllegalArgumentException.class, () -> SecuritySettings.from(config, ignored -> null));
    }
    @Test void invalidCompletionBudgetsCannotBecomeProviderRequests() {
        var config = new YamlConfiguration();
        config.set("security.ai.max-output-tokens", 0);
        assertThrows(IllegalArgumentException.class, () -> SecuritySettings.from(config));
        config.set("security.ai.max-output-tokens", 65_537);
        assertThrows(IllegalArgumentException.class, () -> SecuritySettings.from(config));
    }
    private static YamlConfiguration groq() {
        var config = new YamlConfiguration();
        config.set("security.ai.enabled", true);
        config.set("security.ai.endpoint", "https://api.groq.com/openai/v1/chat/completions");
        config.set("security.ai.model", "openai/gpt-oss-120b"); config.set("security.ai.api-key", "gsk_SecretKeyOnlyForTests");
        return config;
    }
    /** A server stopped by "provider: gpt-oss": the provider names the built-in reviewer, not the AI service. */
    @Test void anotherProviderNameWarnsInsteadOfStoppingThePlugin() {
        var config = groq();
        config.set("security.provider", "gpt-oss");
        var options = SecuritySettings.from(config, ignored -> null);
        assertEquals("openai/gpt-oss-120b", options.ai().model());
        String notice = SecuritySettings.providerNotice(config);
        assertTrue(notice.contains("security.provider") && notice.contains("security.ai.model"), notice);
        for (String name : new String[] {"qwen", "openai-compatible", "OpenAI"}) {
            config.set("security.provider", name);
            assertEquals("", SecuritySettings.providerNotice(config), name);
        }
        assertEquals("", SecuritySettings.providerNotice(new YamlConfiguration()));
    }
    @Test void anInvalidSettingIsNamedButItsValueIsNot() {
        var config = groq();
        config.set("security.ai.max-request-bytes", 100);
        var tooSmall = assertThrows(IllegalArgumentException.class, () -> SecuritySettings.from(config, ignored -> null));
        assertTrue(tooSmall.getMessage().contains("security.ai.max-request-bytes must be between 1024 and 4194304"), tooSmall.getMessage());
        config.set("security.ai.max-request-bytes", 14_336);
        config.set("security.ai.endpoint", "http://api.groq.com/openai/v1/chat/completions");
        var plain = assertThrows(IllegalArgumentException.class, () -> SecuritySettings.from(config, ignored -> null));
        assertTrue(plain.getMessage().contains("security.ai.endpoint must be an https:// URL"), plain.getMessage());
        assertFalse(plain.getMessage().contains("groq"), plain.getMessage());
        config.set("security.ai.endpoint", "https://api.groq.com/a path with spaces");
        var malformed = assertThrows(IllegalArgumentException.class, () -> SecuritySettings.from(config, ignored -> null));
        assertTrue(malformed.getMessage().contains("security.ai.endpoint is not a valid URL"), malformed.getMessage());
        assertFalse(malformed.getMessage().contains("groq") || malformed.getMessage().contains("spaces"), malformed.getMessage());
        config.set("security.ai.endpoint", "https://api.groq.com/openai/v1/chat/completions");
        config.set("security.discord.enabled", true); config.set("security.discord.webhook", "https://discord.example/hook token");
        var webhook = assertThrows(IllegalArgumentException.class, () -> SecuritySettings.from(config, ignored -> null));
        assertTrue(webhook.getMessage().contains("security.discord.webhook is not a valid URL"), webhook.getMessage());
        assertFalse(webhook.getMessage().contains("token") || webhook.getMessage().contains("discord.example"), webhook.getMessage());
    }
    @Test void aMissingEnvironmentVariableIsNamedOnlyWhenItLooksLikeOne() {
        var config = groq();
        config.set("security.ai.api-key", "${GROQ_API_KEY}");
        var missing = assertThrows(IllegalArgumentException.class, () -> SecuritySettings.from(config, ignored -> null));
        assertTrue(missing.getMessage().contains("security.ai.api-key uses the environment variable GROQ_API_KEY"), missing.getMessage());
        // A key pasted inside ${ } by mistake must not be printed.
        config.set("security.ai.api-key", "${gsk_SecretKeyOnlyForTests}");
        var pasted = assertThrows(IllegalArgumentException.class, () -> SecuritySettings.from(config, ignored -> null));
        assertTrue(pasted.getMessage().contains("remove ${ and }"), pasted.getMessage());
        assertFalse(pasted.getMessage().contains("SecretKeyOnlyForTests"), pasted.getMessage());
    }
}
