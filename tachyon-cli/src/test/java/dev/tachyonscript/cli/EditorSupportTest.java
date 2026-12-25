package dev.tachyonscript.cli;

import dev.tachyonscript.stdlib.StandardLibrary;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EditorSupportTest {
    private final EditorSupport editor = new EditorSupport(StandardLibrary.registry());

    private List<String> labels(String text) {
        return editor.completion(text, text.length()).stream().map(item -> (String) ((Map<?, ?>) item).get("label")).toList();
    }

    @Test
    void completesEventsAndMembers() {
        assertTrue(labels("event pl").contains("player.join"));
        assertTrue(labels("let x = 1\nserver.").contains("dispatch"));
        assertFalse(labels("server.").contains("event"));
    }

    @Test
    void describesTheNameUnderTheCursor() {
        String text = "event player.join {\n}\n";
        Map<String, Object> hover = editor.hover(text, text.indexOf("join") + 1);
        assertTrue(((Map<?, ?>) hover.get("contents")).get("value").toString().contains("**event player.join**"));
        assertEquals(Map.of("start", Map.of("line", 0, "character", 6), "end", Map.of("line", 0, "character", 17)), hover.get("range"));
    }

    @Test
    void edgesOfTheTextAreFine() {
        assertFalse(editor.completion("", 0).isEmpty());
        assertFalse(editor.completion("\n\n", 2).isEmpty());
        assertNull(editor.hover("", 0));
        assertNull(editor.hover("{ }", 3));
    }
}
