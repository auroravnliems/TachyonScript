package dev.tachyonscript.platform.paper.integration.regions;

import org.bukkit.World;

import java.util.List;
import java.util.UUID;

/**
 * A protected area at the time it was looked up.
 *
 * @param provider worldguard, griefprevention or residence
 * @param id       the region's name, or the claim's number for GriefPrevention
 */
public record Region(String provider, String id, World world, List<UUID> owners, List<UUID> members) {

    /** Whether both are the same area, whatever changed about its people meanwhile. */
    public boolean isSame(Region other) {
        return provider.equals(other.provider) && id.equalsIgnoreCase(other.id) && world.equals(other.world);
    }

    /** Whether {@code text} names this region: {@code spawn} or {@code worldguard:spawn}. */
    public boolean isCalled(String text) {
        String wanted = text.strip();
        return id.equalsIgnoreCase(wanted) || toString().equalsIgnoreCase(wanted);
    }

    @Override
    public String toString() {
        return provider + ":" + id;
    }
}
