package dev.tachyonscript.platform.paper.integration.event;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/** A content plugin finished loading (or reloading) its items, so ids resolve now. */
public final class ContentLoadedEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final String provider;

    public ContentLoadedEvent(boolean async, String provider) {
        super(async);
        this.provider = provider;
    }

    /** {@code nexo}, {@code oraxen}, {@code itemsadder} or {@code mythic}. */
    public String provider() {
        return provider;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }
}
