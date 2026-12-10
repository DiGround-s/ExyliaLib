package net.exylia.lib.model.internal;

import net.exylia.lib.display.internal.DisplayRuntime;
import net.exylia.lib.display.internal.DisplaySink;
import net.exylia.lib.model.Model;
import net.exylia.lib.model.ModelInstance;
import net.exylia.lib.model.ModelOptions;
import net.exylia.lib.task.TaskHandle;
import net.exylia.lib.task.Tasks;
import net.exylia.lib.packet.internal.PacketRuntime;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.logging.Logger;

/**
 * Every model being worn on the server.
 *
 * <h2>What it keeps</h2>
 * Which entity ids are carriers, so their armour and name are kept from
 * clients; which are a model's own boxes, so a hit on one reaches its carrier;
 * and what every model costs, as cubes multiplied by the players drawing them,
 * against the server's ceiling. A model over that ceiling is not refused: its
 * viewers are drawn as if from further away, fewer cubes less often, so a
 * crowded fight loses detail rather than models.
 *
 * <h2>Nothing is left behind</h2>
 * A model's cubes are packets, so nothing on the server would clean them up.
 * Each model is ticked by its carrier, and a sweep once a second takes off every
 * client any model whose carrier stopped ticking it &mdash; the carrier gone a
 * way no event told about.
 */
@ApiStatus.Internal
public final class ModelRuntime {

    /** Cubes multiplied by viewers, now. */
    private static final AtomicInteger LOAD = new AtomicInteger();

    /** Where the near and middle distances end, in blocks. */
    static final double NEAR_RANGE = 16;
    static final double MID_RANGE = 32;
    /** How far past a distance's edge a viewer must be before they are drawn at the next. */
    static final double TIER_MARGIN = 2;

    /** Above this share of the ceiling, viewers are drawn a step further away. */

    static final double PRESSURE_STEP = 0.75;

    private static final Map<Integer, LiveModel> CARRIERS = new ConcurrentHashMap<>();
    private static final Map<Integer, LiveModel> BOXES = new ConcurrentHashMap<>();
    private static final Map<java.util.UUID, LiveModel> BY_UUID = new ConcurrentHashMap<>();
    /** Models in each viewer's budget. */
    private static final java.util.Set<LiveModel> BUDGETED = ConcurrentHashMap.newKeySet();
    /** The mob a Bedrock player sees for a body, to the body: where a click on it goes. */
    private static final Map<net.exylia.lib.clientmob.ClientMob, Body> FALLBACKS = new ConcurrentHashMap<>();
    /** Model packets sent since start, one per packet per viewer. */
    private static final LongAdder PACKETS = new LongAdder();

    private static volatile int budgetFull = 6;
    private static volatile int budgetHead = 10;
    private static TaskHandle ranking;

    private static volatile int ceiling = 30_000;
    private static volatile Logger logger = Logger.getLogger("ExyliaLib");
    private static volatile Plugin library;
    private static Object listener;
    private static TaskHandle sweep;

    private ModelRuntime() {
    }

    /** Wires the module. Called by ExyliaLib once displays are. */
    public static synchronized void init(Plugin library) {
        logger = library.getLogger();
        ModelRuntime.library = library;
        if (listener == null && net.exylia.lib.internal.PacketEventsPresent.installed() && ModelPackets.ready()) {
            listener = ModelPackets.listen(CARRIERS::containsKey, BOXES::containsKey, ModelRuntime::seesThrough,
                    ModelRuntime::clicked);
            PacketRuntime.onCameraView((viewer, started) -> seeingThrough(viewer));
            Bukkit.getPluginManager().registerEvents(new Listener() {
                @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
                public void onMode(PlayerGameModeChangeEvent event) {
                    // Read a tick later: the event comes before the mode changes.
                    Player viewer = event.getPlayer();
                    Tasks.of(library).runAtEntityLater(viewer, 1L, () -> seeingThrough(viewer));
                }
            }, library);
        }
        if (sweep != null) {
            sweep.cancel();
        }
        sweep = Tasks.of(library).runAsyncTimer(20L, 20L, ModelRuntime::sweep);
        if (ranking != null) {
            ranking.cancel();
        }
        ranking = Tasks.of(library).runAsyncTimer(5L, 5L, ModelRuntime::rank);
        // Bedrock players click a body's mob; the library's own client mobs carry it to the body.
        net.exylia.lib.clientmob.ClientMobs.of(library).range(128).onClick((viewer, mob, click) -> {
            Body body = FALLBACKS.get(mob);
            if (body != null) {
                body.clicked(viewer, click.isLeft());
            }
        });
    }

    static @Nullable Plugin library() {
        return library;
    }

    static void fallback(net.exylia.lib.clientmob.ClientMob mob, @Nullable Body body) {
        if (body == null) {
            FALLBACKS.remove(mob);
        } else {
            FALLBACKS.put(mob, body);
        }
    }

    /**
     * How many budgeted models each viewer gets in full, and how many after those as a head.
     *
     * @param full {@code model-budget-full}
     * @param head {@code model-budget-head}
     */
    public static void budget(int full, int head) {
        budgetFull = Math.max(0, full);
        budgetHead = Math.max(0, head);
    }

    /** Model packets sent since the server started, each counted once per viewer it went to. */
    public static long packets() {
        return PACKETS.sum();
    }

    /** Models on now: worn, bodies and dying. */
    public static int models() {
        return BY_UUID.size() + LiveModel.DETACHED.size();
    }

    static void sent(long packets) {
        if (packets > 0) {
            PACKETS.add(packets);
        }
    }

    /** A sink that counts what it sends, for {@link #packets()}. */
    static DisplaySink counted(DisplaySink sink) {
        return new DisplaySink() {
            @Override
            public void spawn(List<Player> viewers, int entityId, net.exylia.lib.display.DisplayModel model,
                              org.bukkit.Location at, net.exylia.lib.display.DisplayKeyframe pose) {
                sent(2L * viewers.size());
                sink.spawn(viewers, entityId, model, at, pose);
            }

            @Override
            public void pose(List<Player> viewers, int entityId, net.exylia.lib.display.DisplayModel model,
                             net.exylia.lib.display.DisplayKeyframe pose, int overTicks) {
                sent(viewers.size());
                sink.pose(viewers, entityId, model, pose, overTicks);
            }

            @Override
            public void mount(List<Player> viewers, int vehicleId, int[] passengers) {
                sent(viewers.size());
                sink.mount(viewers, vehicleId, passengers);
            }

            @Override
            public void restyle(List<Player> viewers, int entityId, net.exylia.lib.display.DisplayModel model) {
                sent(viewers.size());
                sink.restyle(viewers, entityId, model);
            }

            @Override
            public void destroy(List<Player> viewers, int entityId) {
                sent(viewers.size());
                sink.destroy(viewers, entityId);
            }
        };
    }

    /**
     * Ranks every budgeted model for every viewer: what each is drawn of it
     * ({@link Budget}). Async, on the retrack cadence; the models read the
     * result on their next retrack.
     */
    private static void rank() {
        if (BUDGETED.isEmpty()) {
            return;
        }
        // Positions and the audience test are read by each model's own retrack,
        // on the thread that owns it; this only reads what that left behind.
        java.util.Set<java.util.UUID> online = new java.util.HashSet<>();
        List<LiveModel> near = new ArrayList<>();
        List<Double> away = new ArrayList<>();
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            java.util.UUID id = viewer.getUniqueId();
            online.add(id);
            near.clear();
            away.clear();
            for (LiveModel live : BUDGETED) {
                Double blocks = live.isActive() ? live.reach().get(id) : null;
                if (blocks != null) {
                    near.add(live);
                    away.add(blocks);
                } else {
                    live.budget().remove(id);
                }
            }
            int count = near.size();
            double[] distance = new double[count];
            boolean[] own = new boolean[count];
            int[] previous = new int[count];
            for (int index = 0; index < count; index++) {
                LiveModel live = near.get(index);
                distance[index] = away.get(index);
                own[index] = id.equals(live.options().owner());
                Integer was = live.budget().get(id);
                previous[index] = was == null ? -1 : was;
            }
            int[] levels = Budget.levels(distance, own, previous, budgetFull, budgetHead);
            for (int index = 0; index < count; index++) {
                near.get(index).budget().put(id, levels[index]);
            }
        }
        for (LiveModel live : BUDGETED) {
            live.budget().keySet().retainAll(online);
            live.reach().keySet().retainAll(online);
        }
    }

    /**
     * The distance a viewer is drawn at, from how far they are and where they were
     * drawn: past an edge by {@link #TIER_MARGIN} before they move, so a viewer
     * standing on one does not swap the small cubes in and out.
     *
     * @param distance blocks away
     * @param current  the distance they were drawn at ({@code 0} near, {@code 1}, {@code 2} far), or
     *                 {@code -1} for somebody new
     */
    static int tier(double distance, int current) {
        int tier = distance <= NEAR_RANGE ? 0 : distance <= MID_RANGE ? 1 : 2;
        if (current < 0 || tier == current) {
            return tier;
        }
        if (tier > current) {
            double edge = current == 0 ? NEAR_RANGE : MID_RANGE;
            return distance <= edge + TIER_MARGIN ? current : tier;
        }
        double edge = current == 2 ? MID_RANGE : NEAR_RANGE;
        return distance > edge - TIER_MARGIN ? current : tier;
    }

    /**
     * The ceiling on cubes multiplied by viewers.
     *
     * @param parts the ceiling; {@code 0} or below for none
     */
    public static void ceiling(int parts) {
        ceiling = parts <= 0 ? Integer.MAX_VALUE : parts;
    }

    /** How many steps further away every viewer is drawn, from how close the server is to its ceiling. */
    static int pressure() {
        int limit = ceiling;
        double share = LOAD.get() / (double) limit;
        return share >= 1 ? 2 : share >= PRESSURE_STEP ? 1 : 0;
    }

    static void load(int delta) {
        if (delta != 0) {
            LOAD.addAndGet(delta);
        }
    }

    /** Cubes multiplied by viewers, for diagnostics. */
    public static int load() {
        return LOAD.get();
    }

    static Logger logger() {
        return logger;
    }

    /** Whether models can be drawn at all: displays can, and the packets are there. */
    public static boolean isSupported() {
        return DisplayRuntime.isSupported() && DisplayRuntime.sink() != null;
    }

    /**
     * Puts a model on a carrier, on the carrier's thread.
     *
     * @return the live model, or {@code null} when models cannot be drawn
     */
    public static @Nullable ModelInstance attach(Plugin owner, LivingEntity carrier, Model model, ModelOptions options) {
        DisplaySink sink = DisplayRuntime.sink();
        if (sink == null) {
            return null;
        }
        LiveModel old = BY_UUID.get(carrier.getUniqueId());
        if (old != null) {
            old.remove();
        }
        LiveModel live = new LiveModel(owner, carrier, null, model, options, sink);
        BY_UUID.put(carrier.getUniqueId(), live);
        CARRIERS.put(carrier.getEntityId(), live);
        if (options.budgeted()) {
            BUDGETED.add(live);
        }
        // The carrier may have reached a see-through client before it carried anything.
        ModelPackets.destroy(seeThrough(), new int[]{carrier.getEntityId()});
        live.start();
        return live;
    }

    /**
     * A model on a packet body, with no entity under it.
     *
     * @param anchor what it ticks with (its thread, and it goes when the anchor does), or {@code null} to tick
     *               where it stands
     * @return the live model, or {@code null} when models cannot be drawn
     */
    public static @Nullable ModelInstance spawn(Plugin owner, @Nullable Entity anchor, org.bukkit.Location at,
                                                Model model, ModelOptions options) {
        DisplaySink sink = DisplayRuntime.sink();
        if (sink == null || at.getWorld() == null) {
            return null;
        }
        Body body = new Body(Tasks.of(owner), anchor, at);
        LiveModel live = new LiveModel(owner, null, body, model, options, sink);
        BY_UUID.put(live.carrierUuid(), live);
        if (options.budgeted()) {
            BUDGETED.add(live);
        }
        live.start();
        return live;
    }

    /**
     * Whether this player's client draws an invisible entity see-through, as a
     * ghost: a spectator, or anybody in a camera view (killcam, replay,
     * cinematic). Those clients are never sent a carrier.
     */
    static boolean seesThrough(Player viewer) {
        return viewer.getGameMode() == GameMode.SPECTATOR || PacketRuntime.inCameraView(viewer.getUniqueId());
    }

    private static List<Player> seeThrough() {
        List<Player> viewers = new ArrayList<>(0);
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (seesThrough(online)) viewers.add(online);
        }
        return viewers;
    }

    /**
     * A client started or stopped drawing invisible entities see-through: the
     * carriers it holds are taken off it, or sent again by the server's own
     * tracker, which only resends what it believes the client lost.
     */
    private static void seeingThrough(Player viewer) {
        if (!viewer.isOnline() || CARRIERS.isEmpty()) return;
        if (seesThrough(viewer)) {
            int[] ids = CARRIERS.keySet().stream().mapToInt(Integer::intValue).toArray();
            ModelPackets.destroy(List.of(viewer), ids);
            return;
        }
        Plugin owner = library;
        if (owner == null) return;
        Tasks.of(owner).runAtEntity(viewer, () -> {
            for (LiveModel live : CARRIERS.values()) {
                LivingEntity body = live.carrier();
                // Folia: a carrier owned by another region is skipped (touching it logs a
                // thread-check failure) and sent again once the viewer walks out of its range and back.
                if (body == null || !Bukkit.isOwnedByCurrentRegion(body)) continue;
                if (!body.isValid() || body.getWorld() != viewer.getWorld()) continue;
                try {
                    viewer.hideEntity(owner, body);
                    viewer.showEntity(owner, body);
                } catch (RuntimeException otherRegion) {
                    // Folia: a carrier owned by another region is sent again
                    // once the viewer walks out of its range and back.
                }
            }
        });
    }

    /** The model a carrier wears, or {@code null}. */
    public static @Nullable ModelInstance of(Entity carrier) {
        LiveModel live = BY_UUID.get(carrier.getUniqueId());
        return live != null && live.isActive() ? live : null;
    }

    static void box(int id, LiveModel live) {
        BOXES.put(id, live);
    }

    /** Forgets everything a model was registered under; called once as it goes. */
    static void forget(LiveModel live) {
        CARRIERS.remove(live.carrierId(), live);
        BY_UUID.remove(live.carrierUuid(), live);
        BUDGETED.remove(live);
        for (int id : live.boxIds()) {
            BOXES.remove(id, live);
        }
    }

    /** It let go of its carrier: the carrier's armour and name are its own again. */
    static void letGo(LiveModel live) {
        CARRIERS.remove(live.carrierId(), live);
        BY_UUID.remove(live.carrierUuid(), live);
    }

    private static void clicked(Player player, int entityId, boolean attack) {
        LiveModel live = BOXES.get(entityId);
        if (live != null) {
            live.clicked(player, entityId, attack);
        }
    }

    private static void sweep() {
        long now = System.currentTimeMillis();
        for (LiveModel live : new ArrayList<>(BY_UUID.values())) {
            if (live.stale(now)) {
                live.remove();
            }
        }
        for (LiveModel live : new ArrayList<>(LiveModel.DETACHED)) {
            if (live.stale(now)) {
                live.remove();
            }
        }
    }

    /** How many models one plugin has on, carriers or dying. */
    public static int active(String owner) {
        int count = 0;
        for (LiveModel live : BY_UUID.values()) {
            if (live.owner().equals(owner)) count++;
        }
        for (LiveModel live : LiveModel.DETACHED) {
            if (live.owner().equals(owner)) count++;
        }
        return count;
    }

    /** Takes off every model one plugin put on. Called when it is disabled. */
    public static void release(String owner) {
        List<LiveModel> all = new ArrayList<>(BY_UUID.values());
        all.addAll(LiveModel.DETACHED);
        for (LiveModel live : all) {
            if (live.owner().equals(owner)) {
                live.remove();
            }
        }
    }

    /** Takes every model off, on shutdown. */
    public static synchronized void releaseAll() {
        List<LiveModel> all = new ArrayList<>(BY_UUID.values());
        all.addAll(LiveModel.DETACHED);
        for (LiveModel live : all) {
            live.remove();
        }
        if (sweep != null) {
            sweep.cancel();
            sweep = null;
        }
        if (ranking != null) {
            ranking.cancel();
            ranking = null;
        }
        if (listener != null) {
            ModelPackets.stop(listener);
            listener = null;
        }
    }
}
