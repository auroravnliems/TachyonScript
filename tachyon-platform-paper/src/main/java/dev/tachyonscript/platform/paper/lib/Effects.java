package dev.tachyonscript.platform.paper.lib;

import dev.tachyonscript.api.natives.ScriptError;
import dev.tachyonscript.api.value.Values;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Vibration;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.List;
import java.util.Locale;

/** Potion effect and particle helpers of the standard library bindings. */
public final class Effects {

    private Effects() {
    }

    public static PotionEffect of(PotionEffectType type, long durationMillis, int level) {
        return of(type, durationMillis, level, false, true);
    }

    /** A potion effect; level 1 is the normal strength, a negative duration lasts forever. */
    public static PotionEffect of(PotionEffectType type, long durationMillis, int level, boolean ambient, boolean particles) {
        if (level < 1 || level > 256) {
            throw new ScriptError("Potion effect levels go from 1 to 256, not " + level + ".");
        }
        int ticks = durationMillis < 0 ? PotionEffect.INFINITE_DURATION : Math.max(1, Ticks.of(durationMillis));
        return new PotionEffect(type, ticks, level - 1, ambient, particles);
    }

    public static String describe(PotionEffect effect) {
        String duration = effect.isInfinite() ? "forever" : Values.durationToString(effect.getDuration() * 50L);
        return Texts.keyText(effect.getType()) + " " + (effect.getAmplifier() + 1) + " (" + duration + ")";
    }

    /** Shows particles to one player, or to everyone near the location when {@code player} is null. */
    public static void particle(Player player, Particle particle, Location location, int count, double offsetX,
                                double offsetY, double offsetZ, double speed) {
        if (particle.getDataType() != Void.class) {
            throw new ScriptError("The particle " + Texts.keyText(particle) + " needs extra data (" + dataType(particle)
                    + "); pass it after the count or the speed.");
        }
        show(player, particle, location, count, offsetX, offsetY, offsetZ, speed, null);
    }

    /** Shows particles with data given by a script: a color, a block, an item, ... */
    public static void particle(Player player, Particle particle, Location location, int count, double offsetX,
                                double offsetY, double offsetZ, double speed, Object data) {
        show(player, particle, location, count, offsetX, offsetY, offsetZ, speed, data(particle, data));
    }

    private static void show(Player player, Particle particle, Location location, int count, double offsetX,
                             double offsetY, double offsetZ, double speed, Object data) {
        if (count < 0 || count > 10_000) {
            throw new ScriptError("Particle counts go from 0 to 10000, not " + count + ".");
        }
        if (player != null) {
            player.spawnParticle(particle, location, count, offsetX, offsetY, offsetZ, speed, data);
        } else {
            Worlds.world(location).spawnParticle(particle, location, count, offsetX, offsetY, offsetZ, speed, data);
        }
    }

    /** What a particle needs, in the words of the documentation. */
    public static String dataType(Particle particle) {
        return switch (particle.getDataType().getSimpleName()) {
            case "Void" -> "none";
            case "BlockData" -> "block";
            case "ItemStack" -> "item";
            case "DustOptions" -> "dust";
            case "DustTransition" -> "dust_transition";
            case "Integer" -> "int";
            case String other -> other.toLowerCase(Locale.ROOT);
        };
    }

    private static Object data(Particle particle, Object value) {
        Object converted = switch (dataType(particle)) {
            case "none" -> throw new ScriptError("The particle " + Texts.keyText(particle) + " takes no data.");
            case "block" -> value instanceof Material material && material.isBlock() ? material.createBlockData() : value;
            case "item" -> value instanceof Material material ? new ItemStack(material) : value;
            case "dust" -> value instanceof Color color ? new Particle.DustOptions(color, 1f) : value;
            case "dust_transition" -> value instanceof List<?> colors && colors.size() == 2
                    && colors.getFirst() instanceof Color from && colors.getLast() instanceof Color to
                    ? new Particle.DustTransition(from, to, 1f) : value;
            case "spell" -> value instanceof Color color ? new Particle.Spell(color, 1f) : value;
            case "trail" -> value instanceof Location target ? new Particle.Trail(target, Color.WHITE, 20) : value;
            case "vibration" -> value instanceof Location target
                    ? new Vibration(new Vibration.Destination.BlockDestination(target), 20) : value;
            case "float" -> value instanceof Number number ? number.floatValue() : value;
            case "int" -> value instanceof Number number ? number.intValue() : value;
            default -> value;
        };
        if (!particle.getDataType().isInstance(converted)) {
            throw new ScriptError("The particle " + Texts.keyText(particle) + " needs data of the kind "
                    + dataType(particle) + ".");
        }
        return converted;
    }

    public static void dust(Player player, Color color, double size, Location location, int count) {
        Particle.DustOptions options = new Particle.DustOptions(color, (float) Math.max(0.01, Math.min(4, size)));
        if (player != null) {
            player.spawnParticle(Particle.DUST, location, count, 0, 0, 0, 0, options);
        } else {
            World world = Worlds.world(location);
            world.spawnParticle(Particle.DUST, location, count, 0, 0, 0, 0, options);
        }
    }
}
