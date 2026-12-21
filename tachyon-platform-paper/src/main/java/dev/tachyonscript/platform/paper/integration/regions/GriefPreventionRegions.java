package dev.tachyonscript.platform.paper.integration.regions;

import me.ryanhamshire.GriefPrevention.Claim;
import me.ryanhamshire.GriefPrevention.ClaimPermission;
import me.ryanhamshire.GriefPrevention.GriefPrevention;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** GriefPrevention claims. Subdivisions count as part of their claim. */
public final class GriefPreventionRegions implements RegionProvider {

    @Override
    public String name() {
        return "griefprevention";
    }

    @Override
    public List<Region> at(Location location) {
        Claim claim = GriefPrevention.instance.dataStore.getClaimAt(location, false, true, null);
        if (claim == null) {
            return List.of();
        }
        ArrayList<String> builders = new ArrayList<>();
        claim.getPermissions(builders, new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        List<UUID> owners = claim.getOwnerID() == null ? List.of() : List.of(claim.getOwnerID());
        return List.of(new Region(name(), String.valueOf(claim.getID()), location.getWorld(), owners, ids(builders)));
    }

    /** Builders are stored as UUIDs, but also as permission nodes ("[vip]") and "public". */
    private static List<UUID> ids(List<String> builders) {
        List<UUID> ids = new ArrayList<>();
        for (String builder : builders) {
            try {
                ids.add(UUID.fromString(builder));
            } catch (IllegalArgumentException notAPlayer) {
                // A permission node or "public": no single player to list.
            }
        }
        return List.copyOf(ids);
    }

    @Override
    public boolean canBuild(Player player, Location location) {
        Claim claim = GriefPrevention.instance.dataStore.getClaimAt(location, false, false, null);
        return claim == null || claim.checkPermission(player, ClaimPermission.Build, null) == null;
    }
}
