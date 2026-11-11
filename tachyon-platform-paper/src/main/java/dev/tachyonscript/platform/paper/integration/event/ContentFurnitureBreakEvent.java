package dev.tachyonscript.platform.paper.integration.event;

import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;

/** A player breaks furniture. */
public final class ContentFurnitureBreakEvent extends ContentEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Entity entity;

    public ContentFurnitureBreakEvent(boolean async, String provider, String id, Player player, boolean cancelled, Entity entity) {
        super(async, provider, id, player, cancelled);
        this.entity = entity;
    }

    public Entity entity() {
        return entity;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }
}
