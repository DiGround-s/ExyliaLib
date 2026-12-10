package net.exylia.lib.util.world;

import net.exylia.lib.platform.Platform;
import net.exylia.lib.task.TaskScheduler;
import net.exylia.lib.task.Tasks;
import net.exylia.lib.util.teleport.Teleports;
import org.bukkit.Axis;
import org.bukkit.ChunkSnapshot;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.PortalType;
import org.bukkit.World;
import org.bukkit.block.data.Orientable;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPortalEnterEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Nether portals between worlds a plugin manages, on Folia, and End portals into a plugin's End worlds ({@link #linkEnd}).
 *
 * <p>Folia links a Nether portal only between the worlds it knows as a pair; a player standing in a portal of a
 * world loaded at runtime (a Worlds-plugin copy, a minigame map) is never moved and no {@code PlayerPortalEvent}
 * fires (the Worlds plugin's own Folia portal handling cancels the enter event and only follows the links it was
 * given). Here the plugin says where such a portal leads; the library counts the vanilla wait (4 s in survival, at
 * once in creative), finds the nearest Nether portal around that spot in the target world or builds one there,
 * and moves the player through {@link Teleports}. The player has to step out of the exit portal before it takes
 * them back, as in vanilla.
 *
 * <pre>{@code
 * Portals.link(this, (player, portal) -> {
 *     if (!isMyOverworld(portal.getWorld())) return null;           // not ours: left alone
 *     return new Location(myNether, portal.getX() / 8, portal.getY(), portal.getZ() / 8);
 * });
 * }</pre>
 *
 * <p>On Paper it does nothing: Paper fires {@code PlayerPortalEvent} for these worlds, and its
 * {@code setTo(...)} with {@code setCanCreatePortal(true)} already does all of this.
 *
 * @since 1.723.0
 */
public final class Portals {

    /** Without an enter event for this long, the player has left the portal. */
    private static final long GAP_MS = 250;
    /** Vanilla's {@code playersNetherPortalDefaultDelay}: 80 ticks. */
    private static final long SURVIVAL_WAIT_MS = 4000;
    /** Blocks searched around the wanted spot for an existing portal. */
    // ponytail: chunk snapshots, not vanilla's POI index (128 blocks in the overworld); widen if players miss portals.
    private static final int SEARCH_NETHER = 16;
    private static final int SEARCH_OTHER = 32;

    private Portals() {
    }

    /** Where a portal leads. Runs on the player's thread, once per stay in a portal. */
    @FunctionalInterface
    public interface Router {

        /**
         * The spot the player should come out near, in the other world; {@code null} to leave this portal alone
         * (another plugin's world, or a refusal the router already told the player about).
         *
         * @param player the player who waited out the portal
         * @param portal the portal block they stand in
         */
        @Nullable Location route(@NotNull Player player, @NotNull Location portal);

        /** After the player landed at the exit portal, on their thread. */
        default void arrived(@NotNull Player player) {
        }
    }

    /**
     * Sends players through Nether portals by {@code router}. Call once on enable; on anything but Folia it
     * registers nothing.
     */
    public static void link(@NotNull Plugin plugin, @NotNull Router router) {
        if (!Platform.isFolia()) return;
        plugin.getServer().getPluginManager().registerEvents(new Link(plugin, router), plugin);
    }

    /**
     * Sends players through End portals by {@code router}, on Paper and Folia alike: the overworld's End portal into a
     * plugin's End world, and the End's exit portal back. Entering an End world, the library builds vanilla's obsidian
     * platform (5×5 under the spot, air above it) and the player lands on it. End portals move at once, as in
     * vanilla. Folia moves nobody through an End portal of a world loaded at runtime, and Paper sends them to the
     * server's main End; a router answering {@code null} leaves the portal to the server.
     *
     * <pre>{@code
     * Portals.linkEnd(this, (player, portal) -> {
     *     Hunt hunt = hunts.byWorld(portal.getWorld());
     *     if (hunt == null) return null;
     *     return portal.getWorld() == hunt.end() ? hunt.winExit(player) : new Location(hunt.end(), 100.5, 49, 0.5, 90, 0);
     * });
     * }</pre>
     *
     * @since 1.757.0
     */
    public static void linkEnd(@NotNull Plugin plugin, @NotNull Router router) {
        plugin.getServer().getPluginManager().registerEvents(new EndLink(plugin, router), plugin);
    }

    private static final class EndLink implements Listener {
        private final Plugin plugin;
        private final TaskScheduler tasks;
        private final Router router;
        private final Map<UUID, Stay> stays = new ConcurrentHashMap<>();

        EndLink(Plugin plugin, Router router) {
            this.plugin = plugin;
            this.tasks = Tasks.of(plugin);
            this.router = router;
        }

        /** Folia only: Paper moves the player itself and fires {@link PlayerPortalEvent}, handled below. */
        @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
        public void onEnter(EntityPortalEnterEvent event) {
            if (!Platform.isFolia() || !(event.getEntity() instanceof Player player)
                    || event.getPortalType() != PortalType.ENDER || player.getGameMode() == GameMode.SPECTATOR) return;
            long now = System.currentTimeMillis();
            Stay stay = stays.get(player.getUniqueId());
            if (stay == null || (!stay.moving && now - stay.last > GAP_MS)) {
                stay = new Stay(now);
                stays.put(player.getUniqueId(), stay);
            }
            stay.last = now;
            if (stay.used || stay.moving) return;
            stay.used = true;
            Location target = router.route(player, event.getLocation().toBlockLocation());
            if (target == null || target.getWorld() == null) return;
            stay.moving = true;
            Stay moving = stay;
            move(player, target, () -> {
                moving.last = System.currentTimeMillis();
                moving.moving = false;
            });
        }

        @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
        public void onPortal(PlayerPortalEvent event) {
            if (Platform.isFolia() || event.getCause() != PlayerTeleportEvent.TeleportCause.END_PORTAL) return;
            Player player = event.getPlayer();
            Location target = router.route(player, event.getFrom().toBlockLocation());
            if (target == null || target.getWorld() == null) return;
            event.setCancelled(true);
            move(player, target, () -> {
            });
        }

        @EventHandler
        public void onQuit(PlayerQuitEvent event) {
            stays.remove(event.getPlayer().getUniqueId());
        }

        private void move(Player player, Location target, Runnable landed) {
            CompletableFuture<Void> ready = target.getWorld().getEnvironment() == World.Environment.THE_END
                    ? platform(target) : CompletableFuture.completedFuture(null);
            ready.whenComplete((ignored, failure) -> {
                if (failure != null) plugin.getLogger().warning("Could not build the End platform at " + target + ": " + failure);
                tasks.runAtEntity(player, () -> Teleports.of(plugin).to(player, target).warmup(0).start().future()
                        .whenComplete((result, error) -> {
                            landed.run();
                            tasks.runAtEntity(player, () -> router.arrived(player));
                        }));
            });
        }

        /** Vanilla's End platform: obsidian 5×5 under {@code at}, three blocks of air above it; each chunk on its own region. */
        private CompletableFuture<Void> platform(Location at) {
            World world = at.getWorld();
            int bx = at.getBlockX(), by = at.getBlockY(), bz = at.getBlockZ();
            Map<Long, List<int[]>> byChunk = new java.util.HashMap<>();
            for (int x = bx - 2; x <= bx + 2; x++)
                for (int z = bz - 2; z <= bz + 2; z++)
                    byChunk.computeIfAbsent(((long) (x >> 4) << 32) | ((z >> 4) & 0xFFFFFFFFL), k -> new ArrayList<>()).add(new int[]{x, z});
            List<CompletableFuture<Object>> writes = new ArrayList<>();
            for (Map.Entry<Long, List<int[]>> chunk : byChunk.entrySet()) {
                int cx = (int) (chunk.getKey() >> 32), cz = (int) (long) chunk.getKey();
                writes.add(Chunks.at(tasks, world, cx, cz, loaded -> {
                    for (int[] c : chunk.getValue()) {
                        world.getBlockAt(c[0], by - 1, c[1]).setType(Material.OBSIDIAN, false);
                        for (int y = by; y <= by + 2; y++) world.getBlockAt(c[0], y, c[1]).setType(Material.AIR, false);
                    }
                    return null;
                }));
            }
            return CompletableFuture.allOf(writes.toArray(CompletableFuture[]::new));
        }
    }

    private static final class Stay {
        final long since;
        volatile long last;
        volatile boolean used;
        volatile boolean moving;

        Stay(long now) {
            this.since = now;
            this.last = now;
        }
    }

    private static final class Link implements Listener {
        private final Plugin plugin;
        private final TaskScheduler tasks;
        private final Router router;
        private final Map<UUID, Stay> stays = new ConcurrentHashMap<>();

        Link(Plugin plugin, Router router) {
            this.plugin = plugin;
            this.tasks = Tasks.of(plugin);
            this.router = router;
        }

        /** LOWEST: the Worlds plugin's Folia portal listener cancels every Nether portal enter at HIGH. */
        @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
        public void onEnter(EntityPortalEnterEvent event) {
            if (!(event.getEntity() instanceof Player player) || event.getPortalType() != PortalType.NETHER
                    || player.getGameMode() == GameMode.SPECTATOR) return;
            long now = System.currentTimeMillis();
            Stay stay = stays.get(player.getUniqueId());
            if (stay == null || (!stay.moving && now - stay.last > GAP_MS)) {
                stay = new Stay(now);
                stays.put(player.getUniqueId(), stay);
            }
            stay.last = now;
            if (stay.used || stay.moving) return;
            long wait = player.getGameMode() == GameMode.CREATIVE ? 0 : SURVIVAL_WAIT_MS;
            if (now - stay.since < wait) return;
            stay.used = true;
            Location target = router.route(player, event.getLocation().toBlockLocation());
            if (target == null || target.getWorld() == null) return;
            stay.moving = true;
            Stay moving = stay;
            exit(target).whenComplete((spot, failure) -> {
                if (failure != null || spot == null) {
                    if (failure != null) plugin.getLogger().warning("No exit portal near " + target + ": " + failure);
                    moving.moving = false;
                    return;
                }
                spot.setYaw(player.getYaw());
                tasks.runAtEntity(player, () -> Teleports.of(plugin).to(player, spot).warmup(0).start().future()
                        .whenComplete((result, error) -> {
                            // Counted from the landing, so the move itself is not taken for stepping out.
                            moving.last = System.currentTimeMillis();
                            moving.moving = false;
                            tasks.runAtEntity(player, () -> router.arrived(player));
                        }));
            });
        }

        @EventHandler
        public void onQuit(PlayerQuitEvent event) {
            stays.remove(event.getPlayer().getUniqueId());
        }

        // -------------------------------------------------------------- the exit

        /** Where to stand in the nearest portal around {@code near}, built when there is none. */
        private CompletableFuture<Location> exit(Location near) {
            World world = near.getWorld();
            int radius = world.getEnvironment() == World.Environment.NETHER ? SEARCH_NETHER : SEARCH_OTHER;
            int bx = near.getBlockX(), bz = near.getBlockZ();
            List<CompletableFuture<ChunkSnapshot>> chunks = new ArrayList<>();
            for (int cx = (bx - radius) >> 4; cx <= (bx + radius) >> 4; cx++)
                for (int cz = (bz - radius) >> 4; cz <= (bz + radius) >> 4; cz++)
                    chunks.add(Chunks.snapshot(tasks, world, cx, cz));
            CompletableFuture<Location> found = new CompletableFuture<>();
            CompletableFuture.allOf(chunks.toArray(CompletableFuture[]::new)).whenComplete((ignored, failure) -> {
                if (failure != null) {
                    found.completeExceptionally(failure);
                    return;
                }
                tasks.runAsync(() -> found.complete(nearest(world, chunks, near, radius)));
            });
            return found.thenCompose(spot -> spot != null ? CompletableFuture.completedFuture(spot) : build(near));
        }

        /** The foot of the closest portal column within {@code radius}, or null. Off any server thread. */
        private static @Nullable Location nearest(World world, List<CompletableFuture<ChunkSnapshot>> chunks, Location near, int radius) {
            int min = world.getMinHeight(), max = world.getMaxHeight();
            double best = Double.MAX_VALUE;
            Location out = null;
            for (CompletableFuture<ChunkSnapshot> future : chunks) {
                ChunkSnapshot chunk = future.join();
                int ox = chunk.getX() << 4, oz = chunk.getZ() << 4;
                for (int x = 0; x < 16; x++)
                    for (int z = 0; z < 16; z++) {
                        if (Math.abs(ox + x - near.getBlockX()) > radius || Math.abs(oz + z - near.getBlockZ()) > radius) continue;
                        for (int y = min; y < max; y++) {
                            if (chunk.getBlockType(x, y, z) != Material.NETHER_PORTAL) continue;
                            if (y > min && chunk.getBlockType(x, y - 1, z) == Material.NETHER_PORTAL) continue;
                            double d = near.distanceSquared(new Location(world, ox + x + 0.5, y, oz + z + 0.5));
                            if (d < best) {
                                best = d;
                                out = new Location(world, ox + x + 0.5, y, oz + z + 0.5);
                            }
                        }
                    }
            }
            return out;
        }

        /**
         * A 2×3 portal in an obsidian frame at {@code near}, standing on the first floor found within 16 blocks
         * below, else at that height in the air or the rock, with an obsidian ledge and a clear block either side
         * (vanilla's fallback portal). Kept inside one chunk, so one region owns every block.
         */
        private CompletableFuture<Location> build(Location near) {
            World world = near.getWorld();
            int cx = near.getBlockX() >> 4, cz = near.getBlockZ() >> 4;
            int x0 = (cx << 4) + Math.max(1, Math.min(13, near.getBlockX() & 15));
            int z0 = (cz << 4) + Math.max(1, Math.min(14, near.getBlockZ() & 15));
            int top = world.getEnvironment() == World.Environment.NETHER ? 120 : world.getMaxHeight() - 5;
            int wanted = Math.max(world.getMinHeight() + 2, Math.min(top, near.getBlockY()));
            return Chunks.at(tasks, world, cx, cz, chunk -> {
                int y0 = wanted;
                for (int y = wanted; y > Math.max(world.getMinHeight() + 1, wanted - 16); y--) {
                    if (world.getBlockAt(x0, y - 1, z0).isSolid() && world.getBlockAt(x0, y, z0).isEmpty()
                            && world.getBlockAt(x0, y + 1, z0).isEmpty() && world.getBlockAt(x0, y + 2, z0).isEmpty()) {
                        y0 = y;
                        break;
                    }
                }
                Orientable portal = (Orientable) Material.NETHER_PORTAL.createBlockData();
                portal.setAxis(Axis.X);
                for (int x = x0 - 1; x <= x0 + 2; x++)
                    for (int y = y0 - 1; y <= y0 + 3; y++)
                        for (int z = z0 - 1; z <= z0 + 1; z++) {
                            boolean frame = x == x0 - 1 || x == x0 + 2 || y == y0 - 1 || y == y0 + 3;
                            if (z == z0) {
                                if (frame) world.getBlockAt(x, y, z).setType(Material.OBSIDIAN, false);
                                else world.getBlockAt(x, y, z).setBlockData(portal, false);
                            } else if (x >= x0 && x <= x0 + 1 && y >= y0 - 1 && y <= y0 + 2) {
                                // A ledge to step out onto and room above it.
                                world.getBlockAt(x, y, z).setType(y == y0 - 1 ? Material.OBSIDIAN : Material.AIR, false);
                            }
                        }
                return new Location(world, x0 + 1.0, y0, z0 + 0.5);
            });
        }
    }
}
