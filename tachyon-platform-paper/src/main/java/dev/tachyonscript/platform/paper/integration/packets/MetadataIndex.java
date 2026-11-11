package dev.tachyonscript.platform.paper.integration.packets;

import org.bukkit.Bukkit;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Entity metadata indices used by virtual entities and per-viewer views, read from the
 * running server's own {@code EntityDataAccessor} fields (Paper runs Mojang-mapped), so the
 * packets match whatever protocol this server speaks. Each index falls back to the
 * Minecraft 1.21.x value when the field cannot be read.
 */
public final class MetadataIndex {

    /** Where an index comes from: an NMS class, its accessor field and the 1.21.x value. */
    private record Source(String owner, String field, int fallback) {
    }

    private static final String ENTITY = "net.minecraft.world.entity.Entity";
    private static final String DISPLAY = "net.minecraft.world.entity.Display";
    private static final String TEXT = "net.minecraft.world.entity.Display$TextDisplay";
    private static final String ITEM = "net.minecraft.world.entity.Display$ItemDisplay";
    private static final String BLOCK = "net.minecraft.world.entity.Display$BlockDisplay";
    private static final String INTERACTION = "net.minecraft.world.entity.Interaction";

    public final int flags;
    public final int customName;
    public final int customNameVisible;
    public final int silent;
    public final int noGravity;
    public final int interpolationStart;
    public final int interpolationDuration;
    public final int teleportDuration;
    public final int translation;
    public final int scale;
    public final int leftRotation;
    public final int rightRotation;
    public final int billboard;
    public final int brightness;
    public final int viewRange;
    public final int shadowRadius;
    public final int shadowStrength;
    public final int displayWidth;
    public final int displayHeight;
    public final int glowColor;
    public final int text;
    public final int lineWidth;
    public final int background;
    public final int textOpacity;
    public final int textStyle;
    public final int item;
    public final int itemTransform;
    public final int blockState;
    public final int interactionWidth;
    public final int interactionHeight;
    public final int interactionResponse;

    /** Index name to whether it was read from the server ({@code true}) or is the fallback. */
    private final Map<String, Boolean> calibrated = new LinkedHashMap<>();
    private final Map<String, Integer> values = new LinkedHashMap<>();

    private MetadataIndex(ClassLoader loader) {
        flags = read(loader, "flags", new Source(ENTITY, "DATA_SHARED_FLAGS_ID", 0));
        customName = read(loader, "customName", new Source(ENTITY, "DATA_CUSTOM_NAME", 2));
        customNameVisible = read(loader, "customNameVisible", new Source(ENTITY, "DATA_CUSTOM_NAME_VISIBLE", 3));
        silent = read(loader, "silent", new Source(ENTITY, "DATA_SILENT", 4));
        noGravity = read(loader, "noGravity", new Source(ENTITY, "DATA_NO_GRAVITY", 5));
        interpolationStart = read(loader, "interpolationStart", new Source(DISPLAY, "DATA_TRANSFORMATION_INTERPOLATION_START_DELTA_TICKS_ID", 8));
        interpolationDuration = read(loader, "interpolationDuration", new Source(DISPLAY, "DATA_TRANSFORMATION_INTERPOLATION_DURATION_ID", 9));
        teleportDuration = read(loader, "teleportDuration", new Source(DISPLAY, "DATA_POS_ROT_INTERPOLATION_DURATION_ID", 10));
        translation = read(loader, "translation", new Source(DISPLAY, "DATA_TRANSLATION_ID", 11));
        scale = read(loader, "scale", new Source(DISPLAY, "DATA_SCALE_ID", 12));
        leftRotation = read(loader, "leftRotation", new Source(DISPLAY, "DATA_LEFT_ROTATION_ID", 13));
        rightRotation = read(loader, "rightRotation", new Source(DISPLAY, "DATA_RIGHT_ROTATION_ID", 14));
        billboard = read(loader, "billboard", new Source(DISPLAY, "DATA_BILLBOARD_RENDER_CONSTRAINTS_ID", 15));
        brightness = read(loader, "brightness", new Source(DISPLAY, "DATA_BRIGHTNESS_OVERRIDE_ID", 16));
        viewRange = read(loader, "viewRange", new Source(DISPLAY, "DATA_VIEW_RANGE_ID", 17));
        shadowRadius = read(loader, "shadowRadius", new Source(DISPLAY, "DATA_SHADOW_RADIUS_ID", 18));
        shadowStrength = read(loader, "shadowStrength", new Source(DISPLAY, "DATA_SHADOW_STRENGTH_ID", 19));
        displayWidth = read(loader, "displayWidth", new Source(DISPLAY, "DATA_WIDTH_ID", 20));
        displayHeight = read(loader, "displayHeight", new Source(DISPLAY, "DATA_HEIGHT_ID", 21));
        glowColor = read(loader, "glowColor", new Source(DISPLAY, "DATA_GLOW_COLOR_OVERRIDE_ID", 22));
        text = read(loader, "text", new Source(TEXT, "DATA_TEXT_ID", 23));
        lineWidth = read(loader, "lineWidth", new Source(TEXT, "DATA_LINE_WIDTH_ID", 24));
        background = read(loader, "background", new Source(TEXT, "DATA_BACKGROUND_COLOR_ID", 25));
        textOpacity = read(loader, "textOpacity", new Source(TEXT, "DATA_TEXT_OPACITY_ID", 26));
        textStyle = read(loader, "textStyle", new Source(TEXT, "DATA_STYLE_FLAGS_ID", 27));
        item = read(loader, "item", new Source(ITEM, "DATA_ITEM_STACK_ID", 23));
        itemTransform = read(loader, "itemTransform", new Source(ITEM, "DATA_ITEM_DISPLAY_ID", 24));
        blockState = read(loader, "blockState", new Source(BLOCK, "DATA_BLOCK_STATE_ID", 23));
        interactionWidth = read(loader, "interactionWidth", new Source(INTERACTION, "DATA_WIDTH_ID", 8));
        interactionHeight = read(loader, "interactionHeight", new Source(INTERACTION, "DATA_HEIGHT_ID", 9));
        interactionResponse = read(loader, "interactionResponse", new Source(INTERACTION, "DATA_RESPONSE_ID", 10));
    }

    /** Indices of the running server (its class loader), or the fallback table outside a server. */
    public static MetadataIndex detect() {
        ClassLoader loader;
        try {
            loader = Bukkit.getServer().getClass().getClassLoader();
        } catch (RuntimeException | LinkageError e) {
            loader = MetadataIndex.class.getClassLoader();
        }
        return new MetadataIndex(loader);
    }

    /** Indices read through {@code loader}; for tests. */
    static MetadataIndex using(ClassLoader loader) {
        return new MetadataIndex(loader);
    }

    private int read(ClassLoader loader, String name, Source source) {
        int value = source.fallback();
        boolean fromServer = false;
        try {
            Class<?> owner = Class.forName(source.owner(), false, loader);
            Field field = owner.getDeclaredField(source.field());
            field.setAccessible(true);
            Object accessor = field.get(null);
            Method id = accessor.getClass().getMethod("id");
            value = (Integer) id.invoke(accessor);
            fromServer = true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // Not a Mojang-mapped server (or a renamed field): use the 1.21.x index.
        }
        calibrated.put(name, fromServer);
        values.put(name, value);
        return value;
    }

    /** How many indices were read from the server, out of all. */
    public int calibratedCount() {
        return (int) calibrated.values().stream().filter(Boolean::booleanValue).count();
    }

    public int size() {
        return calibrated.size();
    }

    /** Every index by name. */
    public Map<String, Integer> values() {
        return Map.copyOf(values);
    }
}
