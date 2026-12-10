package net.exylia.lib.cosmetic;

import net.exylia.lib.spatial.SpatialPreview;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Things players unlock, from every plugin that has them, behind one door: what exists, what it looks like, who owns
 * it, and giving or taking it.
 *
 * <pre>{@code
 * // a cosmetic plugin, in onEnable
 * Unlockables.kind(this, "killeffect")
 *         .name("Kill effect")
 *         .entries(() -> registry.all().stream()
 *                 .map(e -> new Unlockable("killeffect", e.id(), e.displayName(), e.icon())).toList())
 *         .owns((player, id) -> data.owns(player, id))
 *         .grant((player, id) -> data.unlock(player, id))
 *         .revoke((player, id) -> data.lock(player, id))
 *         .preview((viewer, id) -> SpatialPreview.sequence(registry.sequenceOf(id), null))
 *         .register();
 *
 * // a store, a battle pass, a crate
 * Unlockables.find("killeffect:lightning").ifPresent(u -> show(u.name()));
 * Unlockables.grant(player, "pet:ember_fox");
 * }</pre>
 *
 * <p>A thing is named by a reference, {@code <kind>:<id>}, compared without regard to case. A plugin that sells,
 * rewards or previews things stores references and never depends on the plugin that owns them; a reference whose
 * kind is not registered (that plugin is not installed) resolves to nothing.
 *
 * <h2>Threads</h2>
 * {@code entries}, {@code owns} and {@code preview} may be asked from any thread and must read memory only.
 * {@code grant} and {@code revoke} are called on the player's own thread, the player online on this server: a caller
 * with an offline player keeps the change until they join. Each answers whether anything changed.
 *
 * <h2>Lifecycle</h2>
 * A kind is released when its plugin disables. Registering an id again replaces the earlier kind.
 *
 * @since 1.738.0
 */
public final class Unlockables {

    private static final Logger LOG = Logger.getLogger("ExyliaLib");
    private static final Map<String, Kind> KINDS = new ConcurrentHashMap<>();

    private Unlockables() {
        throw new AssertionError("No instances.");
    }

    /** Starts declaring a kind of unlockable thing. Nothing is registered until {@link Builder#register()}. */
    public static @NotNull Builder kind(@NotNull Plugin plugin, @NotNull String id) {
        return new Builder(plugin.getName(), id);
    }

    /** Same, owned by a plugin name: for tests. */
    static @NotNull Builder kind(@NotNull String owner, @NotNull String id) {
        return new Builder(owner, id);
    }

    /** Every registered kind, by id. */
    public static @NotNull List<Kind> kinds() {
        List<Kind> all = new ArrayList<>(KINDS.values());
        all.sort(Comparator.comparing(Kind::id));
        return List.copyOf(all);
    }

    /** One kind, by id. */
    public static @NotNull Optional<Kind> kind(@Nullable String id) {
        return id == null ? Optional.empty() : Optional.ofNullable(KINDS.get(normalise(id)));
    }

    /** The kind of a reference, or empty when it is not {@code <kind>:<id>} or the kind is not registered. */
    public static @NotNull Optional<Kind> kindOf(@Nullable String reference) {
        int colon = reference == null ? -1 : reference.indexOf(':');
        return colon <= 0 ? Optional.empty() : kind(reference.substring(0, colon));
    }

    /** The thing a reference names, or empty when its kind is not registered or has no such id. */
    public static @NotNull Optional<Unlockable> find(@Nullable String reference) {
        return kindOf(reference).flatMap(kind -> kind.find(idOf(reference)));
    }

    /** Whether the player owns what the reference names; {@code false} when it resolves to nothing. */
    public static boolean owns(@NotNull UUID player, @Nullable String reference) {
        return kindOf(reference).map(kind -> kind.owns(player, idOf(reference))).orElse(false);
    }

    /** Gives what the reference names. On the player's thread. {@code false} when nothing changed or it resolves to nothing. */
    public static boolean grant(@NotNull Player player, @Nullable String reference) {
        return kindOf(reference).map(kind -> kind.grant(player, idOf(reference))).orElse(false);
    }

    /** Takes back what the reference names. On the player's thread. {@code false} when nothing changed or it resolves to nothing. */
    public static boolean revoke(@NotNull Player player, @Nullable String reference) {
        return kindOf(reference).map(kind -> kind.revoke(player, idOf(reference))).orElse(false);
    }

    /** What the reference looks like for this viewer; {@link SpatialPreview#none()} when nothing can show it. */
    public static @NotNull SpatialPreview preview(@NotNull Player viewer, @Nullable String reference) {
        return kindOf(reference).map(kind -> kind.preview(viewer, idOf(reference))).orElse(SpatialPreview.none());
    }

    /** Drops every kind a plugin registered. Called by the library when the plugin disables. */
    public static void release(@NotNull String plugin) {
        KINDS.values().removeIf(kind -> kind.plugin().equals(plugin));
    }

    /** Drops everything, on shutdown. Called by the library. */
    public static void releaseAll() {
        KINDS.clear();
    }

    static @NotNull String normalise(@NotNull String id) {
        return id.trim().toLowerCase(Locale.ROOT);
    }

    private static String idOf(String reference) {
        return normalise(reference.substring(reference.indexOf(':') + 1));
    }

    /** Changes what a player owns, on their thread. */
    @FunctionalInterface
    public interface Change {
        /** @return whether anything changed */
        boolean apply(@NotNull Player player, @NotNull String id);
    }

    /** One registered kind. */
    public static final class Kind {

        private final String plugin;
        private final String id;
        private final String name;
        private final Supplier<? extends Collection<Unlockable>> entries;
        private final BiPredicate<UUID, String> owns;
        private final Change grant;
        private final Change revoke;
        private final BiFunction<Player, String, SpatialPreview> preview;

        private Kind(Builder builder) {
            this.plugin = builder.plugin;
            this.id = builder.id;
            this.name = builder.name;
            this.entries = builder.entries;
            this.owns = builder.owns;
            this.grant = builder.grant;
            this.revoke = builder.revoke;
            this.preview = builder.preview;
        }

        public @NotNull String plugin() {
            return plugin;
        }

        public @NotNull String id() {
            return id;
        }

        /** What a screen calls this kind ("Kill effect"). */
        public @NotNull String name() {
            return name;
        }

        /** Every thing of this kind, in the plugin's order. */
        public @NotNull List<Unlockable> all() {
            try {
                return List.copyOf(entries.get());
            } catch (RuntimeException failed) {
                LOG.log(Level.WARNING, "Unlockables: " + plugin + " could not list its " + id + " entries.", failed);
                return List.of();
            }
        }

        public @NotNull Optional<Unlockable> find(@NotNull String thing) {
            String wanted = normalise(thing);
            return all().stream().filter(u -> normalise(u.id()).equals(wanted)).findFirst();
        }

        public boolean owns(@NotNull UUID player, @NotNull String thing) {
            try {
                return owns.test(player, normalise(thing));
            } catch (RuntimeException failed) {
                LOG.log(Level.WARNING, "Unlockables: " + plugin + " could not say who owns " + id + ":" + thing, failed);
                return false;
            }
        }

        public boolean grant(@NotNull Player player, @NotNull String thing) {
            return change(grant, "grant", player, thing);
        }

        public boolean revoke(@NotNull Player player, @NotNull String thing) {
            return change(revoke, "revoke", player, thing);
        }

        public @NotNull SpatialPreview preview(@NotNull Player viewer, @NotNull String thing) {
            try {
                SpatialPreview shown = preview.apply(viewer, normalise(thing));
                return shown == null ? SpatialPreview.none() : shown;
            } catch (RuntimeException failed) {
                LOG.log(Level.WARNING, "Unlockables: " + plugin + " could not preview " + id + ":" + thing, failed);
                return SpatialPreview.none();
            }
        }

        private boolean change(Change change, String what, Player player, String thing) {
            if (find(thing).isEmpty()) return false;
            try {
                return change.apply(player, normalise(thing));
            } catch (RuntimeException failed) {
                LOG.log(Level.WARNING, "Unlockables: " + plugin + " could not " + what + " " + id + ":" + thing
                        + " for " + player.getName(), failed);
                return false;
            }
        }
    }

    /** Declares a kind; {@link #register()} makes it live. */
    public static final class Builder {

        private final String plugin;
        private final String id;
        private String name;
        private Supplier<? extends Collection<Unlockable>> entries = List::of;
        private BiPredicate<UUID, String> owns = (player, thing) -> false;
        private Change grant = (player, thing) -> false;
        private Change revoke = (player, thing) -> false;
        private BiFunction<Player, String, SpatialPreview> preview = (viewer, thing) -> SpatialPreview.none();

        private Builder(String plugin, String id) {
            this.plugin = plugin;
            this.id = normalise(id);
            if (this.id.isEmpty() || this.id.contains(":")) throw new IllegalArgumentException("Bad kind id: " + id);
            this.name = id;
        }

        public @NotNull Builder name(@NotNull String value) {
            this.name = value;
            return this;
        }

        public @NotNull Builder entries(@NotNull Supplier<? extends Collection<Unlockable>> value) {
            this.entries = value;
            return this;
        }

        public @NotNull Builder owns(@NotNull BiPredicate<UUID, String> value) {
            this.owns = value;
            return this;
        }

        public @NotNull Builder grant(@NotNull Change value) {
            this.grant = value;
            return this;
        }

        public @NotNull Builder revoke(@NotNull Change value) {
            this.revoke = value;
            return this;
        }

        public @NotNull Builder preview(@NotNull BiFunction<Player, String, SpatialPreview> value) {
            this.preview = value;
            return this;
        }

        /** Makes the kind live, replacing an earlier one with the same id. */
        public @NotNull Kind register() {
            Kind kind = new Kind(this);
            KINDS.put(id, kind);
            return kind;
        }
    }
}
