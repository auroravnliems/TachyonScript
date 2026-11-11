package dev.tachyonscript.platform.paper.integration.event;

import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;

/** A MythicMobs mob died; its MythicMobs drops can be changed. */
public final class MythicDeathEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Entity entity;
    private final String mobType;
    private final double level;
    private final LivingEntity killer;
    private List<ItemStack> drops;

    public MythicDeathEvent(boolean async, Entity entity, String mobType, double level, LivingEntity killer, List<ItemStack> drops) {
        super(async);
        this.entity = entity;
        this.mobType = mobType;
        this.level = level;
        this.killer = killer;
        this.drops = new ArrayList<>(drops == null ? List.of() : drops);
    }

    public Entity entity() {
        return entity;
    }

    public String mobType() {
        return mobType;
    }

    public double level() {
        return level;
    }

    /** The killer, or {@code null}. */
    public LivingEntity killer() {
        return killer;
    }

    /** A copy of the drops. */
    public List<Object> drops() {
        return new ArrayList<>(drops);
    }

    /** Replaces the drops; null elements are ignored. */
    public void drops(List<?> drops) {
        List<ItemStack> items = new ArrayList<>();
        for (Object item : drops) {
            if (item instanceof ItemStack stack) {
                items.add(stack);
            }
        }
        this.drops = items;
    }

    /** The drops as they are after the handlers ran. */
    public List<ItemStack> finalDrops() {
        return drops;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }
}
