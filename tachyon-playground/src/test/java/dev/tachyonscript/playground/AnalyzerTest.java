package dev.tachyonscript.playground;

import dev.tachyonscript.compiler.Compiler;
import dev.tachyonscript.language.diagnostic.DiagnosticRenderer;
import dev.tachyonscript.language.source.SourceFile;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AnalyzerTest {
    private static final Analyzer OLDER = new Analyzer(ServerProfile.load("paper-26.3"));
    private static final Analyzer NEWER = new Analyzer(ServerProfile.load("paper-26.4.1"));

    private static Analysis analyze(String text) {
        return OLDER.analyze(List.of(new SourceFile("a.tys", text)));
    }

    private static String onJoin(String statement) {
        return "event player.join {\n    " + statement + "\n}\n";
    }

    private static List<String> codes(Analysis analysis) {
        return analysis.problems().stream().map(Analysis.Problem::code).toList();
    }

    @Test
    void cleanScriptLoads() {
        Analysis analysis = analyze(onJoin("player.send(\"<green>Hi {player.name}\")"));
        assertTrue(analysis.loads());
        assertEquals(List.of(), analysis.problems());
        assertEquals(List.of(), analysis.console());
        Map<String, Object> script = analysis.scripts().getFirst();
        assertEquals("player.join", ((Map<?, ?>) ((List<?>) script.get("events")).getFirst()).get("name"));
        assertTrue(((List<?>) script.get("uses")).contains("CommandSender.send"));
    }

    @Test
    void unknownMemberMatchesServerText() {
        SourceFile file = new SourceFile("a.tys", onJoin("player.giev(1)"));
        Analysis analysis = OLDER.analyze(List.of(file));
        assertFalse(analysis.loads());
        assertEquals(List.of("TYS0201"), codes(analysis));
        var diagnostic = new Compiler(ServerProfile.load("paper-26.3").registry()).compile(List.of(file)).diagnostics().sorted().getFirst();
        List<Analysis.Line> expected = new DiagnosticRenderer(false, "scripts/").renderCompact(diagnostic).lines()
                .map(line -> new Analysis.Line("SEVERE", line)).toList();
        assertEquals(expected, analysis.console());
    }

    @Test
    void legacyColourCodesStopTheLoad() {
        Analysis analysis = analyze(onJoin("player.send(\"§aHi\")"));
        assertFalse(analysis.loads());
        Analysis.Problem problem = analysis.problems().getFirst();
        assertEquals("load", problem.stage());
        assertTrue(problem.message().startsWith("Cannot compile message template §aHi: Legacy formatting codes"), problem.message());
    }

    @Test
    void constantOfNewerServer() {
        var added = new HashSet<>(ServerProfile.load("paper-26.4.1").keys().get("Material").keySet());
        added.removeAll(ServerProfile.load("paper-26.3").keys().get("Material").keySet());
        var files = List.of(new SourceFile("a.tys", onJoin("log(\"{Material." + added.stream().sorted().findFirst().orElseThrow() + "}\")")));
        assertEquals(List.of("TYS0207"), codes(OLDER.analyze(files)));
        assertTrue(NEWER.analyze(files).loads());
    }

    @Test
    void typedTextInConsoleCommandIsBlocked() {
        Analysis analysis = analyze("event player.chat {\n    server.dispatch(\"say \" + message)\n}\n");
        assertFalse(analysis.loads());
        Analysis.Review review = analysis.security().getFirst();
        assertEquals("QUARANTINE", review.decision());
        assertTrue(review.findings().stream().anyMatch(finding -> finding.get("ruleId").equals("COMMAND_TAINT")), review.toString());
        assertTrue(analysis.console().contains(new Analysis.Line("SEVERE",
                "scripts/a.tys: Security denied activation; previous runtime revoked. Use /tys security incidents.")));
    }

    @Test
    void hintsAreNotShown() {
        String text = onJoin("log(\"{player.name}\")\n    let plain = \"<red>{player.name}\"\n    player.send(text.plain(plain))");
        assertTrue(analyze(text).problems().stream().allMatch(p -> p.severity().equals("ERROR") || p.severity().equals("WARNING")));
    }

    @Test
    void importedModules() {
        SourceFile library = new SourceFile("lib.tys", "module lib\nfunction greet(player: Player) {\n    player.send(\"Hi\")\n}\n");
        SourceFile main = new SourceFile("main.tys", "import lib\n" + onJoin("lib.greet(player)"));
        assertEquals(List.of(), OLDER.analyze(List.of(library, main)).problems());
        assertEquals("TYS0206", codes(OLDER.analyze(List.of(main))).getFirst());
    }

    @Test
    void positionsSurviveWindowsText() {
        String text = "\uFEFFevent player.join {\r\n\tlet chao = \"Xin chào\"\r\n\tplayer.send(\"{chao}\")\r\n\tplayer.giev(1)\r\n}\r\n";
        Analysis.Problem problem = analyze(text).problems().getFirst();
        assertEquals("TYS0201", problem.code());
        assertEquals("giev", text.substring((int) problem.span().get("startOffset"), (int) problem.span().get("endOffset")));
        assertEquals(4, problem.span().get("startLine"));
    }

    @Test
    void emptyAndCommentOnly() {
        assertTrue(analyze("").loads());
        assertTrue(analyze("// x").loads());
    }

    @Test
    void secretsAreRedactedLikeTheServer() {
        String token = "sk-" + "a1B2c3D4".repeat(5);
        Analysis analysis = analyze(onJoin("player.giev(\"" + token + "\")"));
        assertFalse(analysis.console().toString().contains(token), analysis.console().toString());
    }

    @Test
    void integrationsAreListed() {
        Analysis analysis = analyze(onJoin("log(\"{economy.balance(player)}\")"));
        assertEquals(List.of(List.of("Vault")), analysis.scripts().getFirst().get("plugins"), analysis.problems().toString());
    }
}
