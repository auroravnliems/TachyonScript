package dev.tachyonscript.cli;

import dev.tachyonscript.stdlib.StandardLibrary;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class CliTest {

    @TempDir
    Path directory;

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    private int run(String... args) {
        Cli cli = new Cli(new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8), false);
        return cli.run(args);
    }

    private String out() {
        return out.toString(StandardCharsets.UTF_8);
    }

    private String err() {
        return err.toString(StandardCharsets.UTF_8);
    }

    private Path script(String name, String content) throws IOException {
        Path file = directory.resolve(name);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
        return file;
    }

    @Test
    void checksAValidScript() throws IOException {
        Path file = script("join.tys", "event player.join {\n    player.send(\"Hello {player.name}!\")\n}\n");
        assertEquals(Cli.OK, run("check", file.toString()));
        assertTrue(out().contains("Checked 1 file: 0 errors, 0 warnings"), out());
    }

    @Test
    void checksMinecraft263KeysWithoutAServer() throws IOException {
        Path file = script("keys.tys", """
                function block(): Material { return Material.BLACK_CONCRETE_SLAB }
                function entity(): EntityType { return EntityType.CUSHION }
                function sound(): Sound { return Sound.BLOCK_CINNABAR_BREAK }
                function particle(): Particle { return Particle.GEYSER }
                function biome(): Biome { return Biome.DAPPLED_FOREST }
                function attribute(): Attribute { return Attribute.AIR_DRAG_MODIFIER }
                function statistic(): Statistic { return Statistic.SLEEP_IN_STRAW_BED }
                """);
        assertEquals(Cli.OK, run("check", file.toString()), this::out);
    }

    @Test
    void securityShowsWhatWouldBeBlockedAndWhy() throws IOException {
        script("scripts/alias.tys", "@playerOnly\ncommand frg.define(name: string) { player.performCommand(\"rg define {name}\") }\n");
        script("scripts/reward.tys", "event player.join {\n    server.dispatch(\"lp user {player.name} parent add vip\")\n}\n");
        Path folder = directory.resolve("scripts");
        assertEquals(Cli.OK, run("security", folder.toString()));
        assertTrue(out().contains("Security: 2 files, 0 blocked, 0 with warnings, 1 advisory note (--notes lists them)"), out());
        assertFalse(out().contains("alias.tys"), out());

        script("scripts/chat.tys", "event player.chat {\n    server.dispatch(\"say \" + message)\n}\n");
        out.reset();
        assertEquals(Cli.BLOCKED, run("security", folder.toString(), "--notes"));
        String output = out();
        assertTrue(output.contains("BLOCKED  " + folder.toString().replace('\\', '/') + "/chat.tys"), output);
        assertTrue(output.contains("2:5 CRITICAL COMMAND_TAINT"), output);
        assertTrue(output.contains("from: message"), output);
        assertTrue(output.contains("NOTES  "), output);

        out.reset();
        assertEquals(Cli.OK, run("security", folder.toString(), "--ignore=command_taint"));
        assertEquals(Cli.USAGE, run("security", folder.toString(), "--ignore=NOPE"));
        assertTrue(err().contains("--ignore"), err());
    }

    @Test
    void reportsErrorsWithLocationsAndSuggestions() throws IOException {
        Path file = script("shop.tys", "event player.join {\n    player.sned(\"hi\")\n}\n");
        assertEquals(Cli.COMPILE_ERRORS, run("check", file.toString()));
        String output = out();
        assertTrue(output.contains("shop.tys:2:12"), output);
        assertTrue(output.contains("sned"), output);
        assertTrue(output.contains("Did you mean"), output);
        assertTrue(output.contains("1 error"), output);
    }

    @Test
    void checksADirectoryLikeThePlugin() throws IOException {
        script("a.tys", "event player.join {\n    player.send(\"a\")\n}\n");
        script("sub/b.tys", "event player.quit {\n    player.send(\"b\")\n}\n");
        script("-disabled/c.tys", "this is not valid\n");
        script("-off.tys", "neither is this\n");
        assertEquals(Cli.OK, run("check", directory.toString()));
        assertTrue(out().contains("Checked 2 files: 0 errors"), out());
    }

    @Test
    void aFileIsCheckedOnItsOwnAndSaysSoWhenAnImportIsMissing() throws IOException {
        script("bank.tys", "module bank\n\nfunction balance(): int {\n    return 5\n}\n");
        Path shop = script("shop.tys", "import bank\n\nevent player.join {\n    player.send(\"{bank.balance()}\")\n}\n");
        assertEquals(Cli.COMPILE_ERRORS, run("check", shop.toString()));
        assertTrue(out().contains("[TYS0206]"), out());
        assertTrue(out().contains("was checked on its own"), out());
        assertFalse(out().contains("Did you mean"), "a script is never suggested as its own import: " + out());
        out.reset();
        assertEquals(Cli.OK, run("check", directory.toString()));
        assertTrue(out().contains("Checked 2 files: 0 errors"), out());
    }

    @Test
    void dumpsEveryStage() throws IOException {
        Path file = script("join.tys", "event player.join {\n    player.send(\"Hello {player.name}!\")\n}\n");
        assertEquals(Cli.OK, run("dump", "tokens", file.toString()));
        assertTrue(out().contains("IDENTIFIER") || out().contains("EVENT"), out());
        out.reset();
        assertEquals(Cli.OK, run("dump", "ast", file.toString()));
        assertTrue(out().contains("player.join"), out());
        out.reset();
        assertEquals(Cli.OK, run("dump", "bound", file.toString()));
        assertFalse(out().isBlank());
        out.reset();
        assertEquals(Cli.OK, run("dump", "ir", file.toString()));
        assertTrue(out().contains("CommandSender.send(Component)"), out());
        out.reset();
        assertEquals(Cli.OK, run("dump", "code", file.toString()));
        assertTrue(out().contains("CALL_NATIVE_V"), out());
        assertTrue(out().contains("RET_V"), out());
    }

    @Test
    void optimizerOptionsAndVerifiedPassDumpsReflectTheActualPipeline() throws IOException {
        Path file = script("fold.tys", "function run(): int { var a = 10; var b = 20; return a + b }\n");
        assertEquals(Cli.OK, run("dump", "ir", file.toString()));
        assertFalse(out().contains("add_i32"), out());
        String optimized = out();
        out.reset();
        assertEquals(Cli.OK, run("dump", "ir", file.toString(), "--no-optimize"));
        assertTrue(out().contains("add_i32"), out());
        out.reset();
        assertEquals(Cli.OK, run("dump", "--disable-pass=constant-propagation", "ir", file.toString()));
        assertTrue(out().contains("add_i32"), out());
        out.reset();
        assertEquals(Cli.OK, run("dump", "passes", file.toString(), "--disable-pass=dead-code"));
        assertTrue(out().contains("=== input ==="), out());
        assertTrue(out().contains("=== constant-propagation ==="), out());
        assertFalse(out().contains("=== dead-code ==="), out());
        out.reset();
        assertEquals(Cli.OK, run("dump", "ir", file.toString()));
        assertEquals(optimized, out(), "flags are local to each invocation");
        out.reset();
        assertEquals(Cli.OK, run("check", file.toString(), "--no-optimize", "--disable-pass=dead-code"));
        assertTrue(out().contains("0 errors"), out());
        assertEquals(Cli.USAGE, run("check", file.toString(), "--disable-pass=typo"));
        assertTrue(err().contains("Unknown optimization pass: typo"), err());
        assertEquals(Cli.USAGE, run("dump", "ir", file.toString(), "--typo"));
    }

    @Test
    void bytecodeDumpShowsTheGeneratedClassOfEveryFunction() throws IOException {
        Path file = script("loop.tys", """
                function total(n: int): int {
                    var sum = 0
                    for i in 0..<n { sum += i * 2 }
                    return sum
                }
                event player.join { log("joined") }
                """);
        assertEquals(Cli.OK, run("dump", "bytecode", file.toString()));
        String text = out();
        assertTrue(text.contains("=== function total [total(int)]:"), text);
        assertTrue(text.contains("bytes of JVM code"), text);
        assertTrue(text.contains("implements dev/tachyonscript/runtime/interpreter/BytecodeBody"), text);
        assertTrue(text.contains("LINENUMBER 3"), "source lines are kept: " + text);
        assertTrue(text.contains("IMUL"), "arithmetic is JVM code, not an interpreter call: " + text);
        assertFalse(text.contains("over the JIT limit"), text);
    }

    @Test
    void dumpOfABrokenScriptPrintsDiagnostics() throws IOException {
        Path file = script("broken.tys", "event player.join {\n    player.send(1 +)\n}\n");
        assertEquals(Cli.COMPILE_ERRORS, run("dump", "ir", file.toString()));
        assertTrue(err().contains("ERROR"), err());
    }

    @Test
    void referenceDocumentationIsUpToDate() throws IOException {
        String generated = ReferenceGenerator.generate(StandardLibrary.registry());
        assertEquals(Cli.OK, run("docs"));
        assertEquals(generated, out());
        Path reference = Path.of("../docs/language/reference.md");
        assumeTrue(Files.exists(reference), "no docs/ here; the GitHub repository has only the wiki");
        // Git may check the file out with CRLF line endings on Windows; the content is what matters.
        assertEquals(generated, Files.readString(reference).replace("\r\n", "\n"),
                "docs/language/reference.md is out of date; regenerate it with "
                        + "./gradlew -q :tachyon-cli:run --args=docs > docs/language/reference.md");
    }

    @Test
    void wikiReferenceIsUpToDate() throws IOException {
        Path wiki = Path.of(System.getProperty("tachyon.wiki", "../wiki"));
        assumeTrue(Files.isDirectory(wiki), "no wiki checkout at " + wiki + " (set -Ptachyon.wiki=<folder>)");
        Path reference = wiki.resolve("API-Reference.md");
        String generated = ReferenceGenerator.generate(StandardLibrary.registry(), ReferenceGenerator.Target.WIKI);
        assertEquals(generated, Files.readString(reference).replace("\r\n", "\n"),
                "wiki/API-Reference.md is out of date; regenerate it with "
                        + "./gradlew -q :tachyon-cli:run --args=\"docs --wiki\" > wiki/API-Reference.md");
        assertEquals(Cli.OK, run("docs", "--wiki"));
        assertEquals(generated, out());
        assertEquals(Cli.USAGE, run("docs", "--html"));
    }

    @Test
    void rejectsBadUsage() {
        assertEquals(Cli.USAGE, run());
        assertEquals(Cli.USAGE, run("frobnicate"));
        assertEquals(Cli.USAGE, run("check"));
        assertEquals(Cli.USAGE, run("check", directory.resolve("missing.tys").toString()));
        assertTrue(err().contains("No such file"), err());
        assertEquals(Cli.USAGE, run("dump", "ir"));
        assertEquals(Cli.OK, run("version"));
        assertTrue(out().startsWith("tys "), out());
    }
}
