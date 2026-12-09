package net.exylia.lib.model.internal;

import org.jetbrains.annotations.ApiStatus;

import java.util.Arrays;
import java.util.Comparator;

/**
 * Per viewer, how much of each budgeted model they are drawn: the nearest few
 * in full, the next few as a head, nothing for the rest. Their own model always
 * comes first. Pure, so it is tested alone.
 */
@ApiStatus.Internal
final class Budget {

    static final int FULL = 0;
    static final int HEAD = 1;
    static final int NONE = 2;
    /** Blocks of advantage a model keeps per level it already holds, so two at about the same distance do not swap. */
    static final double MARGIN = 2;

    private Budget() {
    }

    /**
     * The level of each model for one viewer.
     *
     * @param distance blocks from the viewer, per model
     * @param own      whether the viewer owns it, per model: always full, ranked first
     * @param previous its level last time, or {@code -1} when it was not ranked
     * @param full     how many are drawn in full
     * @param head     how many after those are drawn as a head
     * @return {@link #FULL}, {@link #HEAD} or {@link #NONE}, per model
     */
    static int[] levels(double[] distance, boolean[] own, int[] previous, int full, int head) {
        int count = distance.length;
        Integer[] order = new Integer[count];
        double[] score = new double[count];
        for (int index = 0; index < count; index++) {
            order[index] = index;
            int was = previous[index];
            double kept = was == FULL ? 2 * MARGIN : was == HEAD ? MARGIN : 0;
            score[index] = own[index] ? Double.NEGATIVE_INFINITY : distance[index] - kept;
        }
        Arrays.sort(order, Comparator.comparingDouble(index -> score[index]));
        // Their own take the first full places, and are full even when there are fewer places than they own.
        int owned = 0;
        for (boolean mine : own) {
            if (mine) owned++;
        }
        int fulls = Math.max(full, owned);
        int[] levels = new int[count];
        for (int rank = 0; rank < count; rank++) {
            int index = order[rank];
            levels[index] = rank < fulls ? FULL : rank < fulls + head ? HEAD : NONE;
        }
        return levels;
    }
}
