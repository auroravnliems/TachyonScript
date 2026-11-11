package dev.tachyonscript.platform.paper.integration.mythic;

import dev.tachyonscript.platform.paper.integration.content.ContentEvents;
import dev.tachyonscript.platform.paper.integration.content.ContentProvider;
import dev.tachyonscript.platform.paper.integration.event.MythicDeathEvent;
import dev.tachyonscript.platform.paper.integration.event.MythicSpawnEvent;
import io.lumine.mythic.api.exceptions.InvalidMobTypeException;
import io.lumine.mythic.bukkit.MythicBukkit;
import io.lumine.mythic.bukkit.events.MythicMobDeathEvent;
import io.lumine.mythic.bukkit.events.MythicMobSpawnEvent;
import io.lumine.mythic.bukkit.events.MythicReloadedEvent;
import io.lumine.mythic.core.mobs.ActiveMob;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * MythicMobs mobs and skills, and MythicMobs items as a content provider ({@code mythic:Id}).
 * Loaded only when MythicMobs is enabled.
 */
public final class MythicHook implements ContentProvider {

    private static final String NAME = "mythic";

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public boolean ready() {
        return true;
    }

    // ------------------------------------------------------------------ items

    @Override
    public ItemStack item(String id, int amount) {
        if (MythicBukkit.inst().getItemManager().getItem(id).isEmpty()) {
            return null;
        }
        return MythicBukkit.inst().getItemManager().getItemStack(id, amount);
    }

    @Override
    public boolean exists(String id) {
        return MythicBukkit.inst().getItemManager().getItem(id).isPresent();
    }

    @Override
    public String id(ItemStack item) {
        return MythicBukkit.inst().getItemManager().getMythicTypeFromItem(item);
    }

    @Override
    public Collection<String> ids() {
        return List.copyOf(MythicBukkit.inst().getItemManager().getItemNames());
    }

    // ------------------------------------------------------------------ mobs

    /** Spawns a mob; {@code null} if the type does not exist. */
    public Entity spawn(String type, Location location, double level) {
        try {
            return MythicBukkit.inst().getAPIHelper().spawnMythicMob(type, location, (int) Math.max(1, Math.round(level)));
        } catch (InvalidMobTypeException e) {
            return null;
        }
    }

    public boolean isMob(Entity entity) {
        return MythicBukkit.inst().getAPIHelper().isMythicMob(entity);
    }

    /** The internal name of the mob's type, or {@code null}. */
    public String mobType(Entity entity) {
        ActiveMob mob = MythicBukkit.inst().getAPIHelper().getMythicMobInstance(entity);
        return mob == null ? null : mob.getMobType();
    }

    /** The mob's level, or 0 for an entity that is not a MythicMobs mob. */
    public double level(Entity entity) {
        ActiveMob mob = MythicBukkit.inst().getAPIHelper().getMythicMobInstance(entity);
        return mob == null ? 0 : mob.getLevel();
    }

    public Collection<String> mobTypes() {
        return new ArrayList<>(MythicBukkit.inst().getMobManager().getMobNames());
    }

    public boolean castSkill(Entity caster, String skill, Entity target) {
        return target == null ? MythicBukkit.inst().getAPIHelper().castSkill(caster, skill)
                : MythicBukkit.inst().getAPIHelper().castSkill(caster, skill, target, target.getLocation(),
                        List.of(target), List.of(), 1f);
    }

    // ------------------------------------------------------------------ events

    @Override
    public Listener bridge(ContentEvents events) {
        return new Bridge(events);
    }

    /** MythicMobs' spawn/death/reload events as TachyonScript events. */
    public static final class Bridge implements Listener {

        private final ContentEvents events;

        Bridge(ContentEvents events) {
            this.events = events;
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void reloaded(MythicReloadedEvent event) {
            events.loaded(NAME, event.isAsynchronous());
        }

        @EventHandler(priority = EventPriority.HIGH)
        public void spawn(MythicMobSpawnEvent event) {
            if (MythicSpawnEvent.getHandlerList().getRegisteredListeners().length == 0) {
                return;
            }
            MythicSpawnEvent fired = new MythicSpawnEvent(event.isAsynchronous(), event.getEntity(),
                    event.getMobType().getInternalName(), event.getMobLevel(), Boolean.TRUE.equals(event.isFromMythicSpawner()),
                    event.isCancelled());
            Bukkit.getPluginManager().callEvent(fired);
            if (fired.level() != event.getMobLevel()) {
                event.setMobLevel(fired.level());
            }
            if (fired.isCancelled() != event.isCancelled()) {
                event.setCancelled(fired.isCancelled());
            }
        }

        @EventHandler(priority = EventPriority.HIGH)
        public void death(MythicMobDeathEvent event) {
            if (MythicDeathEvent.getHandlerList().getRegisteredListeners().length == 0) {
                return;
            }
            MythicDeathEvent fired = new MythicDeathEvent(event.isAsynchronous(), event.getEntity(),
                    event.getMobType().getInternalName(), event.getMobLevel(), event.getKiller(), event.getDrops());
            Bukkit.getPluginManager().callEvent(fired);
            event.setDrops(fired.finalDrops());
        }
    }
}
