package dev.tachyonscript.platform.paper.integration.packets;

import dev.tachyonscript.api.natives.ScriptError;
import dev.tachyonscript.api.natives.ScriptFunction;
import dev.tachyonscript.platform.paper.PaperContext;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * An entity that exists only in packets sent to its viewers: it never ticks, is never saved
 * and disappears with the script that created it. Changes are sent at once to the viewers
 * that see it; the packet layer's tracker shows and hides it as viewers come in range,
 * change worlds, join and leave.
 *
 * <p>All state is guarded by this object's monitor; any thread may change it.
 */
public final class VirtualEntity {

    /** Maximum tracking range in blocks. */
    public static final double MAX_RANGE = 256;

    private final PacketLayer layer;
    private final PaperContext context;
    private final int id;
    private final UUID uuid = UUID.randomUUID();
    private final EntityType type;
    private final Set<UUID> viewers = ConcurrentHashMap.newKeySet();
    /** Viewers whose client currently has the entity (maintained by the layer). */
    final Set<UUID> shown = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Component> textFor = new ConcurrentHashMap<>();
    private final Map<EquipmentSlot, ItemStack> equipment = new EnumMap<>(EquipmentSlot.class);

    private Location location;
    private boolean everyone;
    private double range = 48;
    private volatile boolean removed;
    private volatile ScriptFunction onClick;
    private Entity vehicle;

    private boolean glowing;
    private boolean invisible;
    private boolean silent = true;
    private Component customName;
    private boolean nameVisible;

    private Component text;
    private int lineWidth = 200;
    private Color background;
    private int textOpacity = 255;
    private boolean textShadow;
    private boolean seeThrough;
    private TextDisplay.TextAlignment alignment = TextDisplay.TextAlignment.CENTER;

    private ItemStack item;
    private ItemDisplay.ItemDisplayTransform itemTransform = ItemDisplay.ItemDisplayTransform.FIXED;
    private BlockData block;

    private Vector scale = new Vector(1, 1, 1);
    private Vector translation = new Vector(0, 0, 0);
    private Quaternionf rotation = new Quaternionf();
    private Quaternionf rightRotation = new Quaternionf();
    private Display.Billboard billboard = Display.Billboard.FIXED;
    private Display.Brightness brightness;
    private float viewRange = 1;
    private float shadowRadius;
    private float shadowStrength = 1;
    private Color glowColor;
    private int interpolation;
    private int teleportTicks;
    private float width = 1;
    private float height = 1;

    public VirtualEntity(PacketLayer layer, PaperContext context, EntityType type, Location location, Player viewer) {
        if (type == EntityType.PLAYER || type == EntityType.UNKNOWN) {
            throw new ScriptError("A virtual entity cannot be of type " + type + ".");
        }
        World world = location.getWorld();
        if (world == null) {
            throw new ScriptError("A virtual entity needs a location with a world.");
        }
        this.layer = layer;
        this.context = context;
        this.id = layer.nextEntityId(world);
        this.type = type;
        this.location = location.clone();
        if (viewer == null) {
            this.everyone = true;
        } else {
            this.viewers.add(viewer.getUniqueId());
        }
        if (type == EntityType.TEXT_DISPLAY) {
            this.billboard = Display.Billboard.CENTER;
        }
    }

    // ------------------------------------------------------------------ identity and lifecycle

    public int id() {
        return id;
    }

    public UUID uuid() {
        return uuid;
    }

    public EntityType type() {
        return type;
    }

    PaperContext context() {
        return context;
    }

    public boolean removed() {
        return removed;
    }

    /** Destroys the entity for every viewer; later changes are ignored. */
    public void remove() {
        if (!removed) {
            removed = true;
            layer.unregister(this);
        }
    }

    private void check() {
        if (removed) {
            throw new ScriptError("This virtual entity was removed.");
        }
    }

    // ------------------------------------------------------------------ position and viewers

    public synchronized Location location() {
        if (vehicle != null && vehicle.isValid()) {
            return vehicle.getLocation();
        }
        return location.clone();
    }

    /** The location the tracker measures range from (the vehicle while mounted); never a copy-sensitive caller. */
    synchronized Location trackingLocation() {
        if (vehicle != null) {
            return vehicle.isValid() ? vehicle.getLocation() : null;
        }
        return location;
    }

    public void location(Location target) {
        check();
        if (target.getWorld() == null) {
            throw new ScriptError("A virtual entity needs a location with a world.");
        }
        boolean worldChanged;
        synchronized (this) {
            worldChanged = !target.getWorld().equals(location.getWorld());
            location = target.clone();
        }
        if (worldChanged) {
            // Viewers in the old world forget it; the tracker spawns it for the new one.
            for (UUID viewer : List.copyOf(shown)) {
                Player player = Bukkit.getPlayer(viewer);
                if (player != null) {
                    layer.despawn(this, player);
                }
            }
        } else {
            layer.sendTeleport(this);
        }
    }

    public synchronized boolean everyone() {
        return everyone;
    }

    public void everyone(boolean value) {
        check();
        synchronized (this) {
            everyone = value;
        }
        if (!value) {
            hideFromNonViewers();
        }
    }

    public synchronized double range() {
        return range;
    }

    public void range(double value) {
        check();
        if (!(value > 0) || value > MAX_RANGE) {
            throw new ScriptError("A virtual entity range must be above 0 and at most " + (int) MAX_RANGE + " blocks.");
        }
        synchronized (this) {
            range = value;
        }
    }

    public List<Object> viewers() {
        List<Object> players = new ArrayList<>();
        for (UUID viewer : viewers) {
            Player player = Bukkit.getPlayer(viewer);
            if (player != null) {
                players.add(player);
            }
        }
        return players;
    }

    /** Whether the player may see the entity (public or an explicit viewer); range is checked by the tracker. */
    public boolean canSee(Player player) {
        return !removed && (everyone() || viewers.contains(player.getUniqueId()));
    }

    /** Whether the player's client has the entity right now. */
    public boolean isShownTo(Player player) {
        return shown.contains(player.getUniqueId());
    }

    public void show(Player player) {
        check();
        viewers.add(player.getUniqueId());
    }

    public void hide(Player player) {
        check();
        viewers.remove(player.getUniqueId());
        textFor.remove(player.getUniqueId());
        if (!everyone()) {
            layer.despawn(this, player);
        }
    }

    private void hideFromNonViewers() {
        for (UUID viewer : List.copyOf(shown)) {
            if (!viewers.contains(viewer)) {
                Player player = Bukkit.getPlayer(viewer);
                if (player != null) {
                    layer.despawn(this, player);
                }
            }
        }
    }

    /** A viewer left the server. */
    void forget(UUID viewer) {
        shown.remove(viewer);
        textFor.remove(viewer);
    }

    // ------------------------------------------------------------------ clicks and mounting

    public void onClick(ScriptFunction handler) {
        check();
        this.onClick = handler;
    }

    ScriptFunction clickHandler() {
        return onClick;
    }

    public synchronized Entity vehicle() {
        return vehicle != null && vehicle.isValid() ? vehicle : null;
    }

    /** Rides {@code target} (null: stops riding), e.g. a text display as a name above a player. */
    public void mount(Entity target) {
        check();
        if (target != null && target.getWorld() != null && !target.getWorld().equals(location().getWorld())) {
            location(target.getLocation());
        }
        Entity previous;
        synchronized (this) {
            previous = vehicle;
            vehicle = target;
            if (target != null) {
                location = target.getLocation();
            }
        }
        layer.sendMount(this, previous);
    }

    // ------------------------------------------------------------------ entity flags

    public synchronized boolean glowing() {
        return glowing;
    }

    public void glowing(boolean value) {
        set(() -> glowing = value);
    }

    public synchronized boolean invisible() {
        return invisible;
    }

    public void invisible(boolean value) {
        set(() -> invisible = value);
    }

    public synchronized boolean silent() {
        return silent;
    }

    public void silent(boolean value) {
        set(() -> silent = value);
    }

    public synchronized Component customName() {
        return customName;
    }

    public void customName(Component value) {
        set(() -> customName = value);
    }

    public synchronized boolean nameVisible() {
        return nameVisible;
    }

    public void nameVisible(boolean value) {
        set(() -> nameVisible = value);
    }

    // ------------------------------------------------------------------ text displays

    public synchronized Component text() {
        return text;
    }

    public void text(Component value) {
        requireType(EntityType.TEXT_DISPLAY, "text");
        set(() -> text = value);
    }

    /** The text one viewer sees; null shows them the shared text again. */
    public void textFor(Player viewer, Component value) {
        requireType(EntityType.TEXT_DISPLAY, "text");
        check();
        if (value == null) {
            textFor.remove(viewer.getUniqueId());
        } else {
            textFor.put(viewer.getUniqueId(), value);
        }
        layer.sendMetadata(this);
    }

    /** The text {@code viewer} sees. */
    synchronized Component textSeenBy(UUID viewer) {
        Component own = textFor.get(viewer);
        return own != null ? own : text;
    }

    public synchronized int lineWidth() {
        return lineWidth;
    }

    public void lineWidth(int value) {
        requireType(EntityType.TEXT_DISPLAY, "lineWidth");
        if (value < 1) {
            throw new ScriptError("A line width must be at least 1 pixel.");
        }
        set(() -> lineWidth = value);
    }

    public synchronized Color background() {
        return background;
    }

    public void background(Color value) {
        requireType(EntityType.TEXT_DISPLAY, "background");
        set(() -> background = value);
    }

    public synchronized int textOpacity() {
        return textOpacity;
    }

    public void textOpacity(int value) {
        requireType(EntityType.TEXT_DISPLAY, "textOpacity");
        if (value < 0 || value > 255) {
            throw new ScriptError("Text opacity goes from 0 to 255.");
        }
        set(() -> textOpacity = value);
    }

    public synchronized boolean textShadow() {
        return textShadow;
    }

    public void textShadow(boolean value) {
        requireType(EntityType.TEXT_DISPLAY, "textShadow");
        set(() -> textShadow = value);
    }

    public synchronized boolean seeThrough() {
        return seeThrough;
    }

    public void seeThrough(boolean value) {
        requireType(EntityType.TEXT_DISPLAY, "seeThrough");
        set(() -> seeThrough = value);
    }

    public synchronized TextDisplay.TextAlignment alignment() {
        return alignment;
    }

    public void alignment(TextDisplay.TextAlignment value) {
        requireType(EntityType.TEXT_DISPLAY, "alignment");
        set(() -> alignment = value);
    }

    // ------------------------------------------------------------------ item and block displays

    public synchronized ItemStack item() {
        return item == null ? null : item.clone();
    }

    public void item(ItemStack value) {
        requireType(EntityType.ITEM_DISPLAY, "item");
        ItemStack copy = value == null ? null : value.clone();
        set(() -> item = copy);
    }

    public synchronized ItemDisplay.ItemDisplayTransform itemTransform() {
        return itemTransform;
    }

    public void itemTransform(ItemDisplay.ItemDisplayTransform value) {
        requireType(EntityType.ITEM_DISPLAY, "itemTransform");
        set(() -> itemTransform = value);
    }

    public synchronized BlockData block() {
        return block == null ? null : block.clone();
    }

    public void block(BlockData value) {
        requireType(EntityType.BLOCK_DISPLAY, "block");
        BlockData copy = value == null ? null : value.clone();
        set(() -> block = copy);
    }

    // ------------------------------------------------------------------ display transformation

    public synchronized Vector scale() {
        return scale.clone();
    }

    public void scale(Vector value) {
        requireDisplay("scale");
        Vector copy = value.clone();
        set(() -> scale = copy);
    }

    public synchronized Vector translation() {
        return translation.clone();
    }

    public void translation(Vector value) {
        requireDisplay("translation");
        Vector copy = value.clone();
        set(() -> translation = copy);
    }

    public synchronized Quaternionf rotation() {
        return new Quaternionf(rotation);
    }

    public void rotation(Quaternionf value) {
        requireDisplay("rotation");
        Quaternionf copy = new Quaternionf(value);
        set(() -> rotation = copy);
    }

    public synchronized Quaternionf rightRotation() {
        return new Quaternionf(rightRotation);
    }

    public void rightRotation(Quaternionf value) {
        requireDisplay("rightRotation");
        Quaternionf copy = new Quaternionf(value);
        set(() -> rightRotation = copy);
    }

    public synchronized Display.Billboard billboard() {
        return billboard;
    }

    public void billboard(Display.Billboard value) {
        requireDisplay("billboard");
        set(() -> billboard = value);
    }

    public synchronized Display.Brightness brightness() {
        return brightness;
    }

    public void brightness(Display.Brightness value) {
        requireDisplay("brightness");
        set(() -> brightness = value);
    }

    public synchronized double viewRange() {
        return viewRange;
    }

    public void viewRange(double value) {
        requireDisplay("viewRange");
        float clamped = (float) Math.max(0, value);
        set(() -> viewRange = clamped);
    }

    public synchronized double shadowRadius() {
        return shadowRadius;
    }

    public void shadowRadius(double value) {
        requireDisplay("shadowRadius");
        float clamped = (float) Math.max(0, value);
        set(() -> shadowRadius = clamped);
    }

    public synchronized double shadowStrength() {
        return shadowStrength;
    }

    public void shadowStrength(double value) {
        requireDisplay("shadowStrength");
        float clamped = (float) Math.max(0, value);
        set(() -> shadowStrength = clamped);
    }

    public synchronized Color glowColor() {
        return glowColor;
    }

    public void glowColor(Color value) {
        requireDisplay("glowColor");
        set(() -> glowColor = value);
    }

    public synchronized int interpolation() {
        return interpolation;
    }

    /** Ticks over which later transformation changes are animated by the client. */
    public void interpolation(int ticks) {
        requireDisplay("interpolation");
        if (ticks < 0 || ticks > 1200) {
            throw new ScriptError("Interpolation goes from 0 to 1200 ticks.");
        }
        set(() -> interpolation = ticks);
    }

    public synchronized int teleportTicks() {
        return teleportTicks;
    }

    /** Ticks over which later moves are animated by the client (0 to 59). */
    public void teleportTicks(int ticks) {
        requireDisplay("teleportTicks");
        if (ticks < 0 || ticks > 59) {
            throw new ScriptError("Teleport smoothing goes from 0 to 59 ticks.");
        }
        set(() -> teleportTicks = ticks);
    }

    // ------------------------------------------------------------------ size (interaction hitbox, display culling)

    public synchronized double width() {
        return width;
    }

    public void width(double value) {
        requireSized("width");
        float clamped = (float) Math.max(0, value);
        set(() -> width = clamped);
    }

    public synchronized double height() {
        return height;
    }

    public void height(double value) {
        requireSized("height");
        float clamped = (float) Math.max(0, value);
        set(() -> height = clamped);
    }

    // ------------------------------------------------------------------ equipment (living entities)

    public synchronized ItemStack equipment(EquipmentSlot slot) {
        ItemStack stack = equipment.get(slot);
        return stack == null ? null : stack.clone();
    }

    public void equipment(EquipmentSlot slot, ItemStack value) {
        check();
        if (!type.isAlive()) {
            throw new ScriptError("Only living virtual entities have equipment, not " + type + ".");
        }
        synchronized (this) {
            if (value == null || value.getType().isAir()) {
                equipment.remove(slot);
            } else {
                equipment.put(slot, value.clone());
            }
        }
        layer.sendEquipment(this);
    }

    synchronized Map<EquipmentSlot, ItemStack> equipmentCopy() {
        Map<EquipmentSlot, ItemStack> copy = new EnumMap<>(EquipmentSlot.class);
        equipment.forEach((slot, stack) -> copy.put(slot, stack.clone()));
        return copy;
    }

    // ------------------------------------------------------------------ helpers

    private void set(Runnable change) {
        check();
        synchronized (this) {
            change.run();
        }
        layer.sendMetadata(this);
    }

    private boolean isDisplay() {
        return type == EntityType.TEXT_DISPLAY || type == EntityType.ITEM_DISPLAY || type == EntityType.BLOCK_DISPLAY;
    }

    private void requireType(EntityType wanted, String property) {
        if (type != wanted) {
            throw new ScriptError("'" + property + "' only applies to " + wanted + " virtual entities, not " + type + ".");
        }
    }

    private void requireDisplay(String property) {
        if (!isDisplay()) {
            throw new ScriptError("'" + property + "' only applies to display virtual entities, not " + type + ".");
        }
    }

    private void requireSized(String property) {
        if (!isDisplay() && type != EntityType.INTERACTION) {
            throw new ScriptError("'" + property + "' only applies to interaction and display virtual entities, not " + type + ".");
        }
    }

    /** A consistent copy of everything the metadata packet needs, for one viewer. */
    synchronized Snapshot snapshot(UUID viewer) {
        return new Snapshot(type, glowing, invisible, silent, customName, nameVisible, textSeenBy(viewer), lineWidth,
                background, textOpacity, textShadow, seeThrough, alignment, item == null ? null : item.clone(),
                itemTransform, block, scale.clone(), translation.clone(), new Quaternionf(rotation),
                new Quaternionf(rightRotation), billboard, brightness, viewRange, shadowRadius, shadowStrength,
                glowColor, interpolation, teleportTicks, width, height);
    }

    /** Metadata state at one moment. */
    record Snapshot(EntityType type, boolean glowing, boolean invisible, boolean silent, Component customName,
                    boolean nameVisible, Component text, int lineWidth, Color background, int textOpacity,
                    boolean textShadow, boolean seeThrough, TextDisplay.TextAlignment alignment, ItemStack item,
                    ItemDisplay.ItemDisplayTransform itemTransform, BlockData block, Vector scale, Vector translation,
                    Quaternionf rotation, Quaternionf rightRotation, Display.Billboard billboard,
                    Display.Brightness brightness, float viewRange, float shadowRadius, float shadowStrength,
                    Color glowColor, int interpolation, int teleportTicks, float width, float height) {
    }

    @Override
    public String toString() {
        return "VirtualEntity[" + type + " #" + id + (removed ? ", removed" : "") + "]";
    }
}
