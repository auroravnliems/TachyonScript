package dev.tachyonscript.playground;

import dev.tachyonscript.api.TachyonVersion;
import dev.tachyonscript.language.diagnostic.DiagnosticCode;
import dev.tachyonscript.language.source.SourceFile;
import dev.tachyonscript.security.SecurityJson;
import dev.tachyonscript.security.SecurityPolicyEngine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The analyzer against what real servers said about the same scripts, recorded by parity.py. */
class ParityTest {
    private static final Path FOLDER = Path.of("src/test/resources/parity");
    /** What differs between two loads of the same script on the same server. */
    private static final Pattern CHANGES = Pattern.compile("TS-SEC-\\d{8}-[0-9a-f]{32}|Timestamp: .*|diagnostic ID [0-9a-f]{8}");
    /** The server's last line, which the web page does not show. */
    private static final Pattern SUMMARY = Pattern.compile("(?s)(Loaded |Load cancelled: |Kept the previous working version of: ).*");
    private static final Pattern REFUSAL = Pattern.compile("(?s)(refused |SEVERE scripts/).*");
    private static final Set<DiagnosticCode> UNREACHABLE_CODES = Set.of(
            DiagnosticCode.CONSTANT_CONDITION, // nothing reports it
            DiagnosticCode.DEPRECATED, // nothing in the standard library is deprecated
            DiagnosticCode.SOURCE_TOO_LARGE, // sixteen times what the web accepts
            DiagnosticCode.MISSING_STANDARD_TYPE, DiagnosticCode.INTERNAL_ERROR);
    private static final Set<String> UNREACHABLE_RULES = Set.of(
            "SQL_TAINT", "TASK_INTERVAL", // the compiler refuses these scripts first
            "UNCLASSIFIED_IO", // only a function of an addon can need it
            "QWEN_SEMANTIC", "QWEN_UNGROUNDED"); // AI review, which the web does not have

    private static List<Map<String, Object>> cases(Map<String, Object> recording) {
        return SecurityJson.array(recording.get("cases")).stream().map(SecurityJson::object).toList();
    }

    private static Map<String, Object> recording(String profile) throws IOException {
        return SecurityJson.object(SecurityJson.parse(Files.readString(FOLDER.resolve(profile + ".json"))));
    }

    private static List<Map<String, Object>> corpus() throws IOException {
        return cases(Map.of("cases", SecurityJson.parse(Files.readString(FOLDER.resolve("cases.json")))));
    }

    private static Analysis analyze(Analyzer analyzer, Map<String, Object> script) {
        return analyzer.analyze(SecurityJson.array(script.get("files")).stream().map(SecurityJson::object)
                .map(file -> new SourceFile(SecurityJson.string(file, "path"), SecurityJson.string(file, "text"))).toList());
    }

    @ParameterizedTest
    @ValueSource(strings = {"paper-26.3", "paper-26.4.1"})
    void saysWhatTheServerSaid(String profile) throws Exception {
        Map<String, Object> recording = recording(profile);
        String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(FOLDER.resolve("cases.json"))));
        assertTrue(TachyonVersion.RUNTIME.equals(recording.get("runtime")) && sha.equals(recording.get("cases_sha256")),
                "Recorded with another TachyonScript or other scripts: run parity.py again (docs/playground.md).");
        ServerProfile server = ServerProfile.load(profile);
        assertEquals(server.build(), SecurityJson.integer(recording, "build"));
        Analyzer analyzer = new Analyzer(server);
        List<Map<String, Object>> corpus = corpus();
        List<Map<String, Object>> recorded = cases(recording);
        assertEquals(corpus.stream().map(c -> c.get("id")).toList(), recorded.stream().map(c -> c.get("id")).toList());
        List<String> differences = new ArrayList<>();
        for (int i = 0; i < corpus.size(); i++) {
            String expected = String.join("\n", sortRefusals(server(recorded.get(i))));
            String actual = String.join("\n", sortRefusals(web(analyze(analyzer, corpus.get(i)))));
            if (!expected.equals(actual)) differences.add(corpus.get(i).get("id") + "\n--- server\n" + expected + "\n--- web\n" + actual);
        }
        assertEquals(List.of(), differences, () -> differences.size() + " differ:\n" + String.join("\n\n", differences));
    }

    private static List<String> server(Map<String, Object> outcome) {
        List<String> lines = new ArrayList<>(List.of("loads " + outcome.get("loads")));
        for (Object value : SecurityJson.array(outcome.get("diagnostics"))) {
            Map<String, Object> diagnostic = SecurityJson.object(value);
            if (!Set.of("ERROR", "WARNING").contains(diagnostic.get("severity"))) continue;
            lines.add(diagnostic.get("file") + " " + diagnostic.get("severity") + " " + diagnostic.get("code") + " " + diagnostic.get("start") + "-"
                    + diagnostic.get("end"));
        }
        SecurityJson.object(outcome.get("linkProblems")).forEach((file, problems) ->
                SecurityJson.array(problems).forEach(problem -> lines.add("refused " + file + ": " + problem)));
        for (Object value : SecurityJson.array(outcome.get("console"))) {
            Map<String, Object> line = SecurityJson.object(value);
            if (!SUMMARY.matcher(SecurityJson.string(line, "text")).matches()) lines.add(line.get("level") + " " + stable(line.get("text")));
        }
        return lines;
    }

    private static List<String> web(Analysis analysis) {
        List<String> lines = new ArrayList<>(List.of("loads " + analysis.loads()));
        for (Analysis.Problem problem : analysis.problems()) {
            if (problem.stage().equals("load") && problem.severity().equals("WARNING")) continue; // the console has it
            lines.add(problem.stage().equals("load") ? "refused " + problem.file() + ": " + problem.message()
                    : problem.file() + " " + problem.severity() + " " + problem.code() + " " + problem.span().get("startOffset") + "-"
                    + problem.span().get("endOffset"));
        }
        analysis.console().forEach(line -> lines.add(line.level() + " " + stable(line.text())));
        return lines;
    }

    /** LoadReport keeps refused files in a Map.copyOf, whose order changes with every start of the JVM. */
    private static List<String> sortRefusals(List<String> lines) {
        List<String> refusals = lines.stream().filter(REFUSAL.asMatchPredicate()).sorted().toList();
        List<String> others = new ArrayList<>(lines.stream().filter(REFUSAL.asMatchPredicate().negate()).toList());
        others.addAll(refusals);
        return others;
    }

    private static String stable(Object text) {
        return CHANGES.matcher(text.toString()).replaceAll("*");
    }

    /** A new code or rule needs a script in parity/cases, or a reason above. */
    @Test
    void casesCoverEveryCodeAndRule() throws IOException {
        Set<String> missing = new TreeSet<>();
        for (DiagnosticCode code : DiagnosticCode.values()) if (!UNREACHABLE_CODES.contains(code)) missing.add(code.id());
        missing.addAll(SecurityPolicyEngine.STATIC_RULES);
        missing.removeAll(UNREACHABLE_RULES);
        for (Map<String, Object> outcome : cases(recording("paper-26.3"))) {
            SecurityJson.array(outcome.get("diagnostics")).forEach(d -> missing.remove(SecurityJson.string(SecurityJson.object(d), "code")));
        }
        Set<Object> rules = new HashSet<>();
        Analyzer analyzer = new Analyzer(ServerProfile.load("paper-26.3"));
        for (Map<String, Object> script : corpus()) {
            analyze(analyzer, script).security().forEach(review -> review.findings().forEach(finding -> rules.add(finding.get("ruleId"))));
        }
        missing.removeAll(rules);
        assertEquals(Set.of(), missing);
    }
}
