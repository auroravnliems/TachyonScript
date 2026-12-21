package dev.tachyonscript.tests;

import dev.tachyonscript.engine.EngineOptions;
import dev.tachyonscript.engine.Evaluator;
import dev.tachyonscript.engine.ScriptEngine;
import dev.tachyonscript.testkit.Fakes;
import dev.tachyonscript.testkit.InMemoryScripts;
import dev.tachyonscript.testkit.TestPlatform;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Lines typed with {@code /tys eval}. */
class EvaluatorTest {

    private TestPlatform platform;
    private ScriptEngine engine;
    private Fakes.Player steve;

    @BeforeEach
    void setUp() {
        platform = new TestPlatform();
        engine = platform.engine(EngineOptions.DEFAULT);
        steve = platform.join("Steve");
    }

    @AfterEach
    void tearDown() {
        engine.shutdown();
    }

    private Evaluator.Outcome run(String code) {
        Evaluator.Prepared prepared = engine.evaluator().prepare(code, true);
        assertTrue(prepared.ready(), () -> code + ": " + prepared.diagnostics() + prepared.problems());
        return engine.evaluator().run(prepared, steve);
    }

    @Test
    void showsValuesAndRunsStatements() {
        assertEquals(new Evaluator.Outcome(false, "int", "7"), run("1 + 2 * 3"));
        assertEquals(new Evaluator.Outcome(false, "string", "Steve"), run("player.name"));
        assertEquals(new Evaluator.Outcome(false, "Duration", "1m 30s"), run("90 seconds"));
        assertEquals(new Evaluator.Outcome(false, null, ""), run("player.send(\"hi\")"));
        assertEquals("hi", steve.messages().getLast());
        assertEquals(new Evaluator.Outcome(false, null, ""), run("for i in 1..3 { player.send(\"{i}\") }"));
        assertEquals("3", steve.messages().getLast());
    }

    @Test
    void usesTheFunctionsOfLoadedScripts() {
        InMemoryScripts scripts = new InMemoryScripts();
        scripts.put("bank.tys", """
                var total = 5
                function add(amount: int): int { total += amount; return total }
                """);
        assertTrue(engine.load(scripts).activated());
        assertEquals("8", run("bank.add(3)").value());
        assertEquals("8", run("bank.total").value());
    }

    @Test
    void reportsMistakesWithoutRunning() {
        Evaluator.Prepared unknown = engine.evaluator().prepare("player.nmae", true);
        assertFalse(unknown.ready());
        assertTrue(unknown.diagnostics().getFirst().message().contains("nmae"));
        Evaluator.Outcome failed = run("[1, 2][5]");
        assertTrue(failed.failed());
    }

    @Test
    void aNewLineStopsTheTimersOfTheLastOne() {
        run("after 1 second { player.send(\"first\") }");
        platform.scheduler().tick(20);
        assertEquals("first", steve.messages().getLast());
        run("every 1 second { player.send(\"tick\") }");
        run("player.send(\"next\")");
        platform.scheduler().tick(100);
        assertEquals("next", steve.messages().getLast());
    }

    @Test
    void theStaticSecurityRulesApply() {
        Evaluator.Prepared prepared = engine.evaluator().prepare("while true { }", true);
        assertFalse(prepared.ready());
        assertTrue(prepared.problems().getFirst().contains("LOOP_NO_EXIT"), prepared.problems()::toString);
    }
}
