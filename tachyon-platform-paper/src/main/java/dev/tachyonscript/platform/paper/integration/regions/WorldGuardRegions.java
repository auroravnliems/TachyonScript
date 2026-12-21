package dev.tachyonscript.platform.paper.integration.regions;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldguard.LocalPlayer;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.bukkit.WorldGuardPlugin;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import com.sk89q.worldguard.protection.regions.RegionQuery;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

/** WorldGuard regions, highest priority first. */
public final class WorldGuardRegions implements RegionProvider {

    @Override
    public String name() {
        return "worldguard";
    }

    private static RegionQuery query() {
        return WorldGuard.getInstance().getPlatform().getRegionContainer().createQuery();
    }

    @Override
    public List<Region> at(Location location) {
        List<Region> regions = new ArrayList<>();
        for (ProtectedRegion region : query().getApplicableRegions(BukkitAdapter.adapt(location))) {
            regions.add(new Region(name(), region.getId(), location.getWorld(),
                    List.copyOf(region.getOwners().getUniqueIds()), List.copyOf(region.getMembers().getUniqueIds())));
        }
        return regions;
    }

    @Override
    public boolean canBuild(Player player, Location location) {
        LocalPlayer local = WorldGuardPlugin.inst().wrapPlayer(player);
        return WorldGuard.getInstance().getPlatform().getSessionManager().hasBypass(local, BukkitAdapter.adapt(location.getWorld()))
                || query().testBuild(BukkitAdapter.adapt(location), local);
    }
}
