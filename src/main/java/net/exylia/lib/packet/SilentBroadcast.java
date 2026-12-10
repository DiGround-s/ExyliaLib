package net.exylia.lib.packet;

import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import net.exylia.lib.packet.internal.Broadcast;
import net.exylia.lib.packet.internal.PacketRuntime;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.Collection;
import java.util.List;

/**
 * Sends one PacketEvents packet to many players, written once and past every packet listener.
 *
 * <p>For a packet a plugin built in its final shape and sends often, such as an animation frame to everyone
 * tracking a player: the fields are serialised once and every viewer gets a duplicate of the same bytes, instead
 * of one write per viewer. Silent means no {@code PacketSendEvent} fires for it, this library's listeners
 * included, so nothing decodes and rewrites it on its way out. Behind a proxy, or with one viewer, it falls back
 * to one silent write per viewer.
 *
 * <pre>{@code
 * var frame = new WrapperPlayServerEntityEquipment(wearer.getEntityId(), pieces);
 * SilentBroadcast.send(wearer.getTrackedBy(), frame);   // the wrapper is spent afterwards
 * }</pre>
 *
 * <p>Only for plugins that already use PacketEvents: the signature names it. Without PacketEvents installed it
 * does nothing. Any thread; players who left are skipped, and a fake player without a connection is skipped.
 *
 * @since 1.785.0
 */
public final class SilentBroadcast {

    private SilentBroadcast() {
        throw new AssertionError("No instances.");
    }

    /**
     * Sends the packet to every viewer, silently.
     *
     * @param viewers who it goes to
     * @param packet  written here and not reusable afterwards
     */
    public static void send(@NotNull Collection<? extends Player> viewers, @NotNull PacketWrapper<?> packet) {
        if (viewers.isEmpty() || !PacketRuntime.isAvailable()) {
            return;
        }
        Broadcast.sendSilently(List.copyOf(viewers), packet);
    }
}
