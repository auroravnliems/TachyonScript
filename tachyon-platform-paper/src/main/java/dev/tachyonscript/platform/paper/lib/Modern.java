package dev.tachyonscript.platform.paper.lib;

import dev.tachyonscript.api.natives.ScriptError;
import net.kyori.adventure.key.Key;
import org.bukkit.Bukkit;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.Jukebox;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.loot.LootContext;

import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * API of Minecraft 26.4 and newer. TachyonScript is compiled against 26.3 and runs on both, so
 * these methods are looked up by name; on an older server the script gets an error saying so.
 */
public final class Modern {

    private Modern() {
    }

    private static Object call(String what, Class<?> owner, Object target, String method, Class<?>[] types, Object... arguments) {
        try {
            return owner.getMethod(method, types).invoke(target, arguments);
        } catch (NoSuchMethodException | IllegalAccessException absent) {
            throw missing(what);
        } catch (InvocationTargetException failed) {
            throw failed.getCause() instanceof RuntimeException error ? error : new IllegalStateException(failed.getCause());
        }
    }

    private static Object call(String what, Class<?> owner, Object target, String method) {
        return call(what, owner, target, method, new Class<?>[0]);
    }

    private static Class<?> type(String what, String name) {
        try {
            return Class.forName(name);
        } catch (ClassNotFoundException absent) {
            throw missing(what);
        }
    }

    private static ScriptError missing(String what) {
        return new ScriptError(what + " needs Minecraft 26.4 or newer; this server runs " + Bukkit.getMinecraftVersion() + ".");
    }

    // ------------------------------------------------------------------ mods of a client

    private static Object modList(Player player) {
        return call("The mod list of a player", Player.class, player, "getModList");
    }

    private static Class<?> modType(String name) {
        return type("The mod list of a player", "io.papermc.paper.mods." + name);
    }

    public static List<Object> mods(Player player) {
        List<Object> ids = new ArrayList<>();
        for (Object mod : (Collection<?>) call("", modType("ModList"), modList(player), "mods")) {
            ids.add(((Key) call("", modType("ClientMod"), mod, "key")).asString());
        }
        return ids;
    }

    /** What the client tells about one mod, for example its version; null if the client does not have it. */
    public static Map<Object, Object> mod(Player player, String id) {
        if (!Key.parseable(id)) {
            throw new ScriptError("'" + id + "' is not a mod id (expected a name like 'fabric:sodium').");
        }
        Object mod = call("", modType("ModList"), modList(player), "mod", new Class<?>[] {Key.class}, Key.key(id));
        if (mod == null) {
            return null;
        }
        Map<Object, Object> properties = new HashMap<>();
        Class<?> type = modType("ModProperty");
        for (Object property : (Collection<?>) call("", modType("ClientMod"), mod, "properties")) {
            properties.put(((Key) call("", type, property, "key")).asString(), call("", type, property, "value"));
        }
        return properties;
    }

    // ------------------------------------------------------------------ jukebox

    private static final String PLAYLIST_MODE = "The playlist mode of a jukebox";

    public static boolean playlistMode(Block block) {
        return block.getBlockData() instanceof Jukebox jukebox
                && (boolean) call(PLAYLIST_MODE, Jukebox.class, jukebox, "isPlaylistMode");
    }

    public static void playlistMode(Block block, boolean playlist) {
        if (!(block.getBlockData() instanceof Jukebox jukebox)) {
            throw new ScriptError("The block is " + block.getType().getKey().getKey() + ", not a jukebox.");
        }
        call(PLAYLIST_MODE, Jukebox.class, jukebox, "setPlaylistMode", new Class<?>[] {boolean.class}, playlist);
        block.setBlockData(jukebox);
    }

    // ------------------------------------------------------------------ loot conditions

    /** Sets a value the conditions of a loot table look at, by its name in {@code LootContextKeys}. */
    private static void with(LootContext.Builder context, String key, Object value) {
        String what = "Loot with a " + key.toLowerCase(Locale.ROOT);
        Class<?> keys = type(what, "io.papermc.paper.loot.LootContextKeys");
        try {
            call(what, LootContext.Builder.class, context, "with",
                    new Class<?>[] {type(what, "io.papermc.paper.loot.LootContextKey$Valued"), Object.class}, keys.getField(key).get(null), value);
        } catch (ReflectiveOperationException absent) {
            throw missing(what);
        }
    }

    static void tool(LootContext.Builder context, ItemStack tool) {
        with(context, "TOOL", tool);
    }
}
