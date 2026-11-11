package dev.tachyonscript.platform.paper.integration.event;

import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/** A player clicks furniture. */
public final class ContentFurnitureInteractEvent extends ContentEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Entity entity;
    private final ItemStack item;
    private final EquipmentSlot hand;

    public ContentFurnitureInteractEvent(boolean async, String provider, String id, Player player, boolean cancelled, Entity entity, ItemStack item, EquipmentSlot hand) {
        super(async, provider, id, player, cancelled);
        this.entity = entity;
        this.item = item;
        this.hand = hand;
    }

    public Entity entity() {
        return entity;
    }

    public ItemStack item() {
        return item;
    }

    public EquipmentSlot hand() {
        return hand;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }
}
