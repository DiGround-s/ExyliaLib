package net.exylia.lib.plot;

import org.jetbrains.annotations.NotNull;

import java.util.concurrent.CompletableFuture;

/**
 * What a fresh plot gets before anybody owns it: the default theme pasted, an empty mine.
 *
 * @since 1.748.0
 */
@FunctionalInterface
public interface PlotPreparer {

    /**
     * Prepares a plot. Called off the server threads; schedule world work on the plot's region.
     *
     * @return completes when the plot is ready; exceptionally to put its index back as free
     */
    @NotNull CompletableFuture<Void> prepare(@NotNull Plot plot);
}
