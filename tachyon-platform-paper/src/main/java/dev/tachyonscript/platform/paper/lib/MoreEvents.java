package dev.tachyonscript.platform.paper.lib;

import dev.tachyonscript.api.natives.ScriptError;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.block.BlockState;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.enchantments.EnchantmentOffer;
import org.bukkit.entity.Item;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.enchantment.PrepareItemEnchantEvent;
import org.bukkit.event.inventory.BrewEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerEditBookEvent;
import org.bukkit.event.world.LootGenerateEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BookMeta;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** Event members that need more than one Bukkit call. */
public final class MoreEvents {

    private MoreEvents() {
    }

    /** Puts {@code values} in place of the contents of a list the event hands out for changing. */
    @SuppressWarnings("unchecked")
    public static <T> void replace(Collection<T> live, List<Object> values) {
        List<Object> copy = List.copyOf(values);
        live.clear();
        copy.forEach(value -> live.add((T) value));
    }

    public static void setPages(PlayerEditBookEvent event, List<Object> pages) {
        BookMeta meta = event.getNewBookMeta();
        meta.pages(pages.stream().map(Component.class::cast).toList());
        event.setNewBookMeta(meta);
    }

    public static List<Object> ingredients(PrepareItemCraftEvent event) {
        List<Object> items = new ArrayList<>();
        for (ItemStack item : event.getInventory().getMatrix()) {
            if (Items.orNull(item) != null) {
                items.add(item);
            }
        }
        return items;
    }

    public static void setOffer(PrepareItemEnchantEvent event, int slot, Enchantment enchantment, int level, int cost) {
        if (level < 1 || cost < 1) {
            throw new ScriptError("The level and the cost of an enchanting offer must be at least 1.");
        }
        event.getOffers()[offerSlot(event, slot)] = new EnchantmentOffer(enchantment, level, cost);
    }

    public static void removeOffer(PrepareItemEnchantEvent event, int slot) {
        event.getOffers()[offerSlot(event, slot)] = null;
    }

    private static int offerSlot(PrepareItemEnchantEvent event, int slot) {
        if (slot < 0 || slot >= event.getOffers().length) {
            throw new ScriptError("An enchanting table has the offers 0, 1 and 2, not " + slot + ".");
        }
        return slot;
    }

    /** A brewing stand holds three potions; Bukkit ignores results beyond that. */
    public static void setResults(BrewEvent event, List<Object> items) {
        if (items.size() > 3) {
            throw new ScriptError("A brewing stand holds 3 potions, not " + items.size() + ".");
        }
        replace(event.getResults(), items);
    }

    public static void setLoot(LootGenerateEvent event, List<Object> items) {
        event.setLoot(items.stream().map(ItemStack.class::cast).toList());
    }

    /** The items of the event exist already but are not in the world yet, so new ones are made the same way. */
    public static void setDrops(BlockDropItemEvent event, List<Object> items) {
        BlockState state = event.getBlockState();
        List<Item> drops = new ArrayList<>();
        for (Object item : items) {
            ItemStack stack = (ItemStack) item;
            if (stack.getType() != Material.AIR) {
                drops.add(state.getWorld().createEntity(state.getLocation().toCenterLocation(), Item.class));
                drops.getLast().setItemStack(stack.clone());
            }
        }
        event.getItems().clear();
        event.getItems().addAll(drops);
    }
}
