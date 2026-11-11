package dev.tachyonscript.platform.paper.integration.content;

import dev.tachyonscript.platform.paper.integration.event.ContentEvent;
import dev.tachyonscript.platform.paper.integration.event.ContentLoadedEvent;
import org.bukkit.Bukkit;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * What provider bridges report to: turns a provider's event into TachyonScript's
 * normalized event, but only while something (a script) listens to it, and copies the
 * cancellation back so cancelling in a script cancels the plugin's action.
 */
public final class ContentEvents {

    private final Consumer<String> loaded;
    private final Consumer<Event> caller;

    public ContentEvents(Consumer<String> loaded) {
        this(loaded, event -> Bukkit.getPluginManager().callEvent(event));
    }

    /** @param caller fires an event to its listeners (the plugin manager on a server) */
    public ContentEvents(Consumer<String> loaded, Consumer<Event> caller) {
        this.loaded = loaded;
        this.caller = caller;
    }

    /**
     * Fires the normalized event built by {@code event} for the provider event {@code source}.
     *
     * @param handlers the handler list of the normalized event type
     */
    public <S extends Event & Cancellable> void fire(S source, HandlerList handlers, Supplier<? extends ContentEvent> event) {
        if (handlers.getRegisteredListeners().length == 0) {
            return;
        }
        ContentEvent fired = event.get();
        if (fired.player() == null) {
            return;
        }
        caller.accept(fired);
        if (fired.isCancelled() != source.isCancelled()) {
            source.setCancelled(fired.isCancelled());
        }
    }

    /** A provider finished (re)loading its items. */
    public void loaded(String provider, boolean async) {
        loaded.accept(provider);
        if (ContentLoadedEvent.getHandlerList().getRegisteredListeners().length > 0) {
            caller.accept(new ContentLoadedEvent(async, provider));
        }
    }
}
