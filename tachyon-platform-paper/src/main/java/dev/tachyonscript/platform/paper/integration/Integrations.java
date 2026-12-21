package dev.tachyonscript.platform.paper.integration;

import dev.tachyonscript.platform.paper.PaperContext;
import dev.tachyonscript.platform.paper.integration.content.ContentEvents;
import dev.tachyonscript.platform.paper.integration.content.ContentProvider;
import dev.tachyonscript.platform.paper.integration.mythic.MythicHook;
import dev.tachyonscript.platform.paper.integration.packets.PacketLayer;
import dev.tachyonscript.platform.paper.integration.regions.Region;
import dev.tachyonscript.platform.paper.integration.regions.RegionProvider;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.event.server.PluginEnableEvent;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Level;
import java.util.stream.Stream;

/**
 * The optional plugins TachyonScript works with: content providers (Nexo, Oraxen,
 * ItemsAdder, MythicMobs items), MythicMobs mobs and the PacketEvents packet layer.
 *
 * <p>Each integration class is loaded by name, and only while its plugin is enabled, so
 * TachyonScript runs (and every script compiles) without any of them. Integrations follow
 * plugins that are enabled or disabled later.
 */
public final class Integrations implements Listener {

    /** Settings from {@code integrations} in config.yml. */
    public record Settings(List<String> contentOrder, boolean packets) {
        public static final Settings DEFAULT = new Settings(List.of("nexo", "oraxen", "itemsadder", "mythic"), true);

        public Settings {
            contentOrder = List.copyOf(contentOrder);
        }
    }

    /** A known content provider: its name in ids, the plugin it needs and its implementation class. */
    private record Known(String name, String plugin, String implementation) {
    }

    private static final List<Known> CONTENT = List.of(
            new Known("nexo", "Nexo", "dev.tachyonscript.platform.paper.integration.nexo.NexoContent"),
            new Known("oraxen", "Oraxen", "dev.tachyonscript.platform.paper.integration.oraxen.OraxenContent"),
            new Known("itemsadder", "ItemsAdder", "dev.tachyonscript.platform.paper.integration.itemsadder.ItemsAdderContent"),
            new Known("mythic", "MythicMobs", "dev.tachyonscript.platform.paper.integration.mythic.MythicHook"));
    private static final List<Known> REGIONS = List.of(
            new Known("worldguard", "WorldGuard", "dev.tachyonscript.platform.paper.integration.regions.WorldGuardRegions"),
            new Known("griefprevention", "GriefPrevention", "dev.tachyonscript.platform.paper.integration.regions.GriefPreventionRegions"),
            new Known("residence", "Residence", "dev.tachyonscript.platform.paper.integration.regions.ResidenceRegions"));

    static final String PACKET_EVENTS = "packetevents";
    private static final String PACKET_LAYER = "dev.tachyonscript.platform.paper.integration.packets.PacketEventsLayer";

    private static volatile Settings settings = Settings.DEFAULT;
    private static volatile Integrations current;

    private final Plugin plugin;
    private final PaperContext context;
    private final ContentEvents events = new ContentEvents(name -> { });
    private final Map<String, Listener> bridges = new LinkedHashMap<>();
    private volatile List<ContentProvider> providers = List.of();
    private volatile List<RegionProvider> regions = List.of();
    private volatile MythicHook mythic;
    private volatile PacketLayer packets;

    private Integrations(Plugin plugin, PaperContext context) {
        this.plugin = plugin;
        this.context = context;
    }

    /** Uses new settings from the next {@link #start}. */
    public static void configure(Settings configured) {
        settings = configured;
    }

    /** The provider names TachyonScript can work with, in default order. */
    public static List<String> knownProviders() {
        return CONTENT.stream().map(Known::name).toList();
    }

    /** Connects every installed integration. */
    public static synchronized Integrations start(Plugin plugin, PaperContext context) {
        if (current != null) {
            current.shutdown();
        }
        Integrations started = new Integrations(plugin, context);
        Bukkit.getPluginManager().registerEvents(started, plugin);
        started.refresh();
        current = started;
        return started;
    }

    /** The running integrations, or {@code null} outside a server (tests, CLI). */
    public static Integrations current() {
        return current;
    }

    /** Content providers in resolution order (installed and enabled only). */
    public List<ContentProvider> providers() {
        return providers;
    }

    /** The installed provider of this name, or {@code null}. */
    public ContentProvider provider(String name) {
        for (ContentProvider provider : providers) {
            if (provider.name().equals(name)) {
                return provider;
            }
        }
        return null;
    }

    /** MythicMobs, or {@code null} if it is not installed. */
    public MythicHook mythic() {
        return mythic;
    }

    /** The region plugins that are installed and enabled. */
    public List<RegionProvider> regions() {
        return regions;
    }

    /** The regions of every region plugin at a location. */
    public List<Region> regionsAt(Location location) {
        return regions.stream().flatMap(provider -> provider.at(location).stream()).toList();
    }

    /** The packet layer, or {@code null} without PacketEvents (or with it disabled in the settings). */
    public PacketLayer packets() {
        return packets;
    }

    public PaperContext context() {
        return context;
    }

    public Plugin plugin() {
        return plugin;
    }

    private synchronized void refresh() {
        List<ContentProvider> found = new ArrayList<>();
        MythicHook foundMythic = null;
        for (Known known : ordered()) {
            if (!Bukkit.getPluginManager().isPluginEnabled(known.plugin())) {
                unbridge(known.name());
                continue;
            }
            ContentProvider provider = provider(known);
            if (provider == null) {
                continue;
            }
            found.add(provider);
            if (provider instanceof MythicHook hook) {
                foundMythic = hook;
            }
            if (!bridges.containsKey(known.name())) {
                try {
                    Listener bridge = provider.bridge(events);
                    Bukkit.getPluginManager().registerEvents(bridge, plugin);
                    bridges.put(known.name(), bridge);
                } catch (RuntimeException | LinkageError e) {
                    plugin.getLogger().log(Level.WARNING, "Cannot listen to " + known.plugin() + " events; content."
                            + " events from it will not fire: " + e, e);
                }
            }
        }
        providers = List.copyOf(found);
        mythic = foundMythic;
        refreshRegions();
        refreshPackets();
    }

    private void refreshRegions() {
        List<RegionProvider> found = new ArrayList<>();
        for (Known known : REGIONS) {
            if (!Bukkit.getPluginManager().isPluginEnabled(known.plugin())) {
                continue;
            }
            RegionProvider provider = regions.stream().filter(existing -> existing.name().equals(known.name())).findFirst()
                    .orElseGet(() -> create(known, RegionProvider.class, "regions.* sees its regions."));
            if (provider != null) {
                found.add(provider);
            }
        }
        regions = List.copyOf(found);
    }

    /** Loads the class working with a plugin, or logs why this version of the plugin does not fit. */
    private <T> T create(Known known, Class<T> type, String available) {
        try {
            T created = type.cast(Class.forName(known.implementation()).getConstructor().newInstance());
            plugin.getLogger().info(known.plugin() + " found: " + available);
            return created;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            plugin.getLogger().log(Level.WARNING, known.plugin() + " is installed but this version cannot be used by"
                    + " TachyonScript: " + e, e);
            return null;
        }
    }

    private void refreshPackets() {
        boolean wanted = settings.packets() && Bukkit.getPluginManager().isPluginEnabled(PACKET_EVENTS);
        if (wanted && packets == null) {
            try {
                PacketLayer layer = (PacketLayer) Class.forName(PACKET_LAYER).getConstructor(Integrations.class).newInstance(this);
                layer.start();
                packets = layer;
                plugin.getLogger().info("PacketEvents found: packets.* (virtual entities, per-viewer views, interception) is available.");
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                plugin.getLogger().log(Level.WARNING, "PacketEvents is installed but this version cannot be used: " + e, e);
            }
        } else if (!wanted && packets != null) {
            packets.stop();
            packets = null;
        }
    }

    private ContentProvider provider(Known known) {
        ContentProvider existing = provider(known.name());
        if (existing != null) {
            return existing;
        }
        return create(known, ContentProvider.class, "content ids '" + known.name() + ":...' are available.");
    }

    /** Known providers in the configured order; unknown names in the settings are ignored, missing ones appended. */
    private static List<Known> ordered() {
        List<Known> ordered = new ArrayList<>();
        for (String name : settings.contentOrder()) {
            for (Known known : CONTENT) {
                if (known.name().equals(name.toLowerCase(Locale.ROOT)) && !ordered.contains(known)) {
                    ordered.add(known);
                }
            }
        }
        for (Known known : CONTENT) {
            if (!ordered.contains(known)) {
                ordered.add(known);
            }
        }
        return ordered;
    }

    private void unbridge(String name) {
        Listener bridge = bridges.remove(name);
        if (bridge != null) {
            HandlerList.unregisterAll(bridge);
        }
    }

    private static boolean relevant(Plugin changed) {
        String name = changed.getName();
        return name.equals(PACKET_EVENTS) || Stream.concat(CONTENT.stream(), REGIONS.stream()).anyMatch(known -> known.plugin().equals(name));
    }

    @EventHandler
    public void enabled(PluginEnableEvent event) {
        if (relevant(event.getPlugin())) {
            refresh();
        }
    }

    @EventHandler
    public void disabled(PluginDisableEvent event) {
        if (relevant(event.getPlugin())) {
            // The plugin is still marked enabled while its disable event runs; drop it explicitly.
            String name = event.getPlugin().getName();
            synchronized (this) {
                if (name.equals(PACKET_EVENTS) && packets != null) {
                    packets.stop();
                    packets = null;
                }
                List<ContentProvider> kept = new ArrayList<>();
                for (ContentProvider provider : providers) {
                    boolean gone = CONTENT.stream().anyMatch(k -> k.name().equals(provider.name()) && k.plugin().equals(name));
                    if (gone) {
                        unbridge(provider.name());
                        if (provider == mythic) {
                            mythic = null;
                        }
                    } else {
                        kept.add(provider);
                    }
                }
                providers = List.copyOf(kept);
                regions = regions.stream().filter(provider -> REGIONS.stream()
                        .noneMatch(known -> known.name().equals(provider.name()) && known.plugin().equals(name))).toList();
            }
        }
    }

    /** Disconnects everything (plugin disable). */
    public synchronized void shutdown() {
        HandlerList.unregisterAll(this);
        for (Listener bridge : bridges.values()) {
            HandlerList.unregisterAll(bridge);
        }
        bridges.clear();
        if (packets != null) {
            packets.stop();
            packets = null;
        }
        providers = List.of();
        regions = List.of();
        mythic = null;
        if (current == this) {
            current = null;
        }
    }
}
