package dev.tachyonscript.platform.paper.integration.oraxen;

import dev.tachyonscript.platform.paper.integration.content.ContentEvents;
import dev.tachyonscript.platform.paper.integration.content.ContentProvider;
import dev.tachyonscript.platform.paper.integration.event.ContentBlockBreakEvent;
import dev.tachyonscript.platform.paper.integration.event.ContentBlockInteractEvent;
import dev.tachyonscript.platform.paper.integration.event.ContentBlockPlaceEvent;
import dev.tachyonscript.platform.paper.integration.event.ContentFurnitureBreakEvent;
import dev.tachyonscript.platform.paper.integration.event.ContentFurnitureInteractEvent;
import dev.tachyonscript.platform.paper.integration.event.ContentFurniturePlaceEvent;
import io.th0rgal.oraxen.OraxenPlugin;
import io.th0rgal.oraxen.api.OraxenBlocks;
import io.th0rgal.oraxen.api.OraxenFurniture;
import io.th0rgal.oraxen.api.OraxenItems;
import io.th0rgal.oraxen.api.events.OraxenBreakEvent;
import io.th0rgal.oraxen.api.events.OraxenInteractEvent;
import io.th0rgal.oraxen.api.events.OraxenItemsLoadedEvent;
import io.th0rgal.oraxen.api.events.OraxenPlaceEvent;
import io.th0rgal.oraxen.api.events.chorusblock.OraxenChorusBlockBreakEvent;
import io.th0rgal.oraxen.api.events.chorusblock.OraxenChorusBlockInteractEvent;
import io.th0rgal.oraxen.api.events.chorusblock.OraxenChorusBlockPlaceEvent;
import io.th0rgal.oraxen.api.events.furniture.OraxenFurnitureBreakEvent;
import io.th0rgal.oraxen.api.events.furniture.OraxenFurnitureInteractEvent;
import io.th0rgal.oraxen.api.events.furniture.OraxenFurniturePlaceEvent;
import io.th0rgal.oraxen.api.events.noteblock.OraxenNoteBlockBreakEvent;
import io.th0rgal.oraxen.api.events.noteblock.OraxenNoteBlockInteractEvent;
import io.th0rgal.oraxen.api.events.noteblock.OraxenNoteBlockPlaceEvent;
import io.th0rgal.oraxen.api.events.shapedblock.OraxenShapedBlockBreakEvent;
import io.th0rgal.oraxen.api.events.stringblock.OraxenStringBlockBreakEvent;
import io.th0rgal.oraxen.api.events.stringblock.OraxenStringBlockInteractEvent;
import io.th0rgal.oraxen.api.events.stringblock.OraxenStringBlockPlaceEvent;
import io.th0rgal.oraxen.glyphs.Glyph;
import io.th0rgal.oraxen.items.ItemBuilder;
import io.th0rgal.oraxen.mechanics.Mechanic;
import io.th0rgal.oraxen.mechanics.provided.gameplay.furniture.FurnitureMechanic;
import io.th0rgal.oraxen.mechanics.provided.gameplay.shaped.ShapedBlockMechanic;
import io.th0rgal.oraxen.utils.drops.Drop;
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

/** Oraxen items, note/string/chorus/shaped blocks, furniture and glyphs. Loaded only when Oraxen is enabled. */
public final class OraxenContent implements ContentProvider {

    private static final String NAME = "oraxen";
    private volatile boolean loaded;

    public OraxenContent() {
        this.loaded = !OraxenItems.getNames().isEmpty();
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
        ItemBuilder builder = OraxenItems.getItemById(id);
        if (builder == null) {
            return null;
        }
        ItemStack item = builder.build();
        item.setAmount(amount);
        return item;
    }

    @Override
    public boolean exists(String id) {
        return OraxenItems.exists(id);
    }

    @Override
    public String id(ItemStack item) {
        return OraxenItems.getIdByItem(item);
    }

    @Override
    public Collection<String> ids() {
        return List.copyOf(OraxenItems.getNames());
    }

    @Override
    public boolean placeBlock(String id, Location location) {
        if (!OraxenBlocks.isOraxenBlock(id)) {
            return false;
        }
        OraxenBlocks.place(id, location);
        return true;
    }

    @Override
    public String blockId(Block block) {
        Mechanic mechanic = OraxenBlocks.getOraxenBlock(block.getLocation());
        if (mechanic != null) {
            return mechanic.getItemID();
        }
        ShapedBlockMechanic shaped = OraxenBlocks.getShapedMechanic(block);
        return shaped == null ? null : shaped.getItemID();
    }

    @Override
    public boolean removeBlock(Block block, Player player, boolean drop) {
        if (!OraxenBlocks.isOraxenBlock(block)) {
            return false;
        }
        return drop ? OraxenBlocks.remove(block.getLocation(), player, true)
                : OraxenBlocks.remove(block.getLocation(), player, Drop.emptyDrop());
    }

    @Override
    public Entity placeFurniture(String id, Location location, float yaw) {
        if (!OraxenFurniture.isFurniture(id)) {
            return null;
        }
        return OraxenFurniture.place(id, location, yaw, BlockFace.UP);
    }

    @Override
    public String furnitureId(Entity entity) {
        FurnitureMechanic mechanic = OraxenFurniture.getFurnitureMechanic(entity);
        return mechanic == null ? null : mechanic.getItemID();
    }

    @Override
    public Entity furnitureAt(Location location) {
        Block block = location.getBlock();
        FurnitureMechanic mechanic = OraxenFurniture.getFurnitureMechanic(block);
        return mechanic == null ? null : mechanic.getBaseEntity(block);
    }

    @Override
    public boolean removeFurniture(Entity entity, Player player, boolean drop) {
        if (!OraxenFurniture.isFurniture(entity)) {
            return false;
        }
        return drop ? OraxenFurniture.remove(entity, player) : OraxenFurniture.remove(entity, player, Drop.emptyDrop());
    }

    @Override
    public Component glyph(String id) {
        var fonts = OraxenPlugin.get().getFontManager();
        Glyph glyph = fonts.getGlyphFromID(id);
        if (glyph == null) {
            glyph = fonts.getGlyphFromName(id);
        }
        return glyph == null ? null : Component.text(glyph.getCharacter());
    }

    @Override
    public Collection<String> glyphs() {
        List<String> ids = new ArrayList<>();
        for (Glyph glyph : OraxenPlugin.get().getFontManager().getGlyphs()) {
            ids.add(glyph.getName());
        }
        return ids;
    }

    @Override
    public Listener bridge(ContentEvents events) {
        return new Bridge(this, events);
    }

    /** Oraxen's events as normalized TachyonScript events. Each block kind has its own handler list. */
    public static final class Bridge implements Listener {

        private final OraxenContent owner;
        private final ContentEvents events;

        Bridge(OraxenContent owner, ContentEvents events) {
            this.owner = owner;
            this.events = events;
        }

        private void place(OraxenPlaceEvent<?> event) {
            events.fire(event, ContentBlockPlaceEvent.getHandlerList(), () -> new ContentBlockPlaceEvent(event.isAsynchronous(),
                    NAME, event.getMechanic().getItemID(), event.getPlayer(), event.isCancelled(), event.getBlock(),
                    event.getItemInHand(), event.getHand()));
        }

        private void breaks(OraxenBreakEvent<?> event) {
            events.fire(event, ContentBlockBreakEvent.getHandlerList(), () -> new ContentBlockBreakEvent(event.isAsynchronous(),
                    NAME, event.getMechanic().getItemID(), event.getPlayer(), event.isCancelled(), event.getBlock()));
        }

        private void interact(OraxenInteractEvent<?> event) {
            events.fire(event, ContentBlockInteractEvent.getHandlerList(), () -> new ContentBlockInteractEvent(event.isAsynchronous(),
                    NAME, event.getMechanic().getItemID(), event.getPlayer(), event.isCancelled(), event.getBlock(),
                    event.getBlockFace(), event.getItemInHand(), event.getHand()));
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void loaded(OraxenItemsLoadedEvent event) {
            owner.loaded = true;
            events.loaded(NAME, event.isAsynchronous());
        }

        @EventHandler(priority = EventPriority.HIGH)
        public void place(OraxenNoteBlockPlaceEvent event) {
            place((OraxenPlaceEvent<?>) event);
        }

        @EventHandler(priority = EventPriority.HIGH)
        public void place(OraxenStringBlockPlaceEvent event) {
            place((OraxenPlaceEvent<?>) event);
        }

        @EventHandler(priority = EventPriority.HIGH)
        public void place(OraxenChorusBlockPlaceEvent event) {
            place((OraxenPlaceEvent<?>) event);
        }

        @EventHandler(priority = EventPriority.HIGH)
        public void breaks(OraxenNoteBlockBreakEvent event) {
            breaks((OraxenBreakEvent<?>) event);
        }

        @EventHandler(priority = EventPriority.HIGH)
        public void breaks(OraxenStringBlockBreakEvent event) {
            breaks((OraxenBreakEvent<?>) event);
        }

        @EventHandler(priority = EventPriority.HIGH)
        public void breaks(OraxenChorusBlockBreakEvent event) {
            breaks((OraxenBreakEvent<?>) event);
        }

        @EventHandler(priority = EventPriority.HIGH)
        public void breaks(OraxenShapedBlockBreakEvent event) {
            breaks((OraxenBreakEvent<?>) event);
        }

        @EventHandler(priority = EventPriority.HIGH)
        public void interact(OraxenNoteBlockInteractEvent event) {
            interact((OraxenInteractEvent<?>) event);
        }

        @EventHandler(priority = EventPriority.HIGH)
        public void interact(OraxenStringBlockInteractEvent event) {
            interact((OraxenInteractEvent<?>) event);
        }

        @EventHandler(priority = EventPriority.HIGH)
        public void interact(OraxenChorusBlockInteractEvent event) {
            interact((OraxenInteractEvent<?>) event);
        }

        @EventHandler(priority = EventPriority.HIGH)
        public void place(OraxenFurniturePlaceEvent event) {
            events.fire(event, ContentFurniturePlaceEvent.getHandlerList(), () -> new ContentFurniturePlaceEvent(event.isAsynchronous(),
                    NAME, event.getMechanic().getItemID(), event.getPlayer(), event.isCancelled(), event.getBaseEntity(),
                    event.getItemInHand()));
        }

        @EventHandler(priority = EventPriority.HIGH)
        public void breaks(OraxenFurnitureBreakEvent event) {
            events.fire(event, ContentFurnitureBreakEvent.getHandlerList(), () -> new ContentFurnitureBreakEvent(event.isAsynchronous(),
                    NAME, event.getMechanic().getItemID(), event.getPlayer(), event.isCancelled(), event.getBaseEntity()));
        }

        @EventHandler(priority = EventPriority.HIGH)
        public void interact(OraxenFurnitureInteractEvent event) {
            events.fire(event, ContentFurnitureInteractEvent.getHandlerList(), () -> new ContentFurnitureInteractEvent(event.isAsynchronous(),
                    NAME, event.getMechanic().getItemID(), event.getPlayer(), event.isCancelled(), event.getBaseEntity(),
                    event.getItemInHand(), event.getHand()));
        }
    }
}
