package dev.tachyonscript.platform.paper.integration.content;

import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;

import java.util.Collection;
import java.util.List;

/**
 * One content plugin seen through TachyonScript. Ids passed in and returned are the plugin's
 * own (unqualified) ids; {@code Content} adds and strips the {@code provider:} prefix.
 *
 * <p>Implementations are the only classes that touch a plugin's API. They are instantiated
 * by name and only while that plugin is enabled, so a server without the plugin never
 * loads them. Features a plugin does not have keep the neutral defaults below.
 */
public interface ContentProvider {

    /** Lower-case provider name used in qualified ids: {@code nexo}, {@code oraxen}, ... */
    String name();

    /** Whether the plugin has finished loading its items (they load asynchronously). */
    boolean ready();

    /** A new stack of the item, or {@code null} if the id is unknown. */
    ItemStack item(String id, int amount);

    boolean exists(String id);

    /** The id of a custom item, or {@code null} for any other item. */
    String id(ItemStack item);

    /** Every item id of the plugin. */
    Collection<String> ids();

    /** Listens to the plugin's events and reports them to {@code events}. */
    Listener bridge(ContentEvents events);

    // ------------------------------------------------------------------ blocks

    /** Places a custom block; {@code false} if the id is not a block of this plugin. */
    default boolean placeBlock(String id, Location location) {
        return false;
    }

    /** The id of the custom block, or {@code null}. */
    default String blockId(Block block) {
        return null;
    }

    /** Removes a custom block, with its normal drops or none; {@code false} if it is not one. */
    default boolean removeBlock(Block block, Player player, boolean drop) {
        return false;
    }

    // ------------------------------------------------------------------ furniture

    /** Places furniture facing {@code yaw}; {@code null} if the id is not furniture of this plugin. */
    default Entity placeFurniture(String id, Location location, float yaw) {
        return null;
    }

    /** The furniture id of an entity (any part of the furniture), or {@code null}. */
    default String furnitureId(Entity entity) {
        return null;
    }

    /** The main entity of the furniture at a location, or {@code null}. */
    default Entity furnitureAt(Location location) {
        return null;
    }

    /** Removes furniture, with its normal drops or none; {@code false} if it is not furniture. */
    default boolean removeFurniture(Entity entity, Player player, boolean drop) {
        return false;
    }

    // ------------------------------------------------------------------ glyphs

    /** The text of a glyph (font image), or {@code null}. */
    default Component glyph(String id) {
        return null;
    }

    default Collection<String> glyphs() {
        return List.of();
    }
}
