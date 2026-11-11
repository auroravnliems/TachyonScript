package dev.tachyonscript.platform.paper.integration.event;

import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.inventory.ItemStack;

/** A player places furniture; the furniture entity already exists. */
public final class ContentFurniturePlaceEvent extends ContentEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Entity entity;
    private final ItemStack item;

    public ContentFurniturePlaceEvent(boolean async, String provider, String id, Player player, boolean cancelled, Entity entity, ItemStack item) {
        super(async, provider, id, player, cancelled);
        this.entity = entity;
        this.item = item;
    }

    public Entity entity() {
        return entity;
    }

    public ItemStack item() {
        return item;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }
}
