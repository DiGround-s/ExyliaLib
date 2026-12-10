package net.exylia.lib.packet.internal;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.entity.EntityPositionData;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.teleport.RelativeFlag;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityPositionSync;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRelativeMove;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRelativeMoveAndRotation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityTeleport;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetPassengers;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import io.github.retrooper.packetevents.util.SpigotReflectionUtil;
import net.exylia.lib.packet.Volume;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sealed boxes: every entity a viewer was sent, wherever it came from (the server, another plugin's
 * packet NPCs and holograms, this library), followed by its position, so a screen standing in the
 * world can keep everything that is not its own out of sight for one viewer and give it all back after.
 *
 * <p>An entity in a sealed box is <em>parked</em>: moved, for that viewer alone, straight up far beyond
 * what any client draws, and moved back to where it really is once the box is lifted or it walks out. Nothing is
 * despawned, so nothing has to be spawned again: a packet-only NPC or hologram another plugin drew
 * keeps its skin, metadata, equipment, passengers and team on the client exactly as that plugin sent
 * them, and the plugin is never asked for anything. Packets about it keep arriving as usual; the ones
 * that would put it back (an absolute move) are dropped while it is parked, its real position kept.
 *
 * <p>The scene's own pieces are what was spawned to the viewer after the box went up, with an id newer
 * than any entity that existed then (every entity id comes from the server's one counter): another
 * plugin's entity already there, or spawned again under its old id, is parked; so is a real player.
 *
 * <p>Only a viewer with a box up is followed: for everyone else the packet stream is not decoded or remembered at all.
 * When a viewer's first box goes up, what they already see is read from the server's own entities near them, on
 * their thread; from then on every spawn and move is followed until the last box is lifted.
 *
 * <p>Runs on the viewer's netty thread for packets, and from any thread for {@link #seal}. Every decision to
 * park or put back is taken holding the viewer's {@link View}: a packet that saw a box up must not mark its
 * entity parked after a {@link #seal} that lifted the box has already put everything back, or it stays parked.
 */
final class Scenes {

    /** How far up an entity is parked: past every client's entity and display view range. */
    static final double PARK = 100_000;
    /** An entity's box when it is looked for in a box: a player's, which covers NPCs and holograms. */
    private static final double HALF_WIDTH = 0.3;
    private static final double HEIGHT = 1.8;

    /** One entity the viewer was sent. */
    static final class Seen {
        volatile double x;
        volatile double y;
        volatile double z;
        volatile float yaw;
        volatile float pitch;
        /** Moved away from this viewer, its real position kept above. */
        volatile boolean parked;
        /** One of the scene's own pieces: never parked. */
        volatile boolean own;
        /** Carries the viewer (a seat, a mount): never parked, the viewer would go with it. */
        volatile boolean carrier;

        Seen(double x, double y, double z, float yaw, float pitch) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.yaw = yaw;
            this.pitch = pitch;
        }
    }

    /** What one viewer was sent, and the boxes sealed for them, by owner. */
    static final class View {
        final Map<Integer, Seen> seen = new ConcurrentHashMap<>();
        final Map<String, Volume> boxes = new ConcurrentHashMap<>();
        /** The newest entity id there was when the first box went up. */
        volatile int watermark = Integer.MAX_VALUE;
        /** Entities kept in sight inside every box: the one the viewer is talking to. */
        final Set<Integer> spared = ConcurrentHashMap.newKeySet();
    }

    private static final Map<UUID, View> VIEWS = new ConcurrentHashMap<>();

    private Scenes() {
    }

    static void forget(UUID viewer) {
        VIEWS.remove(viewer);
    }

    /** Lifts every box a disabled plugin sealed, putting back what they parked. */
    static void release(String owner) {
        for (Map.Entry<UUID, View> entry : VIEWS.entrySet()) {
            if (!entry.getValue().boxes.containsKey(owner)) continue;
            Player viewer = org.bukkit.Bukkit.getPlayer(entry.getKey());
            if (viewer != null) seal(viewer, owner, null);
            else entry.getValue().boxes.remove(owner);
        }
    }

    static void clear() {
        VIEWS.clear();
    }

    /**
     * Seals {@code box} for a viewer under {@code owner}, or lifts that owner's box with {@code null}.
     * Everything inside any of the viewer's boxes that is not the scene's is parked at once; what is
     * no longer inside one is put back.
     */
    static void seal(Player viewer, String owner, @Nullable Volume box) {
        View view = VIEWS.computeIfAbsent(viewer.getUniqueId(), ignored -> new View());
        synchronized (view) {
            if (box == null) {
                if (view.boxes.remove(owner) == null) return;
            } else {
                if (view.boxes.isEmpty()) {
                    // Everything spawned from now on with a newer id is the scene's; nothing before it is.
                    view.watermark = SpigotReflectionUtil.generateEntityId();
                    view.seen.clear();
                    seed(viewer, view);
                }
                view.boxes.put(owner, box);
            }
            refresh(viewer, view);
            // No box left: everything is back where it is, so nothing needs following until the next one.
            if (view.boxes.isEmpty()) view.seen.clear();
        }
    }

    /** Server-side entities the viewer may be seeing, if that can be read from here. */
    private static final double[] SEED_REACH = {128, 48, 16};

    /**
     * What a viewer already sees when their first box goes up: the server's entities near them. A packet-only
     * entity another plugin spawned before the box (an NPC or hologram) is not known and stays in sight.
     * ponytail: server entities only; mirror the spawn stream for armed-ahead viewers if packet NPCs must hide too.
     */
    private static void seed(Player viewer, View view) {
        if (!org.bukkit.Bukkit.isOwnedByCurrentRegion(viewer)) return;
        org.bukkit.Location at = viewer.getLocation();
        for (double reach : SEED_REACH) {
            try {
                for (org.bukkit.entity.Entity entity : viewer.getWorld().getNearbyEntities(at, reach, reach, reach)) {
                    if (entity.equals(viewer)) continue;
                    org.bukkit.Location where = entity.getLocation();
                    view.seen.put(entity.getEntityId(), new Seen(where.getX(), where.getY(), where.getZ(),
                            where.getYaw(), where.getPitch()));
                }
                return;
            } catch (RuntimeException notThisRegion) {
                // Folia: part of that box belongs to another region; read a smaller one.
                view.seen.clear();
            }
        }
    }

    /** Keeps one entity in a viewer's sight inside their boxes, or lets the boxes park it again. */
    static void spare(Player viewer, int entityId, boolean on) {
        View view = VIEWS.computeIfAbsent(viewer.getUniqueId(), ignored -> new View());
        synchronized (view) {
            if (on ? !view.spared.add(entityId) : !view.spared.remove(entityId)) return;
            refresh(viewer, view);
        }
    }

    /** Parks what should be parked now and puts back what should not. */
    private static void refresh(Player viewer, View view) {
        User user = PacketEvents.getAPI().getPlayerManager().getUser(viewer);
        if (user == null) return;
        view.seen.forEach((id, seen) -> {
            boolean park = shouldPark(view, id, seen);
            if (park == seen.parked) return;
            seen.parked = park;
            try {
                user.sendPacketSilently(teleport(id, seen, park));
            } catch (RuntimeException ignored) {
                // The connection is closing: the client forgets every entity anyway.
            }
        });
    }

    /** Whether a viewer has an entity parked right now: for tests and checks. */
    static boolean parked(UUID viewer, int entityId) {
        View view = VIEWS.get(viewer);
        Seen seen = view == null ? null : view.seen.get(entityId);
        return seen != null && seen.parked;
    }

    /** Follows one outbound packet; parks, or puts back, what it moves. */
    static void onSend(PacketSendEvent event, PacketTypeCommon type, UUID viewer) {
        // Nothing sealed for this viewer: nothing to decode, nothing to remember.
        View view = VIEWS.get(viewer);
        if (view == null || view.boxes.isEmpty()) return;
        if (type == PacketType.Play.Server.SPAWN_ENTITY) {
            spawned(event, view);
        } else if (type == PacketType.Play.Server.ENTITY_RELATIVE_MOVE
                || type == PacketType.Play.Server.ENTITY_RELATIVE_MOVE_AND_ROTATION) {
            movedBy(event, type, view);
        } else if (type == PacketType.Play.Server.ENTITY_TELEPORT) {
            WrapperPlayServerEntityTeleport move = new WrapperPlayServerEntityTeleport(event);
            RelativeFlag relative = move.getRelativeFlags();
            if (relative != null && (relative.has(RelativeFlag.X) || relative.has(RelativeFlag.Y) || relative.has(RelativeFlag.Z))) {
                return;
            }
            movedTo(event, view, move.getEntityId(), move.getPosition(), move.getYaw(), move.getPitch());
        } else if (type == PacketType.Play.Server.ENTITY_POSITION_SYNC) {
            WrapperPlayServerEntityPositionSync sync = new WrapperPlayServerEntityPositionSync(event);
            EntityPositionData values = sync.getValues();
            movedTo(event, view, sync.getId(), values.getPosition(), values.getYaw(), values.getPitch());
        } else if (type == PacketType.Play.Server.DESTROY_ENTITIES) {
            for (int id : new WrapperPlayServerDestroyEntities(event).getEntityIds()) view.seen.remove(id);
        } else if (type == PacketType.Play.Server.SET_PASSENGERS) {
            if (event.getUser() == null) return;
            WrapperPlayServerSetPassengers passengers = new WrapperPlayServerSetPassengers(event);
            boolean carries = false;
            for (int passenger : passengers.getPassengers()) carries |= passenger == event.getUser().getEntityId();
            synchronized (view) {
                Seen seen = view.seen.get(passengers.getEntityId());
                if (seen == null) return;
                seen.carrier = carries;
                if (carries && seen.parked) {
                    seen.parked = false;
                    after(event, teleport(passengers.getEntityId(), seen, false));
                }
            }
        } else if (type == PacketType.Play.Server.JOIN_GAME || type == PacketType.Play.Server.RESPAWN) {
            // A new level on the client: every entity it had is gone.
            view.seen.clear();
        }
    }

    private static void spawned(PacketSendEvent event, View view) {
        WrapperPlayServerSpawnEntity spawn = new WrapperPlayServerSpawnEntity(event);
        int id = spawn.getEntityId();
        Vector3d at = spawn.getPosition();
        Seen seen = new Seen(at.getX(), at.getY(), at.getZ(), spawn.getYaw(), spawn.getPitch());
        boolean player = PacketRuntime.isPlayerEntity(id);
        synchronized (view) {
            // Lifted while this was decoded: nothing to follow any more.
            if (view.boxes.isEmpty()) return;
            seen.own = id > view.watermark && !player;
            view.seen.put(id, seen);
            if (shouldPark(view, id, seen)) {
                seen.parked = true;
                spawn.setPosition(away(seen));
                event.markForReEncode(true);
            }
        }
    }

    private static void movedBy(PacketSendEvent event, PacketTypeCommon type, View view) {
        int id;
        double dx;
        double dy;
        double dz;
        if (type == PacketType.Play.Server.ENTITY_RELATIVE_MOVE) {
            WrapperPlayServerEntityRelativeMove move = new WrapperPlayServerEntityRelativeMove(event);
            id = move.getEntityId();
            dx = move.getDeltaX();
            dy = move.getDeltaY();
            dz = move.getDeltaZ();
        } else {
            WrapperPlayServerEntityRelativeMoveAndRotation move = new WrapperPlayServerEntityRelativeMoveAndRotation(event);
            id = move.getEntityId();
            dx = move.getDeltaX();
            dy = move.getDeltaY();
            dz = move.getDeltaZ();
        }
        synchronized (view) {
            Seen seen = view.seen.get(id);
            if (seen == null) return;
            seen.x += dx;
            seen.y += dy;
            seen.z += dz;
            if (view.boxes.isEmpty() && !seen.parked) return;
            boolean park = shouldPark(view, id, seen);
            if (park == seen.parked) return;
            seen.parked = park;
            // The move itself is let through: the client applies it where the entity is now, then this.
            after(event, teleport(id, seen, park));
        }
    }

    private static void movedTo(PacketSendEvent event, View view, int id, Vector3d at, float yaw, float pitch) {
        synchronized (view) {
            movedToLocked(event, view, id, at, yaw, pitch);
        }
    }

    private static void movedToLocked(PacketSendEvent event, View view, int id, Vector3d at, float yaw, float pitch) {
        Seen seen = view.seen.get(id);
        if (seen == null) return;
        seen.x = at.getX();
        seen.y = at.getY();
        seen.z = at.getZ();
        seen.yaw = yaw;
        seen.pitch = pitch;
        if (view.boxes.isEmpty() && !seen.parked) return;
        boolean park = shouldPark(view, id, seen);
        if (park) {
            // Parked, or parked now: the client is never told where it really is.
            event.setCancelled(true);
            if (!seen.parked) {
                seen.parked = true;
                after(event, teleport(id, seen, true));
            }
            return;
        }
        // Out of every box: this very packet puts it back where it is.
        seen.parked = false;
    }

    private static boolean shouldPark(View view, int id, Seen seen) {
        if (seen.own || seen.carrier || view.boxes.isEmpty() || view.spared.contains(id)) return false;
        for (Volume box : view.boxes.values()) {
            if (box.touches(seen.x - HALF_WIDTH, seen.y, seen.z - HALF_WIDTH, seen.x + HALF_WIDTH, seen.y + HEIGHT,
                    seen.z + HALF_WIDTH)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Where a parked entity is sent: straight up, so it stays in its chunk column. A client only ticks
     * entities in chunks it has loaded, and a teleport back is applied by ticking (interpolation): one
     * parked sideways in an unloaded chunk would never come back.
     */
    private static Vector3d away(Seen seen) {
        return new Vector3d(seen.x, seen.y + PARK, seen.z);
    }

    private static WrapperPlayServerEntityTeleport teleport(int id, Seen seen, boolean park) {
        Vector3d to = park ? away(seen) : new Vector3d(seen.x, seen.y, seen.z);
        return new WrapperPlayServerEntityTeleport(id, to, seen.yaw, seen.pitch, false);
    }

    private static void after(PacketSendEvent event, PacketWrapper<?> packet) {
        User user = event.getUser();
        if (user != null) event.getTasksAfterSend().add(() -> user.sendPacketSilently(packet));
    }

    /** For tests. */
    static @Nullable View viewOf(UUID viewer) {
        return VIEWS.get(viewer);
    }
}
