package dev.tachyonscript.playground;

import dev.tachyonscript.stdlib.StandardLibrary;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ServerProfileTest {
    @Test
    void loadsBothServers() {
        assertEquals(List.of("paper-26.3", "paper-26.4.1"), ServerProfile.IDS);
        for (String id : ServerProfile.IDS) {
            ServerProfile profile = ServerProfile.load(id);
            var registry = profile.registry();
            assertEquals(StandardLibrary.registry().keyedTypes(), registry.keyedTypes());
            for (var type : registry.keyedTypes()) {
                assertEquals(profile.keys().get(type.name()).keySet(), registry.keys(type).names(), type.name());
                assertFalse(registry.keys(type).names().isEmpty(), type.name());
            }
        }
    }

    @Test
    void newerServerHasConstantsTheOlderOneLacks() {
        var added = new HashSet<>(ServerProfile.load("paper-26.4.1").keys().get("Material").keySet());
        added.removeAll(ServerProfile.load("paper-26.3").keys().get("Material").keySet());
        assertFalse(added.isEmpty());
    }

    @Test
    void unknownProfileIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> ServerProfile.load("../paper-26.3"));
    }
}
