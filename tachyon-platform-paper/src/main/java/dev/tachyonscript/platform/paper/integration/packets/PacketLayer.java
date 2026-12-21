package dev.tachyonscript.platform.paper.integration.packets;

import dev.tachyonscript.api.natives.ScriptFunction;
import dev.tachyonscript.platform.paper.PaperContext;
import net.kyori.adventure.text.Component;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

import java.util.List;

/**
 * Client-side features built on a packet library (PacketEvents). The interface has no
 * library types, so script-facing classes ({@link VirtualEntity}, the {@code Packets}
 * facade) load without the library.
 */
public interface PacketLayer {

    void start();

    /** Removes every virtual entity and view and stops listening. */
    void stop();

    MetadataIndex indices();

    // ------------------------------------------------------------------ virtual entities

    /** A new id that cannot collide with server entities. */
    int nextEntityId(World world);

    /** Starts tracking a virtual entity (it appears to its viewers on the next tracker pass). */
    void register(VirtualEntity entity);

    /** Stops tracking it and destroys it for every viewer that sees it. */
    void unregister(VirtualEntity entity);

    /** Sends the current metadata to every viewer that sees the entity. */
    void sendMetadata(VirtualEntity entity);

    void sendTeleport(VirtualEntity entity);

    void sendEquipment(VirtualEntity entity);

    /** Re-sends the passengers of the vehicle the entity rides (after mounting or dismounting). */
    void sendMount(VirtualEntity entity, Entity previousVehicle);

    /** Destroys the entity for one viewer at once (the tracker would do it on its next pass). */
    void despawn(VirtualEntity entity, Player viewer);

    /** Number of virtual entities currently tracked. */
    int virtualCount();

    // ------------------------------------------------------------------ per-viewer views of real entities

    /**
     * Shows (true), hides (false) or stops overriding (null) the glowing outline of {@code target}
     * for {@code viewer}. Returns the override's state object, which stays reachable while the
     * override exists (scripts own it to reset the view when they unload).
     */
    Object viewGlowing(PaperContext context, Player viewer, Entity target, Boolean glowing);

    /** Shows {@code name} above {@code target} for {@code viewer}; {@code clear} stops overriding. Returns like {@link #viewGlowing}. */
    Object viewName(PaperContext context, Player viewer, Entity target, Component name, boolean clear);

    // ------------------------------------------------------------------ interception

    /** Calls {@code handler} with a {@link PacketView} for each packet of the given types. */
    PacketSubscription subscribe(PaperContext context, boolean outgoing, List<String> types, ScriptFunction handler);

    // ------------------------------------------------------------------ clients

    /** The client's Minecraft version (e.g. "26.3"), or null if unknown. */
    String clientVersion(Player player);

    int protocolVersion(Player player);
}
