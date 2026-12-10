package net.exylia.lib.clan;

import net.exylia.lib.clan.internal.ClanRuntime;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.UUID;

/**
 * Entry point of the clan module.
 *
 * <p>A plugin that needs to know about clans calls one API and never branches
 * on which clan plugin runs underneath:
 *
 * <pre>{@code
 * boolean sameTeam = Clans.areAllied(attacker, defender);
 *
 * Clans.clanOf(player).ifPresent(clan -> {
 *     for (UUID ally : clan.allies()) {
 *         // broad alert to everyone who would care
 *     }
 * });
 * }</pre>
 *
 * <h2>The provider</h2>
 * One clan plugin is active at a time. The library detects whichever of
 * FactionsUUID, HuskTowns, ZelTeams, RunithClans, UltimateClans, Kingdoms,
 * SimpleClans or ExyliaClans is installed, in that order, so a server running
 * two of them gets the one that owns the most of the player's identity. An
 * external plugin can register its own through the {@link ClanBridge}
 * interface, with a priority that keeps it above automatic detection.

 * <p>Not every plugin has every concept. One without alliances answers no to
 * {@link #areAllied} rather than failing, and a caller never branches on which
 * plugin runs underneath.
 *
 * <h2>Caching</h2>
 * A player's clan is resolved once and remembered for a short time, because
 * these calls sit on hot paths: a damage event, a kill message, a scoreboard
 * line. The clan record is a snapshot, never live data, so holding it does not
 * tether the caller to the plugin's internals.
 *
 * <h2>Threading</h2>
 * Every method here is safe from any thread.
 *
 * @since 1.8.0
 */
public final class Clans {

    private Clans() {
        throw new AssertionError("No instances.");
    }

    // ------------------------------------------------------------------
    // Player lookups
    // ------------------------------------------------------------------

    /** Returns the clan a player belongs to, empty when they have none or no
     * provider is installed. */
    public static @NotNull Optional<Clan> clanOf(@NotNull UUID player) {
        return ClanRuntime.clanOf(player);
    }

    /** Returns the clan a player belongs to. */
    public static @NotNull Optional<Clan> clanOf(@NotNull Player player) {
        return ClanRuntime.clanOf(player);
    }

    /** Returns a clan by its tag. */
    public static @NotNull Optional<Clan> byTag(@NotNull String tag) {
        return ClanRuntime.byTag(tag);
    }

    /** Returns a clan by its id. */
    public static @NotNull Optional<Clan> byId(@NotNull String id) {
        return ClanRuntime.byId(id);
    }

    /** Returns every clan the active provider knows about. */
    public static @NotNull Collection<Clan> all() {
        return ClanRuntime.all();
    }

    // ------------------------------------------------------------------
    // Questions
    // ------------------------------------------------------------------

    /** Returns whether a player belongs to any clan. */
    public static boolean hasClan(@NotNull UUID player) {
        return ClanRuntime.hasClan(player);
    }

    /** Returns whether a player belongs to any clan. */
    public static boolean hasClan(@NotNull Player player) {
        return ClanRuntime.hasClan(player);
    }

    /** Returns the name of the player's clan, empty when they have none. */
    public static @NotNull Optional<String> clanName(@NotNull UUID player) {
        return clanOf(player).map(Clan::name);
    }

    /** Returns the tag of the player's clan, empty when they have none. */
    public static @NotNull Optional<String> clanTag(@NotNull UUID player) {
        return clanOf(player).map(Clan::tag);
    }

    // ------------------------------------------------------------------
    // Relationships
    // ------------------------------------------------------------------

    /** Returns whether two players share a clan. */
    public static boolean areInSameClan(@NotNull UUID first, @NotNull UUID second) {
        return ClanRuntime.areInSameClan(first, second);
    }

    /** Returns whether two players share a clan. */
    public static boolean areInSameClan(@NotNull Player first, @NotNull Player second) {
        return ClanRuntime.areInSameClan(first, second);
    }

    /**
     * Returns whether two players' clans are allied.
     *
     * <p>False when either has no clan, even if the other would have considered
     * them an ally: a player without a clan has no team to honour the alliance.
     */
    public static boolean areAllied(@NotNull UUID first, @NotNull UUID second) {
        return ClanRuntime.areAllied(first, second);
    }

    /** Returns whether two players' clans are allied. */
    public static boolean areAllied(@NotNull Player first, @NotNull Player second) {
        return ClanRuntime.areAllied(first, second);
    }

    /**
     * Returns whether two players' clans are at war.
     *
     * <p>False when either has no clan: war needs two sides.
     */
    public static boolean areRivals(@NotNull UUID first, @NotNull UUID second) {
        return ClanRuntime.areRivals(first, second);
    }

    /** Returns whether two players' clans are at war. */
    public static boolean areRivals(@NotNull Player first, @NotNull Player second) {
        return ClanRuntime.areRivals(first, second);
    }

    /** Returns every member of the player's clan who is online. */
    public static @NotNull Collection<UUID> onlineMembersOf(@NotNull UUID player) {
        return ClanRuntime.onlineMembersOf(player);
    }

    /**
     * Returns the nation a clan belongs to, empty when it has none or the
     * provider has no nations (only ExyliaClans has them). Nations are already
     * part of {@link #areAllied} and {@link #areRivals}: two clans of one nation
     * are allied, and a nation's allies and enemies are every one of its clans'.
     *
     * @since 1.780.0
     */
    public static @NotNull Optional<Nation> nationOf(@NotNull String clanId) {
        return ClanRuntime.nationOf(clanId);
    }

    /**
     * Whether two clans are on opposite sides of a war being fought right now.
     * Only ExyliaClans has wars (between nations); every other provider answers
     * {@code false}. Cheap: it reads memory.
     *
     * @since 1.781.0
     */
    public static boolean atWar(@NotNull String firstClan, @NotNull String secondClan) {
        return ClanRuntime.atWar(firstClan, secondClan);
    }

    /**
     * Tells the clan plugin that land a clan owns lost lives to a raid, so a
     * war between nations can score it. Land plugins call it where the lives
     * were lost; with no clan plugin, or one without wars, nothing happens.
     *
     * @param raider the player who took them, or {@code null} when nobody did
     * @since 1.781.0
     */
    public static void landRaided(@NotNull String clanId, @org.jetbrains.annotations.Nullable UUID raider,
                                  int livesLost, boolean raidable) {
        ClanRuntime.landRaided(clanId, raider, livesLost, raidable);
    }

    // ------------------------------------------------------------------
    // Bank (optional)
    // ------------------------------------------------------------------

    /** Returns whether the active provider has clan banks (ExyliaClans does). */
    public static boolean hasBank() {
        return ClanRuntime.hasBank();
    }

    /**
     * Returns a clan's bank balance, empty when the provider has no bank or
     * the clan is unknown. Unlike {@link Clan#balance()} it is read live, not
     * from a snapshot.
     *
     * @since 1.776.0
     */
    public static @NotNull OptionalDouble balance(@NotNull String clanId) {
        return ClanRuntime.balance(clanId);
    }

    /**
     * Pays money into a clan's bank, from nothing: no player is charged.
     *
     * <p>Returns {@code false} when the provider has no bank, the clan is
     * unknown, or {@code amount} is not a finite number above zero. Safe from
     * any thread, and the result is known when it returns.
     *
     * @since 1.776.0
     */
    public static boolean deposit(@NotNull String clanId, double amount) {
        return ClanRuntime.deposit(clanId, amount);
    }

    /**
     * Takes money out of a clan's bank, to nowhere: no player is paid.
     *
     * <p>All or nothing: returns {@code false}, and takes nothing, when the
     * provider has no bank, the clan is unknown, {@code amount} is not a finite
     * number above zero, or the bank holds less than {@code amount}. The balance
     * never goes below zero. Safe from any thread, and the result is known when
     * it returns. The caller pays whatever the money was for.
     *
     * @since 1.778.0
     */
    public static boolean withdraw(@NotNull String clanId, double amount) {
        return ClanRuntime.withdraw(clanId, amount);
    }

    // ------------------------------------------------------------------
    // Provider management
    // ------------------------------------------------------------------

    /**
     * Hands in a data source from outside the library.
     *
     * <p>Call in {@code onEnable()}, before any clan lookups. A registered
     * bridge is preferred over automatic detection, so a server with both
     * SimpleClans and ExyliaClans uses the latter when the plugin says so.
     *
     * @param bridge   the data source
     * @param priority higher beats lower; the built-in detection is 0
     */
    public static void registerBridge(@NotNull ClanBridge bridge, int priority) {
        ClanRuntime.registerBridge(bridge, priority);
    }

    /** Returns the name of the active provider, for diagnostics. */
    public static @NotNull String providerName() {
        return ClanRuntime.providerName();
    }

    /** Returns whether any clan provider is active. */
    public static boolean isSupported() {
        return ClanRuntime.isSupported();
    }

    /** Clears every cache entry. Called when a clan plugin signals a change. */
    public static void invalidate() {
        ClanRuntime.invalidate();
    }
}
