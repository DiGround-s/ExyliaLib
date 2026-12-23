package net.exylia.lib.model.internal;

import net.exylia.lib.client.Clients;
import net.exylia.lib.model.ModelOptions;
import net.exylia.lib.model.ModelReactions;
import net.exylia.lib.model.PlacedModel;
import net.exylia.lib.model.PluginModels;
import net.exylia.lib.task.TaskHandle;
import net.exylia.lib.task.Tasks;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Owns every placed model on the server: one pass every two ticks hops onto each Java player's
 * thread, draws or takes away their copies, greets them and works out which one they look at.
 */
@ApiStatus.Internal
public final class PlacedModelRuntime {

    /** Ten times a second: a hover answers before the player notices the wait. */
    private static final long PASS_PERIOD_TICKS = 2L;
    /** A box closer than this needs no wall check: nothing fits between the eye and it. */
    private static final double MIN_BLOCK_CHECK = 0.05;

    /** By owning plugin, then by id. */
    private static final Map<String, Map<String, PlacedModelImpl>> BY_OWNER = new ConcurrentHashMap<>();

    private static TaskHandle driver;
    private static Listener listener;
    private static Plugin runner;

    private PlacedModelRuntime() {
    }

    /** Places a model, replacing the plugin's model of the same id. */
    public static @NotNull PlacedModel place(@NotNull Plugin owner, @NotNull PluginModels models, @NotNull String id,
                                             @NotNull String model, @NotNull Location at,
                                             @NotNull ModelOptions options, @NotNull ModelReactions reactions) {
        if (at.getWorld() == null) {
            throw new IllegalArgumentException("A placed model needs a location with a world.");
        }
        PlacedModelImpl placed = new PlacedModelImpl(owner.getName(), models, id, model, at, options, reactions);
        PlacedModelImpl before = BY_OWNER.computeIfAbsent(owner.getName(), key -> new ConcurrentHashMap<>())
                .put(id, placed);
        if (before != null) {
            before.remove();
        }
        start(owner);
        return placed;
    }

    public static @NotNull Optional<PlacedModel> placed(@NotNull String owner, @NotNull String id) {
        Map<String, PlacedModelImpl> own = BY_OWNER.get(owner);
        return Optional.ofNullable(own == null ? null : own.get(id));
    }

    public static @NotNull Collection<PlacedModel> all(@NotNull String owner) {
        Map<String, PlacedModelImpl> own = BY_OWNER.get(owner);
        return own == null ? List.of() : List.copyOf(own.values());
    }

    /** Takes it out of the registry; {@link PlacedModelImpl#remove()} calls it. */
    static void forget(PlacedModelImpl placed) {
        Map<String, PlacedModelImpl> own = BY_OWNER.get(placed.owner());
        if (own != null) {
            own.remove(placed.id(), placed);
        }
    }

    /** Takes away every model one plugin placed. Called when it is disabled. */
    public static void release(@NotNull String owner) {
        Map<String, PlacedModelImpl> own = BY_OWNER.remove(owner);
        if (own != null) {
            List.copyOf(own.values()).forEach(PlacedModelImpl::remove);
        }
        synchronized (PlacedModelRuntime.class) {
            if (runner != null && runner.getName().equals(owner)) {
                stop();
            }
        }
    }

    /** Takes every placed model away, on shutdown. */
    public static void releaseAll() {
        for (String owner : List.copyOf(BY_OWNER.keySet())) {
            release(owner);
        }
        synchronized (PlacedModelRuntime.class) {
            stop();
        }
    }

    // ------------------------------------------------------------------
    // The pass
    // ------------------------------------------------------------------

    private static synchronized void start(Plugin owner) {
        if (driver != null) {
            return;
        }
        Plugin library = ModelRuntime.library();
        runner = library != null && library.isEnabled() ? library : owner;
        Plugin tasks = runner;
        driver = Tasks.of(tasks).runTimer(PASS_PERIOD_TICKS, PASS_PERIOD_TICKS, () -> pass(tasks));
        listener = new Listener() {
            @EventHandler(priority = EventPriority.MONITOR)
            public void onSwing(PlayerInteractEvent event) {
                if (event.getHand() != EquipmentSlot.HAND || event.getAction() == Action.PHYSICAL) {
                    return;
                }
                boolean left = event.getAction() == Action.LEFT_CLICK_AIR
                        || event.getAction() == Action.LEFT_CLICK_BLOCK;
                PlacedModelImpl aimed = hoveredBy(event.getPlayer());
                if (aimed != null) {
                    aimed.clicked(event.getPlayer(), left);
                }
            }

            @EventHandler(priority = EventPriority.MONITOR)
            public void onQuit(PlayerQuitEvent event) {
                for (PlacedModelImpl placed : every()) {
                    placed.forget(event.getPlayer().getUniqueId());
                }
            }
        };
        Bukkit.getPluginManager().registerEvents(listener, tasks);
    }

    private static void stop() {
        if (driver != null) {
            driver.cancel();
            driver = null;
        }
        if (listener != null) {
            HandlerList.unregisterAll(listener);
            listener = null;
        }
        runner = null;
    }

    private static List<PlacedModelImpl> every() {
        List<PlacedModelImpl> all = new ArrayList<>();
        BY_OWNER.values().forEach(own -> all.addAll(own.values()));
        return all;
    }

    private static @Nullable PlacedModelImpl hoveredBy(Player player) {
        for (PlacedModelImpl placed : every()) {
            if (placed.isHovered(player)) {
                return placed;
            }
        }
        return null;
    }

    /** Models already reported as failing, so each says it once. */
    private static final Map<PlacedModelImpl, Boolean> FAILED =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    private static void pass(Plugin tasks) {
        if (BY_OWNER.values().stream().allMatch(Map::isEmpty)) {
            return;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (!Clients.isBedrock(player)) {
                Tasks.of(tasks).runAtEntity(player, () -> update(player));
            }
        }
    }

    /** On the player's thread: every placed model as this player sees it. */
    private static void update(Player player) {
        if (!player.isOnline()) {
            return;
        }
        Location feet = player.getLocation();
        Location eye = player.getEyeLocation();
        Vector direction = eye.getDirection();
        long now = System.currentTimeMillis();
        List<PlacedModelImpl> all = every();
        PlacedModelImpl aimed = null;
        double closest = Double.POSITIVE_INFINITY;
        for (PlacedModelImpl placed : all) {
            double hit;
            try {
                hit = placed.see(player, feet, eye, direction, now);
            } catch (RuntimeException failure) {
                // One broken model must not hide every other one from the player.
                if (FAILED.put(placed, Boolean.TRUE) == null) {
                    Bukkit.getLogger().log(java.util.logging.Level.WARNING,
                            "[ExyliaLib] A placed model could not be shown", failure);
                }
                continue;
            }
            if (hit != Aim.MISS && hit < closest) {
                closest = hit;
                aimed = placed;
            }
        }
        if (aimed != null && closest > MIN_BLOCK_CHECK
                && eye.getWorld().rayTraceBlocks(eye, direction, closest, FluidCollisionMode.NEVER, true) != null) {
            aimed = null;
        }
        for (PlacedModelImpl placed : all) {
            placed.hover(player, placed == aimed);
        }
    }
}
