package net.exylia.lib.api.clans.event;

import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

import java.time.Duration;

/**
 * A member's death is about to cost their clan DTR.
 *
 * <p>Fired on the dying player's thread before anything is stored. A listener may change how much is lost
 * (half in the Nether, nothing during a grace period) and how long regeneration then stays frozen, or cancel the
 * loss altogether. {@link ClanDtrChangeEvent} follows when the value really moves.
 *
 * @since 3.15.0
 */
public class ClanDtrLossEvent extends Event implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();

    private final String clanId;
    private final Player player;
    private double loss;
    private Duration freeze;
    private boolean cancelled;

    /**
     * Creates the event.
     *
     * @param clanId the dying member's clan
     * @param player the dying member
     * @param loss   the DTR the server's rules take
     * @param freeze how long regeneration stops afterwards
     */
    public ClanDtrLossEvent(@NotNull String clanId, @NotNull Player player, double loss, @NotNull Duration freeze) {
        this.clanId = clanId;
        this.player = player;
        this.loss = loss;
        this.freeze = freeze;
    }

    /** @return the clan losing DTR */
    @NotNull
    public String getClanId() {
        return clanId;
    }

    /** @return the member who died */
    @NotNull
    public Player getPlayer() {
        return player;
    }

    /** @return the DTR about to be taken, never negative */
    public double getLoss() {
        return loss;
    }

    /** @param loss the DTR to take instead; negative counts as zero */
    public void setLoss(double loss) {
        this.loss = Math.max(0, loss);
    }

    /** @return how long regeneration will stay frozen */
    @NotNull
    public Duration getFreeze() {
        return freeze;
    }

    /** @param freeze how long regeneration stays frozen instead */
    public void setFreeze(@NotNull Duration freeze) {
        this.freeze = freeze;
    }

    @Override
    public boolean isCancelled() {
        return cancelled;
    }

    @Override
    public void setCancelled(boolean cancelled) {
        this.cancelled = cancelled;
    }

    @NotNull
    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    /** @return the handlers of this event */
    @NotNull
    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
