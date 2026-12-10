package net.exylia.lib.clan;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * A data source a plugin outside ExyliaLib can hand in, using no Exylia or
 * Bukkit types.
 *
 * <p>This is the same contract ExyliaCommons gave its own external providers,
 * plus the alliance and rivalry tables commons never added. A plugin that wants
 * the library to see its clans implements this and calls
 * {@link Clans#registerBridge(ClanBridge, int)} in its {@code onEnable()}.
 *
 * <p>Only standard library types appear: a UUID, a string, an int. That is so
 * the implementation lives anywhere, not just inside a Bukkit plugin.
 *
 * <h2>Snapshots</h2>
 * Every method returns a snapshot. Nothing here is live, and nothing here
 * caches: the library holds the snapshot for a short time and forgets it.
 *
 * @since 1.8.0
 */
public interface ClanBridge {

    /** The name shown in diagnostics. */
    @NotNull String name();

    /** Returns whether this bridge is ready. */
    boolean available();

    /** Returns the snapshot for a player, or {@code null} when they have none. */
    @Nullable Snapshot of(@NotNull UUID player);

    /** Returns the snapshot for a clan, or {@code null} when there is none. */
    @Nullable Snapshot byTag(@NotNull String tag);

    /** Returns the snapshot for a clan, or {@code null} when there is none. */
    @Nullable Snapshot byId(@NotNull String id);

    /** Returns every clan this bridge knows. */
    @NotNull Collection<Snapshot> all();

    /** Returns whether a player belongs to any clan. */
    boolean hasClan(@NotNull UUID player);

    /**
     * Returns the ids of allied clans, empty when none.
     */
    @NotNull Set<String> alliesOf(@NotNull String clanId);

    /**
     * Returns the ids of rival clans, empty when none.
     */
    @NotNull Set<String> rivalsOf(@NotNull String clanId);

    /**
     * Returns whether two players share a clan.
     */
    boolean sameClan(@NotNull UUID player, @NotNull UUID other);

    // ------------------------------------------------------------------
    // Optional: bank and nations
    // ------------------------------------------------------------------

    /** Returns whether this plugin's clans have a bank. Default: no. @since 1.780.0 */
    default boolean hasBank() {
        return false;
    }

    /** Returns a clan's bank balance, empty without a bank or such a clan. @since 1.780.0 */
    default @NotNull OptionalDouble balance(@NotNull String clanId) {
        return OptionalDouble.empty();
    }

    /**
     * Pays money into a clan's bank, from nothing. False when there is no bank,
     * no such clan or the amount is not a finite number above zero.
     *
     * @since 1.780.0
     */
    default boolean deposit(@NotNull String clanId, double amount) {
        return false;
    }

    /**
     * Takes money out of a clan's bank, to nowhere. All or nothing: false, taking
     * nothing, when there is no bank, no such clan, a bad amount or too little in it.
     *
     * @since 1.780.0
     */
    default boolean withdraw(@NotNull String clanId, double amount) {
        return false;
    }

    /**
     * Returns the nation a clan belongs to, or {@code null} when it has none or
     * the plugin has no nations. A bridge that has nations also answers
     * {@link #alliesOf} and {@link #rivalsOf} with them already applied.
     *
     * @since 1.780.0
     */
    default @Nullable Nation nationOf(@NotNull String clanId) {
        return null;
    }

    /**
     * Whether two clans are on opposite sides of a war that is being fought
     * right now (ExyliaClans: their nations are at war and the notice ran out).
     *
     * @since 1.781.0
     */
    default boolean atWar(@NotNull String firstClan, @NotNull String secondClan) {
        return false;
    }

    /**
     * Told when land a clan owns lost lives to a raid, so a war can score it.
     * Called by the land plugin on the server where it happened.
     *
     * @param clanId    the clan that owns the land
     * @param raider    the player who took them, or {@code null} when nobody did
     * @param livesLost how many lives it lost, at least one
     * @param raidable  whether it lost its last life and is raidable now
     * @since 1.781.0
     */
    default void landRaided(@NotNull String clanId, @Nullable UUID raider, int livesLost, boolean raidable) {
    }

    // ------------------------------------------------------------------
    // Snapshot
    // ------------------------------------------------------------------

    /**
     * A clan as the external plugin sees it.
     *
     * <p>Only the fields the plugin fills in are present. Unset ones stay at
     * their defaults, which every bridge implementor must document.
     */
    record Snapshot(
            @NotNull String id,
            @NotNull String name,
            @NotNull String tag,
            @Nullable String displayName,
            @NotNull Set<UUID> leaders,
            @NotNull Set<UUID> moderators,
            @NotNull Set<UUID> members,
            int onlineCount,
            int level,
            double balance,
            long createdAt,
            int maxMembers,
            @NotNull Set<String> allies,
            @NotNull Set<String> rivals) {

        public Snapshot {
            leaders = leaders == null ? Set.of() : Set.copyOf(leaders);
            moderators = moderators == null ? Set.of() : Set.copyOf(moderators);
            members = members == null ? Set.of() : Set.copyOf(members);
            allies = allies == null ? Set.of() : Set.copyOf(allies);
            rivals = rivals == null ? Set.of() : Set.copyOf(rivals);
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("a clan needs a name");
            }
        }

        /** A minimal snapshot with only the fields every plugin has. */
        public static @NotNull Snapshot of(@NotNull String id, @NotNull String name,
                                           @NotNull String tag,
                                           @NotNull Set<UUID> leaders,
                                           @NotNull Set<UUID> members) {
            return new Snapshot(id, name, tag, null, leaders, Set.of(), members,
                    0, 0, 0, 0L, 0, Set.of(), Set.of());
        }

        /** A snapshot that knows the difference between leaders and moderators. */
        public static @NotNull Snapshot of(@NotNull String id, @NotNull String name,
                                           @NotNull String tag,
                                           @NotNull Set<UUID> leaders,
                                           @NotNull Set<UUID> moderators,
                                           @NotNull Set<UUID> members) {
            return new Snapshot(id, name, tag, null, leaders, moderators, members,
                    0, 0, 0, 0L, 0, Set.of(), Set.of());
        }
    }
}
