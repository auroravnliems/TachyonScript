package dev.tachyonscript.platform.paper.integration.itemsadder;

import dev.lone.itemsadder.api.CustomBlock;
import dev.lone.itemsadder.api.CustomFurniture;
import dev.lone.itemsadder.api.CustomStack;
import dev.lone.itemsadder.api.Events.CustomBlockBreakEvent;
import dev.lone.itemsadder.api.Events.CustomBlockInteractEvent;
import dev.lone.itemsadder.api.Events.CustomBlockPlaceEvent;
import dev.lone.itemsadder.api.Events.FurnitureBreakEvent;
import dev.lone.itemsadder.api.Events.FurnitureInteractEvent;
import dev.lone.itemsadder.api.Events.FurniturePlacedEvent;
import dev.lone.itemsadder.api.Events.ItemsAdderLoadDataEvent;
import dev.lone.itemsadder.api.FontImages.FontImageWrapper;
import dev.tachyonscript.platform.paper.integration.content.ContentEvents;
import dev.tachyonscript.platform.paper.integration.content.ContentProvider;
import dev.tachyonscript.platform.paper.integration.event.ContentBlockBreakEvent;
import dev.tachyonscript.platform.paper.integration.event.ContentBlockInteractEvent;
import dev.tachyonscript.platform.paper.integration.event.ContentBlockPlaceEvent;
import dev.tachyonscript.platform.paper.integration.event.ContentFurnitureBreakEvent;
import dev.tachyonscript.platform.paper.integration.event.ContentFurnitureInteractEvent;
import dev.tachyonscript.platform.paper.integration.event.ContentFurniturePlaceEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.Collection;
import java.util.List;

/**
 * ItemsAdder items, custom blocks, furniture and font images. Ids are ItemsAdder's
 * namespaced ids ({@code shop:ruby}). Loaded only when ItemsAdder is enabled.
 */
public final class ItemsAdderContent implements ContentProvider {

    private static final String NAME = "itemsadder";
    private volatile boolean loaded = !CustomStack.getNamespacedIdsInRegistry().isEmpty();

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public boolean ready() {
        return loaded;
    }

    @Override
    public ItemStack item(String id, int amount) {
        CustomStack stack = CustomStack.getInstance(id);
        if (stack == null) {
            return null;
        }
        ItemStack item = stack.getItemStack().clone();
        item.setAmount(amount);
        return item;
    }

    @Override
    public boolean exists(String id) {
        return CustomStack.isInRegistry(id);
    }

    @Override
    public String id(ItemStack item) {
        CustomStack stack = CustomStack.byItemStack(item);
        return stack == null ? null : stack.getNamespacedID();
    }

    @Override
    public Collection<String> ids() {
        return List.copyOf(CustomStack.getNamespacedIdsInRegistry());
    }

    @Override
    public boolean placeBlock(String id, Location location) {
        return CustomBlock.isInRegistry(id) && CustomBlock.place(id, location) != null;
    }

    @Override
    public String blockId(Block block) {
        CustomBlock custom = CustomBlock.byAlreadyPlaced(block);
        return custom == null ? null : custom.getNamespacedID();
    }

    @Override
    public boolean removeBlock(Block block, Player player, boolean drop) {
        CustomBlock custom = CustomBlock.byAlreadyPlaced(block);
        if (custom == null) {
            return false;
        }
        List<ItemStack> loot = drop ? custom.getLoot(player == null ? null : player.getInventory().getItemInMainHand(), true) : List.of();
        if (!custom.remove()) {
            return false;
        }
        Location center = block.getLocation().add(0.5, 0.5, 0.5);
        for (ItemStack item : loot) {
            block.getWorld().dropItemNaturally(center, item);
        }
        return true;
    }

    @Override
    public Entity placeFurniture(String id, Location location, float yaw) {
        if (!CustomFurniture.getNamespacedIdsInRegistry().contains(id)) {
            return null;
        }
        CustomFurniture furniture = CustomFurniture.spawn(id, location.getBlock());
        if (furniture == null) {
            return null;
        }
        Entity entity = furniture.getEntity();
        if (entity != null) {
            entity.setRotation(yaw, 0);
        }
        return entity;
    }

    @Override
    public String furnitureId(Entity entity) {
        CustomFurniture furniture = CustomFurniture.byAlreadySpawned(entity);
        return furniture == null ? null : furniture.getNamespacedID();
    }

    @Override
    public Entity furnitureAt(Location location) {
        CustomFurniture furniture = CustomFurniture.byAlreadySpawned(location.getBlock());
        return furniture == null ? null : furniture.getEntity();
    }

    @Override
    public boolean removeFurniture(Entity entity, Player player, boolean drop) {
        CustomFurniture furniture = CustomFurniture.byAlreadySpawned(entity);
        if (furniture == null) {
            return false;
        }
        furniture.remove(drop);
        return true;
    }

    @Override
    public Component glyph(String id) {
        FontImageWrapper image = FontImageWrapper.instance(id);
        return image == null || !image.exists() ? null : Component.text(image.getString());
    }

    @Override
    public Collection<String> glyphs() {
        return List.copyOf(FontImageWrapper.getNamespacedIdsInRegistry());
    }

    @Override
    public Listener bridge(ContentEvents events) {
        return new Bridge(this, events);
    }

    /** ItemsAdder's events as normalized TachyonScript events. */
    public static final class Bridge implements Listener {

        private final ItemsAdderContent owner;
        private final ContentEvents events;

        Bridge(ItemsAdderContent owner, ContentEvents events) {
            this.owner = owner;
            this.events = events;
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void loaded(ItemsAdderLoadDataEvent event) {
            owner.loaded = true;
            events.loaded(NAME, event.isAsynchronous());
        }

        @EventHandler(priority = EventPriority.HIGH)
        public void place(CustomBlockPlaceEvent event) {
            events.fire(event, ContentBlockPlaceEvent.getHandlerList(), () -> new ContentBlockPlaceEvent(event.isAsynchronous(),
                    NAME, event.getNamespacedID(), event.getPlayer(), event.isCancelled(), event.getBlock(),
                    event.getItemInHand(), EquipmentSlot.HAND));
        }

        @EventHandler(priority = EventPriority.HIGH)
        public void breaks(CustomBlockBreakEvent event) {
            events.fire(event, ContentBlockBreakEvent.getHandlerList(), () -> new ContentBlockBreakEvent(event.isAsynchronous(),
                    NAME, event.getNamespacedID(), event.getPlayer(), event.isCancelled(), event.getBlock()));
        }

        @EventHandler(priority = EventPriority.HIGH)
        public void interact(CustomBlockInteractEvent event) {
            events.fire(event, ContentBlockInteractEvent.getHandlerList(), () -> new ContentBlockInteractEvent(event.isAsynchronous(),
                    NAME, event.getNamespacedID(), event.getPlayer(), event.isCancelled(), event.getBlockClicked(),
                    event.getBlockFace(), event.getItem(), event.getHand()));
        }

        @EventHandler(priority = EventPriority.HIGH)
        public void place(FurniturePlacedEvent event) {
            events.fire(event, ContentFurniturePlaceEvent.getHandlerList(), () -> new ContentFurniturePlaceEvent(event.isAsynchronous(),
                    NAME, event.getNamespacedID(), event.getPlayer(), event.isCancelled(), event.getBukkitEntity(),
                    event.getPlayer().getInventory().getItemInMainHand()));
        }

        @EventHandler(priority = EventPriority.HIGH)
        public void breaks(FurnitureBreakEvent event) {
            events.fire(event, ContentFurnitureBreakEvent.getHandlerList(), () -> new ContentFurnitureBreakEvent(event.isAsynchronous(),
                    NAME, event.getNamespacedID(), event.getPlayer(), event.isCancelled(), event.getBukkitEntity()));
        }

        @EventHandler(priority = EventPriority.HIGH)
        public void interact(FurnitureInteractEvent event) {
            events.fire(event, ContentFurnitureInteractEvent.getHandlerList(), () -> new ContentFurnitureInteractEvent(event.isAsynchronous(),
                    NAME, event.getNamespacedID(), event.getPlayer(), event.isCancelled(), event.getBukkitEntity(),
                    event.getPlayer().getInventory().getItemInMainHand(), EquipmentSlot.HAND));
        }
    }
}
