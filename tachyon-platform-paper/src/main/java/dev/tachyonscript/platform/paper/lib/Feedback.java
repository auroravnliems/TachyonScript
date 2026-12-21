package dev.tachyonscript.platform.paper.lib;

import com.google.common.io.ByteArrayDataOutput;
import com.google.common.io.ByteStreams;
import dev.tachyonscript.api.natives.ScriptError;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.resource.ResourcePackRequest;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/** Sounds by key, resource packs, proxy messages and typed damage. */
public final class Feedback {

    /** The channel BungeeCord and Velocity listen on. */
    private static final String PROXY_CHANNEL = "BungeeCord";
    private static final Pattern SHA1 = Pattern.compile("[0-9a-fA-F]{40}");

    private Feedback() {
    }

    /** A valid sound key; the client silently ignores malformed ones, so they are reported here. */
    public static String soundKey(String key) {
        NamespacedKey parsed = NamespacedKey.fromString(key.strip().toLowerCase(Locale.ROOT));
        if (parsed == null) {
            throw new ScriptError("Invalid sound '" + key + "' (expected a key like entity.pig.ambient or mypack:horn).");
        }
        return parsed.asString();
    }

    public static List<String> strings(List<Object> values) {
        return values.stream().map(String.class::cast).toList();
    }

    public static void openSign(Player player, Block block, Side side) {
        if (!(block.getState() instanceof Sign sign)) {
            throw new ScriptError(Texts.keyText(block.getType().getKey()) + " is not a sign.");
        }
        player.openSign(sign, side);
    }

    public static void wakeUp(Player player) {
        if (player.isSleeping()) {
            player.wakeup(false);
        }
    }

    public static void boost(Player player, ItemStack rocket) {
        if (rocket.getType() != Material.FIREWORK_ROCKET) {
            throw new ScriptError("Only firework rockets boost elytra, not " + Texts.keyText(rocket.getType().getKey()) + ".");
        }
        if (!player.isGliding()) {
            throw new ScriptError(player.getName() + " is not gliding.");
        }
        player.fireworkBoost(rocket);
    }

    // ------------------------------------------------------------------ resource packs

    public static UUID packId(String name) {
        return UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));
    }

    /** @param sha1 the hash of the file, or null: the client then downloads the pack every time */
    public static void sendPack(Player player, String id, String url, String sha1, boolean required, Component prompt) {
        if (sha1 != null && !SHA1.matcher(sha1).matches()) {
            throw new ScriptError("sha1 must be the file's SHA-1 hash with 40 hexadecimal characters, not '" + sha1 + "'.");
        }
        URI address;
        try {
            address = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw new ScriptError("Invalid resource pack address '" + url + "': " + e.getMessage());
        }
        player.sendResourcePacks(ResourcePackRequest.resourcePackRequest()
                .packs(ResourcePackInfo.resourcePackInfo(packId(id), address, sha1 == null ? "" : sha1.toLowerCase(Locale.ROOT)))
                .required(required).replace(false).prompt(prompt).build());
    }

    // ------------------------------------------------------------------ proxies

    public static void connect(Plugin plugin, Player player, String server) {
        proxyMessage(plugin, player, List.of("Connect", server));
    }

    public static void proxyMessage(Plugin plugin, Player player, List<Object> arguments) {
        plugin.getServer().getMessenger().registerOutgoingPluginChannel(plugin, PROXY_CHANNEL);
        ByteArrayDataOutput out = ByteStreams.newDataOutput();
        strings(arguments).forEach(out::writeUTF);
        player.sendPluginMessage(plugin, PROXY_CHANNEL, out.toByteArray());
    }

    // ------------------------------------------------------------------ damage and events

    public static void damage(LivingEntity victim, double amount, DamageType type, Entity attacker) {
        DamageSource.Builder source = DamageSource.builder(type);
        if (attacker != null) {
            source.withCausingEntity(attacker).withDirectEntity(attacker);
        }
        victim.damage(amount, source.build());
    }

    public static List<Object> viewers(AsyncChatEvent event) {
        return new ArrayList<>(event.viewers().stream().filter(Player.class::isInstance).toList());
    }

    /** Replaces the players among the viewers; the console and other audiences keep getting the message. */
    public static void setViewers(AsyncChatEvent event, List<Object> players) {
        event.viewers().removeIf(Player.class::isInstance);
        for (Object player : players) {
            event.viewers().add((Audience) player);
        }
    }

    public static void setItemsToKeep(PlayerDeathEvent event, List<Object> items) {
        event.getItemsToKeep().clear();
        for (Object item : items) {
            event.getItemsToKeep().add((ItemStack) item);
        }
    }
}
