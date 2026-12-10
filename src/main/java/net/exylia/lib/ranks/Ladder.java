package net.exylia.lib.ranks;

import net.exylia.lib.command.CommandActor;
import net.exylia.lib.command.CommandLine;
import net.exylia.lib.command.Commands;
import net.exylia.lib.economy.Economy;
import net.exylia.lib.economy.Transaction;
import net.exylia.lib.format.Numbers;
import net.exylia.lib.modifier.ModifierProvider;
import net.exylia.lib.modifier.Modifiers;
import net.exylia.lib.objectives.Objectives;
import net.exylia.lib.placeholder.Placeholders;
import net.exylia.lib.progression.Prestige;
import net.exylia.lib.task.Tasks;
import net.exylia.lib.util.reward.Rewards;
import net.exylia.lib.util.upgrade.Curve;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.logging.Level;

import net.exylia.lib.ranks.RankResult.Status;

/**
 * A rank ladder with rebirth layers on top: the engine of a rankup, prison or progression plugin. The plugin keeps
 * its own files, words and table; the ladder keeps where each online player stands, charges, writes and rewards.
 *
 * <pre>{@code
 * Ladder ladder = Ladder.create(plugin, "rankup", RankStorage.table(plugin, "rankup"))
 *         .ranks(List.of(Rank.of("a", "A"), Rank.of("b", "B").cost("", new BigDecimal("1000"))))
 *         .layers(List.of(RankLayer.of("prestige", "Prestige").costGrowth(1.5)))
 *         .gate((player, from, to) -> new MyRankUpEvent(player, from, to).callEvent())
 *         .onRankUp((player, result) -> say(player, result))
 *         .boosts(Modifiers.MONEY);
 * Ladder.placeholders(ladder, Placeholders.group(plugin, "rankup")).register();
 *
 * ladder.rankUp(player).thenAccept(result -> { if (!result.done()) refuse(player, result.status()); });
 * ladder.rankUpMax(player);              // as many as affordable: one charge, one write, one onRankUp
 * ladder.climb(player, "prestige");      // back to the bottom, one level higher
 * ladder.close();                        // on disable
 * }</pre>
 *
 * <h2>Threads</h2>
 * {@link #rankUp}, {@link #rankUpMax}, {@link #climb} and {@link #checkAuto} run on the player's thread (a command,
 * a click, {@code runAtEntity}), because currencies made of items or experience are taken there. Their futures, and
 * the hooks, complete on the player's thread too, or on the global one when the player left meanwhile, so a refund
 * is never lost. Reads ({@link #state}, {@link #next}, {@link #multiplier}...) are memory only and safe anywhere.
 *
 * <h2>Every change is a compare-and-set</h2>
 * A change is written only while the stored state is still the one read; two clicks, the auto check or a second
 * server start from the same read and exactly one lands. The rest get {@link Status#CHANGED} with their payment
 * back. One change per player at a time on this server ({@link Status#BUSY}).
 *
 * @since 1.775.0
 */
public final class Ladder implements AutoCloseable {

    /** Decides whether one rank may be taken, after its cost and requirements are met and before the charge. */
    @FunctionalInterface
    public interface Gate {
        boolean allow(@NotNull Player player, @Nullable Rank from, @NotNull Rank to);
    }

    private final Plugin plugin;
    private final String id;
    private final RankStorage storage;
    private final Map<UUID, RankState> cache = new ConcurrentHashMap<>();
    private final Set<UUID> changing = ConcurrentHashMap.newKeySet();
    private final Listener listener = new Joins();
    private final ModifierProvider booster = this::boost;
    private final AutoCloseable watch;

    private volatile List<Rank> ranks = List.of();
    private volatile List<RankLayer> layers = List.of();
    private volatile BooleanSupplier auto = () -> false;
    private volatile Gate gate = (player, from, to) -> true;
    private volatile BiConsumer<Player, RankResult> onRankUp = (player, result) -> { };
    private volatile BiConsumer<Player, RankResult> onClimb = (player, result) -> { };
    private volatile BiConsumer<Player, RankState> onLoad = (player, state) -> { };
    private volatile Set<String> boosts = Set.of();

    private Ladder(Plugin plugin, String id, RankStorage storage) {
        this.plugin = plugin;
        this.id = id;
        this.storage = storage;
        Bukkit.getPluginManager().registerEvents(listener, plugin);
        Modifiers.register(plugin, booster);
        this.watch = storage.watch(this::refresh);
        Bukkit.getOnlinePlayers().forEach(this::load);
    }

    /**
     * Starts a ladder: it loads online players now and everyone who joins, and forgets them on quit. Set its ranks,
     * layers and hooks right after; players already online are told to {@link #onLoad} a tick later.
     *
     * @param id names the ladder in storage, ledgers ({@code Transaction.of(id)}) and objectives
     */
    public static @NotNull Ladder create(@NotNull Plugin plugin, @NotNull String id, @NotNull RankStorage storage) {
        return new Ladder(Objects.requireNonNull(plugin, "plugin"), Objects.requireNonNull(id, "id"),
                Objects.requireNonNull(storage, "storage"));
    }

    public @NotNull String id() {
        return id;
    }

    // ------------------------------------------------------------------ configuration (any time, e.g. on reload)

    /** The ranks, bottom first. Replaced whole; a player on a rank that is gone starts from the first one. */
    public @NotNull Ladder ranks(@NotNull List<Rank> value) {
        ranks = List.copyOf(value);
        return this;
    }

    /** The layers, lowest first. Replaced whole. */
    public @NotNull Ladder layers(@NotNull List<RankLayer> value) {
        layers = List.copyOf(value);
        cache.keySet().forEach(Modifiers::invalidate);
        return this;
    }

    /** Whether every rank is taken by itself once met, besides ranks marked {@link Rank#auto()}. Read each check. */
    public @NotNull Ladder auto(@NotNull BooleanSupplier value) {
        auto = value;
        return this;
    }

    /** The plugin's say on each rank, usually its cancellable event. Asked once per rank, before any charge. */
    public @NotNull Ladder gate(@NotNull Gate value) {
        gate = value;
        return this;
    }

    /** Runs once per landed rank-up (one for a max rank-up), after the ranks' commands and rewards. */
    public @NotNull Ladder onRankUp(@NotNull BiConsumer<Player, RankResult> hook) {
        onRankUp = hook;
        return this;
    }

    /** Runs once per landed climb, after the layer's commands. */
    public @NotNull Ladder onClimb(@NotNull BiConsumer<Player, RankResult> hook) {
        onClimb = hook;
        return this;
    }

    /** Runs on the player's thread once their state is read on join, before the auto check: a login notice. */
    public @NotNull Ladder onLoad(@NotNull BiConsumer<Player, RankState> hook) {
        onLoad = hook;
        return this;
    }

    /** The {@link Modifiers} types the layers' multiplier boosts ({@code money}...); none by default. */
    public @NotNull Ladder boosts(@NotNull String... types) {
        Set<String> lower = new java.util.HashSet<>();
        for (String type : types) lower.add(type.toLowerCase(Locale.ROOT));
        boosts = Set.copyOf(lower);
        return this;
    }

    // ------------------------------------------------------------------ reads (memory, any thread)

    public @NotNull List<Rank> ranks() {
        return ranks;
    }

    public @NotNull List<RankLayer> layers() {
        return layers;
    }

    public @Nullable Rank rank(@Nullable String rankId) {
        return rank(ranks, rankId);
    }

    public @Nullable RankLayer layer(@Nullable String layerId) {
        for (RankLayer layer : layers) if (layer.id().equals(layerId)) return layer;
        return null;
    }

    /** An online player's state, or null while it loads. */
    public @Nullable RankState state(@NotNull UUID player) {
        return cache.get(player);
    }

    /** Anyone's state: the cached one, or read from storage. */
    public @NotNull CompletableFuture<RankState> load(@NotNull UUID player) {
        RankState held = cache.get(player);
        return held != null ? CompletableFuture.completedFuture(held) : storage.load(player);
    }

    public @NotNull Optional<Rank> current(@NotNull UUID player) {
        RankState state = cache.get(player);
        return state == null ? Optional.empty() : Optional.ofNullable(current(state));
    }

    /** The rank a state holds, null for none (or one no longer on the ladder). */
    public @Nullable Rank current(@NotNull RankState state) {
        return rank(ranks, state.rank());
    }

    public @NotNull Optional<Rank> next(@NotNull UUID player) {
        RankState state = cache.get(player);
        return state == null ? Optional.empty() : Optional.ofNullable(next(state));
    }

    /** The rank after the one a state holds: the first for none, null at the top. */
    public @Nullable Rank next(@NotNull RankState state) {
        return next(ranks, state);
    }

    /** What a rank costs a player now, layers' growth included; empty while they load. */
    public @NotNull Map<String, BigDecimal> cost(@NotNull UUID player, @NotNull Rank rank) {
        RankState state = cache.get(player);
        return scale(rank.cost(), layers, state == null ? RankState.EMPTY : state);
    }

    /** One amount grown by a player's layers, as {@link #cost} grows a rank's; unchanged while they load. */
    public @NotNull BigDecimal scale(@NotNull UUID player, @NotNull BigDecimal amount) {
        RankState state = cache.get(player);
        if (state == null) return amount;
        return scale(Map.of("", amount), layers, state).get("");
    }

    /** The product of every layer's multiplier for a player; 1 while they load. */
    public double multiplier(@NotNull UUID player) {
        RankState state = cache.get(player);
        return state == null ? 1 : multiplier(layers, state);
    }

    /** Whether the next rank's requirements are met and its cost held. Player's thread. */
    public boolean canRankUp(@NotNull Player player) {
        RankState state = cache.get(player.getUniqueId());
        Rank next = state == null ? null : next(state);
        return next != null && met(player, next)
                && affordable(player.getUniqueId(), scale(next.cost(), layers, state));
    }

    /**
     * How close the next rank is, 0 to 1: each currency counts as the share of it held, each requirement as met
     * or not, averaged. 1 at the top, 0 while loading. Player's thread.
     */
    public double progress(@NotNull Player player) {
        RankState state = cache.get(player.getUniqueId());
        if (state == null) return 0;
        Rank next = next(state);
        if (next == null) return 1;
        double sum = 0;
        int parts = 0;
        for (Map.Entry<String, BigDecimal> cost : scale(next.cost(), layers, state).entrySet()) {
            if (cost.getValue().signum() <= 0) continue;
            BigDecimal held = Economy.isAvailable() ? Economy.of(cost.getKey()).balance(player.getUniqueId())
                    : BigDecimal.ZERO;
            sum += Math.min(1, Math.max(0, held.doubleValue() / cost.getValue().doubleValue()));
            parts++;
        }
        for (Requirement requirement : next.requirements()) {
            sum += requirement.met(player) ? 1 : 0;
            parts++;
        }
        return parts == 0 ? 1 : sum / parts;
    }

    /** Whether a layer can be climbed now: null when it can, otherwise why not. */
    public @Nullable Status climbBlock(@NotNull UUID player, @NotNull String layerId) {
        RankState state = cache.get(player);
        return state == null ? Status.LOADING : climbBlock(ranks, layers, state, layerId);
    }

    // ------------------------------------------------------------------ changes (player's thread)

    /** Takes the next rank. */
    public @NotNull CompletableFuture<RankResult> rankUp(@NotNull Player player) {
        return rankUp(player, 1);
    }

    /** Takes as many ranks as the player meets and affords, in one charge and one write. */
    public @NotNull CompletableFuture<RankResult> rankUpMax(@NotNull Player player) {
        return rankUp(player, Integer.MAX_VALUE);
    }

    /** Takes the next rank when it, or the ladder, ranks up by itself and the player qualifies. Quiet otherwise. */
    public void checkAuto(@NotNull Player player) {
        RankState state = cache.get(player.getUniqueId());
        Rank next = state == null ? null : next(state);
        if (next != null && (next.auto() || auto.getAsBoolean())) rankUp(player, 1);
    }

    private CompletableFuture<RankResult> rankUp(Player player, int max) {
        UUID uuid = player.getUniqueId();
        RankState state = cache.get(uuid);
        if (state == null) return done(Status.LOADING);
        if (!changing.add(uuid)) return done(Status.BUSY);
        List<Rank> ladder = ranks;
        List<RankLayer> tiers = layers;
        Rank from = rank(ladder, state.rank());
        Plan plan;
        try {
            plan = plan(ladder, state, max, rank -> met(player, rank), total -> affordable(uuid, total),
                    (before, to) -> gate.allow(player, before, to), rank -> scale(rank.cost(), tiers, state));
        } catch (RuntimeException error) {
            changing.remove(uuid);
            throw error;
        }
        if (plan.reached().isEmpty()) {
            changing.remove(uuid);
            return done(plan.stop());
        }
        if (!charge(uuid, plan.cost())) {
            changing.remove(uuid);
            return done(Status.CANNOT_AFFORD);
        }
        RankState after = state.withRank(plan.reached().get(plan.reached().size() - 1).id());
        RankResult won = new RankResult(Status.DONE, from, plan.reached(), null, 0, plan.cost());
        return land(player, state, after, plan.cost(), won, () -> {
            for (Rank rank : plan.reached()) {
                run(player, rank.commands(), Map.of("rank", rank.name(), "rank_id", rank.id(), "ladder", id));
                if (!rank.rewards().isEmpty()) Rewards.of(plugin).give(player, rank.rewards());
                Objectives.fire(player, "exylia:ranks:rankup", id + ":" + rank.id(), 1);
            }
        }, onRankUp);
    }

    /** Climbs a layer: pays its cost, starts the ladder and every layer under it over, one level higher. */
    public @NotNull CompletableFuture<RankResult> climb(@NotNull Player player, @NotNull String layerId) {
        UUID uuid = player.getUniqueId();
        RankState state = cache.get(uuid);
        if (state == null) return done(Status.LOADING);
        List<RankLayer> tiers = layers;
        Status block = climbBlock(ranks, tiers, state, layerId);
        if (block != null) return done(block);
        RankLayer layer = layer(tiers, layerId);
        if (!affordable(uuid, layer.cost())) return done(Status.CANNOT_AFFORD);
        if (!changing.add(uuid)) return done(Status.BUSY);
        if (!charge(uuid, layer.cost())) {
            changing.remove(uuid);
            return done(Status.CANNOT_AFFORD);
        }
        RankState after = climbed(tiers, state, layerId);
        long level = after.level(layerId);
        RankResult won = new RankResult(Status.DONE, rank(ranks, state.rank()), List.of(), layer, level, layer.cost());
        return land(player, state, after, layer.cost(), won, () -> {
            run(player, layer.commands(), Map.of("layer", layer.name(), "layer_id", layer.id(),
                    "level", String.valueOf(level), "ladder", id));
            Objectives.fire(player, "exylia:ranks:climb", id + ":" + layer.id(), 1);
        }, onClimb);
    }

    /**
     * Rewrites anyone's state whatever is stored, without charging or rewarding: admin commands. Online or not.
     *
     * @return completes once written
     */
    public @NotNull CompletableFuture<Void> edit(@NotNull UUID player, @NotNull UnaryOperator<RankState> change) {
        RankState held = cache.get(player);
        if (held != null) {
            RankState changed = change.apply(held);
            cache.put(player, changed);
            Modifiers.invalidate(player);
            return storage.set(player, changed);
        }
        return storage.load(player).thenCompose(stored -> storage.set(player, change.apply(stored)));
    }

    /** Reads an online player again, after another server changed them. Null for every online player. */
    public void refresh(@Nullable UUID player) {
        if (player == null) {
            cache.keySet().forEach(this::refresh);
            return;
        }
        if (!cache.containsKey(player)) return;
        storage.load(player).thenAccept(stored -> {
            cache.computeIfPresent(player, (key, held) -> stored);
            Modifiers.invalidate(player);
        });
    }

    /** Stops listening and forgets everyone. */
    @Override
    public void close() {
        HandlerList.unregisterAll(listener);
        Modifiers.unregister(booster);
        try {
            watch.close();
        } catch (Exception error) {
            plugin.getLogger().log(Level.WARNING, "Ladder " + id + ": closing its storage watch failed", error);
        }
        cache.keySet().forEach(Modifiers::invalidate);
        cache.clear();
    }

    // ------------------------------------------------------------------ placeholders

    /**
     * Adds the ladder's placeholders to a group; the plugin may add its own after, which replace these by name.
     * {@code rank}, {@code rank_id}, {@code next_rank}, {@code next_rank_id} (empty or {@code none} past the ends),
     * {@code rank_order} (1 for the first rank, 0 for none), {@code ranks_total}, {@code can_rankup}
     * ({@code yes}/{@code no}), {@code progress} (0-100), {@code multiplier} ({@code 1.25}) and
     * {@code layer_<id>} (a layer's level).
     */
    public static @NotNull Placeholders.Group placeholders(@NotNull Ladder ladder, @NotNull Placeholders.Group group) {
        return group
                .add("rank", r -> ladder.current(r.requireViewer().getUniqueId()).map(Rank::name).orElse(""))
                .add("rank_id", r -> ladder.current(r.requireViewer().getUniqueId()).map(Rank::id).orElse("none"))
                .add("next_rank", r -> ladder.next(r.requireViewer().getUniqueId()).map(Rank::name).orElse(""))
                .add("next_rank_id", r -> ladder.next(r.requireViewer().getUniqueId()).map(Rank::id).orElse("none"))
                .add("rank_order", r -> ladder.current(r.requireViewer().getUniqueId())
                        .map(rank -> ladder.ranks().indexOf(rank) + 1).orElse(0))
                .add("ranks_total", r -> ladder.ranks().size())
                .add("can_rankup", r -> ladder.canRankUp(r.requireViewer()) ? "yes" : "no")
                .add("progress", r -> (int) Math.floor(ladder.progress(r.requireViewer()) * 100))
                .add("multiplier", r -> Numbers.trimmed(ladder.multiplier(r.requireViewer().getUniqueId()), 2))
                .add("layer", r -> {
                    RankState state = ladder.state(r.requireViewer().getUniqueId());
                    return state == null ? 0 : state.level(r.arg(0, ""));
                });
    }

    // ------------------------------------------------------------------ pure math (tested)

    static @Nullable Rank rank(List<Rank> ranks, @Nullable String rankId) {
        if (rankId == null || rankId.isEmpty()) return null;
        for (Rank rank : ranks) if (rank.id().equals(rankId)) return rank;
        return null;
    }

    static @Nullable RankLayer layer(List<RankLayer> layers, String layerId) {
        for (RankLayer layer : layers) if (layer.id().equals(layerId)) return layer;
        return null;
    }

    static @Nullable Rank next(List<Rank> ranks, RankState state) {
        if (ranks.isEmpty()) return null;
        Rank current = rank(ranks, state.rank());
        if (current == null) return ranks.get(0);
        int at = ranks.indexOf(current);
        return at + 1 < ranks.size() ? ranks.get(at + 1) : null;
    }

    /** A cost grown by every layer: {@code amount × Π costGrowth^level}. */
    static Map<String, BigDecimal> scale(Map<String, BigDecimal> cost, List<RankLayer> layers, RankState state) {
        BigDecimal factor = BigDecimal.ONE;
        for (RankLayer layer : layers) {
            long level = state.level(layer.id());
            if (level > 0 && layer.costGrowth() != 1) {
                factor = factor.multiply(BigDecimal.valueOf(layer.costGrowth())
                        .pow((int) Math.min(level, 9_999), Curve.MC), Curve.MC);
            }
        }
        if (factor.compareTo(BigDecimal.ONE) == 0) return cost;
        Map<String, BigDecimal> out = new LinkedHashMap<>();
        for (Map.Entry<String, BigDecimal> entry : cost.entrySet()) {
            out.put(entry.getKey(), entry.getValue().multiply(factor, Curve.MC));
        }
        return out;
    }

    static double multiplier(List<RankLayer> layers, RankState state) {
        double product = 1;
        for (RankLayer layer : layers) product *= layer.climb().multiplier(state.level(layer.id()));
        return product;
    }

    /** What a batch of rank-ups takes, and why it stopped where it did. */
    record Plan(List<Rank> reached, Map<String, BigDecimal> cost, Status stop) {
    }

    /**
     * Walks up from {@code state} while each next rank is met, the running total affordable and the gate open,
     * up to {@code max} ranks. Requirements are read as the player is now: a permission one rank's reward grants
     * is seen by the next call, not later in the same batch.
     */
    static Plan plan(List<Rank> ranks, RankState state, int max, Predicate<Rank> met,
                     Predicate<Map<String, BigDecimal>> affordable, BiPredicate<Rank, Rank> gate,
                     Function<Rank, Map<String, BigDecimal>> costOf) {
        List<Rank> reached = new ArrayList<>();
        Map<String, BigDecimal> total = new LinkedHashMap<>();
        RankState at = state;
        Status stop = Status.TOP;
        while (reached.size() < max) {
            Rank next = next(ranks, at);
            if (next == null) {
                stop = Status.TOP;
                break;
            }
            if (!met.test(next)) {
                stop = Status.NOT_MET;
                break;
            }
            Map<String, BigDecimal> withNext = new LinkedHashMap<>(total);
            costOf.apply(next).forEach((currency, amount) -> {
                if (amount.signum() > 0) withNext.merge(currency, amount, BigDecimal::add);
            });
            if (!affordable.test(withNext)) {
                stop = Status.CANNOT_AFFORD;
                break;
            }
            if (!gate.test(rank(ranks, at.rank()), next)) {
                stop = Status.CANCELLED;
                break;
            }
            total = withNext;
            reached.add(next);
            at = at.withRank(next.id());
        }
        return new Plan(reached, total, stop);
    }

    /** Why a layer cannot be climbed from {@code state}, or null when it can. */
    static @Nullable Status climbBlock(List<Rank> ranks, List<RankLayer> layers, RankState state, String layerId) {
        RankLayer layer = layer(layers, layerId);
        if (layer == null) return Status.UNKNOWN_LAYER;
        long level = state.level(layerId);
        if (layer.max() > 0 && level >= layer.max()) return Status.MAXED;
        int at = layers.indexOf(layer);
        if (at == 0) {
            boolean top = !ranks.isEmpty() && rank(ranks, state.rank()) != null && next(ranks, state) == null;
            return top ? null : Status.NOT_READY;
        }
        long below = state.level(layers.get(at - 1).id());
        return layer.climb().ready(below, level) ? null : Status.NOT_READY;
    }

    /** The state after climbing a layer: no rank, every layer under it back to 0, this one a level higher. */
    static RankState climbed(List<RankLayer> layers, RankState state, String layerId) {
        List<String> order = layers.stream().map(RankLayer::id).toList();
        RankState out = state.withRank("");
        for (String under : Prestige.resets(order, layerId)) out = out.withLevel(under, 0);
        return out.withLevel(layerId, state.level(layerId) + 1);
    }

    // ------------------------------------------------------------------ internals

    private double boost(UUID player, String type, String source, @Nullable String scope) {
        if (!boosts.contains(type)) return 1;
        RankState state = cache.get(player);
        return state == null ? 1 : multiplier(layers, state);
    }

    private static boolean met(Player player, Rank rank) {
        for (Requirement requirement : rank.requirements()) if (!requirement.met(player)) return false;
        return true;
    }

    private static boolean affordable(UUID player, Map<String, BigDecimal> cost) {
        for (Map.Entry<String, BigDecimal> entry : cost.entrySet()) {
            if (entry.getValue().signum() <= 0) continue;
            if (!Economy.isAvailable() || !Economy.of(entry.getKey()).has(player, entry.getValue())) return false;
        }
        return true;
    }

    /** Takes every amount or none: what was taken before a refusal goes back. */
    private boolean charge(UUID player, Map<String, BigDecimal> cost) {
        Map<String, BigDecimal> taken = new LinkedHashMap<>();
        for (Map.Entry<String, BigDecimal> entry : cost.entrySet()) {
            if (entry.getValue().signum() <= 0) continue;
            if (!Economy.of(entry.getKey()).withdraw(player, entry.getValue(), Transaction.of(id)).isSuccess()) {
                refund(player, taken);
                return false;
            }
            taken.put(entry.getKey(), entry.getValue());
        }
        return true;
    }

    private void refund(UUID player, Map<String, BigDecimal> paid) {
        paid.forEach((currency, amount) -> {
            if (amount.signum() > 0) Economy.of(currency).deposit(player, amount, Transaction.of(id + ":refund"));
        });
    }

    /**
     * Writes the change, then on the player's thread (or the global one once they left) keeps it and rewards, or
     * refunds and reads them again.
     */
    private CompletableFuture<RankResult> land(Player player, RankState before, RankState after,
                                               Map<String, BigDecimal> paid, RankResult won, Runnable rewards,
                                               BiConsumer<Player, RankResult> hook) {
        UUID uuid = player.getUniqueId();
        CompletableFuture<RankResult> result = new CompletableFuture<>();
        storage.replace(uuid, before, after)
                // A failed write may still have landed: the stored state says.
                .exceptionallyCompose(error -> storage.load(uuid).thenApply(after::equals))
                .whenComplete((landed, error) -> {
                    Runnable finish = () -> {
                        changing.remove(uuid);
                        if (Boolean.TRUE.equals(landed)) {
                            cache.computeIfPresent(uuid, (key, held) -> after);
                            Modifiers.invalidate(uuid);
                            try {
                                rewards.run();
                                hook.accept(player, won);
                            } catch (RuntimeException failure) {
                                plugin.getLogger().log(Level.WARNING, "Ladder " + id + ": rewarding "
                                        + player.getName() + " failed", failure);
                            }
                            result.complete(won);
                            return;
                        }
                        refund(uuid, paid);
                        refresh(uuid);
                        result.complete(RankResult.of(Status.CHANGED));
                    };
                    Tasks.of(plugin).runAtEntity(player, finish, finish);
                });
        return result;
    }

    private void run(Player player, List<String> lines, Map<String, Object> values) {
        if (lines.isEmpty()) return;
        List<CommandLine> compiled = new ArrayList<>(lines.size());
        for (String line : lines) {
            if (line == null || line.isBlank()) continue;
            try {
                compiled.add(CommandLine.compile(line, CommandActor.CONSOLE));
            } catch (IllegalArgumentException empty) {
                // A prefix with no command: nothing to run.
            }
        }
        Commands.of(plugin).run(compiled, player, values);
    }

    private static CompletableFuture<RankResult> done(Status status) {
        return CompletableFuture.completedFuture(RankResult.of(status));
    }

    private void load(Player player) {
        UUID uuid = player.getUniqueId();
        storage.load(uuid).whenComplete((state, error) -> {
            if (error != null) {
                plugin.getLogger().log(Level.WARNING, "Ladder " + id + ": reading " + player.getName() + " failed",
                        error);
                return;
            }
            // A read that lands after the player left would stay cached forever.
            if (!player.isOnline()) return;
            cache.put(uuid, state);
            Modifiers.invalidate(uuid);
            Tasks.of(plugin).runAtEntity(player, () -> {
                onLoad.accept(player, state);
                checkAuto(player);
            }, null);
        });
    }

    private final class Joins implements Listener {

        @EventHandler(priority = EventPriority.MONITOR)
        public void onJoin(PlayerJoinEvent event) {
            load(event.getPlayer());
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onQuit(PlayerQuitEvent event) {
            cache.remove(event.getPlayer().getUniqueId());
            Modifiers.invalidate(event.getPlayer().getUniqueId());
        }
    }
}
