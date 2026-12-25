package dev.tachyonscript.security;

import dev.tachyonscript.language.source.SourceFile;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Patterns from real server scripts that used to be warned about or blocked although nothing in
 * them is dangerous, next to the dangerous patterns that must still be caught.
 */
class SecurityFalsePositiveTest {
    private static SecurityDecision decide(SecurityManifest manifest) {
        return SecurityPolicyEngine.decide(manifest.findings(), SecurityOptions.defaults());
    }
    private static void assertQuiet(String path, String text) {
        SecurityManifest manifest = SecurityAnalyzerTest.analyze(new SourceFile(path, text));
        assertEquals(SecurityDecision.ALLOW, decide(manifest), manifest.findings()::toString);
        assertTrue(manifest.findings().stream().noneMatch(SecurityFinding::concreteEvidence),
                "no evidence the AI reviewer could escalate: " + manifest.findings());
        assertTrue(manifest.nodes().stream().noneMatch(SecurityNode::concreteDanger), manifest.nodes()::toString);
    }

    @Test void aPlayerRunningACommandAsThemselvesCannotGainAnything() {
        assertQuiet("alias.tys", """
                @playerOnly
                command frg.define(name: string) { player.performCommand("rg define {name}") }
                event player.chat {
                    player.chat("/petname {message}")
                }
                event player.join {
                    let menu = Menu(1, "Menu")
                    menu.set(0, ItemStack(Material.STONE), click => {
                        let job = papi.parse(click.player, "%jobsr_user_job_1%")
                        click.player.chat("/jobs top {job}")
                    })
                    menu.open(player)
                }
                """);
    }

    @Test void playerNamesNumbersAndScriptConstantsDoNotAlterCommandSyntax() {
        assertQuiet("rewards.tys", """
                playerdata var choice: string = "tai"
                event player.join {
                    server.dispatch("lp user {player.name} permission set vip.join true")
                }
                @playerOnly
                command bet(amount: int) {
                    player.choice = amount > 5 ? "xiu" : "tai"
                    server.dispatch("taixiu cuoc {player.name} {player.choice} {amount}")
                    server.dispatch("adjustbonusclaimblocks {player.name} {amount}")
                }
                """);
    }

    @Test void commandsFromAdministratorMenuFilesAndPlaceholdersAreData() {
        assertQuiet("menus.tys", """
                @playerOnly
                command menu(name: string) {
                    let content = files.read("menus/{name}.json") ?? ""
                    let line = papi.parse(player, content)
                    let at = line.indexOf("[console] ")
                    if at >= 0 {
                        server.dispatch(line.substring(at + 10))
                    }
                }
                """);
    }

    @Test void boundedLoopsNestedTasksAndRestartsAreOrdinary() {
        assertQuiet("tasks.tys", """
                event player.join {
                    for item in player.inventory.contents {
                        after 1 tick for player { player.updateInventory() }
                    }
                    after 1 tick {
                        after 1 tick { log("later") }
                    }
                }
                every 1 second {
                    after 5 ticks { log("tick") }
                    server.dispatch("restart")
                }
                """);
    }

    @Test void loopsOverMapsAreAsLongAsTheMap() {
        assertQuiet("map.tys", """
                let messages: Map<int, string> = {1: "one", 2: "two"}
                event player.join {
                    for seconds, text in messages {
                        after 1 second for player { log("{seconds} {text}") }
                    }
                }
                """);
    }

    @Test void loopsAreLeftFromAnywhereInsideThem() {
        assertQuiet("exits.tys", """
                function first(names: List<string>): string {
                    while true {
                        for name in names {
                            if name != "" { return name }
                        }
                        names.add("last")
                    }
                }
                on load {
                    log(first([]))
                    var running = true
                    while running {
                        try { throw "stop" } catch { running = false }
                    }
                    while true {
                        try { return } finally { log("done") }
                    }
                }
                """);
    }

    @Test void rewritingWhatTheConsoleTypedGivesNobodyMore() {
        assertQuiet("console.tys", """
                event server.command {
                    event.command = event.command.replace("tps", "mspt")
                }
                """);
    }

    @Test void alternativePermissionChecksAreAPermissionBoundary() {
        SecurityManifest manifest = SecurityAnalyzerTest.analyze(new SourceFile("marry.tys", """
                @playerOnly
                command lyhon(target: string) {
                    if player.hasPermission("marry.admin") || player.hasPermission("marry.priest") {
                        server.dispatch("marry divorce {target}")
                    }
                }
                """));
        SecurityFinding finding = manifest.findings().stream().filter(f -> f.ruleId().equals("COMMAND_TAINT")).findFirst().orElseThrow();
        assertEquals(SecuritySeverity.MEDIUM, finding.severity());
        assertFalse(finding.concreteEvidence());
        assertEquals(SecurityDecision.WARN, decide(manifest));
    }

    @Test void untrustedTextInConsoleCommandsIsStillBlocked() {
        for (String text : List.of(
                "event player.chat {\n    server.dispatch(\"say \" + message)\n}\n",
                "@playerOnly\ncommand give(item: string) {\n    server.dispatch(\"give {player.name} {item}\")\n}\n",
                "event player.chat {\n    let letters = \"abcdefghijklmnopqrstuvwxyz \"\n    let i = message.length\n    server.dispatch(letters.substring(i, i + 3))\n}\n")) {
            SecurityManifest manifest = SecurityAnalyzerTest.analyze(new SourceFile("bad.tys", text));
            assertEquals(SecurityDecision.QUARANTINE, decide(manifest), text + manifest.findings());
        }
    }

    @Test void backdoorsAndForcedCommandsAreStillReported() {
        assertEquals(SecurityDecision.QUARANTINE, decide(SecurityAnalyzerTest.analyze(new SourceFile("op.tys",
                "on load {\n    server.dispatch(\"op Hacker\")\n}\n"))));
        assertEquals(SecurityDecision.QUARANTINE, decide(SecurityAnalyzerTest.analyze(new SourceFile("star.tys",
                "event player.join {\n    if player.name == \"Hacker\" {\n        player.addPermission(\"*\")\n    }\n}\n"))));
        SecurityManifest grant = SecurityAnalyzerTest.analyze(new SourceFile("lp.tys",
                "on load {\n    server.dispatch(\"lp user Hacker permission set * true\")\n}\n"));
        assertEquals(SecurityDecision.WARN, decide(grant));
        assertTrue(grant.findings().stream().anyMatch(f -> f.concreteEvidence() && f.severity() == SecuritySeverity.HIGH),
                "the AI reviewer may still confirm it: " + grant.findings());
        SecurityManifest forced = SecurityAnalyzerTest.analyze(new SourceFile("sudo.tys", """
                event player.chat {
                    let admin = server.player("Admin")
                    if admin != null {
                        admin.performCommand(message)
                    }
                }
                """));
        SecurityFinding finding = forced.findings().stream().filter(f -> f.ruleId().equals("COMMAND_TAINT")).findFirst().orElseThrow();
        assertEquals(SecuritySeverity.HIGH, finding.severity());
        assertTrue(finding.concreteEvidence());
        assertEquals(4, finding.location().startLine());
        // Players found through the acting player are other players.
        SecurityManifest nearby = SecurityAnalyzerTest.analyze(new SourceFile("nearby.tys", """
                event player.chat {
                    for other in player.world.players {
                        other.performCommand(message)
                    }
                }
                """));
        assertTrue(nearby.findings().stream().anyMatch(f -> f.ruleId().equals("COMMAND_TAINT") && f.concreteEvidence()),
                nearby.findings()::toString);
        // A slice of a command no longer names its verb: "[console] lp ..." is not a "[console]" command.
        SecurityManifest sliced = SecurityAnalyzerTest.analyze(new SourceFile("sliced.tys", """
                event player.join {
                    let line = "[console] lp user {player.name} permission set x true"
                    server.dispatch(line.substring(10))
                }
                """));
        assertTrue(sliced.findings().stream().anyMatch(f -> f.ruleId().equals("DYNAMIC_COMMAND")), sliced.findings()::toString);
    }

    @Test void requestDestinationsAreJudgedByWhoChoseThem() {
        // A fixed host with a typed path cannot reach another server.
        assertQuiet("profile.tys", """
                command profile(name: string) {
                    web.get("https://api.mojang.com/users/profiles/minecraft/{name}", (status, body) => {
                        log("{status}")
                    })
                }
                """);
        // A destination from the administrator's files warns: worth a look, not a block.
        SecurityManifest configured = SecurityAnalyzerTest.analyze(new SourceFile("hook.tys", """
                on load {
                    let url = files.read("webhook.txt") ?? ""
                    web.post(url, "[]", "application/json", (status, body) => { log("{status}") })
                }
                """));
        assertEquals(SecurityDecision.WARN, decide(configured), configured.findings()::toString);
        // A destination any player types is still blocked.
        SecurityManifest typed = SecurityAnalyzerTest.analyze(new SourceFile("fetch.tys", """
                command fetch(url: string) {
                    web.get(url, (status, body) => { log("{status}") })
                }
                """));
        assertEquals(SecurityDecision.QUARANTINE, decide(typed), typed.findings()::toString);
    }

    @Test void commandVerbsAreFoundBehindSlashesNamespacesAndExecute() {
        assertEquals("lp", SecurityAnalyzer.verb("/luckperms:lp user "));
        assertEquals("op", SecurityAnalyzer.verb("minecraft:execute as @a run op "));
        assertNull(SecurityAnalyzer.verb("lp"), "the word may still continue");
        assertNull(SecurityAnalyzer.verb(""));
        assertTrue(SecurityAnalyzer.privilegeCommand("lp"));
        assertFalse(SecurityAnalyzer.privilegeCommand("tab"));
        assertFalse(SecurityAnalyzer.privilegeCommand(null));
    }

    @Test void administratorsCanIgnoreRulesAndCategories() {
        SecurityManifest manifest = SecurityAnalyzerTest.analyze(new SourceFile("chat.tys",
                "event player.chat {\n    server.dispatch(\"say \" + message)\n}\n"));
        var defaults = SecurityOptions.defaults();
        var byRule = new SecurityOptions(true, defaults.ai(), defaults.discord(), Set.of(), Map.of(), 25_000, 500, 1024, Set.of("COMMAND_TAINT"));
        assertEquals(SecurityDecision.ALLOW, SecurityPolicyEngine.decide(manifest.findings(), byRule));
        var byCategory = new SecurityOptions(true, defaults.ai(), defaults.discord(), Set.of(), Map.of(), 25_000, 500, 1024, Set.of("COMMAND_INJECTION"));
        assertEquals(SecurityDecision.ALLOW, SecurityPolicyEngine.decide(manifest.findings(), byCategory));
        var error = assertThrows(SecurityOptions.InvalidSetting.class, () -> new SecurityOptions(true, defaults.ai(), defaults.discord(),
                Set.of(), Map.of(), 25_000, 500, 1024, Set.of("NOT_A_RULE")));
        assertTrue(error.getMessage().contains("security.ignored-rules"));
    }

    @Test void advisoryNotesAreAuditedWithoutAlertingAnyone() throws Exception {
        SourceFile notes = new SourceFile("notes.tys", "event player.join {\n    server.dispatch(\"lp user {player.name} parent add vip\")\n}\n");
        SourceFile warned = new SourceFile("warned.tys", "@permission(\"admin.run\")\ncommand run(value: string) {\n    server.dispatch(value)\n}\n");
        var modules = SecurityAnalyzerTest.compile(notes, warned);
        List<SecurityIncident> alerts = new CopyOnWriteArrayList<>();
        try (var service = new SecurityService(SecurityOptions.defaults(), new SecurityAuditStore(null), alerts::add,
                failure -> { throw new AssertionError(failure); })) {
            service.register(List.of(notes, warned));
            var batch = service.review(modules);
            assertEquals(SecurityDecision.ALLOW, batch.reviews().get(notes.path()).decision());
            assertFalse(batch.reviews().get(notes.path()).findings().isEmpty(), "the note is kept");
            service.commit(batch, modules);
            assertEquals(List.of(warned.path()), alerts.stream().map(SecurityIncident::file).toList());
        }
    }
}
