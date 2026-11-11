package dev.tachyonscript.platform.paper.lib;

import dev.tachyonscript.api.natives.ScriptError;
import dev.tachyonscript.api.natives.ScriptFunction;
import dev.tachyonscript.platform.paper.PaperContext;
import dev.tachyonscript.platform.paper.integration.Integrations;
import dev.tachyonscript.platform.paper.integration.packets.PacketLayer;
import dev.tachyonscript.platform.paper.integration.packets.PacketSubscription;
import dev.tachyonscript.platform.paper.integration.packets.VirtualEntity;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code packets.*} and virtual entities, through PacketEvents. Everything a script creates
 * here — virtual entities, per-viewer views, packet listeners — is released when the script
 * is reloaded or unloaded.
 */
public final class Packets {

    private Packets() {
    }

    private static PacketLayer layer() {
        Integrations integrations = Integrations.current();
        return integrations == null ? null : integrations.packets();
    }

    private static PacketLayer required(String action) {
        PacketLayer layer = layer();
        if (layer == null) {
            throw new ScriptError("Cannot " + action + ": PacketEvents is not installed (or integrations.packets is off).");
        }
        return layer;
    }

    public static boolean available() {
        return layer() != null;
    }

    public static int virtualCount() {
        PacketLayer layer = layer();
        return layer == null ? 0 : layer.virtualCount();
    }

    // ------------------------------------------------------------------ virtual entities

    /** A virtual entity seen by everyone in range ({@code viewer} null) or by one player. */
    public static VirtualEntity spawn(PaperContext ctx, EntityType type, Location location, Player viewer) {
        PacketLayer layer = required("create a virtual entity");
        VirtualEntity entity = new VirtualEntity(layer, ctx, type, location, viewer);
        layer.register(entity);
        ctx.own(entity, resource -> ((VirtualEntity) resource).remove());
        return entity;
    }

    /** A text display that turns to face its viewers. */
    public static VirtualEntity hologram(PaperContext ctx, Location location, Component text, Player viewer) {
        VirtualEntity entity = spawn(ctx, EntityType.TEXT_DISPLAY, location, viewer);
        entity.text(text);
        return entity;
    }

    // ------------------------------------------------------------------ per-viewer views

    public static void glowingFor(PaperContext ctx, Player viewer, Entity target, boolean glowing) {
        PacketLayer layer = required("change what a player sees");
        ctx.own(layer.viewGlowing(ctx, viewer, target, glowing), resource -> layer.viewGlowing(ctx, viewer, target, null));
    }

    public static void resetGlowingFor(PaperContext ctx, Player viewer, Entity target) {
        required("change what a player sees").viewGlowing(ctx, viewer, target, null);
    }

    public static void nameFor(PaperContext ctx, Player viewer, Entity target, Component name) {
        PacketLayer layer = required("change what a player sees");
        ctx.own(layer.viewName(ctx, viewer, target, name, false), resource -> layer.viewName(ctx, viewer, target, null, true));
    }

    public static void resetNameFor(PaperContext ctx, Player viewer, Entity target) {
        required("change what a player sees").viewName(ctx, viewer, target, null, true);
    }

    // ------------------------------------------------------------------ interception

    public static PacketSubscription onReceive(PaperContext ctx, List<?> types, ScriptFunction handler) {
        return subscribe(ctx, false, types, handler);
    }

    public static PacketSubscription onSend(PaperContext ctx, List<?> types, ScriptFunction handler) {
        return subscribe(ctx, true, types, handler);
    }

    private static PacketSubscription subscribe(PaperContext ctx, boolean outgoing, List<?> types, ScriptFunction handler) {
        List<String> names = new ArrayList<>();
        for (Object type : types) {
            if (type != null) {
                names.add(type.toString());
            }
        }
        PacketSubscription subscription = required("listen to packets").subscribe(ctx, outgoing, names, handler);
        ctx.own(subscription, resource -> ((PacketSubscription) resource).unregister());
        return subscription;
    }

    // ------------------------------------------------------------------ clients

    public static String clientVersion(Player player) {
        PacketLayer layer = layer();
        return layer == null ? null : layer.clientVersion(player);
    }

    public static int protocolVersion(Player player) {
        PacketLayer layer = layer();
        return layer == null ? -1 : layer.protocolVersion(player);
    }
}
