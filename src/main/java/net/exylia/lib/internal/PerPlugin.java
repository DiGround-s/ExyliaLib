package net.exylia.lib.internal;

import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Level;

/**
 * One value per load of a consumer plugin, for what {@code X.of(plugin)} hands out.
 *
 * <p>Two loads of a plugin are equal and share a name, so a plain map answers a reloaded plugin with the value of the
 * load that is gone: its scheduler drops every timer and its listeners are off. Here a new load gets a value of its
 * own and the old one is closed.
 */
public final class PerPlugin<T> {

    private record Held<T>(Plugin owner, T value) {

        /** Its own load, or one of that name still running: a dead load asking late does not evict an enabled successor. */
        boolean serves(Plugin plugin) {
            return owner == plugin || owner.isEnabled();
        }
    }

    private final Map<String, Held<T>> byName = new ConcurrentHashMap<>();
    private final Function<Plugin, T> create;
    private final Consumer<T> close;

    /** Values that hold nothing to close. */
    public PerPlugin(@NotNull Function<Plugin, T> create) {
        this(create, value -> { });
    }

    /** @param close called once with each value that is let go */
    public PerPlugin(@NotNull Function<Plugin, T> create, @NotNull Consumer<T> close) {
        this.create = create;
        this.close = close;
    }

    public @NotNull T get(@NotNull Plugin plugin) {
        Held<T> known = byName.get(plugin.getName());
        if (known != null && known.serves(plugin)) return known.value();
        AtomicReference<Held<T>> replaced = new AtomicReference<>();
        T value = byName.compute(plugin.getName(), (name, old) -> {
            if (old != null && old.serves(plugin)) return old;
            replaced.set(old);
            return new Held<>(plugin, create.apply(plugin));
        }).value();
        // Once the new one is in place: a dead load that cannot be closed must not keep this one from starting.
        if (replaced.get() != null) {
            try {
                close.accept(replaced.get().value());
            } catch (Throwable failure) {
                plugin.getLogger().log(Level.SEVERE, "Could not release what the previous load of " + plugin.getName()
                        + " left; the new one starts anyway.", failure);
            }
        }
        return value;
    }

    /** The value when there is one; asking makes none. */
    public @Nullable T peek(@NotNull Plugin plugin) {
        Held<T> known = byName.get(plugin.getName());
        return known != null && known.serves(plugin) ? known.value() : null;
    }

    /** Lets go of this load's value only; a newer load of the same name keeps its own. */
    public void release(@NotNull Plugin plugin) {
        Held<T> held = byName.get(plugin.getName());
        if (held != null && held.owner() == plugin && byName.remove(plugin.getName(), held)) close.accept(held.value());
    }
}
