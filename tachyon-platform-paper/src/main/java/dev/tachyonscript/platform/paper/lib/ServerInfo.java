package dev.tachyonscript.platform.paper.lib;

import io.papermc.paper.ban.BanListType;
import dev.tachyonscript.api.natives.ScriptError;
import dev.tachyonscript.platform.paper.PaperContext;
import com.google.common.net.InetAddresses;
import net.kyori.adventure.text.Component;
import org.bukkit.BanEntry;
import org.bukkit.Bukkit;
import org.bukkit.ServerTickManager;
import org.bukkit.ban.IpBanList;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.server.BroadcastMessageEvent;
import org.bukkit.plugin.Plugin;

import java.lang.management.ManagementFactory;
import java.net.InetAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Server performance and information helpers of the standard library bindings. */
public final class ServerInfo {

    private ServerInfo() {
    }

    /** Ticks per second over the last minute (20 when the server cannot tell, e.g. on Folia). */
    public static double tps() {
        try {
            return Math.min(20.0, Bukkit.getTPS()[0]);
        } catch (UnsupportedOperationException notSupported) {
            return 20.0;
        }
    }

    public static double mspt() {
        try {
            return Bukkit.getAverageTickTime();
        } catch (UnsupportedOperationException notSupported) {
            return 0;
        }
    }

    /** How long the server has been running, in milliseconds. */
    public static long uptime() {
        return ManagementFactory.getRuntimeMXBean().getUptime();
    }

    /**
     * Sends a message to every online player with a permission, and to the console.
     *
     * <p>{@code Bukkit.broadcast(message, permission)} only reaches the senders <em>subscribed</em>
     * to the permission. Bukkit subscribes a sender to the permissions plugins registered and to
     * those given to it explicitly, so a permission a script simply checks ({@code staff.alerts})
     * reached nobody — not even operators or the console — unless a permissions plugin granted it
     * by name. Asking every player instead follows {@code hasPermission}, like the rest of the
     * scripts do. The {@link BroadcastMessageEvent} is still fired, so chat bridges see it.
     */
    public static void broadcast(Component message, String permission) {
        Set<CommandSender> recipients = new LinkedHashSet<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.hasPermission(permission)) {
                recipients.add(player);
            }
        }
        recipients.add(Bukkit.getConsoleSender());
        BroadcastMessageEvent event = new BroadcastMessageEvent(!Bukkit.isPrimaryThread(), message, recipients);
        if (!event.callEvent()) {
            return;
        }
        for (CommandSender recipient : event.getRecipients()) {
            recipient.sendMessage(event.message());
        }
    }

    public static List<Object> plugins() {
        List<Object> names = new ArrayList<>();
        for (Plugin plugin : Bukkit.getPluginManager().getPlugins()) {
            names.add(plugin.getName());
        }
        return names;
    }

    // ------------------------------------------------------------------ address bans

    public static IpBanList ipBans() {
        return Bukkit.getBanList(BanListType.IP);
    }

    /** An address written in digits; a host name is refused, looking it up would stop the server. */
    public static InetAddress address(String text) {
        if (!InetAddresses.isInetAddress(text)) {
            throw new ScriptError("'" + text + "' is not an IP address.");
        }
        return InetAddresses.forString(text);
    }

    public static void banIp(String address, String reason, long durationMillis) {
        ipBans().addBan(address(address), reason, durationMillis > 0 ? Duration.ofMillis(durationMillis) : null, "TachyonScript");
    }

    public static List<Object> bannedIps() {
        List<Object> addresses = new ArrayList<>();
        for (BanEntry<InetAddress> entry : ipBans().<BanEntry<InetAddress>>getEntries()) {
            addresses.add(entry.getBanTarget().getHostAddress());
        }
        return addresses;
    }

    // ------------------------------------------------------------------ ticking and commands

    public static ServerTickManager ticking(PaperContext context) {
        if (context.folia()) {
            throw new ScriptError("The tick rate cannot be changed on Folia.");
        }
        return Bukkit.getServerTickManager();
    }

    public static List<Object> commands() {
        return new ArrayList<>(Bukkit.getCommandMap().getKnownCommands().values().stream().map(Command::getName).distinct().sorted().toList());
    }
}
