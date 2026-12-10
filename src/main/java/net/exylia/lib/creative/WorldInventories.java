package net.exylia.lib.creative;

import net.exylia.lib.creative.internal.WorldInventoryRow;
import net.exylia.lib.database.Databases;
import net.exylia.lib.database.Repository;
import net.exylia.lib.platform.Attributes;
import net.exylia.lib.redis.Redis;
import net.exylia.lib.task.Tasks;
import net.exylia.lib.util.snapshot.Snapshot;
import net.exylia.lib.util.snapshot.SnapshotCodec;
import net.exylia.lib.util.snapshot.SnapshotPart;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityPlaceEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCreativeEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffect;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * Own inventories per group of worlds: what a player carries in a creative
 * plot world stays there, and what they carry in survival waits for them.
 *
 * <pre>{@code
 * WorldInventories.group(plugin, "exyliaplots", world -> plotWorlds.contains(world));
 * }</pre>
 *
 * <p>Every world no declared group claims is the {@link #DEFAULT} group. When
 * a player's world changes group, the state they carry (inventory, armour, off
 * hand, cursor, ender chest, experience, health, hunger, effects, fire and
 * freeze ticks) is stored under the group they leave and the one stored under
 * the group they enter is put on them; a group they never visited starts
 * empty. Game mode, flight and attributes are left to the plugin that owns the
 * world.
 *
 * <p><b>Crash safety.</b> Which group a player's live state belongs to is a
 * tag in the player's own data file, saved by the server together with the
 * inventory it describes. The state being left is written to the database and
 * the swap waits until that write is durable; rows are never deleted by a
 * swap, so a crash at any point leaves either the old file with its old tag or
 * the new one, and the row of every group the player is not holding. A failed
 * write swaps nothing and is retried.
 *
 * <p><b>The window.</b> Between arriving in a world of another group and the
 * swap (one write, plus up to {@link #CHECK_TICKS} ticks on Folia, where moves
 * fire no world-change event), the player holds the state of the group they
 * left. Meanwhile drops, pickups, containers, item frames and armour stands,
 * block and entity placing, buckets, item use, eating, creative picks,
 * inventory clicks and commands are refused, and a death keeps its items, so
 * nothing crosses.
 *
 * <p><b>Per server.</b> Rows are keyed by the server id as well, so servers
 * sharing ExyliaLib's database never read each other's. An inventory sync
 * plugin (HuskSync and the like) that carries inventories between servers must
 * not run on a server with groups: it would carry one group's items to
 * another server. Neither should Multiverse-Inventories or PerWorldInventory:
 * two systems swapping one inventory disagree.
 *
 * @since 1.784.0
 */
public final class WorldInventories {

    /** The group of every world no declared group claims. */
    public static final String DEFAULT = "default";
    /** How often a player's world is checked, for moves that fire no event (Folia). */
    public static final long CHECK_TICKS = 5L;

    private static final NamespacedKey HELD = new NamespacedKey("exylialib", "inventory_group");
    private static final Set<SnapshotPart> PARTS = Set.of(SnapshotPart.INVENTORY, SnapshotPart.ARMOR,
            SnapshotPart.OFF_HAND, SnapshotPart.ENDER_CHEST, SnapshotPart.HUNGER, SnapshotPart.EXPERIENCE,
            SnapshotPart.POTION_EFFECTS);
    private static final long RETRY_MILLIS = 5000L;

    /** Declared groups in declaration order, replaced whole on every change. */
    private static volatile Map<String, Predicate<World>> GROUPS = Map.of();
    /** The group each online player's live state belongs to. */
    private static final Map<UUID, String> HELD_BY = new ConcurrentHashMap<>();
    private static final Set<UUID> SWAPPING = ConcurrentHashMap.newKeySet();
    private static final Map<UUID, Long> RETRY_AT = new ConcurrentHashMap<>();
    /** Each online player's stored states on this server, by group, read once on join. */
    private static final Map<UUID, CompletableFuture<Map<String, String>>> STORED = new ConcurrentHashMap<>();

    private static volatile Plugin library;
    private static volatile Repository<WorldInventoryRow> rows;
    private static volatile String server;

    private WorldInventories() {
        throw new AssertionError("No instances.");
    }

    /**
     * Declares a group of worlds that keep their own inventories. Calling it
     * again with the same name replaces the worlds it holds; a group is never
     * removed, so a plugin that turns the feature off declares it with
     * {@code world -> false} and its players are brought back to the default
     * group's state. The predicate runs on the player's thread and reads
     * memory only.
     *
     * @param plugin the plugin declaring it
     * @param name   the group, stored with every row ({@value #DEFAULT} is taken)
     * @param worlds which worlds belong to it
     */
    public static void group(@NotNull Plugin plugin, @NotNull String name, @NotNull Predicate<World> worlds) {
        if (DEFAULT.equals(name)) throw new IllegalArgumentException("'" + DEFAULT + "' is every world no group claims");
        if (name.isBlank() || name.length() > 64) throw new IllegalArgumentException("A group name is 1-64 characters");
        synchronized (WorldInventories.class) {
            Map<String, Predicate<World>> next = new LinkedHashMap<>(GROUPS);
            next.put(name, worlds);
            GROUPS = java.util.Collections.unmodifiableMap(next);
        }
        start();
    }

    /** The group a world belongs to: the first declared group that claims it, else {@link #DEFAULT}. */
    public static @NotNull String groupOf(@NotNull World world) {
        return resolve(GROUPS, world);
    }

    /** The group whose state the player carries now. */
    public static @NotNull String held(@NotNull Player player) {
        return HELD_BY.getOrDefault(player.getUniqueId(), DEFAULT);
    }

    /**
     * Whether the player carries the state of another group than the world
     * they stand in (or is being swapped): what they do with items is refused
     * until it settles.
     */
    public static boolean settling(@NotNull Player player) {
        if (library == null) return false;
        UUID id = player.getUniqueId();
        return SWAPPING.contains(id) || !held(player).equals(groupOf(player.getWorld()));
    }

    static <T> String resolve(Map<String, Predicate<T>> groups, T world) {
        for (Map.Entry<String, Predicate<T>> group : groups.entrySet()) {
            try {
                if (group.getValue().test(world)) return group.getKey();
            } catch (RuntimeException ignored) {
                // A group whose plugin is gone claims nothing.
            }
        }
        return DEFAULT;
    }

    /** Called by the teleport module after a move: the swap starts on arrival, not at the next check. */
    @ApiStatus.Internal
    public static void arrived(@NotNull Player player) {
        Plugin lib = library;
        if (lib != null) Tasks.of(lib).runAtEntity(player, () -> check(player));
    }

    // ── Lifecycle ──────────────────────────────────────────────────────

    private static synchronized void start() {
        if (library != null) return;
        Plugin lib = Bukkit.getPluginManager().getPlugin("ExyliaLib");
        if (lib == null || !lib.isEnabled()) throw new IllegalStateException("ExyliaLib is not enabled");
        rows = Databases.of(lib).repository(WorldInventoryRow.class);
        server = Redis.serverId(lib);
        library = lib;
        Bukkit.getPluginManager().registerEvents(new Guard(), lib);
        for (Player player : Bukkit.getOnlinePlayers()) {
            Tasks.of(lib).runAtEntity(player, () -> joined(player));
        }
    }

    private static void joined(Player player) {
        UUID id = player.getUniqueId();
        String tag = player.getPersistentDataContainer().get(HELD, PersistentDataType.STRING);
        // No tag: the live state is what the player had before any group existed, the default one.
        HELD_BY.put(id, tag == null ? DEFAULT : tag);
        load(id);
        Tasks.of(library).runAtEntityTimer(player, 1L, CHECK_TICKS, () -> check(player));
    }

    private static CompletableFuture<Map<String, String>> load(UUID id) {
        return STORED.compute(id, (key, old) -> old != null && !old.isCompletedExceptionally() ? old
                : rows.where("player", id).find().thenApply(found -> {
                    Map<String, String> states = new ConcurrentHashMap<>();
                    for (WorldInventoryRow row : found) {
                        if (server.equals(row.server()) && row.state() != null) states.put(row.group(), row.state());
                    }
                    return states;
                }));
    }

    private static void quit(Player player) {
        UUID id = player.getUniqueId();
        HELD_BY.remove(id);
        RETRY_AT.remove(id);
        STORED.remove(id);
        // SWAPPING is left to the swap in flight: its retired callback clears it.
    }

    // ── The swap ───────────────────────────────────────────────────────

    /** On the player's thread. */
    private static void check(Player player) {
        UUID id = player.getUniqueId();
        if (!player.isOnline() || SWAPPING.contains(id)) return;
        String held = HELD_BY.get(id);
        if (held == null) return;
        if (held.equals(groupOf(player.getWorld()))) return;
        Long retry = RETRY_AT.get(id);
        if (retry != null && retry > System.currentTimeMillis()) return;
        SWAPPING.add(id);
        String leaving;
        try {
            if (player.getOpenInventory().getType() != InventoryType.CRAFTING) player.closeInventory();
            returnCraftingGrid(player);
            leaving = SnapshotCodec.encode(Snapshot.of(player));
        } catch (RuntimeException failure) {
            SWAPPING.remove(id);
            RETRY_AT.put(id, System.currentTimeMillis() + RETRY_MILLIS);
            library.getLogger().warning("World inventories: could not read " + player.getName() + "'s inventory: " + failure);
            return;
        }
        WorldInventoryRow row = new WorldInventoryRow(WorldInventoryRow.key(id, server, held), id, server, held,
                leaving, System.currentTimeMillis());
        rows.save(row).thenCompose(saved -> load(id)).whenComplete((states, failure) ->
                Tasks.of(library).runAtEntity(player, () -> {
                    SWAPPING.remove(id);
                    if (failure != null) {
                        RETRY_AT.put(id, System.currentTimeMillis() + RETRY_MILLIS);
                        library.getLogger().warning("World inventories: could not store " + player.getName()
                                + "'s " + held + " inventory, nothing was swapped (retrying): " + failure);
                        return;
                    }
                    RETRY_AT.remove(id);
                    states.put(held, leaving);
                    String entering = groupOf(player.getWorld());
                    // Back where they came from before the write landed: the live state is still theirs.
                    if (entering.equals(held)) return;
                    put(player, states.get(entering), entering);
                    HELD_BY.put(id, entering);
                    player.getPersistentDataContainer().set(HELD, PersistentDataType.STRING, entering);
                }, () -> SWAPPING.remove(id)));
    }

    /** The 2x2 grid is in no snapshot: its items go back to the inventory before the capture. */
    private static void returnCraftingGrid(Player player) {
        if (!(player.getOpenInventory().getTopInventory() instanceof CraftingInventory grid)) return;
        ItemStack[] matrix = grid.getMatrix();
        boolean any = false;
        for (int i = 0; i < matrix.length; i++) {
            ItemStack item = matrix[i];
            if (item == null || item.isEmpty()) continue;
            any = true;
            Map<Integer, ItemStack> left = player.getInventory().addItem(item);
            matrix[i] = left.isEmpty() ? null : left.values().iterator().next();
        }
        if (any) grid.setMatrix(matrix);
    }

    private static void put(Player player, String stored, String group) {
        Snapshot snapshot = stored == null ? null : SnapshotCodec.decode(stored,
                problem -> library.getLogger().warning("World inventories: " + player.getName() + "'s " + group + ": " + problem));
        if (snapshot == null) {
            if (stored != null || DEFAULT.equals(group)) {
                library.getLogger().warning("World inventories: no readable " + group + " inventory stored for "
                        + player.getName() + " on this server; they start it empty.");
            }
            empty(player);
            return;
        }
        snapshot.restoreTo(player, PARTS);
        // Health without its maximum: the maximum is an attribute other plugins own.
        double max = maxHealth(player);
        if (snapshot.health() > 0) player.setHealth(Math.min(snapshot.health(), max));
        player.setAbsorptionAmount(Math.max(0, snapshot.absorption()));
        Snapshot.Physical physical = snapshot.physical();
        player.setFireTicks(physical == null ? 0 : physical.fireTicks());
        player.setFreezeTicks(physical == null ? 0 : physical.freezeTicks());
    }

    private static void empty(Player player) {
        player.getInventory().clear();
        player.setItemOnCursor(null);
        player.getEnderChest().clear();
        player.setLevel(0);
        player.setExp(0);
        player.setFoodLevel(20);
        player.setSaturation(5);
        player.setExhaustion(0);
        for (PotionEffect effect : player.getActivePotionEffects()) player.removePotionEffect(effect.getType());
        player.setHealth(maxHealth(player));
        player.setAbsorptionAmount(0);
        player.setFireTicks(0);
        player.setFreezeTicks(0);
        player.updateInventory();
    }

    private static double maxHealth(Player player) {
        AttributeInstance attribute = player.getAttribute(Attributes.MAX_HEALTH);
        return attribute == null ? 20 : attribute.getValue();
    }

    // ── While it settles ───────────────────────────────────────────────

    private static boolean refuse(Entity entity, Cancellable event) {
        if (entity instanceof Player player && settling(player)) {
            event.setCancelled(true);
            return true;
        }
        return false;
    }

    private static final class Guard implements Listener {

        @EventHandler(priority = EventPriority.LOWEST)
        public void onJoin(PlayerJoinEvent event) {
            joined(event.getPlayer());
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onQuit(PlayerQuitEvent event) {
            quit(event.getPlayer());
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onWorld(PlayerChangedWorldEvent event) {
            check(event.getPlayer());
        }

        @EventHandler(priority = EventPriority.LOWEST)
        public void onDrop(PlayerDropItemEvent event) { refuse(event.getPlayer(), event); }

        @EventHandler(priority = EventPriority.LOWEST)
        public void onPickup(EntityPickupItemEvent event) { refuse(event.getEntity(), event); }

        @EventHandler(priority = EventPriority.LOWEST)
        public void onOpen(InventoryOpenEvent event) { refuse(event.getPlayer(), event); }

        @EventHandler(priority = EventPriority.LOWEST)
        public void onClick(InventoryClickEvent event) { refuse(event.getWhoClicked(), event); }

        @EventHandler(priority = EventPriority.LOWEST)
        public void onDrag(InventoryDragEvent event) { refuse(event.getWhoClicked(), event); }

        @EventHandler(priority = EventPriority.LOWEST)
        public void onCreative(InventoryCreativeEvent event) { refuse(event.getWhoClicked(), event); }

        @EventHandler(priority = EventPriority.LOWEST)
        public void onSwap(PlayerSwapHandItemsEvent event) { refuse(event.getPlayer(), event); }

        @EventHandler(priority = EventPriority.LOWEST)
        public void onInteract(PlayerInteractEvent event) { refuse(event.getPlayer(), event); }

        @EventHandler(priority = EventPriority.LOWEST)
        public void onInteractEntity(PlayerInteractEntityEvent event) { refuse(event.getPlayer(), event); }

        @EventHandler(priority = EventPriority.LOWEST)
        public void onArmorStand(PlayerArmorStandManipulateEvent event) { refuse(event.getPlayer(), event); }

        @EventHandler(priority = EventPriority.LOWEST)
        public void onPlace(BlockPlaceEvent event) { refuse(event.getPlayer(), event); }

        @EventHandler(priority = EventPriority.LOWEST)
        public void onEntityPlace(EntityPlaceEvent event) { refuse(event.getPlayer(), event); }

        @EventHandler(priority = EventPriority.LOWEST)
        public void onHanging(HangingPlaceEvent event) { refuse(event.getPlayer(), event); }

        @EventHandler(priority = EventPriority.LOWEST)
        public void onBucket(PlayerBucketEmptyEvent event) { refuse(event.getPlayer(), event); }

        @EventHandler(priority = EventPriority.LOWEST)
        public void onFill(PlayerBucketFillEvent event) { refuse(event.getPlayer(), event); }

        @EventHandler(priority = EventPriority.LOWEST)
        public void onConsume(PlayerItemConsumeEvent event) { refuse(event.getPlayer(), event); }

        /** A shop, auction or trade command would see the other group's items. */
        @EventHandler(priority = EventPriority.LOWEST)
        public void onCommand(PlayerCommandPreprocessEvent event) { refuse(event.getPlayer(), event); }

        @EventHandler(priority = EventPriority.HIGHEST)
        public void onDeath(PlayerDeathEvent event) {
            Player player = event.getEntity();
            if (!settling(player)) return;
            // The items belong to the group being left: they stay with the state, not on this world's floor.
            event.setKeepInventory(true);
            event.getDrops().clear();
            event.setKeepLevel(true);
            event.setDroppedExp(0);
        }
    }

}
