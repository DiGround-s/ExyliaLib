package net.exylia.lib.network;

import org.jetbrains.annotations.NotNull;

import java.time.Duration;

/**
 * This server's place in a {@link Seats} network. A plugin keeps these in its own
 * {@code network.yml} (worded for its game) and hands them over as a supplier, so a reload applies.
 *
 * @param lobby       this server sends joining groups to the game server that should take them
 * @param game        this server runs matches and holds seats lobbies ask for
 * @param returnHome  players a lobby sent here go back to it ({@link Seats#sendHome})
 * @param arrivalWait how long held seats wait for the group
 * @since 1.785.0
 */
public record SeatSettings(boolean lobby, boolean game, boolean returnHome, @NotNull Duration arrivalWait) {

    /** One server that does everything: not a lobby, a game server, players return home, 30 seconds. */
    public SeatSettings() {
        this(false, true, true, Duration.ofSeconds(30));
    }
}
