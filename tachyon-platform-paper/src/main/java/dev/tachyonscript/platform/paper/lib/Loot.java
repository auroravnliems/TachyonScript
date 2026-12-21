package dev.tachyonscript.platform.paper.lib;

import dev.tachyonscript.api.natives.ScriptError;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.loot.LootContext;
import org.bukkit.loot.LootTable;
import org.bukkit.loot.Lootable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

/** Loot tables of the server and its data packs. */
public final class Loot {

    private Loot() {
    }

    private static LootTable find(String table) {
        NamespacedKey key = NamespacedKey.fromString(table.strip().toLowerCase(Locale.ROOT));
        return key == null ? null : Bukkit.getLootTable(key);
    }

    public static boolean exists(String table) {
        return find(table) != null;
    }

    /** The table with a key; null stays null (no table). */
    public static LootTable table(String table) {
        if (table == null) {
            return null;
        }
        LootTable found = find(table);
        if (found == null) {
            throw new ScriptError("Unknown loot table '" + table + "' (expected a key like chests/simple_dungeon).");
        }
        return found;
    }

    public static String key(Lootable holder) {
        LootTable table = holder.getLootTable();
        return table == null ? null : table.getKey().asString();
    }

    private static LootContext context(Location location, double luck, Player killer, Entity victim, ItemStack tool) {
        LootContext.Builder context = new LootContext.Builder(location).luck((float) luck);
        if (killer != null) {
            context.killer(killer);
        }
        if (victim != null) {
            context.lootedEntity(victim);
        }
        if (tool != null) {
            Modern.tool(context, tool);
        }
        return context.build();
    }

    /** @param tool the item used, for tables that look at it (26.4 and newer), or null */
    public static List<Object> items(String table, Location location, double luck, Player killer, Entity victim, ItemStack tool) {
        Worlds.world(location);
        LootTable found = table(table);
        LootContext context = context(location, luck, killer, victim, tool);
        try {
            return new ArrayList<>(found.populateLoot(ThreadLocalRandom.current(), context));
        } catch (IllegalArgumentException e) {
            throw new ScriptError("The loot table '" + table + "' also needs the victim or the tool: " + e.getMessage());
        }
    }

    public static void fill(Inventory inventory, String table, Location location) {
        Worlds.world(location);
        table(table).fillInventory(inventory, ThreadLocalRandom.current(), context(location, 0, null, null, null));
    }
}
