package dev.tachyonscript.platform.paper.integration.regions;

import com.bekvon.bukkit.residence.Residence;
import com.bekvon.bukkit.residence.containers.Flags;
import com.bekvon.bukkit.residence.containers.ResidencePlayer;
import com.bekvon.bukkit.residence.protection.ClaimedResidence;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Residences, from the smallest subzone to the whole residence. */
public final class ResidenceRegions implements RegionProvider {

    @Override
    public String name() {
        return "residence";
    }

    @Override
    public List<Region> at(Location location) {
        List<Region> regions = new ArrayList<>();
        ClaimedResidence residence = Residence.getInstance().getResidenceManager().getByLoc(location);
        while (residence != null) {
            UUID owner = residence.getOwnerUUID();
            regions.add(new Region(name(), residence.getName(), location.getWorld(), owner == null ? List.of() : List.of(owner),
                    residence.getTrustedPlayers().stream().map(ResidencePlayer::getUniqueId).toList()));
            residence = residence.getParent();
        }
        return regions;
    }

    @Override
    public boolean canBuild(Player player, Location location) {
        ClaimedResidence residence = Residence.getInstance().getResidenceManager().getByLoc(location);
        return residence == null || residence.isOwner(player) || residence.getPermissions().playerHas(player, Flags.build, true);
    }
}
