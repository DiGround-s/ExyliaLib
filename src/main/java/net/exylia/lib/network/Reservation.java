package net.exylia.lib.network;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * A lobby asking a game server to hold seats for a group on its way there; see {@link Seats}.
 *
 * @param request the id the answer goes back under
 * @param lobby   the server that asked (filled in on arrival, blank when encoded)
 * @param mode    which mode the seats are for
 * @param note    anything else the game side needs (a role preference), or {@code null}
 * @param players the group, leader first
 * @since 1.785.0
 */
public record Reservation(@NotNull String request, @NotNull String lobby, @NotNull String mode,
                          @Nullable String note, @NotNull List<UUID> players) {

    public Reservation {
        players = List.copyOf(players);
        if (note != null && note.isBlank()) note = null;
    }

    /** {@code <request>|<mode>|<note>|<uuid,uuid,...>}; the note may not hold {@code |}. */
    @NotNull String encode() {
        StringBuilder out = new StringBuilder(request).append('|').append(mode).append('|')
                .append(note == null ? "" : note).append('|');
        for (int i = 0; i < players.size(); i++) out.append(i == 0 ? "" : ",").append(players.get(i));
        return out.toString();
    }

    /** The reservation a frame carries, or {@code null} for a broken one. */
    static @Nullable Reservation parse(@NotNull String lobby, @NotNull String payload) {
        String[] parts = payload.split("\\|", -1);
        if (parts.length != 4 || parts[0].isBlank() || parts[1].isBlank() || parts[3].isBlank()) return null;
        List<UUID> players = new ArrayList<>();
        try {
            for (String id : parts[3].split(",")) players.add(UUID.fromString(id));
        } catch (IllegalArgumentException unreadable) {
            return null;
        }
        return new Reservation(parts[0], lobby, parts[1], parts[2], players);
    }
}
