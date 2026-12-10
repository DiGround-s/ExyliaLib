package net.exylia.lib.util.mob;

import org.jetbrains.annotations.NotNull;

import java.time.Duration;

/**
 * A fight that drags on: after {@code after} the mob hits harder and moves
 * faster for the rest of its life.
 *
 * <p>Counted from the spawn, like {@link MobBehaviour#lifetime()}: a world boss
 * nobody fights for five minutes is enraged when they arrive.
 *
 * @param after  how long after the spawn; zero turns it off
 * @param damage multiplies its {@code attack_damage}, kept within 0.1-10
 * @param speed  multiplies its {@code movement_speed}, kept within 0.1-10
 * @since 1.772.0
 */
public record MobEnrage(@NotNull Duration after, double damage, double speed) {

    /** Never enrages. */
    public static final MobEnrage NONE = new MobEnrage(Duration.ZERO, 1, 1);

    public MobEnrage {
        after = after == null || after.isNegative() ? Duration.ZERO : after;
        damage = clamp(damage);
        speed = clamp(speed);
    }

    /** Whether it ever enrages. */
    public boolean on() {
        return !after.isZero();
    }

    /**
     * Whether a mob spawned then is enraged now.
     *
     * @param spawnedAt when it spawned, epoch millis
     * @param now       the clock
     * @return whether its time is up
     */
    public boolean due(long spawnedAt, long now) {
        return on() && now - spawnedAt >= after.toMillis();
    }

    public @NotNull MobEnrage withAfter(@NotNull Duration after) {
        return new MobEnrage(after, damage, speed);
    }

    public @NotNull MobEnrage withDamage(double damage) {
        return new MobEnrage(after, damage, speed);
    }

    public @NotNull MobEnrage withSpeed(double speed) {
        return new MobEnrage(after, damage, speed);
    }

    private static double clamp(double factor) {
        return Double.isFinite(factor) ? Math.max(0.1, Math.min(10, factor)) : 1;
    }
}
