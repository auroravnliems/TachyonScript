package dev.tachyonscript.platform.paper.integration.event;

import dev.tachyonscript.platform.paper.integration.regions.Region;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.player.PlayerEvent;

/** A player crosses the border of a region. */
public abstract class RegionMoveEvent extends PlayerEvent implements Cancellable {

    private final Region region;
    private final Location from;
    private final Location to;
    private boolean cancelled;

    protected RegionMoveEvent(Player player, Region region, Location from, Location to) {
        super(player);
        this.region = region;
        this.from = from;
        this.to = to;
    }

    public Region region() {
        return region;
    }

    public Location from() {
        return from.clone();
    }

    public Location to() {
        return to.clone();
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
