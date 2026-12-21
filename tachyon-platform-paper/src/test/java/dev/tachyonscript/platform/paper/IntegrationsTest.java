package dev.tachyonscript.platform.paper;

import dev.tachyonscript.api.natives.ScriptError;
import dev.tachyonscript.runtime.error.ScriptRuntimeException;
import dev.tachyonscript.api.natives.ScriptFunction;
import dev.tachyonscript.compiler.InternalErrorHandler;
import dev.tachyonscript.engine.EngineOptions;
import dev.tachyonscript.engine.ScriptEngine;
import dev.tachyonscript.engine.spi.EngineLogger;
import dev.tachyonscript.engine.spi.EventBridge;
import dev.tachyonscript.engine.spi.Platform;
import dev.tachyonscript.engine.spi.PlayerDirectory;
import dev.tachyonscript.language.source.SourceFile;
import dev.tachyonscript.platform.paper.integration.Integrations;
import dev.tachyonscript.platform.paper.integration.content.ContentEvents;
import dev.tachyonscript.platform.paper.integration.content.ContentProvider;
import dev.tachyonscript.platform.paper.integration.event.ContentBlockBreakEvent;
import dev.tachyonscript.platform.paper.integration.packets.MetadataIndex;
import dev.tachyonscript.platform.paper.integration.packets.PacketLayer;
import dev.tachyonscript.platform.paper.integration.packets.PacketSubscription;
import dev.tachyonscript.platform.paper.integration.packets.VirtualEntity;
import dev.tachyonscript.runtime.interpreter.Interpreter;
import dev.tachyonscript.stdlib.StandardLibrary;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredListener;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

/** content.*, packets.* and virtual entities through the real compiler, runtime and generated bindings. */
class IntegrationsTest {

    private ScriptEngine engine;
    private PaperContext context;
    private Plugin plugin;

    /** An in-memory content plugin. */
    private static final class FakeContent implements ContentProvider {
        final String name;
        final Set<String> items;
        final Map<Block, String> blocks = new HashMap<>();
        final List<String> placed = new ArrayList<>();
        final Map<String, Component> glyphs = new HashMap<>();

        FakeContent(String name, Set<String> items) {
            this.name = name;
            this.items = items;
        }

        @Override public String name() { return name; }
        @Override public boolean ready() { return true; }
        @Override public ItemStack item(String id, int amount) { return null; }
        @Override public boolean exists(String id) { return items.contains(id); }
        @Override public String id(ItemStack item) { return null; }
        @Override public Collection<String> ids() { return List.copyOf(items); }
        @Override public Listener bridge(ContentEvents events) { return new Listener() { }; }

        @Override
        public boolean placeBlock(String id, Location location) {
            if (!items.contains(id)) {
                return false;
            }
            placed.add(id + "@" + location.getBlockX());
            return true;
        }

        @Override public String blockId(Block block) { return blocks.get(block); }
        @Override public Component glyph(String id) { return glyphs.get(id); }
    }

    /** A packet layer that records what the scripts asked for. */
    private static final class FakeLayer implements PacketLayer {
        final AtomicInteger ids = new AtomicInteger(1000);
        final List<VirtualEntity> registered = new ArrayList<>();
        final List<VirtualEntity> unregistered = new ArrayList<>();
        final List<PacketSubscription> subscriptions = new ArrayList<>();
        World allocationWorld;
        int metadataUpdates;
        int cancelled;

        @Override public void start() { }
        @Override public void stop() { }
        @Override public MetadataIndex indices() { return null; }
        @Override public int nextEntityId(World world) {
            allocationWorld = world;
            return ids.incrementAndGet();
        }
        @Override public void register(VirtualEntity entity) { registered.add(entity); }
        @Override public void unregister(VirtualEntity entity) { unregistered.add(entity); }
        @Override public void sendMetadata(VirtualEntity entity) { metadataUpdates++; }
        @Override public void sendTeleport(VirtualEntity entity) { }
        @Override public void sendEquipment(VirtualEntity entity) { }
        @Override public void sendMount(VirtualEntity entity, Entity previousVehicle) { }
        @Override public void despawn(VirtualEntity entity, Player viewer) { }
        @Override public int virtualCount() { return registered.size() - unregistered.size(); }
        @Override public Object viewGlowing(PaperContext context, Player viewer, Entity target, Boolean glowing) { return new Object(); }
        @Override public Object viewName(PaperContext context, Player viewer, Entity target, Component name, boolean clear) { return new Object(); }
        @Override public String clientVersion(Player player) { return "26.3"; }
        @Override public int protocolVersion(Player player) { return 777; }

        @Override
        public PacketSubscription subscribe(PaperContext context, boolean outgoing, List<String> types, ScriptFunction handler) {
            PacketSubscription subscription = new PacketSubscription(outgoing, types, handler, () -> cancelled++);
            subscriptions.add(subscription);
            return subscription;
        }
    }

    private void start(List<SourceFile> sources) {
        var registry = StandardLibrary.registry();
        plugin = BukkitFakes.fake(Plugin.class, Map.of("getName", a -> "IntegrationsTest",
                "getDataFolder", a -> new File("build/tmp/integrations-test"), "isEnabled", a -> true));
        var threads = new BukkitFakes.InlineThreading(false);
        context = new PaperContext(plugin, threads);
        var bindings = PaperPlatform.builtInBindings(context, threads, Logger.getLogger("IntegrationsTest"), () -> false);
        var events = BukkitFakes.fake(EventBridge.class, Map.of("activeEventsChanged", a -> null, "isCancelled", a -> false));
        var logger = BukkitFakes.fake(EngineLogger.class, Map.of("info", a -> null, "warn", a -> null,
                "error", a -> { fail("Unexpected engine error: " + a[0]); return null; }));
        var players = BukkitFakes.fake(PlayerDirectory.class, Map.of("id", a -> ((Player) a[0]).getUniqueId(),
                "name", a -> "Tester"));
        Platform platform = BukkitFakes.fake(Platform.class, Map.of(
                "bindings", a -> bindings, "text", a -> new AdventureTextService(), "events", a -> events,
                "logger", a -> logger, "scheduler", a -> InlineScheduler.INSTANCE,
                "commands", a -> InlineScheduler.NO_COMMANDS, "arguments", a -> new PaperArgumentTypes(registry, bindings),
                "players", a -> players));
        engine = new ScriptEngine(registry, platform, EngineOptions.DEFAULT, InternalErrorHandler.IGNORE);
        context.attach(engine);
        var report = engine.load(() -> sources);
        assertTrue(report.activated() && report.failed().isEmpty(), () -> report.toString());
    }

    /** Makes these providers and this packet layer the running integrations, as the plugin would on a server. */
    private void install(List<ContentProvider> providers, PacketLayer layer) throws ReflectiveOperationException {
        Constructor<Integrations> constructor = Integrations.class.getDeclaredConstructor(Plugin.class, PaperContext.class);
        constructor.setAccessible(true);
        Integrations integrations = constructor.newInstance(plugin, context);
        set(integrations, "providers", List.copyOf(providers));
        set(integrations, "packets", layer);
        set(null, "current", integrations);
    }

    private static void set(Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = Integrations.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private Object call(String signature, Object... args) {
        return Interpreter.call(engine.generation().scripts().get("i.tys").linked().function(signature).orElseThrow(), args);
    }

    @AfterEach
    void stop() throws ReflectiveOperationException {
        set(null, "current", null);
        if (engine != null) {
            engine.shutdown();
        }
    }

    private static final String CONTENT = """
            function exists(id: string): bool { return content.exists(id) }
            function providers(): List<string> { return content.providers }
            function ids(provider: string): List<string> { return content.ids(provider) }
            function matches(id: string, pattern: string): bool { return content.matches(id, pattern) }
            function place(id: string, at: Location): bool { return content.placeBlock(id, at) }
            function blockId(block: Block): string? { return block.contentId }
            function glyph(id: string): Component? { return content.glyph(id) }
            function item(id: string): ItemStack? { return content.item(id) }
            function furniture(id: string, at: Location): Entity? { return content.placeFurniture(id, at) }
            function available(): bool { return content.available }
            """;

    @Test
    void idsResolveByProviderPrefixAliasAndConfiguredOrder() throws Exception {
        start(List.of(new SourceFile("i.tys", CONTENT)));
        FakeContent nexo = new FakeContent("nexo", Set.of("ruby"));
        FakeContent itemsadder = new FakeContent("itemsadder", Set.of("shop:ruby", "ruby"));
        itemsadder.glyphs.put("shop:heart", Component.text(""));
        install(List.of(nexo, itemsadder), null);
        World world = BukkitFakes.world("world");
        Location at = new Location(world, 7, 64, 0);

        assertEquals(List.of("nexo", "itemsadder"), call("providers()"));
        assertEquals(true, call("exists(string)", "ruby"));
        assertEquals(true, call("exists(string)", "ia:shop:ruby"));
        assertEquals(false, call("exists(string)", "oraxen:ruby"), "a provider that is not installed knows nothing");
        assertEquals(List.of("nexo:ruby"), call("ids(string)", "nexo"));
        assertEquals(true, call("matches(string, string)", "nexo:ruby", "ruby"));
        assertEquals(false, call("matches(string, string)", "nexo:ruby", "itemsadder:ruby"));
        assertEquals(true, call("matches(string, string)", "itemsadder:shop:ruby", "IA:shop:ruby"));

        // A bare id goes to the first provider that has it; a qualified id only to its provider.
        assertEquals(true, call("place(string, Location)", "ruby", at));
        assertEquals(List.of("ruby@7"), nexo.placed);
        assertTrue(itemsadder.placed.isEmpty());
        assertEquals(true, call("place(string, Location)", "itemsadder:ruby", at));
        assertEquals(List.of("ruby@7"), itemsadder.placed);
        assertEquals(false, call("place(string, Location)", "nexo:unknown", at));
        ScriptRuntimeException missing = assertThrows(ScriptRuntimeException.class, () -> call("place(string, Location)", "oraxen:ruby", at));
        assertTrue(missing.getMessage().contains("Oraxen is not installed"), missing.getMessage());

        Block block = BukkitFakes.block(at, Material.NOTE_BLOCK);
        itemsadder.blocks.put(block, "shop:ruby");
        assertEquals("itemsadder:shop:ruby", call("blockId(Block)", block));
        assertEquals("", PlainTextComponentSerializer.plainText().serialize((Component) call("glyph(string)", "shop:heart")));
        assertNull(call("glyph(string)", "unknown"));
    }

    @Test
    void withoutProvidersReadsAreNeutralAndActionsExplainWhatIsMissing() throws Exception {
        start(List.of(new SourceFile("i.tys", CONTENT)));
        install(List.of(), null);
        Location at = new Location(BukkitFakes.world("world"), 0, 64, 0);
        assertEquals(false, call("available()"));
        assertNull(call("item(string)", "nexo:ruby"));
        assertEquals(List.of(), call("providers()"));
        ScriptRuntimeException error = assertThrows(ScriptRuntimeException.class, () -> call("furniture(string, Location)", "chair", at));
        assertTrue(error.getMessage().contains("no content plugin"), error.getMessage());
    }

    private static final String PACKETS = """
            function hologram(at: Location): int {
                let h = Hologram(at, "<gold>Hello")
                h.textOpacity = 128
                h.billboard = Billboard.VERTICAL
                return h.id
            }
            function listen(): bool {
                let s = packets.onReceive(["CHAT_MESSAGE"], view => { view.cancelled = true })
                return s.active
            }
            function wrongProperty(at: Location) {
                let display = VirtualEntity(EntityType.ITEM_DISPLAY, at)
                display.text = "not an item display property"
            }
            function count(): int { return packets.virtualCount }
            function available(): bool { return packets.available }
            """;

    @Test
    void virtualEntitiesAndPacketHandlersBelongToTheirScriptAndEndWithIt() throws Exception {
        List<SourceFile> sources = List.of(new SourceFile("i.tys", PACKETS));
        start(sources);
        FakeLayer layer = new FakeLayer();
        install(List.of(), layer);
        Location at = new Location(BukkitFakes.world("world"), 0, 64, 0);

        assertEquals(true, call("available()"));
        int id = (Integer) call("hologram(Location)", at);
        assertEquals(1001, id);
        assertSame(at.getWorld(), layer.allocationWorld);
        VirtualEntity hologram = layer.registered.getFirst();
        assertEquals("Hello", PlainTextComponentSerializer.plainText().serialize(hologram.text()));
        assertEquals(128, hologram.textOpacity());
        assertTrue(layer.metadataUpdates >= 3, "each change is sent to the viewers");
        assertEquals(true, call("listen()"));
        assertEquals(List.of("CHAT_MESSAGE"), layer.subscriptions.getFirst().types());
        assertEquals(1, call("count()"));

        ScriptRuntimeException wrong = assertThrows(ScriptRuntimeException.class, () -> call("wrongProperty(Location)", at));
        assertTrue(wrong.getMessage().contains("only applies to TEXT_DISPLAY"), wrong.getMessage());

        // Reloading the script releases everything it created.
        assertTrue(engine.reload(() -> sources, Set.of("i.tys")).activated());
        assertTrue(layer.unregistered.contains(hologram));
        assertTrue(hologram.removed());
        assertEquals(1, layer.cancelled);
        assertFalse(layer.subscriptions.getFirst().active());
        assertThrows(ScriptError.class, () -> hologram.text(Component.text("changed after removal")));
    }

    @Test
    void withoutPacketEventsVirtualEntitiesAreAnErrorNamingIt() throws Exception {
        start(List.of(new SourceFile("i.tys", PACKETS)));
        install(List.of(), null);
        Location at = new Location(BukkitFakes.world("world"), 0, 64, 0);
        assertEquals(false, call("available()"));
        assertEquals(0, call("count()"));
        ScriptRuntimeException error = assertThrows(ScriptRuntimeException.class, () -> call("hologram(Location)", at));
        assertTrue(error.getMessage().contains("PacketEvents is not installed"), error.getMessage());
    }

    /** A provider's own event, as Nexo, Oraxen or ItemsAdder would fire it. */
    private static final class ProviderEvent extends Event implements Cancellable {
        private static final HandlerList HANDLERS = new HandlerList();
        private boolean cancelled;

        @Override public boolean isCancelled() { return cancelled; }
        @Override public void setCancelled(boolean cancel) { cancelled = cancel; }
        @Override public HandlerList getHandlers() { return HANDLERS; }
    }

    @Test
    void providerEventsAreBuiltOnlyWhenHandledAndCancellationFlowsBack() {
        plugin = BukkitFakes.fake(Plugin.class, Map.of("getName", a -> "IntegrationsTest", "isEnabled", a -> true));
        Player player = BukkitFakes.fake(Player.class, Map.of());
        List<Event> fired = new ArrayList<>();
        ContentEvents events = new ContentEvents(name -> { }, event -> {
            fired.add(event);
            ((Cancellable) event).setCancelled(true); // a script handler cancels
        });
        ProviderEvent source = new ProviderEvent();
        AtomicBoolean built = new AtomicBoolean();

        events.fire(source, ContentBlockBreakEvent.getHandlerList(), () -> {
            built.set(true);
            return new ContentBlockBreakEvent(false, "nexo", "ruby_ore", player, false, null);
        });
        assertFalse(built.get(), "nothing handles the event: it is not even created");
        assertFalse(source.isCancelled());

        RegisteredListener listener = new RegisteredListener(new Listener() { }, (l, e) -> { }, EventPriority.NORMAL, plugin, false);
        ContentBlockBreakEvent.getHandlerList().register(listener);
        try {
            events.fire(source, ContentBlockBreakEvent.getHandlerList(),
                    () -> new ContentBlockBreakEvent(false, "nexo", "ruby_ore", player, false, null));
            assertEquals(1, fired.size());
            assertEquals("nexo:ruby_ore", ((ContentBlockBreakEvent) fired.getFirst()).id());
            assertTrue(source.isCancelled(), "cancelling in the script cancels the plugin's action");
        } finally {
            ContentBlockBreakEvent.getHandlerList().unregister(listener);
        }
    }
}
