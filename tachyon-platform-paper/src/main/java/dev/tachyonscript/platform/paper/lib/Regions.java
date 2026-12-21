package dev.tachyonscript.platform.paper.lib;

import dev.tachyonscript.platform.paper.integration.Integrations;
import dev.tachyonscript.platform.paper.integration.regions.Region;
import dev.tachyonscript.platform.paper.integration.regions.RegionProvider;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** {@code regions.*}: WorldGuard regions, GriefPrevention claims and residences behind one set of functions. */
public final class Regions {

    private Regions() {
    }

    private static List<RegionProvider> providers() {
        Integrations integrations = Integrations.current();
        return integrations == null ? List.of() : integrations.regions();
    }

    public static List<Object> plugins() {
        return new ArrayList<>(providers().stream().map(RegionProvider::name).toList());
    }

    public static List<Object> at(Location location) {
        Integrations integrations = Integrations.current();
        return integrations == null ? new ArrayList<>() : new ArrayList<>(integrations.regionsAt(location));
    }

    public static boolean isInside(Location location, String id) {
        return at(location).stream().anyMatch(region -> ((Region) region).isCalled(id));
    }

    /** Whether every region plugin lets the player build there; true without any. */
    public static boolean canBuild(Player player, Location location) {
        return providers().stream().allMatch(provider -> provider.canBuild(player, location));
    }

    public static boolean isOwner(Region region, UUID player) {
        return region.owners().contains(player);
    }

    public static boolean isMember(Region region, UUID player) {
        return isOwner(region, player) || region.members().contains(player);
    }
}
