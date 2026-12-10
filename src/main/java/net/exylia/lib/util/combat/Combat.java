package net.exylia.lib.util.combat;

import net.exylia.lib.util.combat.internal.CombatRuntime;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * Whether a player is in combat, without asking which plugin decides that.
 *
 * <pre>{@code
 * if (Combat.isTagged(player)) {
 *     Text.of("{error}You cannot warp while in combat.").send(player);
 *     return;
 * }
 *
 * // and a plugin that starts a fight of its own says so
 * Combat.tag(target, attacker, Duration.ofSeconds(15));
 * }</pre>
 *
 * <h2>What this replaces</h2>
 * Four plugins each grew their own hook for the same question, and each one
 * knew a different set of combat plugins — so the same server answered "is this
 * player in combat" differently depending on which plugin asked. Asking here
 * means one answer.
 *
 * <h2>When nothing is installed</h2>
 * Every method still works. Nobody is ever tagged, PvP is always allowed, and
 * stats are empty. A server with no combat plugin behaves like a server where
 * nobody is fighting, which is the truth.
 *
 * <h2>Threading</h2>
 * Every method is safe from any thread. Reads go through a short cache; a write
 * ({@link #tag}, {@link #untag}) reaches the underlying plugin directly, so it
 * is called on whichever thread the caller is on and that plugin's own rules
 * apply.
 *
 * @since 1.36.0
 */
public final class Combat {

    private static final Map<String, Predicate<Player>> MANAGED = new ConcurrentHashMap<>();

    private Combat() {
        throw new AssertionError("No instances.");
    }

    /**
     * Declares the players whose fights this plugin runs, replacing its previous rule.
     *
     * <pre>{@code
     * Combat.manage(this, player -> matches.isInMatch(player.getUniqueId()));
     * }</pre>
     *
     * <p>A match, an arena or an event is its own fight: it decides who may hit
     * whom and what a death or a logout costs. A combat plugin that honours this
     * (ExyliaCombat does) leaves those players alone: no new-player, respawn or
     * PvP-switch protection between two players of the same plugin, no combat
     * tag from their hits, no logout punishment and no kill rewards or stats.
     * A tag the game asks for itself through {@link #tag} still applies.
     *
     * <p>The rule should answer {@code true} from the moment the player is in
     * the game's fight until they are back out of it, deaths included. It is
     * asked on damage and death events, on the player's thread: answer from
     * memory. Released with the plugin.
     *
     * @param plugin the plugin running the fight
     * @param rule   whether it runs this player's fight right now
     * @since 1.662.0
     */
    public static void manage(@NotNull Plugin plugin, @NotNull Predicate<Player> rule) {
        MANAGED.put(plugin.getName(), rule);
    }

    /**
     * Takes this plugin's {@link #manage} rule away.
     *
     * @param plugin the plugin
     * @since 1.662.0
     */
    public static void unmanage(@NotNull Plugin plugin) {
        MANAGED.remove(plugin.getName());
    }

    /**
     * Returns the plugin running this player's fight, if one {@linkplain #manage declared} it.
     * A rule that throws runs nothing.
     *
     * @param player the player
     * @return the plugin's name, empty in the open world
     * @since 1.662.0
     */
    public static @NotNull Optional<String> managedBy(@NotNull Player player) {
        for (Map.Entry<String, Predicate<Player>> rule : MANAGED.entrySet()) {
            try {
                if (rule.getValue().test(player)) return Optional.of(rule.getKey());
            } catch (RuntimeException ignored) {
                // A broken rule must not take the damage event down with it.
            }
        }
        return Optional.empty();
    }

    /**
     * Returns whether some plugin runs this player's fight right now.
     *
     * @param player the player
     * @return {@code true} inside a match, an arena or an event that declared it
     * @since 1.662.0
     */
    public static boolean isManaged(@NotNull Player player) {
        return managedBy(player).isPresent();
    }

    /** Called by the library when a plugin is disabled. */
    public static void forgetPlugin(@NotNull String plugin) {
        MANAGED.remove(plugin);
    }

    /**
     * Returns whether a player is currently in combat.
     *
     * @param player the player
     * @return {@code true} when they are tagged
     */
    public static boolean isTagged(@NotNull Player player) {
        return CombatRuntime.isTagged(player);
    }

    /**
     * Returns how long a player stays in combat.
     *
     * @param player the player
     * @return the time left, {@link Duration#ZERO} when they are not tagged
     */
    public static @NotNull Duration remaining(@NotNull Player player) {
        return CombatRuntime.remaining(player);
    }

    /**
     * Returns who a player is fighting.
     *
     * @param player the player
     * @return their opponent, empty when they are not tagged or nobody knows
     */
    public static @NotNull Optional<Player> opponentOf(@NotNull Player player) {
        return CombatRuntime.opponentOf(player);
    }

    /**
     * Puts a player in combat with another, for the combat plugin's own
     * default time.
     *
     * @param target   who is tagged
     * @param attacker who tagged them
     */
    public static void tag(@NotNull Player target, @NotNull Player attacker) {
        CombatRuntime.tag(target, attacker, null);
    }

    /**
     * Puts a player in combat for a set time.
     *
     * <p>A plugin that does not honour a custom time uses its own; that is
     * their rule and not something to work around by tagging twice.
     *
     * @param target   who is tagged
     * @param attacker who tagged them
     * @param duration how long it lasts
     */
    public static void tag(@NotNull Player target, @NotNull Player attacker,
                           @NotNull Duration duration) {
        CombatRuntime.tag(target, attacker, duration);
    }

    /**
     * Takes a player out of combat.
     *
     * @param player the player
     */
    public static void untag(@NotNull Player player) {
        CombatRuntime.untag(player);
    }

    /**
     * Tells the combat plugin that the flight a player had when they were
     * tagged is no longer theirs.
     *
     * <p>A combat plugin that takes flight away during a fight gives it back
     * when the fight ends. A plugin that granted that flight for a while (a fly
     * voucher, a timed ability) and took it back in the meantime calls this, so
     * the end of the fight does not hand out flight nobody owns any more.
     *
     * @param player the player
     * @since 1.323.0
     */
    public static void forgetFlight(@NotNull Player player) {
        CombatRuntime.forgetFlight(player);
    }

    /**
     * Returns whether a player is under new-player or respawn protection.
     *
     * @param player the player
     * @return {@code true} when the combat plugin is shielding them
     */
    public static boolean isProtected(@NotNull Player player) {
        return CombatRuntime.isProtected(player);
    }

    /**
     * Shields a player with new-player protection (a PvP timer) for a while,
     * through the combat plugin's own protection so its timer, messages and
     * {@link #isProtected(Player)} all agree.
     *
     * @param player   the player
     * @param duration how long the shield lasts
     * @return {@code true} when the combat plugin applied it; {@code false}
     *         when none is installed or it has no such protection
     * @since 1.752.0
     */
    public static boolean protect(@NotNull Player player, @NotNull Duration duration) {
        return CombatRuntime.protect(player, duration);
    }

    /**
     * Removes a player's new-player protection early (they enabled PvP, or
     * entered land where it does not hold).
     *
     * @param player the player
     * @since 1.752.0
     */
    public static void unprotect(@NotNull Player player) {
        CombatRuntime.unprotect(player);
    }

    /**
     * Returns how long a player's new-player protection still lasts.
     *
     * @param player the player
     * @return the time left, {@link Duration#ZERO} when unprotected or unknown
     * @since 1.752.0
     */
    public static @NotNull Duration protectionRemaining(@NotNull Player player) {
        return CombatRuntime.protectionRemaining(player);
    }

    /**
     * Returns whether a player has PvP switched on.
     *
     * <p>{@code true} when nothing is installed: a server with no combat plugin
     * is a server where PvP is on.
     *
     * @param player the player
     * @return {@code true} when they can fight
     */
    public static boolean isPvpEnabled(@NotNull Player player) {
        return CombatRuntime.isPvpEnabled(player);
    }

    /**
     * Switches a player's PvP on or off.
     *
     * @param player  the player
     * @param enabled whether they can fight
     */
    public static void setPvpEnabled(@NotNull Player player, boolean enabled) {
        CombatRuntime.setPvpEnabled(player, enabled);
    }

    /**
     * Returns whether one player is allowed to hit another.
     *
     * <p>Fails open: when nothing is installed, or the combat plugin throws,
     * the answer is {@code true}. Failing the other way would silently stop
     * every fight on the server because one integration broke.
     *
     * @param attacker who is hitting
     * @param defender who is being hit
     * @return {@code true} when the hit is allowed
     */
    public static boolean canAttack(@NotNull Player attacker, @NotNull Player defender) {
        return CombatRuntime.canAttack(attacker, defender);
    }

    /**
     * Returns what the combat plugin counted about a player.
     *
     * @param player the player
     * @return their stats, empty when the active plugin keeps none
     */
    public static @NotNull Optional<CombatStats> statsOf(@NotNull Player player) {
        return CombatRuntime.statsOf(player);
    }

    /**
     * Returns the name of the combat plugin in use.
     *
     * @return its name, or an empty string when none was found
     */
    public static @NotNull String providerName() {
        return CombatRuntime.providerName();
    }

    /**
     * Returns whether a combat plugin was found at all.
     *
     * @return {@code true} when one is active
     */
    public static boolean isSupported() {
        return CombatRuntime.isSupported();
    }

    /**
     * Returns whether the combat plugin judges PvP kills: when it does, a {@link KillJudgedEvent} follows every
     * player kill and says whether the kill counts. A plugin that pays or charges for kills (hearts, money) waits
     * for it instead of running anti-farm checks of its own.
     *
     * @return {@code true} when kills are judged; {@code false} with no combat plugin
     * @since 1.724.0
     */
    public static boolean judgesKills() {
        return CombatRuntime.judgesKills();
    }

    /**
     * Returns whether the combat plugin pays for PvP kills itself (money, items or commands per kill or streak).
     * A gamemode with kill rewards of its own steps aside while this is {@code true}, so a kill never pays twice.
     *
     * @return {@code true} when the combat plugin rewards kills; {@code false} with no combat plugin
     * @since 1.777.0
     */
    public static boolean paysKills() {
        return CombatRuntime.paysKills();
    }

    /**
     * Registers an integration for a combat plugin this library does not know.
     *
     * <p>The highest priority wins, and any bridge beats automatic detection.
     * For a server running something built in-house, or newer than this
     * library.
     *
     * @param bridge   the integration
     * @param priority higher wins
     */
    public static void registerBridge(@NotNull CombatBridge bridge, int priority) {
        CombatRuntime.registerBridge(bridge, priority);
    }

    /**
     * Drops everything cached.
     *
     * <p>Rarely needed: entries expire on their own in a few seconds. For a
     * plugin that changed a player's state behind the combat plugin's back and
     * wants the next read to see it.
     */
    public static void invalidate() {
        CombatRuntime.invalidate();
    }
}
