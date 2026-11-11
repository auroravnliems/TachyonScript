package dev.tachyonscript.platform.paper.integration.event;

import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;

/** A player breaks a custom block. */
public final class ContentBlockBreakEvent extends ContentEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Block block;

    public ContentBlockBreakEvent(boolean async, String provider, String id, Player player, boolean cancelled, Block block) {
        super(async, provider, id, player, cancelled);
        this.block = block;
    }

    public Block block() {
        return block;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }
}
