package net.exylia.lib.util;

import org.jetbrains.annotations.NotNull;

import java.util.Collection;
import java.util.List;

/**
 * Elo rating for one-on-one, free-for-all and team matches, plus the seasonal soft reset.
 *
 * <p>Pure arithmetic, no storage: a plugin keeps its ratings where it keeps its stats and
 * layers its own rules (caps, placement games, loss protection) on top of these numbers.
 *
 * <pre>{@code
 * List<Elo.Team> field = List.of(new Elo.Team(1, 1200, 1), new Elo.Team(2, 1000, 2), new Elo.Team(3, 1100, 3));
 * int next = Elo.apply(1200, Elo.delta(field.get(0), field, 32));
 * int seasonStart = Elo.softReset(next, 1000, 0.5);
 * }</pre>
 *
 * <p>Replaces the copies in SkyWarsCore, UhcCore, Tabletop and PracticeCore (guide:
 * {@code docs/util.md}, "Elo").
 *
 * @since 1.785.0
 */
public final class Elo {

    private Elo() {
        throw new AssertionError("No instances.");
    }

    /**
     * One side of a match placed against the others.
     *
     * @param number    what tells the sides apart (team number, seat)
     * @param rating    the side's rating before the match (a team's average for a team)
     * @param placement where it finished, 1 being first; equal placements are a tie
     */
    public record Team(int number, double rating, int placement) {
    }

    /**
     * The score a side is expected to take against one opponent, from 0 to 1.
     *
     * @param rating   the side's rating
     * @param opponent the opponent's rating
     * @return the expected score
     */
    public static double expected(double rating, double opponent) {
        return 1.0 / (1.0 + Math.pow(10.0, (opponent - rating) / 400.0));
    }

    /**
     * The change for a one-on-one result.
     *
     * @param rating   the player's rating
     * @param opponent the opponent's rating
     * @param score    1 for a win, 0.5 for a draw, 0 for a loss
     * @param k        how far one result moves the rating
     * @return the unrounded change
     */
    public static double delta(double rating, double opponent, double score, double k) {
        return k * (score - expected(rating, opponent));
    }

    /**
     * The change for one side of a placement match (free-for-all or teams).
     *
     * <p>The side is scored against every other side: 1 for finishing ahead, 0.5 for the
     * same place, 0 for behind, and the result is averaged so a big field moves a rating
     * no more than a duel does.
     *
     * @param team  the side being rated
     * @param field every side in the match, {@code team} included
     * @param k     how far one result moves the rating
     * @return the unrounded change, 0 when the side had no opponent
     */
    public static double delta(@NotNull Team team, @NotNull List<? extends Team> field, double k) {
        double sum = 0;
        int opponents = 0;
        for (Team other : field) {
            if (other.number() == team.number()) continue;
            double score = team.placement() < other.placement() ? 1
                    : team.placement() == other.placement() ? 0.5 : 0;
            sum += score - expected(team.rating(), other.rating());
            opponents++;
        }
        return opponents == 0 ? 0 : k * sum / opponents;
    }

    /**
     * The changes for a table game that ends with a set of winners, or in a draw.
     *
     * <p>Each winner is scored against each loser; two winners, or two losers, are not
     * scored against each other. With no winners every pair is a draw. The sum is
     * averaged over every other seat.
     *
     * @param ratings each seat's rating
     * @param winners the winning seats' indexes, empty for a draw
     * @param k       each seat's K (see {@link #k(int, int, double, double)})
     * @return each seat's change, rounded
     */
    public static int @NotNull [] deltas(int @NotNull [] ratings, @NotNull Collection<Integer> winners,
                                         double @NotNull [] k) {
        int seats = ratings.length;
        int[] deltas = new int[seats];
        if (seats < 2) return deltas;
        boolean draw = winners.isEmpty();
        for (int i = 0; i < seats; i++) {
            double sum = 0;
            for (int j = 0; j < seats; j++) {
                if (i == j) continue;
                double score;
                if (draw) score = 0.5;
                else if (winners.contains(i) == winners.contains(j)) continue;
                else score = winners.contains(i) ? 1 : 0;
                sum += score - expected(ratings[i], ratings[j]);
            }
            deltas[i] = (int) Math.round(k[i] * sum / (seats - 1));
        }
        return deltas;
    }

    /**
     * A larger K while a player is still provisional, so new ratings settle quickly.
     *
     * @param games       how many rated games the player has finished
     * @param provisional how many games count as provisional
     * @param kNew        K while provisional
     * @param k           K afterwards
     * @return the K for the next game
     */
    public static double k(int games, int provisional, double kNew, double k) {
        return games < provisional ? kNew : k;
    }

    /**
     * Applies a change, never below 0.
     *
     * @param current the rating now
     * @param delta   the change
     * @return the new rating
     */
    public static int apply(int current, double delta) {
        return apply(current, delta, 0);
    }

    /**
     * Applies a change, never below a floor.
     *
     * @param current the rating now
     * @param delta   the change
     * @param floor   the lowest rating there is
     * @return the new rating
     */
    public static int apply(int current, double delta, int floor) {
        return Math.max(floor, current + (int) Math.round(delta));
    }

    /**
     * Pulls a rating towards the base at a season's start.
     *
     * @param rating the rating at the end of the season
     * @param base   the starting rating
     * @param retain how much of the distance from the base is kept, 0 to 1 (clamped)
     * @return the rating the new season starts with
     */
    public static int softReset(int rating, int base, double retain) {
        return (int) Math.round(base + (rating - base) * Math.max(0, Math.min(1, retain)));
    }

    /**
     * The tier a rating has reached.
     *
     * @param rating the rating
     * @param floors each tier's lowest rating, ascending
     * @return 0 below the first floor, otherwise the number of floors reached
     */
    public static int tier(int rating, int @NotNull ... floors) {
        int tier = 0;
        for (int i = 0; i < floors.length; i++) {
            if (rating >= floors[i]) tier = i + 1;
        }
        return tier;
    }
}
