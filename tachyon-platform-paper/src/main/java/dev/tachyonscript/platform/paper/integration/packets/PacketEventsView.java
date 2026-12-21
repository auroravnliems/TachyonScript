package dev.tachyonscript.platform.paper.integration.packets;

import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.event.ProtocolPacketEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.protocol.sound.Sound;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientAttack;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientChatCommand;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientChatCommandUnsigned;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientChatMessage;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientEntityAction;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientHeldItemChange;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientInteractEntity;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPluginMessage;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientSettings;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerActionBar;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityAnimation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityEquipment;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityHeadLook;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntitySoundEffect;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityStatus;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityTeleport;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityVelocity;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPluginMessage;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetTitleSubtitle;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetTitleText;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSoundEffect;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSystemChatMessage;
import dev.tachyonscript.api.natives.ScriptError;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;

/**
 * A packet seen by script handlers. Wrappers are read once, on first use, and kept, so
 * several handlers and accessors share one decoding; rewriting the text marks the packet
 * for re-encoding.
 */
final class PacketEventsView implements PacketView {

    private final ProtocolPacketEvent event;
    private final PacketTypeCommon type;
    private final boolean outgoing;
    private final Player player;
    private Object wrapper;
    private boolean modified;

    PacketEventsView(ProtocolPacketEvent event, boolean outgoing, Player player) {
        this.event = event;
        this.type = event.getPacketType();
        this.outgoing = outgoing;
        this.player = player;
    }

    boolean modified() {
        return modified;
    }

    private PacketReceiveEvent received() {
        return (PacketReceiveEvent) event;
    }

    private PacketSendEvent sent() {
        return (PacketSendEvent) event;
    }

    /** The decoded packet, created once. */
    private synchronized Object wrapper() {
        if (wrapper != null) {
            return wrapper;
        }
        if (!outgoing) {
            if (type == PacketType.Play.Client.CHAT_MESSAGE) {
                wrapper = new WrapperPlayClientChatMessage(received());
            } else if (type == PacketType.Play.Client.CHAT_COMMAND) {
                wrapper = new WrapperPlayClientChatCommand(received());
            } else if (type == PacketType.Play.Client.CHAT_COMMAND_UNSIGNED) {
                wrapper = new WrapperPlayClientChatCommandUnsigned(received());
            } else if (type == PacketType.Play.Client.ATTACK) {
                wrapper = new WrapperPlayClientAttack(received());
            } else if (type == PacketType.Play.Client.INTERACT_ENTITY) {
                wrapper = new WrapperPlayClientInteractEntity(received());
            } else if (type == PacketType.Play.Client.ENTITY_ACTION) {
                wrapper = new WrapperPlayClientEntityAction(received());
            } else if (type == PacketType.Play.Client.PLUGIN_MESSAGE) {
                wrapper = new WrapperPlayClientPluginMessage(received());
            } else if (type == PacketType.Play.Client.HELD_ITEM_CHANGE) {
                wrapper = new WrapperPlayClientHeldItemChange(received());
            } else if (type == PacketType.Play.Client.CLIENT_SETTINGS) {
                wrapper = new WrapperPlayClientSettings(received());
            }
        } else {
            if (type == PacketType.Play.Server.SYSTEM_CHAT_MESSAGE) {
                wrapper = new WrapperPlayServerSystemChatMessage(sent());
            } else if (type == PacketType.Play.Server.ACTION_BAR) {
                wrapper = new WrapperPlayServerActionBar(sent());
            } else if (type == PacketType.Play.Server.SET_TITLE_TEXT) {
                wrapper = new WrapperPlayServerSetTitleText(sent());
            } else if (type == PacketType.Play.Server.SET_TITLE_SUBTITLE) {
                wrapper = new WrapperPlayServerSetTitleSubtitle(sent());
            } else if (type == PacketType.Play.Server.SOUND_EFFECT) {
                wrapper = new WrapperPlayServerSoundEffect(sent());
            } else if (type == PacketType.Play.Server.ENTITY_SOUND_EFFECT) {
                wrapper = new WrapperPlayServerEntitySoundEffect(sent());
            } else if (type == PacketType.Play.Server.PLUGIN_MESSAGE) {
                wrapper = new WrapperPlayServerPluginMessage(sent());
            } else if (type == PacketType.Play.Server.ENTITY_METADATA) {
                wrapper = new WrapperPlayServerEntityMetadata(sent());
            } else if (type == PacketType.Play.Server.SPAWN_ENTITY) {
                wrapper = new WrapperPlayServerSpawnEntity(sent());
            } else if (type == PacketType.Play.Server.ENTITY_TELEPORT) {
                wrapper = new WrapperPlayServerEntityTeleport(sent());
            } else if (type == PacketType.Play.Server.ENTITY_EQUIPMENT) {
                wrapper = new WrapperPlayServerEntityEquipment(sent());
            } else if (type == PacketType.Play.Server.ENTITY_VELOCITY) {
                wrapper = new WrapperPlayServerEntityVelocity(sent());
            } else if (type == PacketType.Play.Server.ENTITY_HEAD_LOOK) {
                wrapper = new WrapperPlayServerEntityHeadLook(sent());
            } else if (type == PacketType.Play.Server.ENTITY_ANIMATION) {
                wrapper = new WrapperPlayServerEntityAnimation(sent());
            } else if (type == PacketType.Play.Server.ENTITY_STATUS) {
                wrapper = new WrapperPlayServerEntityStatus(sent());
            }
        }
        return wrapper;
    }

    @Override
    public String name() {
        return type.getName();
    }

    @Override
    public boolean outgoing() {
        return outgoing;
    }

    @Override
    public Player player() {
        return player;
    }

    @Override
    public boolean cancelled() {
        return event.isCancelled();
    }

    @Override
    public void cancelled(boolean cancelled) {
        event.setCancelled(cancelled);
    }

    @Override
    public String chatMessage() {
        return wrapper() instanceof WrapperPlayClientChatMessage chat ? chat.getMessage() : null;
    }

    @Override
    public String command() {
        Object packet = wrapper();
        if (packet instanceof WrapperPlayClientChatCommand command) {
            return command.getCommand();
        }
        return packet instanceof WrapperPlayClientChatCommandUnsigned command ? command.getCommand() : null;
    }

    @Override
    public int entityId() {
        return switch (wrapper()) {
            case WrapperPlayClientAttack p -> p.getEntityId();
            case WrapperPlayClientInteractEntity p -> p.getEntityId();
            case WrapperPlayClientEntityAction p -> p.getEntityId();
            case WrapperPlayServerEntityMetadata p -> p.getEntityId();
            case WrapperPlayServerSpawnEntity p -> p.getEntityId();
            case WrapperPlayServerEntityTeleport p -> p.getEntityId();
            case WrapperPlayServerEntityEquipment p -> p.getEntityId();
            case WrapperPlayServerEntityVelocity p -> p.getEntityId();
            case WrapperPlayServerEntityHeadLook p -> p.getEntityId();
            case WrapperPlayServerEntityAnimation p -> p.getEntityId();
            case WrapperPlayServerEntityStatus p -> p.getEntityId();
            case WrapperPlayServerEntitySoundEffect p -> p.getEntityId();
            case null, default -> -1;
        };
    }

    @Override
    public String sound() {
        Object packet = wrapper();
        Sound sound = null;
        if (packet instanceof WrapperPlayServerSoundEffect effect) {
            sound = effect.getSound();
        } else if (packet instanceof WrapperPlayServerEntitySoundEffect effect) {
            sound = effect.getSound();
        }
        return sound == null || sound.getSoundId() == null ? null : sound.getSoundId().toString();
    }

    @Override
    public String channel() {
        Object packet = wrapper();
        if (packet instanceof WrapperPlayClientPluginMessage message) {
            return message.getChannelName();
        }
        return packet instanceof WrapperPlayServerPluginMessage message ? message.getChannelName() : null;
    }

    @Override
    public int slot() {
        return wrapper() instanceof WrapperPlayClientHeldItemChange change ? change.getSlot() : -1;
    }

    @Override
    public String locale() {
        return wrapper() instanceof WrapperPlayClientSettings settings ? settings.getLocale() : null;
    }

    @Override
    public int viewDistance() {
        return wrapper() instanceof WrapperPlayClientSettings settings ? settings.getViewDistance() : -1;
    }

    @Override
    public Component text() {
        return switch (wrapper()) {
            case WrapperPlayServerSystemChatMessage p -> p.getMessage();
            case WrapperPlayServerActionBar p -> p.getActionBarText();
            case WrapperPlayServerSetTitleText p -> p.getTitle();
            case WrapperPlayServerSetTitleSubtitle p -> p.getSubtitle();
            case null, default -> null;
        };
    }

    @Override
    public synchronized void text(Component text) {
        Component value = text == null ? Component.empty() : text;
        switch (wrapper()) {
            case WrapperPlayServerSystemChatMessage p -> p.setMessage(value);
            case WrapperPlayServerActionBar p -> p.setActionBarText(value);
            case WrapperPlayServerSetTitleText p -> p.setTitle(value);
            case WrapperPlayServerSetTitleSubtitle p -> p.setSubtitle(value);
            case null, default -> throw new ScriptError("The text of a " + name() + " packet cannot be changed; only"
                    + " SYSTEM_CHAT_MESSAGE, ACTION_BAR, SET_TITLE_TEXT and SET_TITLE_SUBTITLE can.");
        }
        modified = true;
    }

    @Override
    public String toString() {
        return "PacketView[" + name() + (outgoing ? " to " : " from ") + (player == null ? "?" : player.getName()) + "]";
    }
}
