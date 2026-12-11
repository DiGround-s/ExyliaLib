package net.exylia.lib.tablist.internal;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.player.GameMode;
import com.github.retrooper.packetevents.protocol.player.UserProfile;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoRemove;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate.Action;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate.PlayerInfo;
import net.exylia.lib.packet.internal.Broadcast;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

/**
 * The fake entries of a tab grid, one viewer at a time. Written in the
 * server's format; ViaVersion and ViaBackwards translate them for each client,
 * 1.8 included (a profile name of 3 characters, the text as a display name).
 *
 * <p>Only {@link TabRuntime} calls this, and only after {@link #ready()}:
 * without PacketEvents the class cannot load.
 */
final class GridPackets {

    /** Full bars: a client always draws a ping icon, and a red cross reads as a lost connection. */
    private static final int LATENCY = 0;

    private GridPackets() {
    }

    static boolean ready() {
        try {
            return PacketEvents.getAPI() != null && PacketEvents.getAPI().isLoaded()
                    && net.exylia.lib.internal.PacketEventsVersion.agrees();
        } catch (Throwable absent) {
            return false;
        }
    }

    /** Adds all 80 entries. */
    static void show(Player viewer, Component[] cells) {
        boolean ordered = PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_21_2);
        EnumSet<Action> actions = EnumSet.of(Action.ADD_PLAYER, Action.UPDATE_GAME_MODE, Action.UPDATE_LISTED,
                Action.UPDATE_LATENCY, Action.UPDATE_DISPLAY_NAME);
        if (ordered) {
            actions.add(Action.UPDATE_LIST_ORDER);
        }
        List<PlayerInfo> entries = new ArrayList<>(TabGrid.SLOTS);
        for (int i = 0; i < TabGrid.SLOTS; i++) {
            entries.add(new PlayerInfo(new UserProfile(TabGrid.id(i), TabGrid.name(i)), true, LATENCY,
                    GameMode.SURVIVAL, cells[i], null, TabGrid.order(i)));
        }
        Broadcast.send(viewer, new WrapperPlayServerPlayerInfoUpdate(actions, entries));
    }

    /** Re-sends the text of the given slots. */
    static void update(Player viewer, int[] slots, Component[] cells) {
        List<PlayerInfo> entries = new ArrayList<>(slots.length);
        for (int slot : slots) {
            entries.add(new PlayerInfo(new UserProfile(TabGrid.id(slot), TabGrid.name(slot)), true, LATENCY,
                    GameMode.SURVIVAL, cells[slot], null, TabGrid.order(slot)));
        }
        Broadcast.send(viewer, new WrapperPlayServerPlayerInfoUpdate(EnumSet.of(Action.UPDATE_DISPLAY_NAME), entries));
    }

    /** Removes the 80 entries: the real players come back. */
    static void hide(Player viewer) {
        List<UUID> ids = new ArrayList<>(TabGrid.SLOTS);
        for (int i = 0; i < TabGrid.SLOTS; i++) {
            ids.add(TabGrid.id(i));
        }
        Broadcast.send(viewer, new WrapperPlayServerPlayerInfoRemove(ids));
    }
}
