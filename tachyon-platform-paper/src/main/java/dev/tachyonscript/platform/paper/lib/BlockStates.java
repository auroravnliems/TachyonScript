package dev.tachyonscript.platform.paper.lib;

import dev.tachyonscript.api.natives.ScriptError;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import org.bukkit.block.Banner;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Campfire;
import org.bukkit.block.CreatureSpawner;
import org.bukkit.block.Lidded;
import org.bukkit.block.Lockable;
import org.bukkit.block.Skull;
import org.bukkit.block.banner.Pattern;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

/** The data of furnaces, spawners, beacons, heads and other blocks with a block entity. */
public final class BlockStates {

    private BlockStates() {
    }

    /** Reads a block of a kind, or gives null for blocks of another kind. */
    public static <T, R> R read(Block block, Class<T> type, Function<T, R> getter) {
        BlockState state = block.getState(false);
        return type.isInstance(state) ? getter.apply(type.cast(state)) : null;
    }

    /** The live state of a block (changes apply at once), or an error naming what it lacks. */
    public static <T> T require(Block block, Class<T> type, String what) {
        return cast(block, block.getState(false), type, what);
    }

    private static <T> T cast(Block block, BlockState state, Class<T> type, String what) {
        if (!type.isInstance(state)) {
            throw new ScriptError(Texts.keyText(block.getType().getKey()) + " has no " + what + ".");
        }
        return type.cast(state);
    }

    /** Changes a snapshot of the block's state and writes it back, which also tells nearby clients. */
    public static <T> void edit(Block block, Class<T> type, String what, Consumer<T> change) {
        BlockState state = block.getState();
        change.accept(cast(block, state, type, what));
        state.update(true, false);
    }

    /** Sets both limits in the order the server accepts: the minimum may never exceed the maximum. */
    public static void spawnerDelays(CreatureSpawner spawner, int min, int max) {
        if (min < 0 || max < 1) {
            throw new ScriptError("The shortest spawner delay is at least 0 and the longest at least 1.");
        }
        spawner.setMinSpawnDelay(0);
        spawner.setMaxSpawnDelay(max);
        spawner.setMinSpawnDelay(min);
    }

    public static String skullTexture(Skull skull) {
        ResolvableProfile profile = skull.getProfile();
        return profile == null ? null : ItemData.texture(profile.properties());
    }

    public static void setSkullTexture(Skull skull, String texture) {
        skull.setProfile(texture == null ? null : ResolvableProfile.resolvableProfile(ItemData.profile(texture)));
    }

    public static List<Object> patterns(Block block) {
        List<Object> patterns = read(block, Banner.class, banner -> new ArrayList<>(banner.getPatterns()));
        return patterns == null ? new ArrayList<>() : patterns;
    }

    public static void setPatterns(Block block, List<Object> patterns) {
        edit(block, Banner.class, "banner patterns",
                banner -> banner.setPatterns(patterns.stream().map(Pattern.class::cast).toList()));
    }

    public static boolean lidOpen(Block block) {
        return block.getState(false) instanceof Lidded lidded && lidded.isOpen();
    }

    public static void setLidOpen(Block block, boolean open) {
        Lidded lidded = require(block, Lidded.class, "lid");
        if (open) {
            lidded.open();
        } else {
            lidded.close();
        }
    }

    public static void lock(Block block, ItemStack key) {
        edit(block, Lockable.class, "lock", lockable -> lockable.setLockItem(key));
    }

    private static int campfireSlot(int slot) {
        if (slot < 0 || slot > 3) {
            throw new ScriptError("Campfire slots go from 0 to 3, not " + slot + ".");
        }
        return slot;
    }

    public static ItemStack campfireItem(Block block, int slot) {
        campfireSlot(slot);
        return read(block, Campfire.class, campfire -> Items.orNull(campfire.getItem(slot)));
    }

    public static void setCampfireItem(Block block, int slot, ItemStack item, long millis) {
        campfireSlot(slot);
        edit(block, Campfire.class, "cooking slots", campfire -> {
            campfire.setItem(slot, item);
            campfire.setCookTime(slot, 0);
            campfire.setCookTimeTotal(slot, Ticks.of(millis));
        });
    }
}
