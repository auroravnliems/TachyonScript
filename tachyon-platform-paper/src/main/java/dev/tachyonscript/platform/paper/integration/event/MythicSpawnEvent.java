package dev.tachyonscript.platform.paper.integration.event;

import org.bukkit.entity.Entity;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/** A MythicMobs mob is spawning; its level can be changed and the spawn cancelled. */
public final class MythicSpawnEvent extends Event implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Entity entity;
    private final String mobType;
    private final boolean fromSpawner;
    private double level;
    private boolean cancelled;

    public MythicSpawnEvent(boolean async, Entity entity, String mobType, double level, boolean fromSpawner, boolean cancelled) {
        super(async);
        this.entity = entity;
        this.mobType = mobType;
        this.level = level;
        this.fromSpawner = fromSpawner;
        this.cancelled = cancelled;
    }

    public Entity entity() {
        return entity;
    }

    public String mobType() {
        return mobType;
    }

    public boolean fromSpawner() {
        return fromSpawner;
    }

    public double level() {
        return level;
    }

    public void level(double level) {
        this.level = level;
    }

    @Override
    public boolean isCancelled() {
        return cancelled;
    }

    @Override
    public void setCancelled(boolean cancel) {
        this.cancelled = cancel;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }
}
