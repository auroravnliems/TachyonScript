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

    @Test
    void aFunctionIsScannedOnceForEachKindOfArgument() {
        // Following every call on its own takes 2^24 scans of the last function.
        StringBuilder text = new StringBuilder("event player.chat { step0(message) }\n");
        for (int i = 0; i < 24; i++)
            text.append("function step%d(line: string) {\n    step%d(line)\n    step%d(line)\n}\n".formatted(i, i + 1, i + 1));
        text.append("function step24(line: string) { server.dispatch(line) }\n");
        assertOnlyFinding("COMMAND_TAINT", text.toString());
    }

    @Test
    void menusThatOpenEachOtherAreScannedCompletely() {
        StringBuilder text = new StringBuilder("event player.chat { menu0(player, message) }\n");
        for (int menu = 0; menu < 12; menu++) {
            text.append("function menu%d(who: Player, line: string) {\n    let menu = Menu(6, \"Menu\")\n".formatted(menu));
            for (int other = 0; other < 12; other++)
                text.append("    menu.set(%d, ItemStack(Material.STONE), click => { menu%d(click.player, line) })\n".formatted(other, other));
            text.append(menu == 11 ? "    server.dispatch(line)\n" : "").append("    menu.open(who)\n}\n");
        }
        assertOnlyFinding("COMMAND_TAINT", text.toString());
    }

    @Test
    void recursionReturnsWhatAnyOfItsPathsReturns() {
        assertEquals(SecurityDecision.QUARANTINE, SecurityAnalyzerTest.decide("""
                var saved = ""
                function first(n: int): string {
                    if n <= 0 { return saved }
                    return second(n - 1)
                }
                function second(n: int): string { return first(n) }
                event player.join {
                    log(first(player.level))
                    server.dispatch(second(player.level))
                }
                event player.chat { saved = message }
                """));
    }

    @Test
    void recursionThatBuildsTextComesToAnEnd() {
        assertEquals(SecurityDecision.ALLOW, SecurityAnalyzerTest.decide("""
                function pad(text: string, n: int): string {
                    if n <= 0 { return text }
                    return pad(text + ".", n - 1)
                }
                on load { log(pad("", 5)) }
                """));
    }

    @Test
    void aScanThatStoppedInsideASharedFunctionIsNotReused() {
        StringBuilder library = new StringBuilder("module shared\nfunction run(line: string) {\n    var value = \"\"\n");
        for (int i = 0; i < 1500; i++) library.append("    value = value + \"").append(i).append("\"\n");
        library.append("    log(value)\n    server.dispatch(line)\n}\n");
        SourceFile first = new SourceFile("a.tys", "import shared\nevent player.chat { shared.run(message) }\n");
        SourceFile second = new SourceFile("b.tys", "import shared\nevent player.chat { shared.run(message) }\n");
        var manifests = new SecurityAnalyzer(tinyBudget()).analyze(
                SecurityAnalyzerTest.compile(new SourceFile("shared.tys", library.toString()), first, second));
        manifests.forEach((path, manifest) -> assertEquals(SecurityDecision.QUARANTINE,
                SecurityPolicyEngine.decide(manifest.findings(), tinyBudget()), path));
    }

    private static void assertOnlyFinding(String rule, String text) {
        var manifest = SecurityAnalyzerTest.analyze(new SourceFile("script.tys", text));
        assertEquals(Set.of(rule), manifest.findings().stream().filter(f -> f.severity().compareTo(SecuritySeverity.LOW) >= 0)
                .map(SecurityFinding::ruleId).collect(java.util.stream.Collectors.toSet()));
    }
}
