package net.exylia.lib.creative;

import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Votes on builds: a Build Battle round, a plot contest, a showcase poll. Each
 * voter gives each entry one score from 1 to {@code max}; voting again
 * replaces the score. Results can be normalised so a voter who scores
 * everything high or everything low weighs the same as everyone else.
 *
 * <pre>{@code
 * BuildVotes<String> votes = BuildVotes.upTo(5);
 * votes.vote(voter, plotId, 4);
 * List<String> route = votes.order(entries, voter);   // a different, stable order per voter
 * for (BuildVotes.Result<String> r : votes.results(true)) { ... }   // best first
 * }</pre>
 *
 * <p>Thread-safe. Holds memory only; a plugin that must survive a restart
 * stores the votes itself and replays them.
 *
 * @param <K> what is voted on
 * @since 1.760.0
 */
public final class BuildVotes<K> {

    /** One entry's outcome: its score (normalised or plain average) and how many voted on it. */
    public record Result<K>(@NotNull K entry, double score, int votes) {
    }

    private final int max;
    private final Map<K, Map<UUID, Integer>> votes = new ConcurrentHashMap<>();

    private BuildVotes(int max) {
        if (max < 1) throw new IllegalArgumentException("max must be at least 1");
        this.max = max;
    }

    /** Votes scored 1 to {@code max}. */
    public static <K> @NotNull BuildVotes<K> upTo(int max) {
        return new BuildVotes<>(max);
    }

    public int max() {
        return max;
    }

    /**
     * Records a score, replacing the voter's earlier one for that entry.
     *
     * @return {@code false} when the score is outside 1..max
     */
    public boolean vote(@NotNull UUID voter, @NotNull K entry, int score) {
        if (score < 1 || score > max) return false;
        votes.computeIfAbsent(entry, k -> new ConcurrentHashMap<>()).put(voter, score);
        return true;
    }

    /** Removes every vote a voter gave, as when an alt or a cheater is thrown out. */
    public void forget(@NotNull UUID voter) {
        votes.values().forEach(byVoter -> byVoter.remove(voter));
    }

    public boolean hasVoted(@NotNull UUID voter, @NotNull K entry) {
        Map<UUID, Integer> byVoter = votes.get(entry);
        return byVoter != null && byVoter.containsKey(voter);
    }

    /** The voter's score for an entry, or 0. */
    public int scoreOf(@NotNull UUID voter, @NotNull K entry) {
        Map<UUID, Integer> byVoter = votes.get(entry);
        Integer score = byVoter == null ? null : byVoter.get(voter);
        return score == null ? 0 : score;
    }

    /** Every vote on an entry, by voter; a copy. */
    public @NotNull Map<UUID, Integer> votesOn(@NotNull K entry) {
        Map<UUID, Integer> byVoter = votes.get(entry);
        return byVoter == null ? Map.of() : Map.copyOf(byVoter);
    }

    /**
     * The entries in an order fixed for this voter and different between
     * voters, so no entry is always seen first (or last, when voters tire).
     */
    public @NotNull List<K> order(@NotNull Collection<K> entries, @NotNull UUID voter) {
        List<K> list = new ArrayList<>(entries);
        Collections.shuffle(list, new Random(voter.getMostSignificantBits() ^ voter.getLeastSignificantBits()));
        return list;
    }

    /**
     * Every entry voted on, best first. Ties keep the entry with more votes first.
     *
     * @param normalize {@code true} to score each vote by how far it sits from
     *                  that voter's own average, around the average of all votes;
     *                  {@code false} for the plain average
     */
    public @NotNull List<Result<K>> results(boolean normalize) {
        Map<K, Map<UUID, Integer>> snapshot = new HashMap<>();
        votes.forEach((entry, byVoter) -> {
            if (!byVoter.isEmpty()) snapshot.put(entry, Map.copyOf(byVoter));
        });
        List<Result<K>> results = new ArrayList<>();
        snapshot.forEach((entry, byVoter) -> results.add(new Result<>(entry,
                normalize ? normalized(byVoter, snapshot.values(), max) : average(byVoter), byVoter.size())));
        results.sort(Comparator.<Result<K>>comparingDouble(Result::score).reversed()
                .thenComparing(Comparator.<Result<K>>comparingInt(Result::votes).reversed()));
        return results;
    }

    /** The plain average of one entry's votes, 0 without any. */
    public static double average(@NotNull Map<UUID, Integer> votes) {
        return votes.values().stream().mapToInt(Integer::intValue).average().orElse(0.0);
    }

    /**
     * One entry's normalised score: the average of all votes plus the mean of
     * how far each of its votes sits from that voter's own average, clamped to
     * 1..max. 0 without votes.
     *
     * @param votes the entry's votes by voter
     * @param all   every entry's votes, this one included
     */
    public static double normalized(@NotNull Map<UUID, Integer> votes, @NotNull Collection<Map<UUID, Integer>> all, int max) {
        if (votes.isEmpty()) return 0.0;
        Map<UUID, int[]> byVoter = new HashMap<>();
        long total = 0;
        int count = 0;
        for (Map<UUID, Integer> entry : all) {
            for (Map.Entry<UUID, Integer> vote : entry.entrySet()) {
                int[] sum = byVoter.computeIfAbsent(vote.getKey(), k -> new int[2]);
                sum[0] += vote.getValue();
                sum[1]++;
                total += vote.getValue();
                count++;
            }
        }
        double globalMean = count == 0 ? 0.0 : total / (double) count;
        double deviation = 0.0;
        for (Map.Entry<UUID, Integer> vote : votes.entrySet()) {
            int[] sum = byVoter.get(vote.getKey());
            double voterMean = sum == null ? globalMean : sum[0] / (double) sum[1];
            deviation += vote.getValue() - voterMean;
        }
        return Math.clamp(globalMean + deviation / votes.size(), 1.0, max);
    }
}
