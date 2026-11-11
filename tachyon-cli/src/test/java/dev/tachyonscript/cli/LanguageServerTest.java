package dev.tachyonscript.cli;

import dev.tachyonscript.security.SecurityJson;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class LanguageServerTest {
    @TempDir
    Path directory;

    private final ByteArrayOutputStream wire = new ByteArrayOutputStream();
    private int nextId = 1;

    private void send(String method, Object params, boolean request) {
        Map<String, Object> message = new java.util.LinkedHashMap<>();
        message.put("jsonrpc", "2.0");
        if (request) message.put("id", nextId++);
        message.put("method", method);
        if (params != null) message.put("params", params);
        byte[] body = SecurityJson.write(message).getBytes(StandardCharsets.UTF_8);
        wire.writeBytes(("Content-Length: " + body.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        wire.writeBytes(body);
    }

    private static List<Map<String, Object>> messages(byte[] output) {
        List<Map<String, Object>> result = new ArrayList<>();
        String text = new String(output, StandardCharsets.UTF_8);
        int at = 0;
        while ((at = text.indexOf("Content-Length: ", at)) >= 0) {
            int end = text.indexOf("\r\n\r\n", at);
            int length = Integer.parseInt(text.substring(at + 16, end));
            byte[] rest = text.substring(end + 4).getBytes(StandardCharsets.UTF_8);
            String body = new String(rest, 0, length, StandardCharsets.UTF_8);
            result.add(SecurityJson.object(SecurityJson.parse(body)));
            at = end + 4 + body.length();
        }
        return result;
    }

    private static Map<String, Object> response(List<Map<String, Object>> messages, int id) {
        return messages.stream().filter(m -> m.get("id") instanceof Number n && n.intValue() == id).findFirst().orElseThrow();
    }

    @Test
    void diagnosesCompletesExplainsOutlinesAndFormats() throws IOException {
        Path script = directory.resolve("chat.tys");
        String text = "event player.chat {\n  server.dispatch(\"say \" + message)\n    player.sned(\"x\")\n}\n";
        Files.writeString(script, text);
        Files.writeString(directory.resolve("ok.tys"), "event player.join {\n    player.send(\"hi\")\n}\n");
        String uri = script.toUri().toString();

        send("initialize", Map.of("rootUri", directory.toUri().toString(), "capabilities", Map.of()), true);   // 1
        send("initialized", Map.of(), false);
        send("textDocument/didOpen", Map.of("textDocument", Map.of("uri", uri, "languageId", "tachyonscript", "version", 1, "text", text)), false);
        send("textDocument/completion", Map.of("textDocument", Map.of("uri", uri), "position", Map.of("line", 1, "character", 9)), true); // 2
        send("textDocument/hover", Map.of("textDocument", Map.of("uri", uri), "position", Map.of("line", 1, "character", 12)), true);     // 3
        send("textDocument/documentSymbol", Map.of("textDocument", Map.of("uri", uri)), true);                                            // 4
        send("textDocument/formatting", Map.of("textDocument", Map.of("uri", uri), "options", Map.of("tabSize", 4, "insertSpaces", true)), true); // 5
        send("shutdown", null, true);                                                                                                       // 6
        send("exit", null, false);

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        LanguageServer server = new LanguageServer(new ByteArrayInputStream(wire.toByteArray()), output);
        assertEquals(Cli.OK, server.run());
        server.check();
        List<Map<String, Object>> messages = messages(output.toByteArray());

        var capabilities = SecurityJson.object(SecurityJson.object(response(messages, 1).get("result")).get("capabilities"));
        assertEquals(Boolean.TRUE, capabilities.get("documentFormattingProvider"));

        List<Object> completion = SecurityJson.array(response(messages, 2).get("result"));
        assertTrue(completion.stream().anyMatch(i -> "dispatch".equals(SecurityJson.object(i).get("label"))), completion::toString);

        String hover = SecurityJson.object(SecurityJson.object(response(messages, 3).get("result")).get("contents")).get("value").toString();
        assertTrue(hover.contains("server.dispatch"), hover);

        List<Object> symbols = SecurityJson.array(response(messages, 4).get("result"));
        assertEquals("event player.chat", SecurityJson.object(symbols.getFirst()).get("name"));

        List<Object> edits = SecurityJson.array(response(messages, 5).get("result"));
        String formatted = SecurityJson.object(edits.getFirst()).get("newText").toString();
        assertEquals("event player.chat {\n    server.dispatch(\"say \" + message)\n    player.sned(\"x\")\n}\n", formatted);

        var published = messages.stream().filter(m -> "textDocument/publishDiagnostics".equals(m.get("method")))
                .map(m -> SecurityJson.object(m.get("params"))).filter(p -> uri.equals(p.get("uri"))).toList();
        assertFalse(published.isEmpty(), messages::toString);
        List<Object> diagnostics = SecurityJson.array(published.getLast().get("diagnostics"));
        assertTrue(diagnostics.stream().map(SecurityJson::object).anyMatch(d -> "tys".equals(d.get("source"))
                && d.get("message").toString().contains("sned")), diagnostics::toString);
        var security = diagnostics.stream().map(SecurityJson::object).filter(d -> "COMMAND_TAINT".equals(d.get("code"))).findFirst().orElseThrow();
        assertEquals("tys security", security.get("source"));
        assertEquals(2, ((Number) SecurityJson.object(SecurityJson.object(security.get("range")).get("start")).get("line")).intValue() + 1);
    }

    @Test
    void completesNamespaceMembersAfterADot() {
        assertEquals("server", LanguageServer.receiverBefore("    server.disp"));
        assertEquals("click.player", LanguageServer.receiverBefore("x = click.player."));
        assertNull(LanguageServer.receiverBefore("    server"));
    }
}
