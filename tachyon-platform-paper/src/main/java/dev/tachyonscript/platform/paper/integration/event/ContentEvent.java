package dev.tachyonscript.platform.paper.integration.event;

import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;

/**
 * A custom block or furniture event of a content plugin (Nexo, Oraxen, ItemsAdder), in the
 * same shape whichever plugin fired it. The provider bridge fires it only while a script
 * handles it and copies {@link #isCancelled()} back to the provider's event.
 */
public abstract class ContentEvent extends Event implements Cancellable {

    private final String provider;
    private final String id;
    private final Player player;
    private boolean cancelled;

    protected ContentEvent(boolean async, String provider, String id, Player player, boolean cancelled) {
        super(async);
        this.provider = provider;
        this.id = provider + ":" + id;
        this.player = player;
        this.cancelled = cancelled;
    }

    /** The plugin that owns the content: {@code nexo}, {@code oraxen} or {@code itemsadder}. */
    public String provider() {
        return provider;
    }

    /** The qualified content id, such as {@code nexo:ruby_block}. */
    public String id() {
        return id;
    }

    public Player player() {
        return player;
    }

    @Override
    public boolean isCancelled() {
        return cancelled;
    }

    @Override
    public void setCancelled(boolean cancel) {
        this.cancelled = cancel;
    }
}
