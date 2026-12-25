package dev.tachyonscript.security;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static dev.tachyonscript.security.SecurityAnalyzerTest.decide;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Text a player typed is still typed text after a list or a map has held it, whichever name the script reaches it by. */
class SecurityContainerTest {
    @ParameterizedTest
    @ValueSource(strings = {
            "let box: Map<string, string> = {}\nbox[\"c\"] = message\nserver.dispatch(box[\"c\"] ?? \"\")",
            "let box: Map<string, string> = {}\nbox.put(\"c\", message)\nserver.dispatch(box.getOrDefault(\"c\", \"\"))",
            "let box: Map<string, string> = {}\nbox.putIfAbsent(\"c\", message)\nserver.dispatch(box.remove(\"c\") ?? \"\")",
            "let box: Map<string, string> = {}\nbox.putAll({\"c\": message})\nserver.dispatch(box[\"c\"] ?? \"\")",
            "let box: Map<string, any?> = {}\nbox[\"c\"] = message\nserver.dispatch(json.asString(box[\"c\"]) ?? \"\")",
            "let list: List<string> = []\nlist.add(message)\nserver.dispatch(list[0])",
            "let list: List<string> = []\nlist.insert(0, message)\nserver.dispatch(list[0])",
            "let list: List<string> = []\nlist.addAll([message])\nserver.dispatch(list.join(\" \"))",
            "let list = [\"\"]\nlist[0] = message\nserver.dispatch(list.first() ?? \"\")"})
    void throughEveryOperationThatStoresIntoOne(String body) {
        assertBlocked("event player.chat {\n" + body + "\n}\n");
    }

    @Test
    void throughASecondNameForTheSameMap() {
        assertBlocked("""
                event player.chat {
                    let box: Map<string, string> = {}
                    let other = box
                    other["c"] = message
                    server.dispatch(box["c"] ?? "")
                }
                """);
    }

    @Test
    void throughAFunctionThatFillsTheMapItIsGiven() {
        assertBlocked("""
                function remember(box: Map<string, string>, text: string) {
                    box["c"] = text
                }
                event player.chat {
                    let box: Map<string, string> = {}
                    remember(box, message)
                    server.dispatch(box["c"] ?? "")
                }
                """);
    }

    @Test
    void throughALambdaThatFillsACapturedMap() {
        assertBlocked("""
                event player.chat {
                    let box: Map<string, string> = {}
                    ["c"].forEach(key => { box[key] = message })
                    server.dispatch(box["c"] ?? "")
                }
                """);
    }

    @Test
    void throughARecordOrAnotherContainerHoldingIt() {
        assertBlocked("""
                record Session(lines: List<string>)
                event player.chat {
                    let session = Session([])
                    session.lines.add(message)
                    server.dispatch(session.lines.join(" "))
                }
                """);
        assertBlocked("""
                event player.chat {
                    let sessions: Map<string, List<string>> = {}
                    let lines: List<string> = []
                    sessions["c"] = lines
                    lines.add(message)
                    for line in sessions["c"] ?? [] {
                        server.dispatch(line)
                    }
                }
                """);
    }

    @Test
    void throughTheKeysOfAMap() {
        assertBlocked("""
                event player.chat {
                    let seen: Map<string, bool> = {}
                    seen[message] = true
                    for text in seen.keys {
                        server.dispatch(text)
                    }
                }
                """);
        assertBlocked("""
                event player.chat {
                    let seen: Map<string, int> = {}
                    seen[message] += 1
                    for text, count in seen {
                        server.dispatch(text)
                    }
                }
                """);
    }

    @Test
    void throughListsAndMapsTheLibraryMade() {
        assertBlocked("""
                event player.chat {
                    let groups = ["say hi"].groupBy(line => line.length)
                    groups[6]?.add(message)
                    for size, lines in groups {
                        for line in lines { server.dispatch(line) }
                    }
                }
                """);
        assertBlocked("""
                event player.chat {
                    let data = json.parseMap(files.read("data.json") ?? "\\{}")
                    json.asMap(data["chat"])?.put("last", message)
                    server.dispatch(json.asString(json.asMap(data["chat"])?.get("last")) ?? "")
                }
                """);
    }

    @Test
    void acrossHandlersThroughGlobalsAndPlayerData() {
        assertBlocked("""
                var last: Map<string, string> = {}
                event player.chat { last[player.name] = message }
                event player.join { server.dispatch(last[player.name] ?? "") }
                """);
        assertBlocked("""
                playerdata var notes: Map<string, string> = {}
                event player.join { server.dispatch(player.notes["last"] ?? "") }
                event player.chat { player.notes["last"] = message }
                """);
    }

    @Test
    void aTypedKeyOnlyPicksAmongTheValuesTheScriptStored() {
        assertEquals(SecurityDecision.ALLOW, decide("""
                let menus: Map<string, string> = {"shop": "dm open shop", "kits": "dm open kits"}
                @playerOnly
                command menu(name: string) {
                    let line = menus[name]
                    if line != null {
                        server.dispatch("{line} {player.name}")
                    }
                }
                """));
        assertEquals(SecurityDecision.ALLOW, decide("""
                var cache: Map<string, string> = {}
                command run(name: string) {
                    if cache[name] == null {
                        cache[name] = files.read("commands/{name}.txt") ?? ""
                    }
                    server.dispatch(cache[name] ?? "")
                }
                """));
    }

    @Test
    void typedValuesDoNotSpreadToTheKeys() {
        assertEquals(SecurityDecision.ALLOW, decide("""
                var last: Map<string, string> = {}
                event player.chat { last[player.name] = message }
                every 1 hour {
                    for name, text in last {
                        server.dispatch("mail send {name} hello")
                    }
                    for name in last.keys {
                        server.dispatch("mail send {name} hello")
                    }
                }
                """));
    }

    @Test
    void callbacksOfListsReceiveWhatTheListHolds() {
        assertEquals(SecurityDecision.ALLOW, decide("""
                on load {
                    ["world", "world_nether"].forEach(name => { server.dispatch("mv load {name}") })
                }
                """));
        assertBlocked("""
                event player.chat {
                    message.split(";").forEach(line => { server.dispatch(line) })
                }
                """);
        assertBlocked("""
                function run(line: string) { server.dispatch(line) }
                event player.chat {
                    message.split(";").forEach(run)
                }
                """);
    }

    private static void assertBlocked(String text) {
        assertEquals(SecurityDecision.QUARANTINE, decide(text), text);
    }
}
