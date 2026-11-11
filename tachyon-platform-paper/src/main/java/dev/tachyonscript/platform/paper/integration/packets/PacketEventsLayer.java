package dev.tachyonscript.platform.paper.integration.packets;

import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent;
import com.destroystokyo.paper.event.player.PlayerPostRespawnEvent;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListener;
import com.github.retrooper.packetevents.event.PacketListenerCommon;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.event.ProtocolPacketEvent;
import com.github.retrooper.packetevents.manager.player.PlayerManager;
import com.github.retrooper.packetevents.protocol.ConnectionState;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.Equipment;
import com.github.retrooper.packetevents.protocol.player.InteractionHand;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.util.Quaternion4f;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3f;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientAttack;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientInteractEntity;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityEquipment;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityHeadLook;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityTeleport;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetPassengers;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import dev.tachyonscript.api.natives.ScriptError;
import dev.tachyonscript.api.natives.ScriptFunction;
import dev.tachyonscript.platform.paper.PaperContext;
import dev.tachyonscript.platform.paper.integration.Integrations;
import io.github.retrooper.packetevents.util.SpigotConversionUtil;
import io.papermc.paper.event.packet.PlayerChunkUnloadEvent;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

/**
 * The packet layer on PacketEvents. Loaded by name only when the {@code packetevents}
 * plugin is enabled.
 *
 * <p>Threads: the tracker runs on the async scheduler every 5 ticks; packet listeners run
 * on connection (Netty) threads; script changes come from any thread. Shared state is held
 * in concurrent collections, and packets are sent "silently" (past every packet listener,
 * including this one) because they are already final.
 */
public final class PacketEventsLayer implements PacketLayer, Listener {

    private static final long TRACKER_PERIOD_MS = 250;
    /** Flag bits of the shared entity flags byte. */
    private static final byte ON_FIRE = 0x01;
    private static final byte SNEAKING = 0x02;
    private static final byte SPRINTING = 0x08;
    private static final byte SWIMMING = 0x10;
    private static final byte INVISIBLE = 0x20;
    private static final byte GLOWING = 0x40;
    private static final byte GLIDING = (byte) 0x80;

    /** A per-viewer override of a real entity's outline and name. */
    private static final class View {
        volatile Boolean glowing;
        volatile boolean nameSet;
        volatile Component name;

        boolean empty() {
            return glowing == null && !nameSet;
        }
    }

    /** A script's packet handler. */
    private record Subscriber(PacketSubscription subscription, PaperContext context) {
    }

    private final Integrations owner;
    private final Plugin plugin;
    private final Map<Integer, VirtualEntity> entities = new ConcurrentHashMap<>();
    /** Vehicle entity id to the virtual entities riding it. */
    private final Map<Integer, Set<VirtualEntity>> mounts = new ConcurrentHashMap<>();
    /** Viewer to (entity id to override). */
    private final Map<UUID, Map<Integer, View>> views = new ConcurrentHashMap<>();
    private final Map<PacketTypeCommon, List<Subscriber>> incoming = new ConcurrentHashMap<>();
    private final Map<PacketTypeCommon, List<Subscriber>> outgoing = new ConcurrentHashMap<>();
    private MetadataIndex index;
    private PacketListenerCommon listener;
    private ScheduledTask tracker;

    public PacketEventsLayer(Integrations owner) {
        this.owner = owner;
        this.plugin = owner.plugin();
    }

    // =================================================================== lifecycle

    @Override
    public void start() {
        index = MetadataIndex.detect();
        plugin.getLogger().info("Packet metadata layout: " + index.calibratedCount() + "/" + index.size()
                + " indices read from the server" + (index.calibratedCount() == index.size() ? "." : " (others use the 1.21.x table)."));
        listener = PacketEvents.getAPI().getEventManager().registerListener(new Packets(), PacketListenerPriority.NORMAL);
        Bukkit.getPluginManager().registerEvents(this, plugin);
        tracker = Bukkit.getAsyncScheduler().runAtFixedRate(plugin, task -> track(), TRACKER_PERIOD_MS, TRACKER_PERIOD_MS,
                TimeUnit.MILLISECONDS);
    }

    @Override
    public void stop() {
        if (tracker != null) {
            tracker.cancel();
        }
        HandlerList.unregisterAll(this);
        if (listener != null) {
            try {
                PacketEvents.getAPI().getEventManager().unregisterListener(listener);
            } catch (RuntimeException | LinkageError ignored) {
                // PacketEvents is shutting down too.
            }
        }
        for (VirtualEntity entity : List.copyOf(entities.values())) {
            unregister(entity);
        }
        incoming.clear();
        outgoing.clear();
        views.clear();
        mounts.clear();
    }

    @Override
    public MetadataIndex indices() {
        return index;
    }

    private PlayerManager players() {
        return PacketEvents.getAPI().getPlayerManager();
    }

    private void send(Player player, PacketWrapper<?> packet) {
        try {
            players().sendPacketSilently(player, packet);
        } catch (RuntimeException e) {
            // The connection closed meanwhile; the quit event cleans up.
        }
    }

    // =================================================================== virtual entities

    @Override
    @SuppressWarnings("deprecation") // UnsafeValues is the only API that hands out server entity ids.
    public int nextEntityId() {
        return Bukkit.getUnsafe().nextEntityId();
    }

    @Override
    public void register(VirtualEntity entity) {
        entities.put(entity.id(), entity);
    }

    @Override
    public void unregister(VirtualEntity entity) {
        entities.remove(entity.id());
        for (UUID viewer : List.copyOf(entity.shown)) {
            Player player = Bukkit.getPlayer(viewer);
            entity.shown.remove(viewer);
            if (player != null) {
                send(player, new WrapperPlayServerDestroyEntities(entity.id()));
            }
        }
        for (Map.Entry<Integer, Set<VirtualEntity>> mount : mounts.entrySet()) {
            if (mount.getValue().remove(entity)) {
                mounts.computeIfPresent(mount.getKey(), (id, riders) -> riders.isEmpty() ? null : riders);
            }
        }
    }

    @Override
    public int virtualCount() {
        return entities.size();
    }

    /** Shows and hides virtual entities by world and distance. */
    private void track() {
        if (entities.isEmpty()) {
            return;
        }
        try {
            List<Player> online = new ArrayList<>(Bukkit.getOnlinePlayers());
            for (VirtualEntity entity : entities.values()) {
                Location at = entity.trackingLocation();
                for (Player player : online) {
                    boolean should = at != null && entity.canSee(player) && near(player, at, entity.range());
                    boolean shown = entity.shown.contains(player.getUniqueId());
                    if (should && !shown) {
                        spawn(entity, player);
                    } else if (!should && shown) {
                        despawn(entity, player);
                    }
                }
            }
        } catch (RuntimeException e) {
            plugin.getLogger().log(Level.WARNING, "Virtual entity tracking failed; it continues on the next pass.", e);
        }
    }

    private static boolean near(Player player, Location at, double range) {
        Location position = player.getLocation();
        World world = at.getWorld();
        if (world == null || !world.equals(position.getWorld())) {
            return false;
        }
        double limit = Math.min(range, player.getViewDistance() * 16.0);
        return position.distanceSquared(at) <= limit * limit;
    }

    private void spawn(VirtualEntity entity, Player player) {
        Location at = entity.trackingLocation();
        if (at == null || entity.removed()) {
            return;
        }
        entity.shown.add(player.getUniqueId());
        send(player, new WrapperPlayServerSpawnEntity(entity.id(), Optional.of(entity.uuid()),
                SpigotConversionUtil.fromBukkitEntityType(entity.type()), new Vector3d(at.getX(), at.getY(), at.getZ()),
                at.getPitch(), at.getYaw(), at.getYaw(), 0, Optional.empty()));
        send(player, metadata(entity, player.getUniqueId()));
        if (entity.type().isAlive()) {
            List<Equipment> equipment = equipment(entity);
            if (!equipment.isEmpty()) {
                send(player, new WrapperPlayServerEntityEquipment(entity.id(), equipment));
            }
            send(player, new WrapperPlayServerEntityHeadLook(entity.id(), at.getYaw()));
        }
        Entity vehicle = entity.vehicle();
        if (vehicle != null) {
            send(player, new WrapperPlayServerSetPassengers(vehicle.getEntityId(), passengers(vehicle, player.getUniqueId())));
        }
    }

    @Override
    public void despawn(VirtualEntity entity, Player viewer) {
        if (entity.shown.remove(viewer.getUniqueId())) {
            send(viewer, new WrapperPlayServerDestroyEntities(entity.id()));
        }
    }

    @Override
    public void sendMetadata(VirtualEntity entity) {
        for (UUID viewer : entity.shown) {
            Player player = Bukkit.getPlayer(viewer);
            if (player != null) {
                send(player, metadata(entity, viewer));
            }
        }
    }

    @Override
    public void sendTeleport(VirtualEntity entity) {
        Location at = entity.trackingLocation();
        if (at == null) {
            return;
        }
        for (UUID viewer : entity.shown) {
            Player player = Bukkit.getPlayer(viewer);
            if (player != null) {
                send(player, new WrapperPlayServerEntityTeleport(entity.id(), new Vector3d(at.getX(), at.getY(), at.getZ()),
                        at.getYaw(), at.getPitch(), false));
                if (entity.type().isAlive()) {
                    send(player, new WrapperPlayServerEntityHeadLook(entity.id(), at.getYaw()));
                }
            }
        }
    }

    @Override
    public void sendEquipment(VirtualEntity entity) {
        List<Equipment> equipment = equipment(entity);
        for (UUID viewer : entity.shown) {
            Player player = Bukkit.getPlayer(viewer);
            if (player != null) {
                send(player, new WrapperPlayServerEntityEquipment(entity.id(), equipment));
            }
        }
    }

    @Override
    public void sendMount(VirtualEntity entity, Entity previous) {
        if (previous != null) {
            mounts.computeIfPresent(previous.getEntityId(), (id, riders) -> {
                riders.remove(entity);
                return riders.isEmpty() ? null : riders;
            });
        }
        Entity vehicle = entity.vehicle();
        if (vehicle != null) {
            mounts.computeIfAbsent(vehicle.getEntityId(), id -> ConcurrentHashMap.newKeySet()).add(entity);
        }
        for (UUID viewer : entity.shown) {
            Player player = Bukkit.getPlayer(viewer);
            if (player == null) {
                continue;
            }
            if (previous != null && previous.isValid()) {
                send(player, new WrapperPlayServerSetPassengers(previous.getEntityId(), passengers(previous, viewer)));
            }
            if (vehicle != null) {
                send(player, new WrapperPlayServerSetPassengers(vehicle.getEntityId(), passengers(vehicle, viewer)));
            } else {
                Location at = entity.trackingLocation();
                if (at != null) {
                    send(player, new WrapperPlayServerEntityTeleport(entity.id(), new Vector3d(at.getX(), at.getY(), at.getZ()),
                            at.getYaw(), at.getPitch(), false));
                }
            }
        }
    }

    /** The vehicle's real passengers plus the virtual entities riding it that {@code viewer} sees. */
    private int[] passengers(Entity vehicle, UUID viewer) {
        List<Integer> ids = new ArrayList<>();
        for (Entity passenger : vehicle.getPassengers()) {
            ids.add(passenger.getEntityId());
        }
        appendRiders(vehicle.getEntityId(), viewer, ids);
        return ids.stream().mapToInt(Integer::intValue).toArray();
    }

    private void appendRiders(int vehicleId, UUID viewer, List<Integer> ids) {
        Set<VirtualEntity> riders = mounts.get(vehicleId);
        if (riders != null) {
            for (VirtualEntity rider : riders) {
                if (rider.shown.contains(viewer) && !ids.contains(rider.id())) {
                    ids.add(rider.id());
                }
            }
        }
    }

    private static List<Equipment> equipment(VirtualEntity entity) {
        List<Equipment> equipment = new ArrayList<>();
        for (Map.Entry<EquipmentSlot, ItemStack> entry : entity.equipmentCopy().entrySet()) {
            com.github.retrooper.packetevents.protocol.player.EquipmentSlot slot = switch (entry.getKey().name()) {
                case "HAND" -> com.github.retrooper.packetevents.protocol.player.EquipmentSlot.MAIN_HAND;
                case "OFF_HAND" -> com.github.retrooper.packetevents.protocol.player.EquipmentSlot.OFF_HAND;
                case "FEET" -> com.github.retrooper.packetevents.protocol.player.EquipmentSlot.BOOTS;
                case "LEGS" -> com.github.retrooper.packetevents.protocol.player.EquipmentSlot.LEGGINGS;
                case "CHEST" -> com.github.retrooper.packetevents.protocol.player.EquipmentSlot.CHEST_PLATE;
                case "HEAD" -> com.github.retrooper.packetevents.protocol.player.EquipmentSlot.HELMET;
                case "BODY" -> com.github.retrooper.packetevents.protocol.player.EquipmentSlot.BODY;
                case "SADDLE" -> com.github.retrooper.packetevents.protocol.player.EquipmentSlot.SADDLE;
                default -> null;
            };
            if (slot != null) {
                equipment.add(new Equipment(slot, SpigotConversionUtil.fromBukkitItemStack(entry.getValue())));
            }
        }
        return equipment;
    }

    /** The full metadata of a virtual entity as {@code viewer} sees it. */
    private WrapperPlayServerEntityMetadata metadata(VirtualEntity entity, UUID viewer) {
        VirtualEntity.Snapshot s = entity.snapshot(viewer);
        MetadataIndex i = index;
        List<EntityData<?>> data = new ArrayList<>();
        byte flags = 0;
        if (s.invisible()) {
            flags |= INVISIBLE;
        }
        if (s.glowing()) {
            flags |= GLOWING;
        }
        data.add(new EntityData<>(i.flags, EntityDataTypes.BYTE, flags));
        data.add(new EntityData<>(i.silent, EntityDataTypes.BOOLEAN, s.silent()));
        data.add(new EntityData<>(i.noGravity, EntityDataTypes.BOOLEAN, true));
        data.add(new EntityData<>(i.customName, EntityDataTypes.OPTIONAL_ADV_COMPONENT, Optional.ofNullable(s.customName())));
        data.add(new EntityData<>(i.customNameVisible, EntityDataTypes.BOOLEAN, s.nameVisible() && s.customName() != null));
        EntityType type = s.type();
        boolean display = type == EntityType.TEXT_DISPLAY || type == EntityType.ITEM_DISPLAY || type == EntityType.BLOCK_DISPLAY;
        if (display) {
            data.add(new EntityData<>(i.interpolationStart, EntityDataTypes.INT, 0));
            data.add(new EntityData<>(i.interpolationDuration, EntityDataTypes.INT, s.interpolation()));
            data.add(new EntityData<>(i.teleportDuration, EntityDataTypes.INT, s.teleportTicks()));
            data.add(new EntityData<>(i.translation, EntityDataTypes.VECTOR3F, new Vector3f(
                    (float) s.translation().getX(), (float) s.translation().getY(), (float) s.translation().getZ())));
            data.add(new EntityData<>(i.scale, EntityDataTypes.VECTOR3F, new Vector3f(
                    (float) s.scale().getX(), (float) s.scale().getY(), (float) s.scale().getZ())));
            data.add(new EntityData<>(i.leftRotation, EntityDataTypes.QUATERNION, new Quaternion4f(
                    s.rotation().x, s.rotation().y, s.rotation().z, s.rotation().w)));
            data.add(new EntityData<>(i.rightRotation, EntityDataTypes.QUATERNION, new Quaternion4f(
                    s.rightRotation().x, s.rightRotation().y, s.rightRotation().z, s.rightRotation().w)));
            data.add(new EntityData<>(i.billboard, EntityDataTypes.BYTE, (byte) s.billboard().ordinal()));
            int light = s.brightness() == null ? -1 : s.brightness().getBlockLight() << 4 | s.brightness().getSkyLight() << 20;
            data.add(new EntityData<>(i.brightness, EntityDataTypes.INT, light));
            data.add(new EntityData<>(i.viewRange, EntityDataTypes.FLOAT, s.viewRange()));
            data.add(new EntityData<>(i.shadowRadius, EntityDataTypes.FLOAT, s.shadowRadius()));
            data.add(new EntityData<>(i.shadowStrength, EntityDataTypes.FLOAT, s.shadowStrength()));
            data.add(new EntityData<>(i.displayWidth, EntityDataTypes.FLOAT, s.width()));
            data.add(new EntityData<>(i.displayHeight, EntityDataTypes.FLOAT, s.height()));
            data.add(new EntityData<>(i.glowColor, EntityDataTypes.INT, s.glowColor() == null ? -1 : s.glowColor().asRGB()));
        }
        switch (type) {
            case TEXT_DISPLAY -> {
                data.add(new EntityData<>(i.text, EntityDataTypes.ADV_COMPONENT, s.text() == null ? Component.empty() : s.text()));
                data.add(new EntityData<>(i.lineWidth, EntityDataTypes.INT, s.lineWidth()));
                data.add(new EntityData<>(i.background, EntityDataTypes.INT, s.background() == null ? 0x40000000 : s.background().asARGB()));
                data.add(new EntityData<>(i.textOpacity, EntityDataTypes.BYTE, (byte) s.textOpacity()));
                byte style = 0;
                if (s.textShadow()) {
                    style |= 0x01;
                }
                if (s.seeThrough()) {
                    style |= 0x02;
                }
                style |= (byte) switch (s.alignment()) {
                    case LEFT -> 0x08;
                    case RIGHT -> 0x10;
                    default -> 0;
                };
                data.add(new EntityData<>(i.textStyle, EntityDataTypes.BYTE, style));
            }
            case ITEM_DISPLAY -> {
                data.add(new EntityData<>(i.item, EntityDataTypes.ITEMSTACK, s.item() == null
                        ? com.github.retrooper.packetevents.protocol.item.ItemStack.EMPTY : SpigotConversionUtil.fromBukkitItemStack(s.item())));
                data.add(new EntityData<>(i.itemTransform, EntityDataTypes.BYTE, (byte) s.itemTransform().ordinal()));
            }
            case BLOCK_DISPLAY -> data.add(new EntityData<>(i.blockState, EntityDataTypes.BLOCK_STATE,
                    s.block() == null ? 0 : SpigotConversionUtil.fromBukkitBlockData(s.block()).getGlobalId()));
            case INTERACTION -> {
                data.add(new EntityData<>(i.interactionWidth, EntityDataTypes.FLOAT, s.width()));
                data.add(new EntityData<>(i.interactionHeight, EntityDataTypes.FLOAT, s.height()));
                data.add(new EntityData<>(i.interactionResponse, EntityDataTypes.BOOLEAN, true));
            }
            default -> {
            }
        }
        return new WrapperPlayServerEntityMetadata(entity.id(), data);
    }

    // =================================================================== per-viewer views of real entities

    @Override
    public Object viewGlowing(PaperContext context, Player viewer, Entity target, Boolean glowing) {
        View view = view(viewer.getUniqueId(), target.getEntityId());
        view.glowing = glowing;
        refreshView(context, viewer, target);
        return view;
    }

    @Override
    public Object viewName(PaperContext context, Player viewer, Entity target, Component name, boolean clear) {
        View view = view(viewer.getUniqueId(), target.getEntityId());
        view.nameSet = !clear;
        view.name = clear ? null : name;
        refreshView(context, viewer, target);
        return view;
    }

    private View view(UUID viewer, int entity) {
        return views.computeIfAbsent(viewer, id -> new ConcurrentHashMap<>()).computeIfAbsent(entity, id -> new View());
    }

    /** Sends the target's metadata (with any override) to the viewer, reading the target on its own thread. */
    private void refreshView(PaperContext context, Player viewer, Entity target) {
        context.forEntity(target, () -> {
            if (!target.isValid() || !viewer.isOnline()) {
                return;
            }
            Map<Integer, View> overrides = views.get(viewer.getUniqueId());
            View view = overrides == null ? null : overrides.get(target.getEntityId());
            List<EntityData<?>> data = new ArrayList<>();
            byte flags = realFlags(target);
            data.add(new EntityData<>(index.flags, EntityDataTypes.BYTE, view == null ? flags : applyGlow(flags, view)));
            boolean named = view != null && view.nameSet;
            Component name = named ? view.name : target.customName();
            data.add(new EntityData<>(index.customName, EntityDataTypes.OPTIONAL_ADV_COMPONENT, Optional.ofNullable(name)));
            data.add(new EntityData<>(index.customNameVisible, EntityDataTypes.BOOLEAN,
                    named ? name != null : target.isCustomNameVisible()));
            if (view != null && view.empty() && overrides != null) {
                overrides.remove(target.getEntityId());
            }
            send(viewer, new WrapperPlayServerEntityMetadata(target.getEntityId(), data));
        });
    }

    private static byte realFlags(Entity entity) {
        byte flags = 0;
        if (entity.getFireTicks() > 0 || entity.getVisualFire() == net.kyori.adventure.util.TriState.TRUE) {
            flags |= ON_FIRE;
        }
        if (entity.isSneaking()) {
            flags |= SNEAKING;
        }
        if (entity instanceof Player player && player.isSprinting()) {
            flags |= SPRINTING;
        }
        if (entity instanceof LivingEntity living) {
            if (living.isSwimming()) {
                flags |= SWIMMING;
            }
            if (living.isGliding()) {
                flags |= GLIDING;
            }
        }
        if (entity.isInvisible()) {
            flags |= INVISIBLE;
        }
        if (entity.isGlowing()) {
            flags |= GLOWING;
        }
        return flags;
    }

    private static byte applyGlow(byte flags, View view) {
        Boolean glowing = view.glowing;
        if (glowing == null) {
            return flags;
        }
        return (byte) (glowing ? flags | GLOWING : flags & ~GLOWING);
    }

    /** A viewer's overrides applied to a metadata packet the server is sending, or null if nothing changes. */
    private List<EntityData<?>> rewrite(View view, List<EntityData<?>> data) {
        List<EntityData<?>> rewritten = new ArrayList<>(data.size());
        boolean changed = false;
        for (EntityData<?> entry : data) {
            if (entry.getIndex() == index.flags && entry.getValue() instanceof Byte flags && view.glowing != null) {
                rewritten.add(new EntityData<>(index.flags, EntityDataTypes.BYTE, applyGlow(flags, view)));
                changed = true;
            } else if (view.nameSet && entry.getIndex() == index.customName) {
                rewritten.add(new EntityData<>(index.customName, EntityDataTypes.OPTIONAL_ADV_COMPONENT, Optional.ofNullable(view.name)));
                changed = true;
            } else if (view.nameSet && entry.getIndex() == index.customNameVisible) {
                rewritten.add(new EntityData<>(index.customNameVisible, EntityDataTypes.BOOLEAN, view.name != null));
                changed = true;
            } else {
                rewritten.add(entry);
            }
        }
        return changed ? rewritten : null;
    }

    // =================================================================== interception

    @Override
    public PacketSubscription subscribe(PaperContext context, boolean out, List<String> types, ScriptFunction handler) {
        if (types.isEmpty()) {
            throw new ScriptError("List at least one packet type to listen to.");
        }
        List<PacketTypeCommon> resolved = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (String name : types) {
            String upper = name.trim().toUpperCase(Locale.ROOT);
            try {
                resolved.add(out ? PacketType.Play.Server.valueOf(upper) : PacketType.Play.Client.valueOf(upper));
                names.add(upper);
            } catch (IllegalArgumentException e) {
                throw new ScriptError("Unknown " + (out ? "server-to-client" : "client-to-server") + " packet type '" + name
                        + "'. Use PacketEvents names such as " + (out ? "SYSTEM_CHAT_MESSAGE, SOUND_EFFECT, ENTITY_METADATA"
                        : "CHAT_MESSAGE, INTERACT_ENTITY, PLAYER_DIGGING") + ".");
            }
        }
        Map<PacketTypeCommon, List<Subscriber>> table = out ? outgoing : incoming;
        Subscriber[] holder = new Subscriber[1];
        PacketSubscription subscription = new PacketSubscription(out, names, handler, () -> {
            for (PacketTypeCommon type : resolved) {
                table.computeIfPresent(type, (key, list) -> {
                    list.remove(holder[0]);
                    return list.isEmpty() ? null : list;
                });
            }
        });
        holder[0] = new Subscriber(subscription, context);
        for (PacketTypeCommon type : resolved) {
            table.computeIfAbsent(type, key -> new CopyOnWriteArrayList<>()).add(holder[0]);
        }
        return subscription;
    }

    private void dispatch(Map<PacketTypeCommon, List<Subscriber>> table, ProtocolPacketEvent event, boolean out) {
        List<Subscriber> subscribers = table.get(event.getPacketType());
        if (subscribers == null || subscribers.isEmpty()) {
            return;
        }
        Player player = event.getPlayer();
        PacketEventsView view = new PacketEventsView(event, out, player);
        for (Subscriber subscriber : subscribers) {
            if (subscriber.subscription().active()) {
                subscriber.context().callback(subscriber.subscription().handler(), view);
            }
        }
        if (view.modified()) {
            event.markForReEncode(true);
        }
    }

    // =================================================================== clients

    @Override
    public String clientVersion(Player player) {
        User user = players().getUser(player);
        ClientVersion version = user == null ? null : user.getClientVersion();
        return version == null || !version.isRelease() ? null : version.getReleaseName();
    }

    @Override
    public int protocolVersion(Player player) {
        User user = players().getUser(player);
        ClientVersion version = user == null ? null : user.getClientVersion();
        return version == null ? -1 : version.getProtocolVersion();
    }

    // =================================================================== packet listener

    /** Clicks on virtual entities, per-viewer rewrites and script subscriptions. */
    private final class Packets implements PacketListener {

        @Override
        public void onPacketReceive(PacketReceiveEvent event) {
            if (event.getConnectionState() != ConnectionState.PLAY) {
                return;
            }
            PacketTypeCommon type = event.getPacketType();
            if (type == PacketType.Play.Client.INTERACT_ENTITY && !entities.isEmpty()) {
                WrapperPlayClientInteractEntity interact = new WrapperPlayClientInteractEntity(event);
                VirtualEntity entity = entities.get(interact.getEntityId());
                if (entity != null) {
                    event.setCancelled(true);
                    WrapperPlayClientInteractEntity.InteractAction action = interact.getAction();
                    boolean secondHand = interact.getHand() == InteractionHand.OFF_HAND;
                    // Right clicks arrive as INTERACT_AT + INTERACT, for each hand: report one.
                    if (action != WrapperPlayClientInteractEntity.InteractAction.INTERACT_AT
                            && !(action == WrapperPlayClientInteractEntity.InteractAction.INTERACT && secondHand)) {
                        click(event.getPlayer(), entity, action == WrapperPlayClientInteractEntity.InteractAction.ATTACK,
                                interact.isSneaking().orElse(false), secondHand);
                    }
                }
            } else if (type == PacketType.Play.Client.ATTACK && !entities.isEmpty()) {
                VirtualEntity entity = entities.get(new WrapperPlayClientAttack(event).getEntityId());
                if (entity != null) {
                    event.setCancelled(true);
                    Player player = event.getPlayer();
                    click(player, entity, true, player != null && player.isSneaking(), false);
                }
            }
            dispatch(incoming, event, false);
        }

        @Override
        public void onPacketSend(PacketSendEvent event) {
            if (event.getConnectionState() != ConnectionState.PLAY) {
                return;
            }
            PacketTypeCommon type = event.getPacketType();
            UUID viewer = event.getUser() == null ? null : event.getUser().getUUID();
            if (viewer != null) {
                if (type == PacketType.Play.Server.ENTITY_METADATA) {
                    Map<Integer, View> overrides = views.get(viewer);
                    if (overrides != null && !overrides.isEmpty()) {
                        WrapperPlayServerEntityMetadata metadata = new WrapperPlayServerEntityMetadata(event);
                        View view = overrides.get(metadata.getEntityId());
                        List<EntityData<?>> rewritten = view == null ? null : rewrite(view, metadata.getEntityMetadata());
                        if (rewritten != null) {
                            metadata.setEntityMetadata(rewritten);
                            event.markForReEncode(true);
                        }
                    }
                } else if (type == PacketType.Play.Server.SPAWN_ENTITY) {
                    Map<Integer, View> overrides = views.get(viewer);
                    if (overrides != null && !overrides.isEmpty()) {
                        int id = new WrapperPlayServerSpawnEntity(event).getEntityId();
                        if (overrides.containsKey(id)) {
                            // The spawn carries only non-default metadata: restate the override afterwards.
                            Player player = event.getPlayer();
                            event.getPostTasks().add(() -> {
                                Entity target = player == null ? null : SpigotConversionUtil.getEntityById(player.getWorld(), id);
                                if (target != null) {
                                    refreshView(owner.context(), player, target);
                                }
                            });
                        }
                    }
                } else if (type == PacketType.Play.Server.SET_PASSENGERS && !mounts.isEmpty()) {
                    WrapperPlayServerSetPassengers packet = new WrapperPlayServerSetPassengers(event);
                    if (mounts.containsKey(packet.getEntityId())) {
                        List<Integer> ids = new ArrayList<>();
                        for (int id : packet.getPassengers()) {
                            ids.add(id);
                        }
                        int before = ids.size();
                        appendRiders(packet.getEntityId(), viewer, ids);
                        if (ids.size() != before) {
                            packet.setPassengers(ids.stream().mapToInt(Integer::intValue).toArray());
                            event.markForReEncode(true);
                        }
                    }
                }
            }
            dispatch(outgoing, event, true);
        }
    }

    private void click(Player player, VirtualEntity entity, boolean attack, boolean sneaking, boolean offHand) {
        ScriptFunction handler = entity.clickHandler();
        if (player == null || handler == null) {
            return;
        }
        VirtualClick click = new VirtualClick(player, entity, attack, sneaking, offHand ? EquipmentSlot.OFF_HAND : EquipmentSlot.HAND);
        PaperContext context = entity.context();
        context.forEntity(player, () -> context.callback(handler, click));
    }

    // =================================================================== viewer lifecycle

    @EventHandler(priority = EventPriority.MONITOR)
    public void quit(PlayerQuitEvent event) {
        UUID viewer = event.getPlayer().getUniqueId();
        for (VirtualEntity entity : entities.values()) {
            entity.forget(viewer);
        }
        views.remove(viewer);
        // Overrides other viewers hold for the leaving player refer to an entity id that is gone.
        int id = event.getPlayer().getEntityId();
        for (Map<Integer, View> overrides : views.values()) {
            overrides.remove(id);
        }
    }

    /** The client dropped every entity: the tracker spawns them again where they belong. */
    private void forgetAll(Player player) {
        UUID viewer = player.getUniqueId();
        for (VirtualEntity entity : entities.values()) {
            entity.shown.remove(viewer);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void changedWorld(PlayerChangedWorldEvent event) {
        forgetAll(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void respawned(PlayerPostRespawnEvent event) {
        forgetAll(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void chunkUnloaded(PlayerChunkUnloadEvent event) {
        if (entities.isEmpty()) {
            return;
        }
        Chunk chunk = event.getChunk();
        UUID viewer = event.getPlayer().getUniqueId();
        for (VirtualEntity entity : entities.values()) {
            Location at = entity.trackingLocation();
            if (at != null && at.getWorld() != null && at.getWorld().equals(chunk.getWorld())
                    && at.getBlockX() >> 4 == chunk.getX() && at.getBlockZ() >> 4 == chunk.getZ()) {
                entity.shown.remove(viewer);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void removed(EntityRemoveFromWorldEvent event) {
        int id = event.getEntity().getEntityId();
        for (Map<Integer, View> overrides : views.values()) {
            overrides.remove(id);
        }
        // Riders of a vehicle that left the world are hidden by the tracker until it is valid again.
    }

    /** Unmodifiable view of the tracked entities, for diagnostics. */
    Map<Integer, VirtualEntity> tracked() {
        return Collections.unmodifiableMap(entities);
    }
}
