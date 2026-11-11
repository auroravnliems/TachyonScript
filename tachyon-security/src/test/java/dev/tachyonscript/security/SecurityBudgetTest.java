package dev.tachyonscript.security;

import dev.tachyonscript.language.source.SourceFile;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A module that overruns an analysis budget is quarantined on its own instead of failing the whole batch. Before this, one large
 * script made {@code analyze} throw, the CLI ended with a stack trace and the plugin refused to activate EVERY script in the batch.
 * Fail closed per module: code after the stop point was never scanned, so padding a script must not become a pass.
 */
class SecurityBudgetTest {
    private static SecurityOptions tinyBudget() {
        var defaults = SecurityOptions.defaults();
        // 100 nodes = the smallest allowed budget (3 200 traversal steps per module).
        return new SecurityOptions(true, defaults.ai(), defaults.discord(), Set.of(), Map.of(), 100, 500);
    }

    private static SourceFile huge() {
        StringBuilder text = new StringBuilder("module huge\nfunction build(): string {\n    var value = \"\"\n");
        for (int i = 0; i < 1500; i++) text.append("    value = value + \"").append(i).append("\"\n");
        text.append("    return value\n}\n");
        return new SourceFile("huge.tys", text.toString());
    }

    @Test
    void overrunModuleIsReportedAndTheRestIsStillAnalysed() {
        SourceFile small = new SourceFile("small.tys", "event player.chat {\n    server.dispatch(\"say \" + message)\n}\n");
        var manifests = new SecurityAnalyzer(tinyBudget()).analyze(SecurityAnalyzerTest.compile(huge(), small));

        SecurityManifest big = manifests.get("huge.tys");
        assertNotNull(big, "the overrun module still gets a manifest");
        SecurityFinding incomplete = big.findings().stream().filter(f -> f.ruleId().equals("ANALYSIS_INCOMPLETE")).findFirst().orElseThrow();
        assertEquals(SecuritySeverity.CRITICAL, incomplete.severity());
        assertTrue(incomplete.concreteEvidence());
        assertEquals(SecurityDecision.QUARANTINE, SecurityPolicyEngine.decide(big.findings(), tinyBudget()),
                "unscanned code is held until an administrator approves the exact revision");

        SecurityManifest other = manifests.get("small.tys");
        assertNotNull(other);
        assertTrue(other.findings().stream().anyMatch(f -> f.category() == SecurityCategory.COMMAND_INJECTION),
                "the other module is analysed normally");
        assertTrue(other.findings().stream().noneMatch(f -> f.ruleId().equals("ANALYSIS_INCOMPLETE")));
    }

    @Test
    void administratorsCanNameTheRuleDeliberately() {
        var defaults = SecurityOptions.defaults();
        var options = new SecurityOptions(true, defaults.ai(), defaults.discord(), Set.of(), Map.of(), 100, 500, 1024,
                Set.of("ANALYSIS_INCOMPLETE"));
        var big = new SecurityAnalyzer(options).analyze(SecurityAnalyzerTest.compile(huge())).get("huge.tys");
        assertEquals(SecurityDecision.ALLOW, SecurityPolicyEngine.decide(big.findings(), options));
    }

    @Test
    void defaultBudgetDoesNotReportSmallScripts() {
        SourceFile small = new SourceFile("ok.tys", "event player.join {\n    player.send(\"hi\")\n}\n");
        var manifest = new SecurityAnalyzer(SecurityOptions.defaults()).analyze(SecurityAnalyzerTest.compile(small)).get("ok.tys");
        assertTrue(manifest.findings().stream().noneMatch(f -> f.ruleId().equals("ANALYSIS_INCOMPLETE")));
    }
}
