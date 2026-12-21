package dev.tachyonscript.platform.paper.integration.event;

import org.bukkit.Chunk;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;

/** A player moved into another chunk. */
public final class PlayerChunkChangeEvent extends PlayerEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Chunk from;
    private final Chunk to;

    public PlayerChunkChangeEvent(Player player, Chunk from, Chunk to) {
        super(player);
        this.from = from;
        this.to = to;
    }

    public Chunk from() {
        return from;
    }

    public Chunk to() {
        return to;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }
}
