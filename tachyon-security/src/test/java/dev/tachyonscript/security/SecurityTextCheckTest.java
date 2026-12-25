package dev.tachyonscript.security;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.regex.Pattern;

import static dev.tachyonscript.security.SecurityAnalyzerTest.decide;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Checks a script makes before it uses typed text, or before it lets a player go on. */
class SecurityTextCheckTest {
    @ParameterizedTest
    @ValueSource(strings = {
            "if !item.matches(\"[a-z0-9_]+\") { return }\nserver.dispatch(\"give {player.name} {item}\")",
            "if item.matches(\"^[a-z0-9_]\\{1,32}$\") && item.length > 2 { server.dispatch(\"give {player.name} {item}\") }",
            "if !item.matches(\"\\\\w+\") || item.length > 32 { return }\nserver.dispatch(\"give {player.name} {item.lower()}\")",
            "server.dispatch(\"give {player.name} \" + item.replaceAll(\"[^a-zA-Z0-9_]\", \"\"))",
            "let kinds: Map<string, string> = {}\nkinds[\"k\"] = item\nlet kind = kinds[\"k\"] ?? \"\"\nif kind.matches(\"[a-z]+\") { server.dispatch(\"give {player.name} {kind}\") }",
            "if item == \"dirt\" || item == \"stone\" { server.dispatch(\"give {player.name} {item}\") }",
            "if !(item in [\"dirt\", \"stone\"]) { return }\nserver.dispatch(\"give {player.name} {item}\")",
            "switch item { case \"dirt\", \"stone\" -> server.dispatch(\"give {player.name} {item}\") }",
            "if item.toInt() == null { return }\nserver.dispatch(\"give {player.name} dirt {item}\")",
            "if !plain(item) { return }\nserver.dispatch(\"give {player.name} {item}\")",
            "if tooLong(item) { return }\nserver.dispatch(\"give {player.name} {item}\")",
            "if !item.matches(\"\\\\w+\") { return }\nserver.dispatch((files.read(\"reward.txt\") ?? \"\").replace(\"\\{item}\", item))",
            "for part in item.split(\",\") {\nif !part.matches(\"[a-z]+\") { continue }\nserver.dispatch(\"give {player.name} {part}\")\n}"})
    void typedTextLimitedToOneWordCannotChangeTheCommand(String body) {
        assertEquals(SecurityDecision.ALLOW, decide("""
                function plain(text: string): bool {
                    let trimmed = text.trim()
                    return trimmed.matches("^[a-zA-Z0-9_]+$")
                }
                function tooLong(text: string): bool {
                    if !text.matches("[a-z]+") { return true }
                    return text.length > 16
                }
                @playerOnly
                command want(item: string) {
                """ + body + "\n}\n"), body);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            // The pattern still lets a player add words, or anything at all.
            "if item.matches(\"^[a-z0-9_ ]+$\") { server.dispatch(\"give {player.name} {item}\") }",
            "if item.matches(\"[a-z].*\") { server.dispatch(\"give {player.name} {item}\") }",
            "if item.matches(\"[^;]+\") { server.dispatch(\"give {player.name} {item}\") }",
            "if !item.matches(\"[a-z]+\") { server.dispatch(\"give {player.name} {item}\") }",
            // The word is the command itself, or decides who gets which rank.
            "if item.matches(\"[a-z]+\") { server.dispatch(item) }",
            "if item.matches(\"[a-z]+\") { server.dispatch(\"lp user {player.name} parent set {item}\") }",
            // What was checked is not what is used.
            "if item.matches(\"[a-z_]+\") { server.dispatch(\"give {player.name} \" + item.replace(\"_\", \" \")) }",
            "var kind = item\nif !kind.matches(\"[a-z]+\") { return }\nkind = item\nserver.dispatch(\"give {player.name} {kind}\")",
            "var kind = \"dirt\"\nfor i in 1..3 {\nserver.dispatch(\"give {player.name} {kind}\")\nif i == 2 { kind = item\ncontinue }\n}",
            "item.matches(\"[a-z]+\")\nserver.dispatch(\"give {player.name} {item}\")"})
    void otherChecksDoNotCount(String body) {
        assertEquals(SecurityDecision.QUARANTINE, decide("@playerOnly\ncommand want(item: string) {\n" + body + "\n}\n"), body);
    }

    @Test
    void onlyPatternsWithoutSpacesCount() {
        for (String word : new String[] {"[a-zA-Z0-9_]+", "^[a-z]{3,16}$", "\\w+", "(vip|mvp)", "[à-ỹ]+", "\\d{1,3}", "[a-z]+\\.[a-z]+", "[\\w.\\-]*", "[-a-z]+", "[a-z0-9-_]+", "[\\w-.]+", "[a-z_.-]+"}) {
            assertTrue(TextChecks.word(word), word);
            for (char c = 0; c < 128; c++)
                assertTrue(Character.isLetterOrDigit(c) || "_-.:+".indexOf(c) >= 0 || !Pattern.matches(word, String.valueOf(c)), word + " lets " + c + " through");
        }
        for (String free : new String[] {"[a-z ]+", ".*", "a.c", "[^ ]+", "\\W+", "\\D+", "[a-z\\s]+", "a b", "[a-z&&[^b]]+", "[a-z.-_]+", "[+-a]+", "\\x20", "[\t]", "", "\\"})
            assertFalse(TextChecks.word(free), free);
    }

    @Test
    void aPatternOfAnyLengthIsRead() {
        assertTrue(TextChecks.word("\\w".repeat(20_000)));
        assertFalse(TextChecks.word("[" + "\\w".repeat(20_000) + "!]"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "if !sender.op && !sender.hasPermission(\"a.b\") { return }",
            "let staff = sender.op || sender.hasPermission(\"a.b\")\nif !staff { return }",
            "if !isStaff(sender) { return }",
            "if !sender.hasPermission(\"a.b\") {\nsender.send(\"no\")\nreturn\n}"})
    void everyWayToTurnPlayersAwayIsAPermissionBoundary(String check) {
        String text = "function isStaff(who: CommandSender): bool { return who.op || who.hasPermission(\"a.b\") }\n"
                + "command run(line: string...) {\n" + check + "\nserver.dispatch(line)\n}\n";
        assertEquals(SecurityDecision.WARN, decide(text), text);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "if !sender.op || !sender.hasPermission(\"a.b\") { sender.send(\"hi\") }",
            "if sender.hasPermission(\"a.b\") { return }",
            "let staff = sender.op || line == \"please\"\nif !staff { return }",
            "if !isStaff(server.console) { return }"})
    void otherConditionsAreNot(String check) {
        String text = "function isStaff(who: CommandSender): bool { return who.op || who.hasPermission(\"a.b\") }\n"
                + "command run(line: string...) {\n" + check + "\nserver.dispatch(line)\n}\n";
        assertEquals(SecurityDecision.QUARANTINE, decide(text), text);
    }

    @Test
    void textStaffSavedIsNotTreatedAsTypedByAnyone() {
        String text = """
                var motd = ""
                %scommand setmotd(line: string...) { motd = line }
                event player.join { server.dispatch("say {motd}") }
                """;
        assertEquals(SecurityDecision.WARN, decide(text.formatted("@permission(\"motd.set\")\n")));
        assertEquals(SecurityDecision.QUARANTINE, decide(text.formatted("")));
    }

    @Test
    void aFunctionIsJudgedByWhoCallsIt() {
        String text = """
                function promote(who: Player) { server.dispatch("op {who.name}") }
                %scommand promote(who: Player) { promote(who) }
                """;
        assertFalse(decide(text.formatted("@permission(\"staff.promote\")\n")).deniesExecution());
        assertTrue(decide(text.formatted("")).deniesExecution());
    }

    @Test
    void textAssignedBeforeAnErrorIsSeenByTheCatchBlock() {
        assertEquals(SecurityDecision.QUARANTINE, decide("""
                event player.chat {
                    var line = "say hi"
                    try {
                        line = message
                        throw "stop"
                    } catch error {
                        server.dispatch(line)
                    }
                }
                """));
    }
}
