package net.exylia.lib.api.enchants;

import org.jetbrains.annotations.NotNull;

/**
 * An effect another plugin implements for enchant abilities. See
 * {@link EnchantsService#registerEffect}.
 *
 * @since 3.13.0
 */
@FunctionalInterface
public interface EnchantEffect {

    /**
     * Runs on the holder's thread (their region on Folia) every time the ability procs. Keep it
     * cheap: no database, no world scan.
     *
     * @param call who, at what level, where, and what the ability wrote
     */
    void apply(@NotNull EffectCall call);
}
