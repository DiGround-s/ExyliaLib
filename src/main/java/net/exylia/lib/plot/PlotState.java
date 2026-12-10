package net.exylia.lib.plot;

/**
 * Where a plot is in its life.
 *
 * @since 1.748.0
 */
public enum PlotState {
    /** Not prepared, or released: its index waits to be prepared again. */
    FREE,
    /** Being prepared, for the pool or for a claim. */
    PREPARING,
    /** Prepared and waiting for an owner. */
    POOL,
    /** Owned, its contents on disk. */
    OWNED,
    /** Owned by somebody away long enough that its contents were dropped; rebuilt when they come back. */
    ARCHIVED
}
