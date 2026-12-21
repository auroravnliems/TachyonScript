package dev.tachyonscript.platform.paper;

import dev.tachyonscript.platform.paper.integration.Integrations;
import dev.tachyonscript.platform.paper.integration.event.PlayerChunkChangeEvent;
import dev.tachyonscript.platform.paper.integration.event.RegionEnterEvent;
import dev.tachyonscript.platform.paper.integration.event.RegionLeaveEvent;
import dev.tachyonscript.platform.paper.integration.event.TradeResultEvent;
import dev.tachyonscript.platform.paper.integration.regions.Region;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventException;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.vehicle.VehicleMoveEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MerchantRecipe;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Fires the events of TachyonScript that Bukkit does not have: chunk and region changes, out of
 * player movement, and those only newer servers have. It listens only while a script handles one.
 */
final class DerivedEvents {

    private static final Set<Class<?>> MOVEMENT = Set.of(PlayerChunkChangeEvent.class, RegionEnterEvent.class, RegionLeaveEvent.class);

    private final Plugin plugin;
    private Listener movement;
    private Listener trades;

    DerivedEvents(Plugin plugin) {
        this.plugin = plugin;
    }

    /** Starts or stops listening, given the event classes that have script handlers. */
    void update(Collection<Class<? extends Event>> handled) {
        boolean moves = handled.stream().anyMatch(MOVEMENT::contains);
        if (moves && movement == null) {
            movement = PlatformCapabilities.detect().folia() ? new FoliaMovement() : new Movement();
            Bukkit.getPluginManager().registerEvents(movement, plugin);
        } else if (!moves && movement != null) {
            HandlerList.unregisterAll(movement);
            movement = null;
        }
        boolean trading = handled.contains(TradeResultEvent.class);
        if (trading && trades == null) {
            trades = new Listener() {
            };
            listenToTrades(trades);
        } else if (!trading && trades != null) {
            HandlerList.unregisterAll(trades);
            trades = null;
        }
    }

    void stop() {
        update(List.of());
    }

    private void listenToTrades(Listener listener) {
        try {
            Class<? extends Event> type = Class.forName("io.papermc.paper.event.inventory.TradeResultUpdateEvent").asSubclass(Event.class);
            Method recipe = type.getMethod("getRecipe");
            Method result = type.getMethod("getResult");
            Bukkit.getPluginManager().registerEvent(type, listener, EventPriority.NORMAL, (ignored, fired) -> {
                if (((InventoryEvent) fired).getView().getPlayer() instanceof Player player) {
                    try {
                        new TradeResultEvent(player, (MerchantRecipe) recipe.invoke(fired), (ItemStack) result.invoke(fired)).callEvent();
                    } catch (ReflectiveOperationException failed) {
                        throw new EventException(failed);
                    }
                }
            }, plugin);
        } catch (ReflectiveOperationException absent) {
            plugin.getLogger().warning("player.tradeResult needs Minecraft 26.4 or newer; its handlers will not run on "
                    + Bukkit.getMinecraftVersion() + ".");
        }
    }

    private static class Movement implements Listener {

        // Late, so that moves other plugins cancel or redirect do not count; not MONITOR, because regions can cancel.
        // Teleports are a subclass of moves with their own handler list.
        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        public void onMove(PlayerMoveEvent event) {
            if (event.hasChangedBlock() && !cross(event.getPlayer(), event.getFrom(), event.getTo())) {
                event.setCancelled(true);
            }
        }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        public void onTeleport(PlayerTeleportEvent event) {
            onMove(event);
        }

        /** Riders fire no move events of their own. Vehicle moves cannot be cancelled, so a refused rider gets off. */
        @EventHandler
        public void onVehicle(VehicleMoveEvent event) {
            Location from = event.getFrom();
            Location to = event.getTo();
            if (sameBlock(from, to)) {
                return;
            }
            for (Entity passenger : List.copyOf(event.getVehicle().getPassengers())) {
                if (passenger instanceof Player player && !cross(player, from, to)) {
                    player.leaveVehicle();
                    player.teleportAsync(from);
                }
            }
        }

        static boolean sameBlock(Location from, Location to) {
            return from.getBlockX() == to.getBlockX() && from.getBlockY() == to.getBlockY() && from.getBlockZ() == to.getBlockZ()
                    && from.getWorld().equals(to.getWorld());
        }

        /** Fires what the move causes; false if a region handler refused it. */
        static boolean cross(Player player, Location from, Location to) {
            Integrations integrations = Integrations.current();
            if (integrations != null && fires(RegionEnterEvent.getHandlerList(), RegionLeaveEvent.getHandlerList())) {
                List<Region> before = integrations.regionsAt(from);
                List<Region> after = integrations.regionsAt(to);
                for (Region region : before) {
                    if (after.stream().noneMatch(region::isSame) && !new RegionLeaveEvent(player, region, from, to).callEvent()) {
                        return false;
                    }
                }
                for (Region region : after) {
                    if (before.stream().noneMatch(region::isSame) && !new RegionEnterEvent(player, region, from, to).callEvent()) {
                        return false;
                    }
                }
            }
            boolean sameChunk = from.getBlockX() >> 4 == to.getBlockX() >> 4 && from.getBlockZ() >> 4 == to.getBlockZ() >> 4
                    && from.getWorld().equals(to.getWorld());
            if (!sameChunk && fires(PlayerChunkChangeEvent.getHandlerList())) {
                new PlayerChunkChangeEvent(player, chunk(from), chunk(to)).callEvent();
            }
            return true;
        }

        /** A teleport can lead to a chunk that is not loaded, or on Folia to one another thread owns: only name it. */
        private static Chunk chunk(Location location) {
            return location.getWorld().getChunkAt(location.getBlockX() >> 4, location.getBlockZ() >> 4, false);
        }

        private static boolean fires(HandlerList... handlers) {
            for (HandlerList list : handlers) {
                if (list.getRegisteredListeners().length > 0) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * Folia fires no event for a teleport. It shows when the player next moves: from somewhere else than
     * where the last move ended. A refused teleport is taken back then.
     */
    private static final class FoliaMovement extends Movement {

        private final Map<UUID, Location> last = new ConcurrentHashMap<>();

        @Override
        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        public void onMove(PlayerMoveEvent event) {
            Player player = event.getPlayer();
            Location before = last.get(player.getUniqueId());
            if (before != null && !sameBlock(before, event.getFrom())
                    && !cross(player, before, event.getFrom())) {
                player.teleportAsync(before);
                return;
            }
            super.onMove(event);
            last.put(player.getUniqueId(), event.isCancelled() ? event.getFrom() : event.getTo());
        }

        @EventHandler
        public void onQuit(PlayerQuitEvent event) {
            last.remove(event.getPlayer().getUniqueId());
        }
    }
}
