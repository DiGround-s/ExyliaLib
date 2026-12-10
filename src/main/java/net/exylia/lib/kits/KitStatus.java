package net.exylia.lib.kits;

/**
 * Whether a player can have a kit now, and when not, why.
 *
 * @since 1.768.0
 */
public enum KitStatus {

    /** They can: {@link Kits#status} says it would be handed over, {@link Kits#claim} that it was. */
    AVAILABLE,

    /** They lack the kit's permission. */
    NO_PERMISSION,

    /** They claimed it too recently; {@link Kits#remaining} says how long is left. */
    COOLDOWN,

    /** It is a one-time kit and they had it already. */
    USED,

    /** They left before it reached them; nothing was spent. */
    GONE
}
