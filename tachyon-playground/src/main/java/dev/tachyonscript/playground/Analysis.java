package dev.tachyonscript.playground;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What a server would say about a set of scripts. docs/playground.md describes the JSON.
 *
 * @param loads   whether the server activates every file
 * @param console the lines the server logs, without its final "Loaded ..." line
 */
record Analysis(String runtime, String profile, boolean loads, List<Problem> problems, List<Review> security,
                List<Map<String, Object>> scripts, List<Line> console) {

    /**
     * @param stage {@code compile}, or {@code load} for what the server finds after compiling, such as
     *              a script it refuses to activate (then there is no code and no span)
     */
    record Problem(String file, String stage, String severity, String code, String message, List<String> notes,
                   Map<String, Object> span, List<Map<String, Object>> labels) {
        Map<String, Object> toJson() {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("file", file);
            json.put("stage", stage);
            json.put("severity", severity);
            json.put("code", code);
            json.put("message", message);
            json.put("notes", notes);
            if (span != null) json.put("span", span);
            json.put("labels", labels);
            return json;
        }
    }

    record Review(String file, String decision, List<Map<String, Object>> findings) {
    }

    record Line(String level, String text) {
    }

    Map<String, Object> toJson() {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("runtime", runtime);
        json.put("profile", profile);
        json.put("loads", loads);
        json.put("problems", problems.stream().map(Problem::toJson).toList());
        json.put("security", security.stream().map(review -> Map.of("file", review.file(), "decision", review.decision(),
                "findings", review.findings())).toList());
        json.put("scripts", scripts);
        json.put("console", console.stream().map(line -> Map.of("level", line.level(), "text", line.text())).toList());
        return json;
    }
}
