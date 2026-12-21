package dev.tachyonscript.platform.paper.integration.regions;

import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.List;

/** A region plugin: WorldGuard, GriefPrevention or Residence. */
public interface RegionProvider {

    String name();

    /** The regions holding a location of a loaded world. */
    List<Region> at(Location location);

    boolean canBuild(Player player, Location location);
}
