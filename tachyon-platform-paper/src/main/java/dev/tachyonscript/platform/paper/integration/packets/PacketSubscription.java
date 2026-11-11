package dev.tachyonscript.platform.paper.integration.packets;

import dev.tachyonscript.api.natives.ScriptFunction;

import java.util.List;

/** A script's packet listener; released when the script is reloaded or unloaded. */
public final class PacketSubscription {

    private final boolean outgoing;
    private final List<String> types;
    private final ScriptFunction handler;
    private final Runnable cancel;
    private volatile boolean active = true;

    public PacketSubscription(boolean outgoing, List<String> types, ScriptFunction handler, Runnable cancel) {
        this.outgoing = outgoing;
        this.types = List.copyOf(types);
        this.handler = handler;
        this.cancel = cancel;
    }

    public boolean outgoing() {
        return outgoing;
    }

    public List<Object> types() {
        return List.copyOf(types);
    }

    public ScriptFunction handler() {
        return handler;
    }

    public boolean active() {
        return active;
    }

    public void unregister() {
        if (active) {
            active = false;
            cancel.run();
        }
    }
}
