package dev.tachyonscript.playground;

import dev.tachyonscript.api.registry.KeyTable;
import dev.tachyonscript.api.registry.SymbolRegistry;
import dev.tachyonscript.engine.addon.AddonAssembly;
import dev.tachyonscript.security.SecurityJson;
import dev.tachyonscript.stdlib.StandardLibrary;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What the compiler knows on one server version. The constants (Material.X, Sound.X, ...) come from
 * the registries of a running Paper server, recorded by tachyon-integration/parity.py.
 */
record ServerProfile(String id, String minecraft, int build, Map<String, Map<String, String>> keys) {
    static final List<String> IDS = List.of("paper-26.3", "paper-26.4.1");

    static ServerProfile load(String id) {
        if (!IDS.contains(id)) throw new IllegalArgumentException("Unknown server profile");
        Map<String, Object> json;
        try (var input = ServerProfile.class.getResourceAsStream("/profiles/" + id + ".json")) {
            json = SecurityJson.object(SecurityJson.parse(new String(input.readAllBytes(), StandardCharsets.UTF_8)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Map<String, Map<String, String>> keys = new LinkedHashMap<>();
        SecurityJson.object(json.get("keys")).forEach((type, constants) -> {
            Map<String, String> table = new LinkedHashMap<>();
            SecurityJson.object(constants).forEach((name, key) -> table.put(name, (String) key));
            keys.put(type, table);
        });
        return new ServerProfile(id, SecurityJson.string(json, "minecraft"), SecurityJson.integer(json, "build"), keys);
    }

    /** The registry TachyonPlugin builds on that server, without third-party addons. */
    SymbolRegistry registry() {
        return AddonAssembly.assemble(builder -> {
            StandardLibrary.register(builder);
            for (var type : StandardLibrary.registry().keyedTypes()) {
                builder.keys(type, KeyTable.of(keys.get(type.name())));
            }
        }, StandardLibrary.coreBindings(), List.of(), type -> false).registry();
    }
}
