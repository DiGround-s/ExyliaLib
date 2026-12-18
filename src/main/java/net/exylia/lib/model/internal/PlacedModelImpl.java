package net.exylia.lib.model.internal;

import net.exylia.lib.effect.Effects;
import net.exylia.lib.model.Model;
import net.exylia.lib.model.ModelBody;
import net.exylia.lib.model.ModelInstance;
import net.exylia.lib.model.ModelOptions;
import net.exylia.lib.model.ModelReactions;
import net.exylia.lib.model.PlacedModel;
import net.exylia.lib.model.PluginModels;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import java.util.logging.Level;

/**
 * A placed model: one copy per viewer, each driven on its viewer's thread by {@link PlacedModelRuntime}.
 *
 * <p>The shared fields are volatile and only ever replaced whole; a copy's own fields are read and
 * written on its viewer's thread, apart from {@code instance}, which {@link #play} reads from anywhere.
 */
@ApiStatus.Internal
final class PlacedModelImpl implements PlacedModel {

    /** Blocks past the view range before a drawn copy is taken away, so its edge does not flicker. */
    private static final double LEAVE_MARGIN = 4.0;
    /** One click shows up as a swing and a click on the model's box: count it once. */
    private static final long CLICK_DEDUP_MILLIS = 250L;
    /** The smallest hover box, so a tiny model can still be looked at. */
    private static final double MIN_BOX = 0.6;

    /** What a viewer sees of it. */
    private static final class Copy {
        volatile ModelInstance instance;
        int generation;
        Location at;
        boolean hovered;
        boolean near;
        long nextGreet;
        int glowShown = -1;
        long lastClick;
    }

    private final String owner;
    private final PluginModels models;
    private final String id;
    private final Map<UUID, Copy> copies = new ConcurrentHashMap<>();

    private volatile String model;
    private volatile ModelOptions options;
    private volatile Location location;
    private volatile ModelReactions reactions;
    private volatile int glow = -1;
    private volatile @Nullable Predicate<Player> filter;
    private volatile @Nullable BiConsumer<Player, Boolean> handler;
    private volatile boolean paused;
    private volatile boolean removed;
    /** Bumped when the model or its options change: every copy is drawn again. */
    private volatile int generation;
    /** The generation whose model could not be drawn, so the failure is said once. */
    private volatile int failed = -1;

    PlacedModelImpl(String owner, PluginModels models, String id, String model, Location at, ModelOptions options,
                    ModelReactions reactions) {
        this.owner = owner;
        this.models = models;
        this.id = id;
        this.model = model;
        this.location = at.clone();
        this.options = options;
        this.reactions = reactions;
    }

    String owner() {
        return owner;
    }

    // ------------------------------------------------------------------
    // API
    // ------------------------------------------------------------------

    @Override
    public @NotNull String id() {
        return id;
    }

    @Override
    public @NotNull String model() {
        return model;
    }

    @Override
    public @NotNull Location location() {
        return location.clone();
    }

    @Override
    public void moveTo(@NotNull Location to) {
        location = to.clone();
    }

    @Override
    public synchronized void update(@NotNull String model, @NotNull ModelOptions options) {
        if (model.equals(this.model) && options.equals(this.options)) {
            return;
        }
        this.model = model;
        this.options = options;
        generation++;
    }

    @Override
    public void reactions(@NotNull ModelReactions reactions) {
        this.reactions = reactions;
    }

    @Override
    public @NotNull ModelReactions reactions() {
        return reactions;
    }

    @Override
    public void glow(int rgb) {
        glow = rgb < 0 ? -1 : rgb & 0xFFFFFF;
    }

    @Override
    public void visibleIf(@Nullable Predicate<Player> filter) {
        this.filter = filter;
    }

    @Override
    public void onClick(@Nullable BiConsumer<Player, Boolean> handler) {
        this.handler = handler;
    }

    @Override
    public boolean play(@NotNull String animation) {
        boolean shown = false;
        for (Copy copy : copies.values()) {
            ModelInstance instance = copy.instance;
            if (instance != null && instance.play(animation)) {
                shown = true;
            }
        }
        return shown;
    }

    @Override
    public boolean play(@NotNull String animation, @NotNull Player viewer) {
        Copy copy = copies.get(viewer.getUniqueId());
        ModelInstance instance = copy == null ? null : copy.instance;
        return instance != null && instance.play(animation);
    }

    @Override
    public void paused(boolean paused) {
        this.paused = paused;
    }

    @Override
    public boolean isPaused() {
        return paused;
    }

    @Override
    public boolean isHovered(@NotNull Player viewer) {
        Copy copy = copies.get(viewer.getUniqueId());
        return copy != null && copy.hovered;
    }

    @Override
    public int viewerCount() {
        return copies.size();
    }

    @Override
    public boolean removed() {
        return removed;
    }

    @Override
    public void remove() {
        if (removed) {
            return;
        }
        removed = true;
        PlacedModelRuntime.forget(this);
        for (UUID viewer : copies.keySet()) {
            forget(viewer);
        }
    }

    // ------------------------------------------------------------------
    // Engine: every method below runs on the viewer's thread
    // ------------------------------------------------------------------

    /** Takes one viewer's copy away. Safe from any thread. */
    void forget(UUID viewer) {
        Copy copy = copies.remove(viewer);
        ModelInstance instance = copy == null ? null : copy.instance;
        if (instance != null) {
            instance.remove();
        }
    }

    /**
     * Draws, moves or takes away the viewer's copy, greets them, and says where their look ray
     * meets its hover box.
     *
     * @return the distance to the box along the ray, or {@link Aim#MISS}
     */
    double see(Player viewer, Location feet, Location eye, Vector direction, long now) {
        UUID uuid = viewer.getUniqueId();
        Copy copy = copies.get(uuid);
        Location at = location;
        ModelOptions opts = options;
        int current = generation;
        double distance = at.getWorld() == feet.getWorld() ? at.distance(feet) : Double.POSITIVE_INFINITY;
        Predicate<Player> shownTo = filter;
        boolean visible = !removed && distance <= opts.viewRange() + (copy == null ? 0.0 : LEAVE_MARGIN)
                && (shownTo == null || shownTo.test(viewer));
        if (copy != null && (!visible || copy.generation != current || !copy.instance.isActive())) {
            forget(uuid);
            copy = null;
        }
        if (!visible) {
            return Aim.MISS;
        }
        if (copy == null) {
            copy = open(viewer, at, opts, current);
            if (copy == null) {
                return Aim.MISS;
            }
        } else if (!copy.at.equals(at)) {
            ModelBody body = copy.instance.body();
            if (body != null) {
                body.teleport(at);
            }
            copy.at = at;
        }
        ModelReactions settings = reactions;
        greet(copy, distance, now, settings);
        showGlow(copy, settings);
        if (paused || !settings.hovers()) {
            return Aim.MISS;
        }
        Model drawn = copy.instance.model();
        double size = opts.scale() * (copy.hovered ? settings.hoverScale() : 1.0);
        double hit = Aim.distance(eye.getX(), eye.getY(), eye.getZ(), direction.getX(), direction.getY(),
                direction.getZ(), at.getX(), at.getY(), at.getZ(), Math.max(MIN_BOX, drawn.width()) * size,
                Math.max(MIN_BOX, drawn.height()) * size);
        return hit != Aim.MISS && hit <= settings.hoverRange() ? hit : Aim.MISS;
    }

    /** The viewer starts or stops looking at it. */
    void hover(Player viewer, boolean aimed) {
        Copy copy = copies.get(viewer.getUniqueId());
        if (copy == null) {
            return;
        }
        ModelReactions now = reactions;
        boolean on = aimed && !paused && now.hovers();
        if (copy.hovered == on) {
            return;
        }
        copy.hovered = on;
        copy.instance.resize(on ? now.hoverScale() : 1.0);
        showGlow(copy, now);
        if (on) {
            if (!now.hoverAnimation().isEmpty()) {
                copy.instance.play(now.hoverAnimation());
            }
            sound(viewer, now.hoverSound());
        }
    }

    /** A click on the model's box, or a swing while looking at it. */
    void clicked(Player viewer, boolean left) {
        Copy copy = copies.get(viewer.getUniqueId());
        long now = System.currentTimeMillis();
        if (copy != null) {
            if (now - copy.lastClick < CLICK_DEDUP_MILLIS) {
                return;
            }
            copy.lastClick = now;
            ModelReactions settings = reactions;
            if (!paused) {
                if (!settings.clickAnimation().isEmpty()) {
                    copy.instance.play(settings.clickAnimation());
                }
                sound(viewer, settings.clickSound());
            }
        }
        BiConsumer<Player, Boolean> listener = handler;
        if (listener == null) {
            return;
        }
        try {
            listener.accept(viewer, left);
        } catch (RuntimeException failure) {
            ModelRuntime.logger().log(Level.WARNING, "A placed model's click handler failed (" + owner + ":" + id + ").",
                    failure);
        }
    }

    private @Nullable Copy open(Player viewer, Location at, ModelOptions opts, int current) {
        UUID uuid = viewer.getUniqueId();
        ModelOptions own = opts.withViewRange(opts.viewRange() + LEAVE_MARGIN * 2).withNametag(false)
                .withAudience(other -> other.getUniqueId().equals(uuid));
        ModelInstance instance = models.spawn(viewer, at, model, own);
        if (instance == null) {
            if (failed != current) {
                failed = current;
                ModelRuntime.logger().warning("Placed model " + owner + ":" + id + " cannot be drawn: no model \""
                        + model + "\" in plugins/" + owner + "/models, or the server cannot draw models.");
            }
            return null;
        }
        ModelBody body = instance.body();
        if (body != null) {
            body.pinned(true);
            body.onClick((clicker, left) -> clicked(clicker, left));
        }
        Copy copy = new Copy();
        copy.instance = instance;
        copy.generation = current;
        copy.at = at;
        Copy before = copies.put(uuid, copy);
        if (before != null && before.instance != null) {
            before.instance.remove();
        }
        if (removed) {
            forget(uuid);
            return null;
        }
        return copy;
    }

    private void greet(Copy copy, double distance, long now, ModelReactions settings) {
        if (settings.greetRange() <= 0.0) {
            copy.near = false;
            return;
        }
        boolean inside = distance <= settings.greetRange();
        if (inside && !copy.near && !copy.hovered && !paused && now >= copy.nextGreet
                && !settings.greetAnimation().isEmpty()) {
            copy.nextGreet = now + settings.greetCooldown().toMillis();
            copy.instance.play(settings.greetAnimation());
        }
        copy.near = inside;
    }

    private void showGlow(Copy copy, ModelReactions settings) {
        int wanted = copy.hovered && settings.hoverGlow() >= 0 ? settings.hoverGlow() : glow;
        if (wanted != copy.glowShown) {
            copy.glowShown = wanted;
            copy.instance.glow(wanted);
        }
    }

    private static void sound(Player viewer, String line) {
        if (!line.isEmpty()) {
            Effects.soundFrom(line).show(viewer);
        }
    }

    @Override
    public String toString() {
        return "PlacedModel[" + owner + ":" + id + " " + model + "]";
    }

}
