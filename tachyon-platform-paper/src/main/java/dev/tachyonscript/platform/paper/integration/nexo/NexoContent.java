package dev.tachyonscript.platform.paper.integration.nexo;

import com.nexomc.nexo.NexoPlugin;
import com.nexomc.nexo.api.NexoBlocks;
import com.nexomc.nexo.api.NexoFurniture;
import com.nexomc.nexo.api.NexoItems;
import com.nexomc.nexo.api.events.NexoItemsLoadedEvent;
import com.nexomc.nexo.api.events.custom_block.NexoBlockBreakEvent;
import com.nexomc.nexo.api.events.custom_block.NexoBlockInteractEvent;
import com.nexomc.nexo.api.events.custom_block.NexoBlockPlaceEvent;
import com.nexomc.nexo.api.events.furniture.NexoFurnitureBreakEvent;
import com.nexomc.nexo.api.events.furniture.NexoFurnitureInteractEvent;
import com.nexomc.nexo.api.events.furniture.NexoFurniturePlaceEvent;
import com.nexomc.nexo.glyphs.Glyph;
import com.nexomc.nexo.items.ItemBuilder;
import com.nexomc.nexo.mechanics.custom_block.CustomBlockMechanic;
import com.nexomc.nexo.mechanics.furniture.FurnitureMechanic;
import com.nexomc.nexo.utils.drops.Drop;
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
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** Nexo items, custom blocks, furniture (item displays) and glyphs. Loaded only when Nexo is enabled. */
public final class NexoContent implements ContentProvider {

    private static final String NAME = "nexo";
    private volatile boolean loaded;

    public NexoContent() {
        // Nexo loads items asynchronously; on a reload of TachyonScript they are already there.
        this.loaded = !NexoItems.itemNames().isEmpty();
    }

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
        ItemBuilder builder = NexoItems.itemFromId(id);
        if (builder == null) {
            return null;
        }
        ItemStack item = builder.build();
        item.setAmount(amount);
        return item;
    }

    @Override
    public boolean exists(String id) {
        return NexoItems.exists(id);
    }

    @Override
    public String id(ItemStack item) {
        return NexoItems.idFromItem(item);
    }

    @Override
    public Collection<String> ids() {
        return List.copyOf(NexoItems.itemNames());
    }

    @Override
    public boolean placeBlock(String id, Location location) {
        if (!NexoBlocks.isCustomBlock(id)) {
            return false;
        }
        NexoBlocks.place(id, location);
        return true;
    }

    @Override
    public String blockId(Block block) {
        CustomBlockMechanic mechanic = NexoBlocks.customBlockMechanic(block);
        return mechanic == null ? null : mechanic.getItemID();
    }

    @Override
    public boolean removeBlock(Block block, Player player, boolean drop) {
        if (!NexoBlocks.isCustomBlock(block)) {
            return false;
        }
        return drop ? NexoBlocks.remove(block.getLocation(), player, true)
                : NexoBlocks.remove(block.getLocation(), player, Drop.emptyDrop());
    }

    @Override
    public Entity placeFurniture(String id, Location location, float yaw) {
        if (!NexoFurniture.isFurniture(id)) {
            return null;
        }
        return NexoFurniture.place(id, location, yaw, BlockFace.UP);
    }

    @Override
    public String furnitureId(Entity entity) {
        FurnitureMechanic mechanic = NexoFurniture.furnitureMechanic(entity);
        return mechanic == null ? null : mechanic.getItemID();
    }

    @Override
    public Entity furnitureAt(Location location) {
        return NexoFurniture.baseEntity(location);
    }

    @Override
    public boolean removeFurniture(Entity entity, Player player, boolean drop) {
        if (!NexoFurniture.isFurniture(entity)) {
            return false;
        }
        return drop ? NexoFurniture.remove(entity, player) : NexoFurniture.remove(entity, player, Drop.emptyDrop());
    }

    @Override
    public Component glyph(String id) {
        var fonts = NexoPlugin.instance().fontManager();
        Glyph glyph = fonts.glyphFromID(id);
        if (glyph == null) {
            glyph = fonts.glyphFromName(id);
        }
        return glyph == null ? null : glyph.getComponent();
    }

    @Override
    public Collection<String> glyphs() {
        List<String> ids = new ArrayList<>();
        for (Glyph glyph : NexoPlugin.instance().fontManager().glyphs()) {
            ids.add(glyph.getId());
        }
        return ids;
    }

    @Override
    public Listener bridge(ContentEvents events) {
        return new Bridge(this, events);
    }

    /** Nexo's events as normalized TachyonScript events. Subclass events share these handler lists. */
    public static final class Bridge implements Listener {

        private final NexoContent owner;
        private final ContentEvents events;

        Bridge(NexoContent owner, ContentEvents events) {
            this.owner = owner;
            this.events = events;
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void loaded(NexoItemsLoadedEvent event) {
            owner.loaded = true;
            events.loaded(NAME, event.isAsynchronous());
        }

        @EventHandler(priority = EventPriority.HIGH)
        public void place(NexoBlockPlaceEvent event) {
            events.fire(event, ContentBlockPlaceEvent.getHandlerList(), () -> new ContentBlockPlaceEvent(event.isAsynchronous(),
                    NAME, event.getMechanic().getItemID(), event.getPlayer(), event.isCancelled(), event.getBlock(),
                    event.getItemInHand(), event.getHand()));
        }

        @EventHandler(priority = EventPriority.HIGH)
        public void breaks(NexoBlockBreakEvent event) {
            events.fire(event, ContentBlockBreakEvent.getHandlerList(), () -> new ContentBlockBreakEvent(event.isAsynchronous(),
                    NAME, event.getMechanic().getItemID(), event.getPlayer(), event.isCancelled(), event.getBlock()));
        }

        @EventHandler(priority = EventPriority.HIGH)
        public void interact(NexoBlockInteractEvent event) {
            events.fire(event, ContentBlockInteractEvent.getHandlerList(), () -> new ContentBlockInteractEvent(event.isAsynchronous(),
                    NAME, event.getMechanic().getItemID(), event.getPlayer(), event.isCancelled(), event.getBlock(),
                    event.getBlockFace(), event.getItemInHand(), event.getHand()));
        }

        @EventHandler(priority = EventPriority.HIGH)
        public void place(NexoFurniturePlaceEvent event) {
            events.fire(event, ContentFurniturePlaceEvent.getHandlerList(), () -> new ContentFurniturePlaceEvent(event.isAsynchronous(),
                    NAME, event.getMechanic().getItemID(), event.getPlayer(), event.isCancelled(), event.getBaseEntity(),
                    event.getItemInHand()));
        }

        @EventHandler(priority = EventPriority.HIGH)
        public void breaks(NexoFurnitureBreakEvent event) {
            events.fire(event, ContentFurnitureBreakEvent.getHandlerList(), () -> new ContentFurnitureBreakEvent(event.isAsynchronous(),
                    NAME, event.getMechanic().getItemID(), event.getPlayer(), event.isCancelled(), event.getBaseEntity()));
        }

        @EventHandler(priority = EventPriority.HIGH)
        public void interact(NexoFurnitureInteractEvent event) {
            events.fire(event, ContentFurnitureInteractEvent.getHandlerList(), () -> new ContentFurnitureInteractEvent(event.isAsynchronous(),
                    NAME, event.getMechanic().getItemID(), event.getPlayer(), event.isCancelled(), event.getBaseEntity(),
                    event.getItemInHand(), event.getHand()));
        }
    }
}
