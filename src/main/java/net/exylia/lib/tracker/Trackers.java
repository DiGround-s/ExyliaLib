package net.exylia.lib.tracker;

import net.exylia.lib.internal.PerPlugin;
import net.exylia.lib.task.TaskHandle;
import net.exylia.lib.task.TaskScheduler;
import net.exylia.lib.task.Tasks;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.CompassMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * A compass that points at a player across dimensions: a manhunt tracker, a bounty compass, a UHC tracker scenario.
 *
 * <ul>
 *   <li>In a world whose sky the compass reads (the overworld and its copies), it points through the player's compass
 *       target: one small packet, no item change, so the needle turns smoothly.</li>
 *   <li>In the Nether and the End it is a lodestone compass, rewritten only when the target moved more than two
 *       blocks and only while it is held.</li>
 *   <li>When the target is in another world, it points where the target was last seen in the holder's world (the
 *       portal they took) and the reading says so.</li>
 * </ul>
 *
 * The compass cannot be dropped, stored or lost on death; give it back after a respawn with {@link Tracker#give}.
 * Left click cycles the candidates; with {@link Rule#CLICK} right click updates it.
 *
 * <pre>{@code
 * Tracker tracker = Trackers.of(plugin).namer(reading -> text("Tracking ▸ " + reading.targetName()));
 * tracker.track(hunter, () -> hunt.aliveRunners(), Trackers.Rule.LIVE);
 * tracker.give(hunter);
 * }</pre>
 *
 * <p>Positions are read on each target's own thread once a second and compasses updated on each holder's thread,
 * so it is safe on Folia.
 *
 * @since 1.757.0
 */
public final class Trackers {

    private static final PerPlugin<Tracker> TRACKERS = new PerPlugin<>(Tracker::new, Tracker::close);

    private Trackers() {
    }

    /** When the compass follows its target. */
    public enum Rule {
        /** Every second. */
        LIVE,
        /** Only when the holder right-clicks it. */
        CLICK,
        /** Every {@link Tracker#pulse(int)} seconds (30 by default). */
        PULSE
    }

    /** How far the target is, in words rather than blocks. */
    public enum Band {
        CLOSE, NEAR, FAR, VERY_FAR,
        /** In another world: the compass points where it was last seen here. */
        ELSEWHERE,
        /** No target, or never seen. */
        NONE
    }

    /**
     * What a holder's compass says now.
     *
     * @param target     who it follows, or {@code null}
     * @param targetName their name, or {@code ""}
     * @param band       the distance band
     * @param distance   blocks to the point it shows, or -1
     * @param where      the world the target is in now, or {@code null} when unknown
     * @param jammed     whether it is blanked by {@link Tracker#jam}
     */
    public record Reading(@Nullable UUID target, @NotNull String targetName, @NotNull Band band, double distance,
                          @Nullable World where, boolean jammed) {
        static final Reading NONE = new Reading(null, "", Band.NONE, -1, null, false);
    }

    /** The tracker of {@code plugin}, made on first call. */
    public static @NotNull Tracker of(@NotNull Plugin plugin) {
        return TRACKERS.get(plugin);
    }

    /** Lets go of the plugin's tracker. The library does it when the plugin is disabled. */
    public static void release(@NotNull Plugin plugin) {
        TRACKERS.release(plugin);
    }

    /** A plugin's trackers. */
    public static final class Tracker implements Listener {

        private record Seen(Location at, long when) {
        }

        private static final class Holder {
            volatile Supplier<List<UUID>> candidates;
            volatile Rule rule;
            volatile @Nullable UUID target;
            volatile long jammedUntil;
            volatile Reading reading = Reading.NONE;
            volatile boolean clicked = true;
            volatile long lastUpdate;
            volatile @Nullable Location shown;
            volatile @Nullable Component name;

            Holder(Supplier<List<UUID>> candidates, Rule rule) {
                this.candidates = candidates;
                this.rule = rule;
            }
        }

        private final Plugin plugin;
        private final TaskScheduler tasks;
        private final NamespacedKey key;
        private final Map<UUID, Holder> holders = new ConcurrentHashMap<>();
        /** Where each target was last seen, per world. */
        private final Map<UUID, Map<UUID, Seen>> seen = new ConcurrentHashMap<>();
        /** Each target's world now. */
        private final Map<UUID, World> current = new ConcurrentHashMap<>();
        private final TaskHandle timer;
        private volatile int[] bands = {64, 192, 512};
        private volatile int pulse = 30;
        private volatile @Nullable Function<Reading, Component> namer;
        private volatile Supplier<ItemStack> item = () -> new ItemStack(Material.COMPASS);

        private Tracker(Plugin plugin) {
            this.plugin = plugin;
            this.tasks = Tasks.of(plugin);
            this.key = new NamespacedKey(plugin, "tracker");
            Bukkit.getPluginManager().registerEvents(this, plugin);
            this.timer = tasks.runTimer(20, 20, this::second);
        }

        /** Upper bounds of {@link Band#CLOSE}, {@link Band#NEAR} and {@link Band#FAR}, in blocks. Default 64, 192, 512. */
        public @NotNull Tracker bands(int close, int near, int far) {
            this.bands = new int[]{close, near, far};
            return this;
        }

        /** Seconds between updates under {@link Rule#PULSE}. */
        public @NotNull Tracker pulse(int seconds) {
            this.pulse = Math.max(1, seconds);
            return this;
        }

        /** The compass's name from its reading; set only when it changes. {@code null} keeps the item's own name. */
        public @NotNull Tracker namer(@Nullable Function<Reading, Component> namer) {
            this.namer = namer;
            return this;
        }

        /** The item handed out (a compass with the plugin's lore); it is tagged as a tracker. */
        public @NotNull Tracker item(@NotNull Supplier<ItemStack> item) {
            this.item = item;
            return this;
        }

        /**
         * Starts tracking for {@code holder}: the compass follows the first online candidate, and left click cycles
         * them. Read again every second, so a list that changes (runners dying) is followed.
         */
        public void track(@NotNull Player holder, @NotNull Supplier<List<UUID>> candidates, @NotNull Rule rule) {
            Holder state = holders.get(holder.getUniqueId());
            if (state == null) holders.put(holder.getUniqueId(), new Holder(candidates, rule));
            else {
                state.candidates = candidates;
                state.rule = rule;
            }
        }

        /** Stops tracking for a player; their compass stays until {@link #strip(Player)}. */
        public void untrack(@NotNull UUID holder) {
            holders.remove(holder);
        }

        /** Stops every holder and forgets every target (a match ended). */
        public void clear(@NotNull Set<UUID> players) {
            players.forEach(holders::remove);
            players.forEach(seen::remove);
            players.forEach(current::remove);
        }

        /** Gives the compass if the player has none. On the player's thread. */
        public void give(@NotNull Player player) {
            for (ItemStack stack : player.getInventory().getContents()) if (isTracker(stack)) return;
            ItemStack stack = item.get();
            stack.editMeta(meta -> meta.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1));
            player.getInventory().addItem(stack);
            Holder state = holders.get(player.getUniqueId());
            if (state != null) {
                state.shown = null;
                state.name = null;
                state.clicked = true;
            }
        }

        /** Removes the compass from the player's inventory. On the player's thread. */
        public void strip(@NotNull Player player) {
            ItemStack[] contents = player.getInventory().getContents();
            for (int i = 0; i < contents.length; i++) if (isTracker(contents[i])) player.getInventory().setItem(i, null);
        }

        public boolean isTracker(@Nullable ItemStack stack) {
            return stack != null && stack.getType() == Material.COMPASS && stack.hasItemMeta()
                    && stack.getItemMeta().getPersistentDataContainer().has(key, PersistentDataType.BYTE);
        }

        /** Blanks the holder's compass: the needle spins for {@code millis}. */
        public void jam(@NotNull UUID holder, long millis) {
            Holder state = holders.get(holder);
            if (state != null) state.jammedUntil = System.currentTimeMillis() + millis;
        }

        /** What the holder's compass says now; {@link Band#NONE} when not tracking. */
        public @NotNull Reading reading(@NotNull UUID holder) {
            Holder state = holders.get(holder);
            return state == null ? Reading.NONE : state.reading;
        }

        /** Points the holder at a given candidate. */
        public void follow(@NotNull UUID holder, @NotNull UUID target) {
            Holder state = holders.get(holder);
            if (state != null) {
                state.target = target;
                state.clicked = true;
            }
        }

        // ---------------------------------------------------------------------------------------------- the second

        private void second() {
            Set<UUID> targets = new HashSet<>();
            for (Holder state : holders.values()) targets.addAll(state.candidates.get());
            for (UUID target : targets) {
                Player player = Bukkit.getPlayer(target);
                if (player == null) continue;
                tasks.runAtEntity(player, () -> {
                    Location at = player.getLocation();
                    current.put(target, at.getWorld());
                    seen.computeIfAbsent(target, k -> new ConcurrentHashMap<>())
                            .put(at.getWorld().getUID(), new Seen(at, System.currentTimeMillis()));
                });
            }
            for (Map.Entry<UUID, Holder> entry : holders.entrySet()) {
                Player holder = Bukkit.getPlayer(entry.getKey());
                if (holder != null) tasks.runAtEntity(holder, () -> update(holder, entry.getValue()));
            }
        }

        private void update(Player holder, Holder state) {
            List<UUID> candidates = state.candidates.get();
            if (state.target == null || !candidates.contains(state.target)) {
                state.target = candidates.isEmpty() ? null : candidates.get(0);
                state.clicked = true;
            }
            long now = System.currentTimeMillis();
            boolean due = switch (state.rule) {
                case LIVE -> true;
                case CLICK -> state.clicked;
                case PULSE -> state.clicked || now - state.lastUpdate >= pulse * 1000L;
            };
            if (!due) return;
            state.clicked = false;
            state.lastUpdate = now;
            Reading reading = read(holder, state, now);
            state.reading = reading;
            Location point = reading.jammed() ? holder.getLocation() : pointFor(holder, state);
            apply(holder, state, point, reading);
        }

        private Reading read(Player holder, Holder state, long now) {
            UUID target = state.target;
            boolean jammed = now < state.jammedUntil;
            if (target == null) return new Reading(null, "", Band.NONE, -1, null, jammed);
            Player player = Bukkit.getPlayer(target);
            String name = player != null ? player.getName() : Objects.requireNonNullElse(Bukkit.getOfflinePlayer(target).getName(), "?");
            World where = current.get(target);
            Location point = pointFor(holder, state);
            if (point == null) return new Reading(target, name, Band.NONE, -1, where, jammed);
            double distance = point.distance(holder.getLocation());
            Band band;
            if (where != null && !where.equals(holder.getWorld())) band = Band.ELSEWHERE;
            else if (distance <= bands[0]) band = Band.CLOSE;
            else if (distance <= bands[1]) band = Band.NEAR;
            else if (distance <= bands[2]) band = Band.FAR;
            else band = Band.VERY_FAR;
            return new Reading(target, name, band, distance, where, jammed);
        }

        private @Nullable Location pointFor(Player holder, Holder state) {
            UUID target = state.target;
            if (target == null) return null;
            Map<UUID, Seen> worlds = seen.get(target);
            if (worlds == null) return null;
            Seen here = worlds.get(holder.getWorld().getUID());
            return here == null ? null : here.at();
        }

        private void apply(Player holder, Holder state, @Nullable Location point, Reading reading) {
            boolean sky = holder.getWorld().getEnvironment() == World.Environment.NORMAL;
            Component name = namer != null ? namer.apply(reading) : null;
            ItemStack[] contents = holder.getInventory().getContents();
            for (int i = 0; i < contents.length; i++) {
                ItemStack stack = contents[i];
                if (!isTracker(stack)) continue;
                boolean held = holder.getInventory().getHeldItemSlot() == i || i == 40;
                CompassMeta meta = (CompassMeta) stack.getItemMeta();
                boolean changed = false;
                if (sky) {
                    if (meta.hasLodestone()) {
                        meta.setLodestone(null);
                        changed = true;
                    }
                } else if (held && point != null && (state.shown == null || !point.getWorld().equals(state.shown.getWorld())
                        || state.shown.distanceSquared(point) > 4 || !meta.hasLodestone())) {
                    meta.setLodestone(point);
                    meta.setLodestoneTracked(false);
                    state.shown = point.clone();
                    changed = true;
                }
                if (name != null && !name.equals(state.name)) {
                    meta.displayName(name);
                    changed = true;
                }
                if (changed) {
                    stack.setItemMeta(meta);
                    holder.getInventory().setItem(i, stack);
                }
            }
            if (name != null) state.name = name;
            if (sky && point != null) {
                Location last = state.shown;
                if (last == null || !last.getWorld().equals(point.getWorld()) || last.distanceSquared(point) > 4) {
                    holder.setCompassTarget(point);
                    state.shown = point.clone();
                }
            }
        }

        // ---------------------------------------------------------------------------------------------- the item

        @EventHandler(priority = EventPriority.HIGH)
        public void onInteract(PlayerInteractEvent event) {
            if (!isTracker(event.getItem())) return;
            Holder state = holders.get(event.getPlayer().getUniqueId());
            if (state == null) return;
            Action action = event.getAction();
            if (action == Action.LEFT_CLICK_AIR || action == Action.LEFT_CLICK_BLOCK) {
                List<UUID> candidates = state.candidates.get();
                if (candidates.size() > 1) {
                    int at = candidates.indexOf(state.target);
                    state.target = candidates.get((at + 1) % candidates.size());
                }
                state.clicked = true;
            } else if (action == Action.RIGHT_CLICK_AIR || action == Action.RIGHT_CLICK_BLOCK) {
                state.clicked = true;
                event.setCancelled(true);
            }
        }

        @EventHandler(ignoreCancelled = true)
        public void onDrop(PlayerDropItemEvent event) {
            if (isTracker(event.getItemDrop().getItemStack())) event.setCancelled(true);
        }

        @EventHandler(ignoreCancelled = true)
        public void onClick(InventoryClickEvent event) {
            if (event.getView().getTopInventory().getType() == InventoryType.CRAFTING) return;
            if (isTracker(event.getCurrentItem()) || isTracker(event.getCursor())
                    || (event.getHotbarButton() >= 0 && isTracker(event.getWhoClicked().getInventory().getItem(event.getHotbarButton())))) {
                event.setCancelled(true);
            }
        }

        @EventHandler(ignoreCancelled = true)
        public void onDrag(InventoryDragEvent event) {
            if (isTracker(event.getOldCursor()) && event.getView().getTopInventory().getType() != InventoryType.CRAFTING) {
                event.setCancelled(true);
            }
        }

        @EventHandler
        public void onDeath(PlayerDeathEvent event) {
            event.getDrops().removeIf(this::isTracker);
        }

        @EventHandler
        public void onQuit(PlayerQuitEvent event) {
            Holder state = holders.get(event.getPlayer().getUniqueId());
            if (state != null) {
                state.shown = null;
                state.name = null;
            }
        }

        private void close() {
            timer.cancel();
            HandlerList.unregisterAll(this);
            holders.clear();
            seen.clear();
            current.clear();
        }
    }
}
