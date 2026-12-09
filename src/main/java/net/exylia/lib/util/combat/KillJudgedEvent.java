package net.exylia.lib.util.combat;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * A combat plugin has judged one player killing another: whether the kill counts or was farming (the same
 * victim again and again, two accounts on one address, a brand new victim).
 *
 * <p>Fired once per PvP kill by a plugin whose {@link Combat#judgesKills()} is {@code true}, after the death,
 * on whichever thread the verdict was reached ({@link #isAsynchronous()} says which). A plugin that pays or
 * charges for kills listens here instead of judging kills itself, so a server has one set of anti-farm rules.
 *
 * @since 1.724.0
 */
public final class KillJudgedEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Player killer;
    private final Player victim;
    private final boolean counts;
    private final String reason;

    public KillJudgedEvent(@NotNull Player killer, @NotNull Player victim, boolean counts, @Nullable String reason) {
        super(!Bukkit.isPrimaryThread());
        this.killer = killer;
        this.victim = victim;
        this.counts = counts;
        this.reason = reason;
    }

    /** Who made the kill. */
    public @NotNull Player getKiller() {
        return killer;
    }

    /** Who died. */
    public @NotNull Player getVictim() {
        return victim;
    }

    /** {@code true} when the kill is clean and should be rewarded. */
    public boolean counts() {
        return counts;
    }

    /** Why it was flagged, in the combat plugin's words; {@code null} for a clean kill. */
    public @Nullable String getReason() {
        return reason;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static @NotNull HandlerList getHandlerList() {
        return HANDLERS;
    }
}
