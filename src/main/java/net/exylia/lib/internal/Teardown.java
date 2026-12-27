package net.exylia.lib.internal;

import org.jetbrains.annotations.NotNull;

import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Runs the steps of a shutdown one after the other, in the order they are written: a step that fails is logged with
 * its module and whose shutdown it was, and the ones after it still run.
 */
public final class Teardown {

    private final Logger log;
    private final String subject;

    /** @param subject whose state is let go, as the log names it: a plugin, the library, a leaving player */
    public Teardown(@NotNull Logger log, @NotNull String subject) {
        this.log = log;
        this.subject = subject;
    }

    /**
     * Lets go of one module. Linkage errors count as a failure too: a jar replaced while it runs throws them. Pass a
     * lambda, not a method reference, which links the module's class before the step starts.
     */
    public void step(@NotNull String module, @NotNull Runnable release) {
        try {
            release.run();
        } catch (Throwable failure) {
            log.log(Level.SEVERE, "Could not release " + module + " for " + subject
                    + "; the rest is still released.", failure);
        }
    }
}
