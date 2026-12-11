package net.exylia.lib.npc.internal;

import net.exylia.lib.camera.Viewpoints;
import net.exylia.lib.interaction.Click;
import net.exylia.lib.npc.NpcAnimation;
import net.exylia.lib.npc.NpcAnimations;
import net.exylia.lib.npc.NpcLook;
import net.exylia.lib.npc.NpcPerformance;
import net.exylia.lib.npc.NpcPose;
import net.exylia.lib.npc.NpcSkin;
import net.exylia.lib.npc.NpcSpec;
import net.exylia.lib.npc.PlacedNpc;
import net.exylia.lib.npc.PlacedNpcClickEvent;
import net.exylia.lib.task.TaskHandle;
import net.exylia.lib.task.Tasks;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

/**
 * One placed NPC: where it stands, what it wears, and what every viewer has been sent.
 *
 * <p>Everything that sends packets holds this object's monitor, so the visibility pass
 * and a caller moving or changing it from another thread never interleave half-sent
 * states. A click only reads.
 */
final class PlacedNpcImpl implements PlacedNpc {

    /** One press can arrive twice; anything closer than this is the same press. */
    static final long CLICK_GAP_MS = 200L;

    /** Where a standing player's eyes are, one being a player's own size. */
    static final double EYE_HEIGHT = 1.62;

    /** A turn smaller than this, in degrees, is not worth a packet. */
    static final float TURN_EPSILON = 1.5f;

    /**
     * The most it turns back towards its own facing in one pass, in degrees: a head
     * let go of eases home over about a second instead of snapping.
     */
    static final float RETURN_STEP = 45f;

    private final String id;
    private final Plugin owner;
    private final int entityId;
    private final UUID profile = UUID.randomUUID();
    /**
     * The name it is announced and teamed under. Generated rather than chosen, so the
     * team that hides it can never take in a real player of the same name.
     */
    private final String name;

    private volatile Location location;
    private volatile NpcSpec spec;
    private volatile Predicate<Player> filter;
    private volatile BiConsumer<Player, Click> handler;
    private volatile boolean removed;
    /** The invisible seat's entity id, taken the first time it sits; -1 before. */
    private volatile int seatId = -1;
    /** The spec's animations, parsed once per spec rather than once per trigger. */
    private volatile Triggers triggers;
    /** When the idle animation plays next, or 0 when it is not counting. */
    private long nextIdle;
    /** When each player was last greeted, kept across leaving and coming back. */
    private final Map<UUID, Long> greeted = new ConcurrentHashMap<>();

    private final Map<UUID, Viewer> viewers = new ConcurrentHashMap<>();
    /** Visibility passes run, to tell the viewers this pass met from those it did not. */
    private int passes;

    /** How long a looping performance cut at its limit takes to stand back up. */
    static final long SETTLE_MILLIS = 400L;

    /** The performance playing now, or {@code null}; one at a time. Guarded by this. */
    private NpcStage.Act act;
    /** Who the NPC is hidden from while {@link #act} plays. */
    private final Set<UUID> hidden = ConcurrentHashMap.newKeySet();

    /** Outlines one viewer sees instead of the spec's; negative is none. */
    private final Map<UUID, Integer> glows = new ConcurrentHashMap<>();
    /** What ends {@link #act} when its body stands in its last pose. */
    private TaskHandle ending;
    /** Whether {@link #act} is the continuous idle, which anything else replaces. Guarded by this. */
    private boolean actIdle;
    /** Whether {@link #act} is standing back up before it goes. Guarded by this. */
    private boolean settling;
    /** When {@link #act} started, by {@link PlacedRuntime#now()}. Guarded by this. */
    private long actStarted;
    /** The continuous idle's start waiting for its beat, or {@code null}. Guarded by this. */
    private TaskHandle pendingIdle;
    /** Paused: nothing on its own, no head turning. Runtime only. */
    private volatile boolean paused;

    /** What one player has been sent. */
    /**
     * How many passes after the body is drawn its identity leaves the player list: about
     * two seconds, the time a client takes to fetch the skin it keeps on the body.
     */
    static final int UNLIST_AFTER_PASSES = 8;

    private static final class Viewer {
        final Player player;
        final World world;
        volatile boolean drawn;
        /** Passes since the body was drawn, until the identity leaves the player list. */
        int passesDrawn;
        boolean unlisted;
        float yaw;
        float pitch;
        /** Whether they were inside the greeting range on the last pass. */
        boolean inGreetRange;
        long lastClick = Long.MIN_VALUE / 2;
        /** Where the body stood on the last pass that saw them, and that pass's number. */
        Location body;
        int stamp;

        Viewer(Player player) {
            this.player = player;
            this.world = player.getWorld();
        }
    }

    PlacedNpcImpl(String id, Plugin owner, int entityId, NpcSpec spec, Location location) {
        this.id = id;
        this.owner = owner;
        this.entityId = entityId;
        this.name = "npc_" + Integer.toHexString(entityId);
        this.spec = spec;
        this.location = location.clone();
    }

    // ------------------------------------------------------------------
    // API
    // ------------------------------------------------------------------

    @Override
    public @NotNull String id() {
        return id;
    }

    @Override
    public @NotNull Location location() {
        return location.clone();
    }

    /** The world it stands in, without copying the location. */
    World world() {
        return location.getWorld();
    }

    @Override
    public @NotNull NpcSpec spec() {
        return spec;
    }

    @Override
    public void onClick(@Nullable BiConsumer<Player, Click> handler) {
        this.handler = handler;
    }

    @Override
    public void glow(@NotNull Player viewer, int rgb) {
        setGlow(viewer, rgb < 0 ? -1 : rgb & 0xFFFFFF);
    }

    @Override
    public void resetGlow(@NotNull Player viewer) {
        setGlow(viewer, null);
    }

    @Override
    public void keepInSight(@NotNull Player viewer, boolean on) {
        net.exylia.lib.packet.Visibility visibility = net.exylia.lib.packet.Packets.of(owner).visibility();
        visibility.spare(viewer, entityId, on);
        if (seatId >= 0) visibility.spare(viewer, seatId, on);
    }

    private synchronized void setGlow(Player player, @Nullable Integer rgb) {
        UUID uuid = player.getUniqueId();
        Integer before = rgb == null ? glows.remove(uuid) : glows.put(uuid, rgb);
        if (Objects.equals(before, rgb) || removed) {
            return;
        }
        Viewer viewer = viewers.get(uuid);
        if (viewer == null) {
            // Not on their screen yet: the next spawn carries it.
            return;
        }
        sink().glow(player, entityId, name, seenBy(uuid, spec).glow(), hidden.contains(uuid));
    }

    /** The spec as one viewer sees it: with their own outline, when they have one. */
    private NpcSpec seenBy(UUID viewer, NpcSpec current) {
        Integer own = glows.get(viewer);
        return own == null || own == current.glow() ? current : current.toBuilder().glow(own).build();
    }

    @Override
    public synchronized void visibleIf(@Nullable Predicate<Player> filter) {
        this.filter = filter;
        for (Viewer viewer : List.copyOf(viewers.values())) {
            if (!canSee(viewer.player, Viewpoints.of(viewer.player), location, spec)) {
                despawn(viewer.player);
            }
        }
    }

    @Override
    public synchronized void moveTo(@NotNull Location to) {
        cut();
        Location from = location;
        location = to.clone();
        if (removed) {
            return;
        }
        if (from.getWorld() != to.getWorld()) {
            despawnAll();
            return;
        }
        for (Viewer viewer : viewers.values()) {
            if (viewer.drawn) {
                if (spec.sitting()) {
                    sink().teleport(viewer.player, seatId, location);
                }
                sink().teleport(viewer.player, entityId, location);
                viewer.yaw = to.getYaw();
                viewer.pitch = to.getPitch();
            }
        }
    }

    @Override
    public synchronized void update(@NotNull NpcSpec next) {
        cut();
        NpcSpec before = spec;
        spec = Objects.requireNonNull(next, "spec");
        if (removed) {
            return;
        }
        if (!before.animations().equals(next.animations())) {
            nextIdle = 0L;
        }
        if (respawns(before, next)) {
            despawnAll();
            return;
        }
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            ItemStack was = before.equipment().get(slot);
            ItemStack now = next.equipment().get(slot);
            if (!Objects.equals(was, now)) {
                forDrawn(viewer -> sink().equip(viewer, entityId, slot, now));
            }
        }
        if (before.pose() != next.pose()) {
            forDrawn(viewer -> sink().pose(viewer, entityId, next.pose()));
        }
    }

    @Override
    public synchronized void swing() {
        forDrawn(viewer -> sink().swing(viewer, entityId));
    }

    @Override
    public synchronized void hurt() {
        forDrawn(viewer -> sink().hurt(viewer, entityId));
    }

    @Override
    public void play(@NotNull NpcAnimation animation) {
        schedule(animation, null);
    }

    @Override
    public void play(@NotNull NpcAnimation animation, @NotNull Player viewer) {
        schedule(animation, viewer.getUniqueId());
    }

    @Override
    public boolean perform(@NotNull NpcPerformance performance) {
        return start(performance, null, false, 0.0) != null;
    }

    @Override
    public boolean perform(@NotNull NpcPerformance performance, @NotNull Player viewer) {
        return start(performance, viewer, false, 0.0) != null;
    }

    @Override
    public synchronized boolean isPerforming() {
        return act != null;
    }

    @Override
    public boolean stopPerformance() {
        NpcStage.Act which;
        synchronized (this) {
            which = act;
            if (which == null) {
                return false;
            }
        }
        end(which, SETTLE_MILLIS);
        return true;
    }

    @Override
    public void pause() {
        boolean idling;
        synchronized (this) {
            paused = true;
            if (pendingIdle != null) {
                pendingIdle.cancel();
                pendingIdle = null;
            }
            idling = act != null && actIdle;
        }
        if (idling) {
            stopPerformance();
        }
    }

    @Override
    public void resume() {
        paused = false;
    }

    @Override
    public boolean isPaused() {
        return paused;
    }

    /**
     * Hides the NPC from whoever is in range and puts a body in its place, unless one
     * is playing already; a continuous idle playing is replaced rather than waited for.
     *
     * @param idle  whether this is the continuous idle
     * @param tempo the tempo to play at, or {@code 0} to roll one
     * @return the act, or {@code null} when it did not start
     */
    @Nullable NpcStage.Act start(NpcPerformance asked, @Nullable Player only, boolean idle, double tempo) {
        if (removed) {
            return null;
        }
        NpcPerformance performance = PlacedRuntime.resolve(owner.getName(), asked);
        if (performance == null || performance.isEmpty()) {
            return null;
        }
        synchronized (this) {
            NpcSpec current = spec;
            Location at = location;
            if (removed || act != null && (!actIdle || settling) || current.sitting()) {
                return null;
            }
            double range = current.animations().performRange();
            List<Viewer> audience = new ArrayList<>();
            for (Viewer viewer : viewers.values()) {
                if (viewer.drawn
                        && (only == null || viewer.player.getUniqueId().equals(only.getUniqueId()))
                        && viewer.player.getWorld() == at.getWorld()
                        && Viewpoints.of(viewer.player).distanceSquared(at) <= range * range) {
                    audience.add(viewer);
                }
            }
            if (audience.isEmpty()) {
                return null;
            }
            // The idle steps aside: its body goes and this one takes the same place.
            cut();
            // One body faces one way: the way this viewer sees the NPC facing, or the
            // way everybody does; with each viewer seeing it turned to themselves, the
            // way it stands when nobody is looking.
            float yaw = only != null || current.look() == NpcLook.NEAREST
                    ? audience.get(0).yaw : at.getYaw();
            Location stage = at.clone();
            stage.setYaw(yaw);
            stage.setPitch(0f);
            String[] skin = current.skin().isMirror() && only == null ? null
                    : PlacedRuntime.skinFor(current.skin(), only != null ? only : audience.get(0).player);
            List<Player> players = new ArrayList<>(audience.size());
            for (Viewer viewer : audience) {
                players.add(viewer.player);
            }
            NpcStage.Act started = PlacedRuntime.stage().start(owner, performance, stage, players, current,
                    skin == null ? null : skin[0], tempo);
            if (started == null) {
                return null;
            }
            act = started;
            actIdle = idle;
            actStarted = PlacedRuntime.now();
            for (Viewer viewer : audience) {
                hidden.add(viewer.player.getUniqueId());
                sink().hide(viewer.player, entityId, current, true);
                // Turned now, while it cannot be seen, so it comes back facing the way
                // the body stands.
                if (Math.abs(wrap(yaw - viewer.yaw)) > TURN_EPSILON) {
                    viewer.yaw = yaw;
                    sink().look(viewer.player, entityId, yaw, viewer.pitch);
                }
            }
            long stands = started.standsAtMillis();
            boolean loops = stands < 0L;
            if (loops && idle) {
                // A continuous idle has no limit: nobody near, a pause or another
                // performance is what ends it.
                return started;
            }
            long endsAt = loops ? performance.loopLimit().toMillis() : stands;
            // A tick past the last pose: putting the NPC back on that exact moment
            // swaps them a frame early.
            ending = PlacedRuntime.scheduler().runAsyncLater(endsAt / 50L + 1L,
                    () -> end(started, loops ? SETTLE_MILLIS : 0L));
            return started;
        }
    }

    /** Ends a performance that ran its course: the NPC back first, then the body gone. */
    private void end(NpcStage.Act which, long settleMillis) {
        synchronized (this) {
            if (act != which || settling) {
                return;
            }
            if (ending != null) {
                ending.cancel();
                ending = null;
            }
            // Standing back up is nothing to replace: what comes next waits for it.
            settling = settleMillis > 0L;
        }
        if (settleMillis > 0L) {
            which.stop(settleMillis);
            PlacedRuntime.scheduler().runAsyncLater(settleMillis / 50L + 1L, () -> reveal(which));
        } else {
            reveal(which);
            which.stop(0L);
        }
    }

    /** Shows the NPC again to whoever it was hidden from, if that act is still the one. */
    private synchronized void reveal(NpcStage.Act which) {
        if (act != which) {
            return;
        }
        act = null;
        actIdle = false;
        settling = false;
        ending = null;
        showHidden();
    }

    /** Ends whatever is playing now, at once; nothing is left on anybody's screen. */
    private synchronized void cut() {
        NpcStage.Act was = act;
        if (was == null) {
            return;
        }
        act = null;
        actIdle = false;
        settling = false;
        if (ending != null) {
            ending.cancel();
            ending = null;
        }
        if (!removed) {
            showHidden();
        }
        hidden.clear();
        was.stop(0L);
    }

    private void showHidden() {
        NpcSpec current = spec;
        for (UUID uuid : hidden) {
            Viewer viewer = viewers.get(uuid);
            if (viewer != null && viewer.drawn) {
                sink().hide(viewer.player, entityId, seenBy(uuid, current), false);
            }
        }
        hidden.clear();
    }

    /** Plays one trigger: its performance, or its vanilla moves. */
    private void fire(Trigger trigger, @Nullable Player only) {
        if (trigger.performance() != null) {
            if (only == null) {
                perform(trigger.performance());
            } else {
                perform(trigger.performance(), only);
            }
        } else if (only == null) {
            play(trigger.moves());
        } else {
            play(trigger.moves(), only);
        }
    }

    /** Sends each move at its moment: the first ones now, the rest from the scheduler. */
    private void schedule(NpcAnimation animation, @Nullable UUID only) {
        if (removed || animation.isEmpty()) {
            return;
        }
        for (NpcAnimation.Step step : animation.steps()) {
            long ticks = step.atMillis() / 50L;
            if (ticks == 0L) {
                perform(step.move(), only);
            } else {
                PlacedRuntime.scheduler().runAsyncLater(ticks, () -> perform(step.move(), only));
            }
        }
    }

    /** One move, for every drawn viewer or only one. */
    private synchronized void perform(NpcAnimation.Move move, @Nullable UUID only) {
        if (removed) {
            return;
        }
        if (only != null) {
            Viewer viewer = viewers.get(only);
            if (viewer != null && viewer.drawn) {
                perform(move, viewer.player);
            }
            return;
        }
        for (Viewer viewer : viewers.values()) {
            if (viewer.drawn) {
                perform(move, viewer.player);
            }
        }
    }

    private void perform(NpcAnimation.Move move, Player player) {
        switch (move) {
            case SWING -> sink().swing(player, entityId);
            case SWING_OFFHAND -> sink().swingOffhand(player, entityId);
            case HURT -> sink().hurt(player, entityId);
            case CROUCH -> sink().pose(player, entityId, NpcPose.SNEAKING);
            case STAND -> sink().pose(player, entityId, spec.pose());
        }
    }

    @Override
    public boolean isViewing(@NotNull Player player) {
        Viewer viewer = viewers.get(player.getUniqueId());
        return viewer != null && viewer.drawn;
    }

    @Override
    public int viewerCount() {
        int count = 0;
        for (Viewer viewer : viewers.values()) {
            if (viewer.drawn) {
                count++;
            }
        }
        return count;
    }

    @Override
    public void remove() {
        PlacedRuntime.remove(this);
    }

    @Override
    public boolean removed() {
        return removed;
    }

    // ------------------------------------------------------------------
    // Engine, driven by PlacedRuntime
    // ------------------------------------------------------------------

    int entityId() {
        return entityId;
    }

    Plugin owner() {
        return owner;
    }

    /** Whether a change of spec only reaches a viewer through a new spawn. */
    static boolean respawns(NpcSpec before, NpcSpec after) {
        return !before.skin().equals(after.skin())
                || before.scale() != after.scale()
                || before.glow() != after.glow()
                || before.sitting() != after.sitting();
    }

    /** Whether a player should have it on screen, seeing from {@code from} (a camera, or their body). */
    private boolean canSee(Player player, Location from, Location at, NpcSpec spec) {
        if (removed || !player.isOnline() || player.getWorld() != at.getWorld()) {
            return false;
        }
        // An open screen covers the view; a statue's glow outline would still draw through it.
        if (net.exylia.lib.screen.internal.ScreenRuntime.isOpen(player.getUniqueId())) {
            return false;
        }
        double range = spec.viewDistance();
        // From where they see: a camera filming this NPC draws it for them. Distance first: the
        // consumer's filter may read permissions or placeholders, and most players are out of range.
        if (from.distanceSquared(at) > range * range) {
            return false;
        }
        Predicate<Player> current = filter;
        return current == null || current.test(player);
    }

    /**
     * One visibility pass: announce to who came in range, draw for who was announced to
     * on the previous pass, take it back from who left, and turn the head.
     *
     * <p>The body is drawn a pass after the identity on purpose: a client that has not
     * processed the player entry yet when the spawn arrives draws nothing at all.
     */
    synchronized void pass(PlacedRuntime.Audience audience) {
        if (removed) {
            return;
        }
        NpcSpec current = spec;
        Location at = location;
        int stamp = ++passes;
        List<Player> players = audience.players();
        for (int i = 0; i < players.size(); i++) {
            Player player = players.get(i);
            UUID uuid = player.getUniqueId();
            Viewer viewer = viewers.get(uuid);
            if (viewer != null && viewer.world != player.getWorld()) {
                // The client dropped every entity when it changed worlds.
                despawn(player);
                viewer = null;
            }
            boolean should = canSee(player, audience.from()[i], at, current);
            if (should && viewer == null) {
                announce(player, current);
            } else if (should && !viewer.drawn) {
                draw(viewer, current, at);
            } else if (should && !viewer.unlisted && ++viewer.passesDrawn >= UNLIST_AFTER_PASSES) {
                viewer.unlisted = true;
                sink().unlist(player, profile);
            } else if (!should && viewer != null) {
                despawn(player);
            }
            Viewer now = viewers.get(uuid);
            if (now != null) {
                now.stamp = stamp;
                now.body = audience.body()[i];
            }
        }
        // Not among this world's players: gone to another world (taken back), or left without the quit
        // reaching us (nothing to send).
        for (Viewer viewer : viewers.values()) {
            if (viewer.stamp == stamp) continue;
            if (viewer.player.isOnline()) {
                despawn(viewer.player);
            } else {
                viewers.remove(viewer.player.getUniqueId(), viewer);
            }
        }
        Triggers animations = triggers(current);
        turn(current, at, animations);
        idle(current, animations);
    }

    /** Plays the idle animation when its time comes round, if anybody is there to see it. */
    private void idle(NpcSpec current, Triggers animations) {
        if (current.animations().idleContinuous() && animations.idle.performance() != null) {
            continuous(current, animations.idle.performance());
            return;
        }
        long every = current.animations().idleEvery().toMillis();
        if (animations.idle.isEmpty() || every <= 0L) {
            return;
        }
        long now = PlacedRuntime.now();
        if (nextIdle == 0L) {
            nextIdle = now + every;
        } else if (now >= nextIdle) {
            nextIdle = now + every;
            if (viewerCount() > 0 && !paused) {
                fire(animations.idle, null);
            }
        }
    }

    /**
     * Keeps a continuous idle going while anybody is within the perform range: starts it
     * (on its group's beat), ends it when nobody is left, and gives it again to everybody
     * at the end of a cycle when somebody new walks up, since a body's audience is fixed
     * when it starts. Waits while another performance plays. Called under the lock.
     */
    private void continuous(NpcSpec current, NpcPerformance idle) {
        boolean anybody = false;
        boolean newcomer = false;
        Location at = location;
        double range = current.animations().performRange();
        for (Viewer viewer : viewers.values()) {
            if (viewer.drawn && viewer.player.getWorld() == at.getWorld()
                    && Viewpoints.of(viewer.player).distanceSquared(at) <= range * range) {
                anybody = true;
                newcomer |= !hidden.contains(viewer.player.getUniqueId());
            }
        }
        NpcStage.Act playing = act;
        if (playing != null) {
            if (!actIdle || settling) {
                return;
            }
            if (paused || !anybody || current.sitting()) {
                end(playing, SETTLE_MILLIS);
            } else if (newcomer && pendingIdle == null) {
                long cycle = playing.cycleMillis();
                long into = cycle > 0L ? (PlacedRuntime.now() - actStarted) % cycle : 0L;
                startIdleIn(into == 0L ? 0L : cycle - into, playing);
            }
            return;
        }
        if (paused || !anybody || pendingIdle != null || current.sitting()) {
            return;
        }
        String group = current.animations().idleGroup();
        PlacedRuntime.Beat beat = group.isEmpty() ? null : PlacedRuntime.beat(owner.getName(), group);
        startIdleIn(beat == null ? 0L : beat.untilNext(PlacedRuntime.now()), null);
    }

    /** Starts the continuous idle after {@code millis}, if {@link #act} is still {@code replacing}. */
    private void startIdleIn(long millis, @Nullable NpcStage.Act replacing) {
        long ticks = Math.round(millis / 50.0);
        if (ticks <= 0L) {
            startIdle();
            return;
        }
        pendingIdle = PlacedRuntime.scheduler().runAsyncLater(ticks, () -> {
            synchronized (this) {
                pendingIdle = null;
                if (act == replacing) {
                    startIdle();
                }
            }
        });
    }

    /** Starts the continuous idle now, on its group's clock, and starts that clock if it is the first. */
    private synchronized void startIdle() {
        NpcSpec current = spec;
        Trigger idle = triggers(current).idle;
        if (paused || removed || !current.animations().idleContinuous() || idle.performance() == null) {
            return;
        }
        String group = current.animations().idleGroup();
        PlacedRuntime.Beat beat = group.isEmpty() ? null : PlacedRuntime.beat(owner.getName(), group);
        NpcStage.Act started = start(idle.performance(), null, true, beat == null ? 0.0 : beat.tempo());
        if (started != null && beat == null && !group.isEmpty()) {
            PlacedRuntime.beat(owner.getName(), group,
                    new PlacedRuntime.Beat(actStarted, started.tempo(), started.cycleMillis()));
        }
    }

    /** Greets a viewer who just came within range, unless they were greeted too recently. */
    private void greet(Viewer viewer, NpcSpec current, Triggers animations) {
        long now = PlacedRuntime.now();
        long cooldown = current.animations().greetCooldown().toMillis();
        UUID uuid = viewer.player.getUniqueId();
        Long last = greeted.get(uuid);
        if (last != null && now - last < cooldown) {
            return;
        }
        greeted.put(uuid, now);
        fire(animations.greet, viewer.player);
    }

    /** The spec's animations parsed, reusing the last parse while the spec keeps them. */
    private Triggers triggers(NpcSpec current) {
        NpcAnimations source = current.animations();
        Triggers known = triggers;
        if (known == null || known.source != source) {
            known = Triggers.of(source);
            triggers = known;
        }
        return known;
    }

    /** {@link NpcAnimations} with every animation already read. */
    private record Triggers(NpcAnimations source, Trigger left, Trigger right,
                            Trigger idle, Trigger greet) {

        static Triggers of(NpcAnimations source) {
            return new Triggers(source, Trigger.of(source.leftClick()), Trigger.of(source.rightClick()),
                    Trigger.of(source.idle()), Trigger.of(source.greet()));
        }
    }

    /** One trigger's value: vanilla moves, or a performance when it has a colon. */
    private record Trigger(NpcAnimation moves, @Nullable NpcPerformance performance) {

        private static final NpcAnimation NO_MOVES = NpcAnimation.parse("");

        static Trigger of(String value) {
            return NpcPerformance.isPerformance(value)
                    ? new Trigger(NO_MOVES, NpcPerformance.parse(value))
                    : new Trigger(NpcAnimation.parse(value), null);
        }

        boolean isEmpty() {
            return performance == null ? moves.isEmpty() : performance.isEmpty();
        }
    }

    private void announce(Player player, NpcSpec current) {
        viewers.put(player.getUniqueId(), new Viewer(player));
        sink().announce(player, profile, name, PlacedRuntime.skinFor(current.skin(), player),
                seenBy(player.getUniqueId(), current).glow());
    }

    private void draw(Viewer viewer, NpcSpec current, Location at) {
        viewer.drawn = true;
        viewer.yaw = at.getYaw();
        viewer.pitch = at.getPitch();
        sink().draw(viewer.player, entityId, profile, name, seenBy(viewer.player.getUniqueId(), current),
                at, at.getYaw(), at.getPitch());
        if (current.sitting()) {
            if (seatId < 0) {
                seatId = PlacedRuntime.newEntityId();
            }
            sink().seat(viewer.player, seatId, entityId, at);
        }
    }

    /**
     * Turns the head for every viewer whose target angle moved enough to see, easing it
     * home when nobody is in range, and greets whoever just came close.
     */
    private void turn(NpcSpec current, Location at, Triggers animations) {
        NpcLook look = current.look();
        double rangeSquared = current.lookRange() * current.lookRange();
        Viewer nearest = null;
        if (look == NpcLook.NEAREST) {
            double best = rangeSquared;
            for (Viewer viewer : viewers.values()) {
                double distance = viewer.body.distanceSquared(at);
                if (viewer.drawn && distance <= best) {
                    best = distance;
                    nearest = viewer;
                }
            }
        }
        boolean greets = !animations.greet.isEmpty() && current.animations().greetRange() > 0;
        double greetSquared = current.animations().greetRange() * current.animations().greetRange();
        for (Viewer viewer : viewers.values()) {
            if (!viewer.drawn) {
                continue;
            }
            double distance = look == NpcLook.EACH_VIEWER || greets
                    ? viewer.body.distanceSquared(at) : 0.0;
            if (greets) {
                boolean inside = distance <= greetSquared;
                if (inside && !viewer.inGreetRange && !paused) {
                    greet(viewer, current, animations);
                }
                viewer.inGreetRange = inside;
            }
            if (paused || hidden.contains(viewer.player.getUniqueId())) {
                // The body stands where it stood; the NPC comes back facing the same way.
                // A paused NPC keeps its head where it is.
                continue;
            }
            Viewer target = switch (look) {
                case FIXED -> null;
                case NEAREST -> nearest;
                case EACH_VIEWER -> distance <= rangeSquared ? viewer : null;
            };
            float yaw;
            float pitch;
            if (target != null) {
                float[] angles = angles(at, EYE_HEIGHT * current.scale(), target.body);
                yaw = angles[0];
                pitch = angles[1];
            } else {
                yaw = viewer.yaw + Math.clamp(wrap(at.getYaw() - viewer.yaw), -RETURN_STEP, RETURN_STEP);
                pitch = viewer.pitch + Math.clamp(at.getPitch() - viewer.pitch, -RETURN_STEP, RETURN_STEP);
            }
            if (Math.abs(wrap(yaw - viewer.yaw)) > TURN_EPSILON
                    || Math.abs(pitch - viewer.pitch) > TURN_EPSILON) {
                viewer.yaw = yaw;
                viewer.pitch = pitch;
                sink().look(viewer.player, entityId, yaw, pitch);
            }
        }
    }

    /**
     * The yaw and pitch that point eyes at {@code from} towards a player's eyes at
     * {@code target}, in Minecraft's degrees.
     */
    static float[] angles(Location from, double eyeHeight, Location target) {
        double dx = target.getX() - from.getX();
        double dy = (target.getY() + EYE_HEIGHT) - (from.getY() + eyeHeight);
        double dz = target.getZ() - from.getZ();
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
        return new float[] {yaw, pitch};
    }

    /** An angle folded into -180..180. */
    private static float wrap(float degrees) {
        float folded = degrees % 360f;
        if (folded >= 180f) {
            folded -= 360f;
        } else if (folded < -180f) {
            folded += 360f;
        }
        return folded;
    }

    /** A viewer clicked the body. Arrives on the network thread. */
    void clicked(Player player, boolean attack, long now) {
        if (removed) {
            return;
        }
        Viewer viewer = viewers.get(player.getUniqueId());
        if (viewer == null || !viewer.drawn) {
            return;
        }
        synchronized (viewer) {
            if (now - viewer.lastClick < CLICK_GAP_MS) {
                return;
            }
            viewer.lastClick = now;
        }
        Triggers animations = triggers(spec);
        Trigger trigger = attack ? animations.left : animations.right;
        if (paused) {
            // Nothing on its own; the handler and the event below still run.
        } else if (trigger.performance() != null) {
            // Off the network thread: the first play of a performance reads its files.
            PlacedRuntime.scheduler().runAsync(() -> fire(trigger, null));
        } else {
            fire(trigger, null);
        }
        BiConsumer<Player, Click> current = handler;
        Click click = Click.of(attack, player.isSneaking());
        Tasks.of(owner).runAtEntity(player, () -> {
            // Every click, handler or not: another plugin may be counting them.
            Bukkit.getPluginManager().callEvent(new PlacedNpcClickEvent(player, this, owner, click));
            if (current != null) {
                current.accept(player, click);
            }
        });
    }

    /** Takes it off one player's screen. */
    synchronized void despawn(Player player) {
        hidden.remove(player.getUniqueId());
        if (viewers.remove(player.getUniqueId()) != null) {
            if (seatId >= 0) {
                sink().unseat(player, seatId);
            }
            sink().destroy(player, entityId, profile, name);
        }
    }

    /** Takes it off every screen; the next pass sends it again to whoever should see it. */
    synchronized void despawnAll() {
        for (Viewer viewer : List.copyOf(viewers.values())) {
            despawn(viewer.player);
        }
    }

    /** Gives every viewer the NPC again, for a skin that just arrived. */
    synchronized void reskin(String account) {
        NpcSkin skin = spec.skin();
        if (skin.playerName() != null && skin.playerName().equalsIgnoreCase(account)) {
            despawnAll();
        }
    }

    /** Forgets a player who left, without sending them anything. */
    void forget(UUID player) {
        viewers.remove(player);
        glows.remove(player);
        greeted.remove(player);
    }

    /** Stops it for good; the caller has taken it off every screen. */
    void markRemoved() {
        removed = true;
        synchronized (this) {
            if (pendingIdle != null) {
                pendingIdle.cancel();
                pendingIdle = null;
            }
        }
        cut();
    }

    private void forDrawn(java.util.function.Consumer<Player> action) {
        for (Viewer viewer : viewers.values()) {
            if (viewer.drawn) {
                action.accept(viewer.player);
            }
        }
    }

    private static PlacedSink sink() {
        return PlacedRuntime.sink();
    }
}
