package dev.tachyonscript.platform.paper.lib;

import dev.tachyonscript.api.natives.ScriptError;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Keyed;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.entity.AbstractVillager;
import org.bukkit.entity.Axolotl;
import org.bukkit.entity.Cat;
import org.bukkit.entity.Chicken;
import org.bukkit.entity.Cow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Fox;
import org.bukkit.entity.Frog;
import org.bukkit.entity.Horse;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Llama;
import org.bukkit.entity.Mob;
import org.bukkit.entity.MushroomCow;
import org.bukkit.entity.Parrot;
import org.bukkit.entity.Pig;
import org.bukkit.entity.Player;
import org.bukkit.entity.Rabbit;
import org.bukkit.entity.TropicalFish;
import org.bukkit.entity.Villager;
import org.bukkit.entity.Wolf;
import org.bukkit.entity.ZombieVillager;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Merchant;
import org.bukkit.inventory.MerchantRecipe;
import org.bukkit.inventory.MenuType;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Variants, trades, leashes and other settings of particular mobs. */
public final class Mobs {

    private Mobs() {
    }

    /** The entity as the type an operation needs, or an error naming the operation. */
    public static <T> T require(Entity entity, Class<T> type, String action) {
        if (!type.isInstance(entity)) {
            throw new ScriptError(Texts.keyText(entity.getType()) + " cannot " + action + ".");
        }
        return type.cast(entity);
    }

    /** An enum constant by its lower-case name, or an error listing the valid names. */
    public static <E extends Enum<E>> E constant(Class<E> type, String name, String what) {
        for (E constant : type.getEnumConstants()) {
            if (constant.name().equalsIgnoreCase(name.strip())) {
                return constant;
            }
        }
        throw unknown(name, what, enumNames(type));
    }

    private static ScriptError unknown(String name, String what, List<String> valid) {
        return new ScriptError("Unknown " + what + " '" + name + "' (use one of: " + String.join(", ", valid) + ").");
    }

    private static <E extends Enum<E>> List<String> enumNames(Class<E> type) {
        return Arrays.stream(type.getEnumConstants()).map(Texts::enumText).toList();
    }

    // ------------------------------------------------------------------ variants

    /** The variant of one mob: its current name, the valid names, and how to change it. */
    private record Variant(Supplier<String> name, Supplier<List<String>> names, Consumer<String> change) {
    }

    private static <E extends Enum<E>> Variant ofEnum(Class<E> type, Supplier<E> getter, Consumer<E> setter) {
        return new Variant(() -> Texts.enumText(getter.get()), () -> enumNames(type),
                name -> setter.accept(constant(type, name, "variant")));
    }

    private static <T extends Keyed> Variant ofRegistry(RegistryKey<T> key, Supplier<T> getter, Consumer<T> setter) {
        Registry<T> registry = RegistryAccess.registryAccess().getRegistry(key);
        Supplier<List<String>> names = () -> registry.stream().map(value -> Texts.keyText(registry.getKeyOrThrow(value))).toList();
        return new Variant(() -> Texts.keyText(registry.getKeyOrThrow(getter.get())), names, name -> {
            NamespacedKey id = NamespacedKey.fromString(name.strip().toLowerCase(Locale.ROOT));
            T value = id == null ? null : registry.get(id);
            if (value == null) {
                throw unknown(name, "variant", names.get());
            }
            setter.accept(value);
        });
    }

    private static Variant find(Entity entity) {
        return switch (entity) {
            case Axolotl mob -> ofEnum(Axolotl.Variant.class, mob::getVariant, mob::setVariant);
            case Cat mob -> ofRegistry(RegistryKey.CAT_VARIANT, mob::getCatType, mob::setCatType);
            case Chicken mob -> ofRegistry(RegistryKey.CHICKEN_VARIANT, mob::getVariant, mob::setVariant);
            case Cow mob -> ofRegistry(RegistryKey.COW_VARIANT, mob::getVariant, mob::setVariant);
            case Fox mob -> ofEnum(Fox.Type.class, mob::getFoxType, mob::setFoxType);
            case Frog mob -> ofRegistry(RegistryKey.FROG_VARIANT, mob::getVariant, mob::setVariant);
            case Horse mob -> ofEnum(Horse.Color.class, mob::getColor, mob::setColor);
            case Llama mob -> ofEnum(Llama.Color.class, mob::getColor, mob::setColor);
            case MushroomCow mob -> ofEnum(MushroomCow.Variant.class, mob::getVariant, mob::setVariant);
            case Parrot mob -> ofEnum(Parrot.Variant.class, mob::getVariant, mob::setVariant);
            case Pig mob -> ofRegistry(RegistryKey.PIG_VARIANT, mob::getVariant, mob::setVariant);
            case Rabbit mob -> ofEnum(Rabbit.Type.class, mob::getRabbitType, mob::setRabbitType);
            case TropicalFish mob -> ofEnum(TropicalFish.Pattern.class, mob::getPattern, mob::setPattern);
            case Villager mob -> ofRegistry(RegistryKey.VILLAGER_TYPE, mob::getVillagerType, mob::setVillagerType);
            case ZombieVillager mob -> ofRegistry(RegistryKey.VILLAGER_TYPE, mob::getVillagerType, mob::setVillagerType);
            case Wolf mob -> ofRegistry(RegistryKey.WOLF_VARIANT, mob::getVariant, mob::setVariant);
            default -> null;
        };
    }

    public static String variant(Entity entity) {
        Variant variant = find(entity);
        return variant == null ? null : variant.name().get();
    }

    public static List<Object> variants(Entity entity) {
        Variant variant = find(entity);
        return variant == null ? new ArrayList<>() : new ArrayList<>(variant.names().get());
    }

    public static void setVariant(Entity entity, String name) {
        Variant variant = find(entity);
        if (variant == null) {
            throw new ScriptError(Texts.keyText(entity.getType()) + " has no variants.");
        }
        if (name == null) {
            throw unknown("null", "variant", variant.names().get());
        }
        variant.change().accept(name);
    }

    // ------------------------------------------------------------------ actions

    public static Entity copy(Entity entity, Location location) {
        if (entity instanceof Player) {
            throw new ScriptError("Players cannot be copied.");
        }
        return entity.copy(location);
    }

    public static void hurtAnimation(Entity entity) {
        Set<Player> viewers = entity.getTrackedBy();
        List<Player> targets = new ArrayList<>(viewers);
        // The tracker never lists a player as watching themselves.
        if (entity instanceof Player self && !viewers.contains(self)) {
            targets.add(self);
        }
        entity.broadcastHurtAnimation(targets);
    }

    public static boolean blocking(LivingEntity entity) {
        return entity instanceof HumanEntity human && human.isBlocking();
    }

    public static void knockback(LivingEntity entity, double strength, Location from) {
        Location to = entity.getLocation();
        double x = from.getX() - to.getX();
        double z = from.getZ() - to.getZ();
        if (x == 0 && z == 0) {
            // Same spot: push along the entity's own facing instead of dividing by zero.
            x = -to.getDirection().getX();
            z = -to.getDirection().getZ();
        }
        entity.knockback(strength, x, z);
    }

    public static void leash(LivingEntity entity, Entity holder) {
        if (!entity.setLeashHolder(holder) && holder != null) {
            throw new ScriptError(Texts.keyText(entity.getType()) + " cannot be leashed.");
        }
    }

    public static Location destination(Mob mob) {
        var path = mob.getPathfinder().getCurrentPath();
        return path == null ? null : path.getFinalPoint();
    }

    // ------------------------------------------------------------------ trades

    public static MerchantRecipe trade(ItemStack result, List<Object> ingredients, int maxUses) {
        if (ingredients.isEmpty() || ingredients.size() > 2) {
            throw new ScriptError("A trade takes one or two ingredients, not " + ingredients.size() + ".");
        }
        MerchantRecipe trade = new MerchantRecipe(result, Math.max(0, maxUses));
        for (Object ingredient : ingredients) {
            trade.addIngredient((ItemStack) ingredient);
        }
        return trade;
    }

    private static List<MerchantRecipe> recipes(List<Object> trades) {
        return trades.stream().map(MerchantRecipe.class::cast).toList();
    }

    public static void setTrades(AbstractVillager villager, List<Object> trades) {
        villager.setRecipes(recipes(trades));
    }

    public static void openTrades(Player player, Component title, List<Object> trades) {
        Merchant merchant = Bukkit.createMerchant();
        merchant.setRecipes(recipes(trades));
        MenuType.MERCHANT.builder().title(title).merchant(merchant).build(player).open();
    }
}
