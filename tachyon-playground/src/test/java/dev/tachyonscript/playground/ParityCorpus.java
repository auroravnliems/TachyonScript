package dev.tachyonscript.playground;

import dev.tachyonscript.security.SecurityJson;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Writes cases.json, the scripts that parity.py loads on real servers: the hand-written ones in
 * parity/cases (a folder of files is one case) and the examples of the documentation.
 */
final class ParityCorpus {
    /** The server would run it while recording. */
    private static final Pattern RUNS_AT_LOAD = Pattern.compile("(?m)^on load\\b");

    private ParityCorpus() {
    }

    /** Arguments: the repository, the wiki and the file to write. */
    public static void main(String[] args) throws IOException {
        Path repository = Path.of(args[0]);
        List<Map<String, Object>> cases = new ArrayList<>(handWritten(repository.resolve("tachyon-playground/src/test/resources/parity/cases")));
        int skipped = 0;
        for (Path root : List.of(repository.resolve("README.md"), repository.resolve("docs"), Path.of(args[1]))) {
            for (Path file : files(root, ".md")) {
                for (Map.Entry<Integer, String> example : examples(Files.readAllLines(file)).entrySet()) {
                    if (RUNS_AT_LOAD.matcher(example.getValue()).find()) {
                        skipped++;
                        continue;
                    }
                    String name = file.getFileName().toString().replace(".md", "") + "_" + example.getKey();
                    cases.add(Map.of("id", "docs/" + name, "files", List.of(Map.of("path", name + ".tys", "text", example.getValue()))));
                }
            }
        }
        // A server remembers a blocked or reported path, so a second case with it would be judged differently.
        Set<Object> paths = new HashSet<>();
        for (Map<String, Object> script : cases) {
            for (Object file : SecurityJson.array(script.get("files"))) {
                Object path = SecurityJson.object(file).get("path");
                if (!paths.add(path)) throw new IllegalStateException("Two cases have a file " + path);
            }
        }
        Files.writeString(Path.of(args[2]), cases.stream().map(SecurityJson::write).collect(Collectors.joining(",\n", "[\n", "\n]\n")));
        System.out.println(cases.size() + " cases; left out " + skipped + " examples with 'on load'");
    }

    private static List<Map<String, Object>> handWritten(Path root) throws IOException {
        Map<String, List<Object>> cases = new TreeMap<>();
        for (Path file : files(root, ".tys")) {
            Path relative = root.relativize(file);
            boolean several = relative.getNameCount() > 2;
            String id = several ? slashes(relative.subpath(0, 2)) : slashes(relative).replace(".tys", "");
            Path path = several ? relative.subpath(2, relative.getNameCount()) : relative.getFileName();
            cases.computeIfAbsent(id, ignored -> new ArrayList<>()).add(Map.of("path", slashes(path), "text", Files.readString(file)));
        }
        return cases.entrySet().stream().map(e -> Map.<String, Object>of("id", e.getKey(), "files", e.getValue())).toList();
    }

    private static List<Path> files(Path root, String extension) throws IOException {
        try (Stream<Path> walk = Files.walk(root)) {
            return walk.filter(path -> path.toString().endsWith(extension)).sorted().toList();
        }
    }

    /** The scripts between code fences, by line number; {@code tys-body} is the inside of a handler. */
    private static Map<Integer, String> examples(List<String> lines) {
        Map<Integer, String> examples = new TreeMap<>();
        for (int i = 0; i < lines.size(); i++) {
            String fence = lines.get(i).strip();
            if (!fence.equals("```tys") && !fence.equals("```tys-body")) continue;
            int start = i + 1;
            int end = start;
            while (end < lines.size() && !lines.get(end).strip().equals("```")) end++;
            String code = String.join("\n", lines.subList(start, end)).stripIndent() + "\n";
            examples.put(start + 1, fence.equals("```tys") ? code : "event player.join {\n" + code.indent(4) + "}\n");
            i = end;
        }
        return examples;
    }

    private static String slashes(Path path) {
        return path.toString().replace('\\', '/');
    }
}
