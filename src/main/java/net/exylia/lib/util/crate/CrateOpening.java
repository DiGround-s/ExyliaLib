package net.exylia.lib.util.crate;

/**
 * How a crate opening is shown. The prize is decided, and the key spent, before either draws anything:
 * this only chooses what the player watches.
 *
 * @since 1.416.0
 */
public enum CrateOpening {

    /** The reels fall down the plugin's {@code crate_open} menu. */
    INVENTORY,
    /**
     * Retired: crates open in the inventory or on a screen. Kept so a file that still says it loads; it opens as
     * {@link #INVENTORY} and the crate warns once on start.
     *
     * @deprecated since 1.713.0, use {@link #INVENTORY} or {@link #SCREEN}
     */
    @Deprecated(since = "1.713.0")
    SPATIAL,
    /**
     * The reel and the reveal on a full screen ({@code net.exylia.lib.spatial.crate.CrateScreen}). Falls back to
     * {@link #INVENTORY} for a player who cannot be shown screens.
     *
     * @since 1.654.0
     */
    SCREEN
}
