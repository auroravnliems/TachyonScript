package dev.tachyonscript.platform.paper.integration.event;

import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/** A player places a custom block. */
public final class ContentBlockPlaceEvent extends ContentEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Block block;
    private final ItemStack item;
    private final EquipmentSlot hand;

    public ContentBlockPlaceEvent(boolean async, String provider, String id, Player player, boolean cancelled, Block block, ItemStack item, EquipmentSlot hand) {
        super(async, provider, id, player, cancelled);
        this.block = block;
        this.item = item;
        this.hand = hand;
    }

    public Block block() {
        return block;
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
