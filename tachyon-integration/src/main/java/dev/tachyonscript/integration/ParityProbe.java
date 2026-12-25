package dev.tachyonscript.integration;

import dev.tachyonscript.api.TachyonVersion;
import dev.tachyonscript.api.registry.KeyTable;
import dev.tachyonscript.engine.LoadReport;
import dev.tachyonscript.engine.ScriptEngine;
import dev.tachyonscript.language.diagnostic.Diagnostic;
import dev.tachyonscript.security.SecurityJson;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.logging.Handler;
import java.util.logging.LogRecord;

/**
 * Records what a real server says, for tachyon-playground: the constants of its registries, or the
 * outcome of loading each script of a corpus the way {@code /tys reload} does. See parity.py.
 */
final class ParityProbe {
    static final String OUTPUT = "tachyon.integration.parity.output";
    private final JavaPlugin probe;
    private Plugin plugin;

    ParityProbe(JavaPlugin probe) {
        this.probe = probe;
    }

    void start() {
        Thread thread = new Thread(() -> {
            try {
                String cases = System.getProperty("tachyon.integration.parity.cases", "");
                ScriptEngine engine = awaitEngine();
                Map<String, Object> result = cases.isEmpty() ? profile(engine) : outcomes(Path.of(cases));
                Files.writeString(Path.of(System.getProperty(OUTPUT)), SecurityJson.write(result));
                probe.getLogger().info("PARITY_FINISHED");
            } catch (Exception | LinkageError error) {
                error.printStackTrace();
                probe.getLogger().severe("PARITY_FAILED " + error);
            }
            Bukkit.getGlobalRegionScheduler().run(probe, task -> Bukkit.shutdown());
        }, "tachyon-parity");
        thread.setDaemon(true);
        thread.start();
    }

    /** The engine once the plugin has finished its first load. */
    private ScriptEngine awaitEngine() throws ReflectiveOperationException, InterruptedException {
        plugin = Bukkit.getPluginManager().getPlugin("TachyonScript");
        Field engine = plugin.getClass().getDeclaredField("engine");
        Field lastReport = plugin.getClass().getDeclaredField("lastReport");
        engine.setAccessible(true);
        lastReport.setAccessible(true);
        for (int i = 0; i < 1200; i++) {
            if (lastReport.get(plugin) != null) return (ScriptEngine) engine.get(plugin);
            Thread.sleep(100);
        }
        throw new IllegalStateException("TachyonScript did not finish its first load");
    }

    private static Map<String, Object> server() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("runtime", TachyonVersion.RUNTIME);
        result.put("minecraft", Bukkit.getMinecraftVersion());
        result.put("build", Integer.getInteger("tachyon.integration.parity.build"));
        return result;
    }

    private static Map<String, Object> profile(ScriptEngine engine) {
        Map<String, Object> keys = new LinkedHashMap<>();
        for (var type : engine.registry().keyedTypes()) {
            KeyTable table = engine.registry().keys(type);
            Map<String, Object> constants = new LinkedHashMap<>();
            for (String name : table.names()) constants.put(name, table.key(name).orElseThrow());
            keys.put(type.name(), constants);
        }
        Map<String, Object> result = server();
        result.put("keys", keys);
        return result;
    }

    private Map<String, Object> outcomes(Path cases) throws Exception {
        List<Object> console = Collections.synchronizedList(new ArrayList<>());
        plugin.getLogger().addHandler(new Handler() {
            @Override public void publish(LogRecord record) {
                console.add(Map.of("level", record.getLevel().getName(), "text", record.getMessage()));
            }
            @Override public void flush() { }
            @Override public void close() { }
        });
        Method reload = plugin.getClass().getDeclaredMethod("reloadAsync", Set.class, Consumer.class);
        reload.setAccessible(true);
        Path scripts = plugin.getDataFolder().toPath().resolve("scripts");
        List<Object> outcomes = new ArrayList<>();
        for (Object value : SecurityJson.array(SecurityJson.parse(Files.readString(cases)))) {
            Map<String, Object> current = SecurityJson.object(value);
            clear(scripts);
            for (Object file : SecurityJson.array(current.get("files"))) {
                Path target = scripts.resolve(SecurityJson.string(SecurityJson.object(file), "path"));
                Files.createDirectories(target.getParent());
                Files.writeString(target, SecurityJson.string(SecurityJson.object(file), "text"));
            }
            console.clear();
            CompletableFuture<LoadReport> done = new CompletableFuture<>();
            Consumer<LoadReport> finish = done::complete;
            // The previous reload clears its flag just after handing over its report.
            while (!(boolean) reload.invoke(plugin, Set.of(), finish)) Thread.sleep(2);
            Map<String, Object> outcome = outcome(done.get(60, TimeUnit.SECONDS));
            outcome.put("id", SecurityJson.string(current, "id"));
            outcome.put("console", List.copyOf(console));
            outcomes.add(outcome);
        }
        Map<String, Object> result = server();
        result.put("cases", outcomes);
        return result;
    }

    private static Map<String, Object> outcome(LoadReport report) {
        Map<String, Object> outcome = new LinkedHashMap<>();
        outcome.put("loads", report.activated() && report.failed().isEmpty());
        outcome.put("diagnostics", report.diagnostics().stream().map(ParityProbe::diagnostic).toList());
        outcome.put("linkProblems", report.linkProblems());
        return outcome;
    }

    private static Map<String, Object> diagnostic(Diagnostic diagnostic) {
        return Map.of("file", diagnostic.file().path(), "code", diagnostic.code().id(), "severity", diagnostic.severity().name(),
                "start", diagnostic.span().start(), "end", diagnostic.span().end(),
                "message", diagnostic.message(), "notes", diagnostic.notes());
    }

    private static void clear(Path folder) throws IOException {
        try (var walk = Files.walk(folder)) {
            for (Path path : walk.sorted(Collections.reverseOrder()).toList()) {
                if (!path.equals(folder)) Files.delete(path);
            }
        }
    }
}
