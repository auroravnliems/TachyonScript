package dev.tachyonscript.language.format;

import dev.tachyonscript.language.source.SourceFile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FormatterTest {
    private static String format(String text) {
        return Formatter.format(new SourceFile("test.tys", text));
    }

    @Test
    void indentsByNestingOnceForEachLineThatOpensBrackets() {
        String input = """
                event player.join {
                let menu = Menu(1, "Menu")
                        menu.set(0, ItemStack(Material.STONE), click => {
                if click.player.op { return }
                  click.player.send("hi {click.player.name}")
                })
                  let list = [
                1,
                      2
                ]
                }
                """;
        String expected = """
                event player.join {
                    let menu = Menu(1, "Menu")
                    menu.set(0, ItemStack(Material.STONE), click => {
                        if click.player.op { return }
                        click.player.send("hi {click.player.name}")
                    })
                    let list = [
                        1,
                        2
                    ]
                }
                """;
        assertEquals(expected, format(input));
        assertEquals(expected, format(expected), "formatting is stable");
    }

    @Test
    void cleansWhitespaceAndKeepsLineEndingsCommentsAndText() {
        String input = "\r\n\r\n// note   \r\nevent player.join {\t\r\n\r\n\r\n\r\n\tplayer.send(\"a  {player.name}  b\")   \r\n  /* keep\r\n      this   \r\n  */\r\n}";
        String expected = "// note\r\nevent player.join {\r\n\r\n    player.send(\"a  {player.name}  b\")\r\n    /* keep\r\n      this   \r\n  */\r\n}\r\n";
        assertEquals(expected, format(input));
    }

    @Test
    void continuationLinesGetOneMoreLevel() {
        assertEquals("function f(): bool {\n    return true\n        && false\n}\n",
                format("function f(): bool {\nreturn true\n&& false\n}\n"));
    }

    @Test
    void textThatDoesNotLexIsLeftAlone() {
        String broken = "event player.join {\n  player.send(\"unterminated)\n}\n";
        assertEquals(broken, format(broken));
        assertEquals("", format("\n\n"));
    }
}
