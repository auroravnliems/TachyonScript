package dev.tachyonscript.platform.paper.lib;

import dev.tachyonscript.api.natives.ScriptError;
import dev.tachyonscript.platform.paper.integration.Integrations;
import dev.tachyonscript.platform.paper.integration.content.ContentProvider;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * {@code content.*}: custom items, blocks, furniture and glyphs of whichever content plugins
 * are installed. Ids are {@code provider:id} ({@code nexo:ruby}, {@code itemsadder:shop:ruby})
 * or bare ({@code ruby}: the first provider, in the configured order, that knows it).
 *
 * <p>Reads are neutral without a provider (null, false, empty); actions on an id whose
 * provider is not installed are errors naming the plugin.
 */
public final class Content {

    /** Short names accepted as prefixes, and the plugin each provider needs (for messages). */
    private static final Map<String, String> ALIASES = Map.of("ia", "itemsadder", "mm", "mythic");
    private static final Map<String, String> PLUGINS = Map.of("nexo", "Nexo", "oraxen", "Oraxen",
            "itemsadder", "ItemsAdder", "mythic", "MythicMobs");

    /** An id split into its provider (null for a bare id) and the provider's own id. */
    record Ref(String provider, String local) {
    }

    private Content() {
    }

    static Ref parse(String id) {
        int colon = id.indexOf(':');
        if (colon > 0) {
            String prefix = id.substring(0, colon).toLowerCase(Locale.ROOT);
            prefix = ALIASES.getOrDefault(prefix, prefix);
            if (PLUGINS.containsKey(prefix)) {
                return new Ref(prefix, id.substring(colon + 1));
            }
        }
        return new Ref(null, id);
    }

    private static List<ContentProvider> providers() {
        Integrations integrations = Integrations.current();
        return integrations == null ? List.of() : integrations.providers();
    }

    private static ContentProvider installed(String name) {
        for (ContentProvider provider : providers()) {
            if (provider.name().equals(name)) {
                return provider;
            }
        }
        return null;
    }

    /** The providers to try for an id: the named one, or all in order for a bare id. */
    private static List<ContentProvider> candidates(Ref ref) {
        if (ref.provider() == null) {
            return providers();
        }
        ContentProvider provider = installed(ref.provider());
        return provider == null ? List.of() : List.of(provider);
    }

    /** Like {@link #candidates} but an error when the id names a provider that is not installed. */
    private static List<ContentProvider> required(Ref ref, String action) {
        if (ref.provider() != null && installed(ref.provider()) == null) {
            throw new ScriptError("Cannot " + action + " '" + ref.provider() + ":" + ref.local() + "': "
                    + PLUGINS.get(ref.provider()) + " is not installed.");
        }
        if (ref.provider() == null && providers().isEmpty()) {
            throw new ScriptError("Cannot " + action + " '" + ref.local() + "': no content plugin (Nexo, Oraxen,"
                    + " ItemsAdder, MythicMobs) is installed.");
        }
        return candidates(ref);
    }

    private static String qualified(ContentProvider provider, String local) {
        return local == null ? null : provider.name() + ":" + local;
    }

    // ------------------------------------------------------------------ providers

    public static boolean available() {
        return !providers().isEmpty();
    }

    public static List<Object> providerNames() {
        List<Object> names = new ArrayList<>();
        for (ContentProvider provider : providers()) {
            names.add(provider.name());
        }
        return names;
    }

    /** Whether every installed provider has loaded its items. */
    public static boolean ready() {
        for (ContentProvider provider : providers()) {
            if (!provider.ready()) {
                return false;
            }
        }
        return true;
    }

    public static boolean isInstalled(String provider) {
        String name = provider.toLowerCase(Locale.ROOT);
        return installed(ALIASES.getOrDefault(name, name)) != null;
    }

    // ------------------------------------------------------------------ items

    public static ItemStack item(String id, int amount) {
        if (amount < 1 || amount > 99) {
            throw new ScriptError("An item amount must be between 1 and 99, not " + amount + ".");
        }
        Ref ref = parse(id);
        for (ContentProvider provider : candidates(ref)) {
            ItemStack item = provider.item(ref.local(), amount);
            if (item != null) {
                return item;
            }
        }
        return null;
    }

    public static boolean exists(String id) {
        Ref ref = parse(id);
        for (ContentProvider provider : candidates(ref)) {
            if (provider.exists(ref.local())) {
                return true;
            }
        }
        return false;
    }

    /** Every qualified id of one provider (empty if it is not installed), or of all providers for "". */
    public static List<Object> ids(String provider) {
        List<Object> ids = new ArrayList<>();
        String name = provider.toLowerCase(Locale.ROOT);
        name = ALIASES.getOrDefault(name, name);
        for (ContentProvider each : providers()) {
            if (name.isEmpty() || each.name().equals(name)) {
                for (String id : each.ids()) {
                    ids.add(qualified(each, id));
                }
            }
        }
        return ids;
    }

    /** The qualified id of a custom item, or null. */
    public static String idOf(ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return null;
        }
        for (ContentProvider provider : providers()) {
            String id = provider.id(item);
            if (id != null) {
                return qualified(provider, id);
            }
        }
        return null;
    }

    /**
     * Whether a qualified id matches a pattern: equal, or the pattern is bare and equals the
     * id without its provider ({@code matches("nexo:ruby", "ruby")}).
     */
    public static boolean matches(String id, String pattern) {
        if (id == null) {
            return false;
        }
        Ref actual = parse(id);
        Ref wanted = parse(pattern);
        if (!actual.local().equals(wanted.local())) {
            return false;
        }
        return wanted.provider() == null || wanted.provider().equals(actual.provider());
    }

    public static boolean is(ItemStack item, String pattern) {
        return matches(idOf(item), pattern);
    }

    // ------------------------------------------------------------------ blocks

    public static boolean placeBlock(String id, Location location) {
        Ref ref = parse(id);
        for (ContentProvider provider : required(ref, "place block")) {
            if (provider.placeBlock(ref.local(), location)) {
                return true;
            }
        }
        return false;
    }

    public static String blockId(Block block) {
        for (ContentProvider provider : providers()) {
            String id = provider.blockId(block);
            if (id != null) {
                return qualified(provider, id);
            }
        }
        return null;
    }

    public static boolean removeBlock(Block block, Player player, boolean drop) {
        for (ContentProvider provider : providers()) {
            if (provider.blockId(block) != null) {
                return provider.removeBlock(block, player, drop);
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ furniture

    public static Entity placeFurniture(String id, Location location, double yaw) {
        Ref ref = parse(id);
        for (ContentProvider provider : required(ref, "place furniture")) {
            Entity entity = provider.placeFurniture(ref.local(), location, (float) yaw);
            if (entity != null) {
                return entity;
            }
        }
        return null;
    }

    public static String furnitureId(Entity entity) {
        for (ContentProvider provider : providers()) {
            String id = provider.furnitureId(entity);
            if (id != null) {
                return qualified(provider, id);
            }
        }
        return null;
    }

    public static Entity furnitureAt(Location location) {
        for (ContentProvider provider : providers()) {
            Entity entity = provider.furnitureAt(location);
            if (entity != null) {
                return entity;
            }
        }
        return null;
    }

    public static boolean removeFurniture(Entity entity, Player player, boolean drop) {
        for (ContentProvider provider : providers()) {
            if (provider.furnitureId(entity) != null) {
                return provider.removeFurniture(entity, player, drop);
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ glyphs

    public static Component glyph(String id) {
        Ref ref = parse(id);
        for (ContentProvider provider : candidates(ref)) {
            Component glyph = provider.glyph(ref.local());
            if (glyph != null) {
                return glyph;
            }
        }
        return null;
    }

    public static List<Object> glyphs() {
        List<Object> ids = new ArrayList<>();
        for (ContentProvider provider : providers()) {
            for (String id : provider.glyphs()) {
                ids.add(qualified(provider, id));
            }
        }
        return ids;
    }
}
