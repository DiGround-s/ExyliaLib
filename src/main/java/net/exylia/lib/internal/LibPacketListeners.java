package net.exylia.lib.internal;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerCommon;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The PacketEvents listeners the library installs for the life of the server, so they can be taken back on disable.
 *
 * <p>PacketEvents outlives the library on the way down (the library depends on it), and it keeps calling every
 * listener it holds. A listener left behind after the library's jar is closed throws
 * {@code zip file closed} on every packet of every player, flooding the console until the server stops. This matters
 * most when the library fails to enable: Paper disables it straight away, while listeners installed earlier in
 * {@code onEnable} are still registered.
 */
public final class LibPacketListeners {

    private static final List<PacketListenerCommon> INSTALLED = new CopyOnWriteArrayList<>();

    private LibPacketListeners() {
        throw new AssertionError("No instances.");
    }

    /**
     * Registers {@code listener} with PacketEvents and remembers it for {@link #unregisterAll()}.
     *
     * @param listener the listener to install
     * @param <T>      the listener's type
     * @return the same listener, for assignment
     */
    public static <T extends PacketListenerCommon> T register(T listener) {
        PacketEvents.getAPI().getEventManager().registerListener(listener);
        INSTALLED.add(listener);
        return listener;
    }

    /**
     * Unregisters every listener installed through {@link #register}. Safe to call when PacketEvents is absent or
     * already shut down.
     */
    public static void unregisterAll() {
        for (PacketListenerCommon listener : INSTALLED) {
            try {
                PacketEvents.getAPI().getEventManager().unregisterListener(listener);
            } catch (Throwable ignored) {
                // PacketEvents missing or already stopped: nothing left to call the listener.
            }
        }
        INSTALLED.clear();
    }
}
