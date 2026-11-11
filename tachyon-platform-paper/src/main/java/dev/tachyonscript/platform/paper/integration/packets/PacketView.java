package dev.tachyonscript.platform.paper.integration.packets;

import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;

/**
 * A packet passing through, as seen by a script's packet handler (on the network thread).
 * Accessors that do not apply to the packet return null (or -1) instead of failing, so one
 * handler can serve several packet types.
 */
public interface PacketView {

    /** The PacketEvents type name, such as {@code INTERACT_ENTITY} or {@code SYSTEM_CHAT_MESSAGE}. */
    String name();

    /** Whether the server sends this packet (false: the client sent it). */
    boolean outgoing();

    /** The player of the connection, or null before the player has joined. */
    Player player();

    boolean cancelled();

    void cancelled(boolean cancelled);

    /** Chat text a client sends ({@code CHAT_MESSAGE}). */
    String chatMessage();

    /** A command a client sends, without the slash ({@code CHAT_COMMAND}, {@code CHAT_COMMAND_UNSIGNED}). */
    String command();

    /** The entity id of entity packets, or -1. */
    int entityId();

    /** The sound key of {@code SOUND_EFFECT} and {@code ENTITY_SOUND_EFFECT}, such as {@code minecraft:entity.creeper.primed}. */
    String sound();

    /** The channel of {@code PLUGIN_MESSAGE}. */
    String channel();

    /** The hotbar slot of {@code HELD_ITEM_CHANGE}, or -1. */
    int slot();

    /** The language of {@code CLIENT_SETTINGS}, such as {@code vi_vn}. */
    String locale();

    /** The render distance of {@code CLIENT_SETTINGS}, or -1. */
    int viewDistance();

    /** Text of {@code SYSTEM_CHAT_MESSAGE}, {@code ACTION_BAR}, {@code SET_TITLE_TEXT} or {@code SET_TITLE_SUBTITLE}. */
    Component text();

    /** Rewrites the text of those packets; an error for other packets. */
    void text(Component text);
}
