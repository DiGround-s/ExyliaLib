package net.exylia.lib.util.world.match;

import net.exylia.lib.platform.Platform;
import net.exylia.lib.task.TaskHandle;
import net.exylia.lib.task.TaskScheduler;
import net.exylia.lib.task.Tasks;
import net.exylia.lib.util.world.Worlds;
import net.kyori.adventure.key.Key;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;

/**
 * Fresh vanilla worlds for matches, without generating anything while players wait. A factory turns seeds into
 * <em>templates</em> in the background (create the dimensions, check the seed, pregenerate without lag, let the plugin
 * shape and decorate, save), and a pool hands each match its own copy of a template (every dimension it holds),
 * loaded in about a second and thrown away afterwards. Each template is used a set number of times, then retired and
 * replaced. Templates can live in a folder the whole network shares, made by one server and played on by all.
 *
 * <pre>{@code
 * MatchWorlds worlds = MatchWorlds.of(plugin)
 *         .names("mh_", "mhfactory_")
 *         .kind(MatchWorlds.Kind.of("classic")
 *                 .dimension(World.Environment.NORMAL, 384)
 *                 .dimension(World.Environment.NETHER, 160)
 *                 .dimension(World.Environment.THE_END, 192)
 *                 .target(2).maxUses(10)
 *                 .recipe(new MyChecks()))
 *         .start();
 *
 * worlds.acquire("classic", "hunt-1", null).thenAccept(copy -> play(copy.world(World.Environment.NORMAL)));
 * ...
 * worlds.release(copy);
 * }</pre>
 *
 * <p>Paper builds templates on the server thread's spare time; Folia needs the Worlds plugin to create and load worlds
 * at runtime ({@link Worlds#isAvailable()}). The pieces work alone too: {@link #createSeeded}, {@link Pregeneration}
 * and {@link #close} for a plugin with its own pipeline, {@link WorldTemplates} for the folders.
 *
 * @since 1.757.0
 */
public final class MatchWorlds {

    // ------------------------------------------------------------------------------------------------ the parts

    /**
     * A kind of template: the dimensions it holds and their sizes, how many to keep, and the plugin's own steps.
     * Built with {@link #of(String)}.
     */
    public static final class Kind {
        private final String id;
        private final Map<World.Environment, Integer> radius = new EnumMap<>(World.Environment.class);
        private int target = 1;
        private int warm;
        private int maxUses = 10;
        private int format = 1;
        private int attempts = 10;
        private int margin = 32;
        private Recipe recipe = new Recipe() {
        };
        private Supplier<@Nullable Seed> seeds = () -> new Seed(new Random().nextLong(), false);

        private Kind(String id) {
            this.id = id;
        }

        /** A kind called {@code id}, stored in each of its templates. */
        public static @NotNull Kind of(@NotNull String id) {
            return new Kind(id.toLowerCase(Locale.ROOT));
        }

        /** Adds a dimension, generated {@code radius} blocks around 0,0 (plus the margin). */
        public @NotNull Kind dimension(World.@NotNull Environment environment, int radius) {
            this.radius.put(environment, radius);
            return this;
        }

        /** Templates to keep ready; the factory makes more when below. Default 1. */
        public @NotNull Kind target(int target) {
            this.target = target;
            return this;
        }

        /** Copies kept loaded in advance, so a match starts without waiting for one. Default 0. */
        public @NotNull Kind warm(int warm) {
            this.warm = warm;
            return this;
        }

        /** Matches played on one template before it is retired and replaced. Default 10. */
        public @NotNull Kind maxUses(int maxUses) {
            this.maxUses = maxUses;
            return this;
        }

        /** Raise it when the plugin changes what it writes into templates: older ones are retired. Default 1. */
        public @NotNull Kind format(int format) {
            this.format = format;
            return this;
        }

        /** Seeds tried for one template before giving up until the next round. Default 10. */
        public @NotNull Kind attempts(int attempts) {
            this.attempts = attempts;
            return this;
        }

        /** Blocks generated past each radius, so a border never shows unmade land. Default 32. */
        public @NotNull Kind margin(int margin) {
            this.margin = margin;
            return this;
        }

        /** The plugin's own steps: checking a seed, shaping chunks, finishing a world. */
        public @NotNull Kind recipe(@NotNull Recipe recipe) {
            this.recipe = recipe;
            return this;
        }

        /** Where seeds come from; {@code null} from the supplier means none left. Default: random seeds. */
        public @NotNull Kind seeds(@NotNull Supplier<@Nullable Seed> seeds) {
            this.seeds = seeds;
            return this;
        }

        public @NotNull String id() {
            return id;
        }

        /** The dimensions and their radius, in the order they are built (overworld, Nether, End). */
        public @NotNull Map<World.Environment, Integer> dimensions() {
            return radius;
        }

        public int target() {
            return target;
        }

        public int warm() {
            return warm;
        }

        public int maxUses() {
            return maxUses;
        }

        public int format() {
            return format;
        }
    }

    /**
     * A seed to try.
     *
     * @param value   the seed
     * @param curated from a hand-picked list: accepted even when a check rejects it
     */
    public record Seed(long value, boolean curated) {
    }

    /**
     * A check's answer on one dimension of a seed.
     *
     * @param accepted whether the seed may be used
     * @param score    added to the template's score (kept in {@code template.yml} as {@code score})
     * @param reason   why it was rejected, for the log
     */
    public record Verdict(boolean accepted, int score, @NotNull String reason) {
        public static @NotNull Verdict accept(int score) {
            return new Verdict(true, score, "");
        }

        public static @NotNull Verdict reject(@NotNull String reason) {
            return new Verdict(false, 0, reason);
        }
    }

    /**
     * The plugin's own steps while a template is made. Every step has a default that does nothing, so a kind may
     * implement only what it needs. Each dimension is created and checked first; then, one dimension at a time, it is
     * pregenerated (with {@link #shape}), finished and saved.
     */
    public interface Recipe {

        /**
         * Looks at a freshly created dimension, before anything is generated (structure lookups and the biome
         * provider generate nothing). Runs on the thread that created the world: hop to a region before reading it.
         * A rejection throws every dimension away and tries the next seed.
         */
        default @NotNull CompletableFuture<Verdict> check(@NotNull Build build, @NotNull World world) {
            return CompletableFuture.completedFuture(Verdict.accept(0));
        }

        /** A step for each generated chunk of {@code world}, or {@code null} for none. See {@link Pregeneration}. */
        default @Nullable Function<Chunk, CompletableFuture<Void>> shape(@NotNull Build build, @NotNull World world) {
            return null;
        }

        /**
         * After {@code world} was pregenerated and before it is saved: paste, measure, and put what the plugin
         * keeps into {@link Build#data()}. A failed future throws the template away.
         */
        default @NotNull CompletableFuture<Void> finish(@NotNull Build build, @NotNull World world) {
            return CompletableFuture.completedFuture(null);
        }

        /** Off the server threads, once every dimension is saved: extra files for the template's folder. */
        default void files(@NotNull Build build, @NotNull Path folder) throws IOException {
        }
    }

    /** One template being made. */
    public static final class Build {
        private final String id;
        private final Kind kind;
        private final Seed seed;
        private final int attempt;
        private final Random random;
        private final Map<String, Object> data = new LinkedHashMap<>();
        private final Map<String, Long> timings = new LinkedHashMap<>();
        private final Map<Class<?>, Object> state = new ConcurrentHashMap<>();
        private final Map<World.Environment, World> worlds = new EnumMap<>(World.Environment.class);
        volatile int score;

        Build(String id, Kind kind, Seed seed, int attempt) {
            this.id = id;
            this.kind = kind;
            this.seed = seed;
            this.attempt = attempt;
            this.random = new Random(seed.value());
        }

        public @NotNull String id() {
            return id;
        }

        public @NotNull Kind kind() {
            return kind;
        }

        public @NotNull Seed seed() {
            return seed;
        }

        /** 1 for the first seed tried for this template. */
        public int attempt() {
            return attempt;
        }

        /** Seeded by the template's seed, so the same seed makes the same choices. */
        public @NotNull Random random() {
            return random;
        }

        /** Keys written into {@code template.yml}, read back through {@link WorldTemplate#data()}. */
        public @NotNull Map<String, Object> data() {
            return data;
        }

        /** How long each step took, in ms, written under {@code timings}. */
        public @NotNull Map<String, Long> timings() {
            return timings;
        }

        /** The plugin's own object for this build (a height grid, a planner), made on first ask. */
        @SuppressWarnings("unchecked")
        public <T> @NotNull T state(@NotNull Class<T> type, @NotNull Supplier<T> make) {
            return (T) state.computeIfAbsent(type, k -> make.get());
        }

        /** The world of a dimension being built, or {@code null} once it was saved. */
        public @Nullable World world(World.@NotNull Environment environment) {
            return worlds.get(environment);
        }

        /** The radius of a dimension. */
        public int radius(World.@NotNull Environment environment) {
            return kind.radius.getOrDefault(environment, 0);
        }
    }

    /**
     * A match's own copy of a template: one loaded world per dimension the template holds.
     *
     * @param template the template it was copied from
     * @param worlds   the worlds by dimension
     */
    public record Copy(@NotNull WorldTemplate template, @NotNull Map<World.Environment, World> worlds) {

        /** The world of a dimension, or {@code null} when the template has none. */
        public @Nullable World world(World.@NotNull Environment environment) {
            return worlds.get(environment);
        }

        public @NotNull World overworld() {
            return worlds.get(World.Environment.NORMAL);
        }
    }

    // ------------------------------------------------------------------------------------------------ builder

    /** Starts configuring the worlds of {@code plugin}. */
    public static @NotNull Builder of(@NotNull Plugin plugin) {
        return new Builder(plugin);
    }

    /** How a plugin's match worlds are set up. */
    public static final class Builder {
        private final Plugin plugin;
        private String copyPrefix;
        private String factoryPrefix;
        private Path local;
        private @Nullable Path shared;
        private boolean produceShared;
        private Supplier<String> server = () -> "local";
        private BooleanSupplier factory = () -> true;
        private Supplier<Pregeneration.Settings> pregen = () -> Pregeneration.Settings.DEFAULTS;
        private long diskBudget;
        private final List<Kind> fixedKinds = new ArrayList<>();
        private @Nullable Supplier<? extends Collection<Kind>> kinds;

        private Builder(Plugin plugin) {
            this.plugin = plugin;
            String base = plugin.getName().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
            this.copyPrefix = base + "_match_";
            this.factoryPrefix = base + "_factory_";
            this.local = plugin.getDataFolder().toPath().resolve("templates");
        }

        /**
         * World name prefixes: copies are {@code <copyPrefix><n>}, {@code _nether}, {@code _the_end}; templates being
         * made are {@code <factoryPrefix><id>}. Folders starting with either are leftovers of a crash and deleted on
         * start, so keep them unique to the plugin.
         */
        public @NotNull Builder names(@NotNull String copyPrefix, @NotNull String factoryPrefix) {
            this.copyPrefix = copyPrefix;
            this.factoryPrefix = factoryPrefix;
            return this;
        }

        /**
         * Template folders: this server's ({@code plugins/<Plugin>/templates} by default) and the network's shared
         * one, or {@code null}. With {@code produceShared}, this server's factory writes into the shared one.
         */
        public @NotNull Builder store(@NotNull Path local, @Nullable Path shared, boolean produceShared) {
            this.local = local;
            this.shared = shared;
            this.produceShared = produceShared && shared != null;
            return this;
        }

        /** This server's id, naming its use count files in shared templates. Default {@code local}. */
        public @NotNull Builder server(@NotNull Supplier<String> server) {
            this.server = server;
            return this;
        }

        /** Whether this server makes templates (read every round, so a reload applies). Default yes. */
        public @NotNull Builder factory(@NotNull BooleanSupplier enabled) {
            this.factory = enabled;
            return this;
        }

        /** How hard pregeneration pushes. */
        public @NotNull Builder pregen(@NotNull Supplier<Pregeneration.Settings> settings) {
            this.pregen = settings;
            return this;
        }

        /** The factory stops making templates while ready ones take more than this many bytes; 0 for no limit. */
        public @NotNull Builder diskBudget(long bytes) {
            this.diskBudget = bytes;
            return this;
        }

        /** Adds a fixed kind. */
        public @NotNull Builder kind(@NotNull Kind kind) {
            fixedKinds.add(kind);
            return this;
        }

        /** Kinds read every round (from a config that reloads), instead of fixed ones. */
        public @NotNull Builder kinds(@NotNull Supplier<? extends Collection<Kind>> kinds) {
            this.kinds = kinds;
            return this;
        }

        /** Cleans leftovers, reads the templates and starts the factory's rounds. */
        public @NotNull MatchWorlds start() {
            List<Kind> fixed = List.copyOf(fixedKinds);
            Supplier<? extends Collection<Kind>> source = kinds != null ? kinds : () -> fixed;
            MatchWorlds worlds = new MatchWorlds(this, source);
            worlds.begin();
            return worlds;
        }
    }

    // ------------------------------------------------------------------------------------------------ state

    private static final long SETTLE_MS = 10_000L;

    private final Plugin plugin;
    private final TaskScheduler tasks;
    private final WorldTemplates store;
    private final String copyPrefix;
    private final String factoryPrefix;
    private final boolean produceShared;
    private final BooleanSupplier factoryEnabled;
    private final Supplier<Pregeneration.Settings> pregen;
    private final long diskBudget;
    private final Supplier<? extends Collection<Kind>> kinds;
    private final AtomicInteger counter = new AtomicInteger();
    private final AtomicInteger live = new AtomicInteger();
    private final Map<String, String> lastByRequester = new ConcurrentHashMap<>();
    private final Map<String, ConcurrentLinkedDeque<Copy>> warm = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> warming = new ConcurrentHashMap<>();
    private final ConcurrentLinkedDeque<Job> queue = new ConcurrentLinkedDeque<>();
    private final Random random = new Random();
    private volatile ToIntFunction<String> forming = kind -> 0;
    private volatile boolean ready;
    private volatile boolean busy;
    private volatile boolean stopped;
    private volatile String stage = "idle";
    private volatile @Nullable Pregeneration running;
    private volatile @Nullable String lastResult;
    private volatile boolean overBudget;
    private TaskHandle rounds;

    private record Job(String kind, @Nullable Long seed) {
    }

    private MatchWorlds(Builder builder, Supplier<? extends Collection<Kind>> kinds) {
        this.plugin = builder.plugin;
        this.tasks = Tasks.of(plugin);
        this.store = new WorldTemplates(plugin.getLogger(), builder.local, builder.shared, builder.server);
        this.copyPrefix = builder.copyPrefix;
        this.factoryPrefix = builder.factoryPrefix;
        this.produceShared = builder.produceShared;
        this.factoryEnabled = builder.factory;
        this.pregen = builder.pregen;
        this.diskBudget = builder.diskBudget;
        this.kinds = kinds;
    }

    private void begin() {
        tasks.runAsync(() -> {
            cleanLeftovers();
            store.cleanStaging();
            store.refresh();
            retireOutdated();
            store.deleteRetired();
            ready = true;
            tasks.run(this::refillWarm);
        });
        rounds = tasks.runTimer(20 * 5, 20 * 30, this::round);
    }

    /** Folders of copies and half-made templates a crash left behind; loaded worlds are left alone. */
    private void cleanLeftovers() {
        for (Path root : Worlds.folders()) {
            if (!Files.isDirectory(root)) continue;
            try (DirectoryStream<Path> dirs = Files.newDirectoryStream(root, p -> {
                String name = p.getFileName().toString();
                return (name.startsWith(copyPrefix) || name.startsWith(factoryPrefix)) && Bukkit.getWorld(name) == null;
            })) {
                for (Path dir : dirs) {
                    WorldTemplates.deleteTree(dir);
                    plugin.getLogger().info("[worlds] Deleted leftover " + dir.getFileName());
                }
            } catch (IOException e) {
                plugin.getLogger().warning("[worlds] Cannot clean leftovers: " + e);
            }
        }
    }

    private void retireOutdated() {
        Map<String, Integer> formats = new HashMap<>();
        for (Kind kind : kinds.get()) formats.put(kind.id, kind.format);
        int retired = store.retire(t -> formats.containsKey(t.kind()) && t.format() < formats.get(t.kind()));
        if (retired > 0) plugin.getLogger().info("[worlds] Retired " + retired + " templates of an older format");
    }

    // ------------------------------------------------------------------------------------------------ the pool

    /** The template folders. */
    public @NotNull WorldTemplates store() {
        return store;
    }

    /** The ready (not retired) templates of a kind. */
    public @NotNull List<WorldTemplate> templates(@NotNull String kind) {
        return store.all().stream().filter(t -> t.kind().equals(kind) && !t.retired()).toList();
    }

    /** Whether a copy of {@code kind} can be handed out now (a warm copy or a ready template). */
    public boolean available(@NotNull String kind) {
        ConcurrentLinkedDeque<Copy> deque = warm.get(kind);
        return (deque != null && !deque.isEmpty()) || choose(kind, null, null) != null;
    }

    /**
     * A loaded copy of a template of {@code kind}: a warm one when there is one, else the least used template
     * (never the one {@code requester} got last time, when another exists) copied and loaded now.
     *
     * @param kind      the kind's id
     * @param requester who asks (a mode, an arena), to vary the template it gets; {@code null} for no preference
     * @param filter    which templates may be used, or {@code null} for any
     * @return a future completing with the copy, or failing when no template is ready
     */
    public @NotNull CompletableFuture<Copy> acquire(@NotNull String kind, @Nullable String requester,
                                                    @Nullable Predicate<WorldTemplate> filter) {
        Kind k = kind(kind);
        if (k == null) return CompletableFuture.failedFuture(new IllegalArgumentException("no kind '" + kind + "'"));
        Copy ready = takeWarm(kind, requester, filter);
        CompletableFuture<Copy> loaded;
        if (ready != null) {
            loaded = CompletableFuture.completedFuture(ready);
        } else {
            WorldTemplate template = choose(kind, requester, filter);
            if (template == null) return CompletableFuture.failedFuture(new IllegalStateException("no " + kind + " template is ready"));
            loaded = load(template);
        }
        return loaded.thenCompose(copy -> reserve(copy.template(), k.maxUses).whenComplete((granted, failure) -> {
            // Nobody will ever be handed this copy, so nobody would throw it away.
            if (failure != null) tasks.run(() -> discard(copy));
        }).thenCompose(granted -> {
            if (!granted) {
                // Another server took its last use meanwhile: this copy is not played, another template is.
                discard(copy);
                plugin.getLogger().info("[worlds] Template " + copy.template().id() + " is used up; taking another");
                return acquire(kind, requester, filter);
            }
            if (requester != null) lastByRequester.put(requester, copy.template().id());
            live.incrementAndGet();
            if (copy.template().retired()) {
                plugin.getLogger().info("[worlds] Template " + copy.template().id() + " retired after " + copy.template().uses() + " uses");
            }
            tasks.run(this::refillWarm);
            return CompletableFuture.completedFuture(copy);
        }));
    }

    /** {@link WorldTemplates#reserveUse} off the main thread, completing back on it. */
    private CompletableFuture<Boolean> reserve(WorldTemplate template, int maxUses) {
        CompletableFuture<Boolean> out = new CompletableFuture<>();
        tasks.runAsync(() -> {
            try {
                boolean granted = store.reserveUse(template, maxUses);
                tasks.run(() -> out.complete(granted));
            } catch (RuntimeException e) {
                out.completeExceptionally(e);
            }
        });
        return out;
    }

    /** Throws a copy away once the match is over. Its players must have left. */
    public void release(@NotNull Copy copy) {
        live.decrementAndGet();
        copy.worlds().values().forEach(this::discard);
    }

    /**
     * Copies and loads a template, without counting a use: for looking at one. Throw it away with
     * {@link #discard(Copy)}.
     */
    public @NotNull CompletableFuture<Copy> load(@NotNull WorldTemplate template) {
        String name = nextName();
        long t0 = System.currentTimeMillis();
        CompletableFuture<Void> copied = new CompletableFuture<>();
        Map<World.Environment, String> names = new EnumMap<>(World.Environment.class);
        for (World.Environment environment : template.dimensions()) names.put(environment, name + suffix(environment));
        tasks.runAsync(() -> {
            try (AutoCloseable ignored = store.lock(template)) {
                for (Map.Entry<World.Environment, String> entry : names.entrySet()) {
                    Worlds.copy(template.folder(entry.getKey()), entry.getValue());
                }
                copied.complete(null);
            } catch (Exception e) {
                copied.completeExceptionally(e);
            }
        });
        CompletableFuture<Map<World.Environment, World>> chain = copied.thenApply(x -> new EnumMap<>(World.Environment.class));
        for (Map.Entry<World.Environment, String> entry : names.entrySet()) {
            chain = chain.thenCompose(worlds -> Worlds.load(plugin, key(entry.getValue()), entry.getValue()).thenCompose(world -> {
                if (world == null) {
                    worlds.values().forEach(this::discard);
                    return CompletableFuture.failedFuture(new IllegalStateException("could not load " + entry.getValue()));
                }
                worlds.put(entry.getKey(), world);
                return CompletableFuture.completedFuture(worlds);
            }));
        }
        return chain.thenApply(worlds -> {
            plugin.getLogger().info("[worlds] Copied " + template.id() + " to " + name + " (" + worlds.keySet() + ") in "
                    + (System.currentTimeMillis() - t0) + " ms");
            return new Copy(template, Map.copyOf(worlds));
        });
    }

    /** Throws away a copy made with {@link #load}. */
    public void discard(@NotNull Copy copy) {
        copy.worlds().values().forEach(this::discard);
    }

    /**
     * Keeps extra warm copies for matches about to start: {@code forming} says how many per kind, on top of each
     * kind's {@link Kind#warm(int)}. Read again on every refill.
     */
    public void ahead(@NotNull ToIntFunction<String> forming) {
        this.forming = forming;
        refillWarm();
    }

    /** Copies kept loaded for a kind now. */
    public int warm(@NotNull String kind) {
        ConcurrentLinkedDeque<Copy> deque = warm.get(kind);
        return deque == null ? 0 : deque.size();
    }

    /** Copies handed out and not released. */
    public int live() {
        return live.get();
    }

    /** Tops up every kind's warm copies. */
    public void refillWarm() {
        if (!ready || stopped) return;
        for (Kind kind : kinds.get()) {
            int want = kind.warm + Math.max(0, forming.applyAsInt(kind.id));
            AtomicInteger inProgress = warming.computeIfAbsent(kind.id, k -> new AtomicInteger());
            while (warm(kind.id) + inProgress.get() < want) {
                WorldTemplate template = choose(kind.id, null, null);
                if (template == null) break;
                inProgress.incrementAndGet();
                load(template).whenComplete((copy, error) -> {
                    inProgress.decrementAndGet();
                    if (copy == null) return;
                    if (stopped) discard(copy);
                    else warm.computeIfAbsent(kind.id, k -> new ConcurrentLinkedDeque<>()).add(copy);
                });
            }
        }
    }

    private @Nullable Copy takeWarm(String kind, @Nullable String requester, @Nullable Predicate<WorldTemplate> filter) {
        ConcurrentLinkedDeque<Copy> deque = warm.get(kind);
        if (deque == null) return null;
        String last = requester == null ? null : lastByRequester.get(requester);
        for (Copy copy : deque) {
            boolean repeat = copy.template().id().equals(last) && deque.size() > 1;
            if (!repeat && (filter == null || filter.test(copy.template())) && deque.remove(copy)) return copy;
        }
        return null;
    }

    private synchronized @Nullable WorldTemplate choose(String kind, @Nullable String requester,
                                                       @Nullable Predicate<WorldTemplate> filter) {
        Kind k = kind(kind);
        if (k == null) return null;
        List<WorldTemplate> usable = new ArrayList<>();
        for (WorldTemplate t : store.all()) {
            if (!t.kind().equals(kind) || t.retired() || t.uses() >= k.maxUses) continue;
            if (filter != null && !filter.test(t)) continue;
            usable.add(t);
        }
        if (requester != null && usable.size() > 1) {
            String last = lastByRequester.get(requester);
            usable.removeIf(t -> t.id().equals(last));
        }
        if (usable.isEmpty()) return null;
        int least = usable.stream().mapToInt(WorldTemplate::uses).min().orElse(0);
        List<WorldTemplate> fewest = usable.stream().filter(t -> t.uses() == least).toList();
        return fewest.get(random.nextInt(fewest.size()));
    }

    private void discard(World world) {
        long t0 = System.currentTimeMillis();
        String name = world.getName();
        Worlds.discard(plugin, world).thenAccept(ok -> plugin.getLogger().info("[worlds] Discarded " + name + ": " + ok
                + " in " + (System.currentTimeMillis() - t0) + " ms"));
    }

    private String nextName() {
        String name;
        do {
            name = copyPrefix + counter.incrementAndGet();
        } while (Files.exists(Worlds.folder(name)) || Bukkit.getWorld(name) != null);
        return name;
    }

    private static String suffix(World.Environment environment) {
        return switch (environment) {
            case NETHER -> "_nether";
            case THE_END -> "_the_end";
            default -> "";
        };
    }

    private @Nullable Kind kind(String id) {
        for (Kind kind : kinds.get()) if (kind.id.equals(id)) return kind;
        return null;
    }

    private Key key(String name) {
        return Key.key(plugin.getName().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_.-]", ""), name);
    }

    // ------------------------------------------------------------------------------------------------ the factory

    /** Whether templates can be made on this server: Paper, or Folia with the Worlds plugin. */
    public static boolean supported() {
        return !Platform.isFolia() || Worlds.isAvailable();
    }

    /** Queues templates to make, before the automatic top-up; {@code seed} null for the kind's seeds. */
    public void queue(@NotNull String kind, int count, @Nullable Long seed) {
        for (int i = 0; i < count; i++) queue.add(new Job(kind.toLowerCase(Locale.ROOT), seed));
    }

    /** Templates queued and not started. */
    public int queued() {
        return queue.size();
    }

    /** Whether a template is being made now. */
    public boolean building() {
        return busy;
    }

    /** {@code "pregen classic-m4x (1200/2401 chunks, 24 in flight); last: classic-m3a in 48 s"}. */
    public @NotNull String status() {
        Pregeneration p = running;
        String now = busy ? stage + (p != null && stage.startsWith("pregen") ? " (" + p.progress() + ")" : "") : "idle";
        if (overBudget) now += ", disk budget full";
        return lastResult == null ? now : now + "; last: " + lastResult;
    }

    /**
     * How far the template being made is, 0 to 1, counting each dimension's chunks; 0 when idle. For a "preparing
     * worlds" bar.
     */
    public double progress() {
        Pregeneration p = running;
        return busy && p != null && p.total() > 0 ? (double) p.done() / p.total() : 0;
    }

    /** Every 30 seconds: the clean-up, then the next job, queuing one for a kind below its target. */
    private void round() {
        if (stopped || !ready) return;
        tasks.runAsync(store::deleteRetired);
        refillWarm();
        if (busy || !factoryEnabled.getAsBoolean() || !supported()) return;
        long used = store.all().stream().filter(t -> !t.retired()).mapToLong(WorldTemplate::bytes).sum();
        overBudget = diskBudget > 0 && used >= diskBudget;
        if (queue.isEmpty() && !overBudget) {
            for (Kind kind : kinds.get()) {
                if (templates(kind.id).size() < kind.target) {
                    queue.add(new Job(kind.id, null));
                    break;
                }
            }
        }
        Job job = queue.poll();
        if (job == null) return;
        Kind kind = kind(job.kind());
        if (kind == null) {
            plugin.getLogger().warning("[worlds] No kind '" + job.kind() + "'; job dropped");
            return;
        }
        busy = true;
        long t0 = System.currentTimeMillis();
        attempt(job, kind, 1).whenComplete((template, error) -> {
            busy = false;
            running = null;
            stage = "idle";
            if (error != null) {
                Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
                lastResult = job.kind() + " failed: " + cause.getMessage();
                plugin.getLogger().warning("[worlds] Template for " + job.kind() + " failed: " + cause);
            } else {
                lastResult = template.id() + " in " + (System.currentTimeMillis() - t0) / 1000 + " s";
                tasks.run(this::refillWarm);
            }
        });
    }

    /**
     * On disable: warm copies are thrown away and a half-made template's worlds unloaded now (left loaded, their
     * generation runs on while the server stops). Folders are deleted on the next start like any leftover.
     */
    public void stop() {
        stopped = true;
        if (rounds != null) rounds.cancel();
        for (ConcurrentLinkedDeque<Copy> deque : warm.values()) {
            for (Copy copy; (copy = deque.poll()) != null; ) {
                for (World world : copy.worlds().values()) unloadNow(world);
            }
        }
        for (World world : List.copyOf(Bukkit.getWorlds())) {
            if (world.getName().startsWith(factoryPrefix)) unloadNow(world);
        }
    }

    private void unloadNow(World world) {
        // Folia cannot unload while stopping: Worlds marks it disabled, and it is only a folder at the next start.
        if (Platform.isFolia()) Worlds.unload(plugin, world, false);
        else Bukkit.unloadWorld(world, false);
    }

    private CompletableFuture<WorldTemplate> attempt(Job job, Kind kind, int attempt) {
        Seed seed = job.seed() != null ? new Seed(job.seed(), true) : kind.seeds.get();
        if (seed == null) return CompletableFuture.failedFuture(new IllegalStateException("no seeds left for " + kind.id));
        String id = kind.id + "-" + Long.toString(System.currentTimeMillis(), 36);
        Build build = new Build(id, kind, seed, attempt);
        long started = System.currentTimeMillis();
        stage = "creating " + id;

        CompletableFuture<Verdict> checked = CompletableFuture.completedFuture(Verdict.accept(0));
        for (World.Environment environment : kind.radius.keySet()) {
            checked = checked.thenCompose(previous -> {
                if (!previous.accepted()) return CompletableFuture.completedFuture(previous);
                return createSeeded(plugin, key(factoryPrefix + id + suffix(environment)), factoryPrefix + id + suffix(environment),
                        seed.value(), environment).thenCompose(world -> {
                    build.worlds.put(environment, world);
                    return kind.recipe.check(build, world);
                }).thenApply(verdict -> {
                    build.score += verdict.score();
                    return verdict;
                });
            });
        }
        return checked.handle((verdict, error) -> {
            build.timings.put("create", System.currentTimeMillis() - started);
            boolean accepted = error == null && (seed.curated() || verdict.accepted());
            String reason = error != null ? String.valueOf(error.getCause() != null ? error.getCause() : error) : verdict.reason();
            plugin.getLogger().info("[worlds] " + id + " seed " + seed.value() + (seed.curated() ? " (curated)" : "")
                    + ": score " + build.score + (accepted ? "" : " -> rejected: " + reason));
            if (accepted) return build(build, started);
            return throwAway(build).thenCompose(x -> {
                if (error != null) return CompletableFuture.<WorldTemplate>failedFuture(error);
                if (job.seed() != null) return CompletableFuture.<WorldTemplate>failedFuture(new IllegalStateException("seed rejected: " + reason));
                if (attempt >= kind.attempts) return CompletableFuture.<WorldTemplate>failedFuture(new IllegalStateException("no seed accepted after " + attempt + " tries"));
                return attempt(job, kind, attempt + 1);
            });
        }).thenCompose(f -> f);
    }

    private CompletableFuture<WorldTemplate> build(Build build, long started) {
        Kind kind = build.kind;
        Path[] staging = new Path[1];
        CompletableFuture<Void> chain = async(() -> {
            staging[0] = store.staging(build.id);
            return null;
        });
        for (World.Environment environment : kind.radius.keySet()) {
            chain = chain.thenCompose(x -> {
                World world = build.worlds.get(environment);
                Path folder = world.getWorldFolder().toPath();
                String label = WorldTemplate.folderName(environment);
                long t0 = System.currentTimeMillis();
                Pregeneration generation = Pregeneration.start(plugin, tasks, world, build.radius(environment) + kind.margin,
                        pregen.get(), kind.recipe.shape(build, world));
                running = generation;
                stage = "pregen " + label + " " + build.id;
                return generation.future().thenCompose(y -> {
                    build.timings.put("pregen-" + label, System.currentTimeMillis() - t0);
                    build.timings.put("chunks-" + label, (long) generation.total());
                    if (generation.msptAverage() >= 0) build.timings.put("mspt-max-" + label, Math.round(generation.msptMax()));
                    running = null;
                    stage = "finishing " + label + " " + build.id;
                    long t1 = System.currentTimeMillis();
                    return kind.recipe.finish(build, world).thenApply(z -> {
                        build.timings.put("finish-" + label, System.currentTimeMillis() - t1);
                        return z;
                    });
                }).thenCompose(y -> {
                    stage = "saving " + label + " " + build.id;
                    return close(plugin, world);
                }).thenCompose(unloaded -> async(() -> {
                    build.worlds.remove(environment);
                    WorldTemplates.moveTree(folder, staging[0].resolve(label));
                    return null;
                }));
            });
        }
        return chain.thenCompose(x -> async(() -> {
            kind.recipe.files(build, staging[0]);
            build.timings.put("total", System.currentTimeMillis() - started);
            Map<String, Object> data = new LinkedHashMap<>(build.data);
            data.put("score", build.score);
            data.put("curated", build.seed.curated());
            for (Map.Entry<World.Environment, Integer> entry : kind.radius.entrySet()) {
                data.put(radiusKey(entry.getKey()), entry.getValue());
            }
            build.timings.forEach((step, ms) -> data.put("timings." + step, ms));
            WorldTemplate template = WorldTemplate.create(staging[0], build.id, kind.id, build.seed.value(), kind.format,
                    WorldTemplates.size(staging[0]), kind.radius.keySet(), data);
            template.save(staging[0]);
            store.publish(staging[0], template, produceShared);
            plugin.getLogger().info("[worlds] Template " + build.id + " ready (" + template.bytes() / 1_048_576 + " MB), timings "
                    + build.timings);
            return template;
        })).whenComplete((template, error) -> {
            if (error == null) return;
            throwAway(build);
            if (staging[0] != null) tasks.runAsync(() -> {
                try {
                    WorldTemplates.deleteTree(staging[0]);
                } catch (IOException ignored) {
                    // Cleaned on the next start.
                }
            });
        });
    }

    /** {@code radius}, {@code nether-radius}, {@code end-radius}: the keys ExyliaUhcCore's templates already use. */
    private static String radiusKey(World.Environment environment) {
        return switch (environment) {
            case NETHER -> "nether-radius";
            case THE_END -> "end-radius";
            default -> "radius";
        };
    }

    private CompletableFuture<Void> throwAway(Build build) {
        List<CompletableFuture<Boolean>> gone = new ArrayList<>();
        for (World world : List.copyOf(build.worlds.values())) gone.add(Worlds.discard(plugin, world));
        build.worlds.clear();
        return CompletableFuture.allOf(gone.toArray(CompletableFuture[]::new));
    }

    // ------------------------------------------------------------------------------------------------ building blocks

    /**
     * Creates a vanilla world from a seed with a fixed spawn point, so the server does not search one (on Paper that
     * search generates chunks on the main thread: a 0.6-1.6 s tick). See {@link Worlds#create(Plugin, Key, String,
     * long, World.Environment, ChunkGenerator)}.
     *
     * @return a future completing with the world, or failing when it could not be created
     */
    public static @NotNull CompletableFuture<World> createSeeded(@NotNull Plugin plugin, @NotNull Key key, @NotNull String name,
                                                                 long seed, World.@NotNull Environment environment) {
        return Worlds.create(plugin, key, name, seed, environment, new FixedSpawn()).thenCompose(world ->
                world != null ? CompletableFuture.completedFuture(world)
                        : CompletableFuture.failedFuture(new IllegalStateException("could not create " + name)));
    }

    /**
     * Saves and unloads a finished world without a long tick. On Paper it waits for the chunks to unload on their own
     * (a few saved per tick), forces the region files to disk off the main thread, then unloads, so the unload finds
     * nothing left to write (otherwise a 1-11 s tick). On Folia the Worlds plugin saves on unload.
     */
    public static @NotNull CompletableFuture<Boolean> close(@NotNull Plugin plugin, @NotNull World world) {
        if (Platform.isFolia()) return Worlds.unload(plugin, world, true);
        TaskScheduler tasks = Tasks.of(plugin);
        CompletableFuture<Void> drained = new CompletableFuture<>();
        long started = System.currentTimeMillis();
        long[] emptySince = {0};
        tasks.runTimer(20, 20, handle -> {
            long now = System.currentTimeMillis();
            // Full chunks go first; the generation halo around them keeps unloading (and saving) a while longer.
            if (world.getLoadedChunks().length > 0) emptySince[0] = 0;
            else if (emptySince[0] == 0) emptySince[0] = now;
            if ((emptySince[0] > 0 && now - emptySince[0] >= SETTLE_MS) || now - started > 60_000) {
                handle.cancel();
                drained.complete(null);
            }
        });
        Path folder = world.getWorldFolder().toPath();
        CompletableFuture<Void> flushed = drained.thenCompose(x -> {
            CompletableFuture<Void> out = new CompletableFuture<>();
            tasks.runAsync(() -> {
                try (var walk = Files.walk(folder)) {
                    for (Path file : walk.filter(f -> f.toString().endsWith(".mca")).toList()) {
                        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
                            channel.force(true);
                        }
                    }
                    out.complete(null);
                } catch (IOException e) {
                    out.completeExceptionally(e);
                }
            });
            return out;
        });
        return flushed.thenCompose(x -> Worlds.unload(plugin, world, true));
    }

    /** Vanilla terrain with a fixed spawn. Parallel capable, or Bukkit serialises generation. */
    private static final class FixedSpawn extends ChunkGenerator {
        @Override public boolean isParallelCapable() { return true; }
        @Override public boolean shouldGenerateNoise() { return true; }
        @Override public boolean shouldGenerateSurface() { return true; }
        @Override public boolean shouldGenerateCaves() { return true; }
        @Override public boolean shouldGenerateDecorations() { return true; }
        @Override public boolean shouldGenerateMobs() { return true; }
        @Override public boolean shouldGenerateStructures() { return true; }
        @Override public Location getFixedSpawnLocation(@NotNull World world, @NotNull Random random) {
            return new Location(world, 0.5, 100, 0.5);
        }
    }

    private interface IoSupplier<T> {
        T get() throws Exception;
    }

    private <T> CompletableFuture<T> async(IoSupplier<T> action) {
        CompletableFuture<T> out = new CompletableFuture<>();
        tasks.runAsync(() -> {
            try {
                out.complete(action.get());
            } catch (Exception e) {
                out.completeExceptionally(e);
            }
        });
        return out;
    }
}
