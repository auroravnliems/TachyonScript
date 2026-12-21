package dev.tachyonscript.platform.paper.integration.event;

import dev.tachyonscript.platform.paper.integration.regions.Region;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;

/** A player is about to leave a region; cancelling keeps them in. */
public final class RegionLeaveEvent extends RegionMoveEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    public RegionLeaveEvent(Player player, Region region, Location from, Location to) {
        super(player, region, from, to);
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }
}
