package net.exylia.lib.network;

import net.exylia.lib.config.Comment;

/**
 * What a lobby tells a group {@link Seats} routes. A plugin embeds it in its own messages, worded
 * for its game. {@code %mode%} is the mode's id (or what {@link Seats#route} was given as its name),
 * {@code %server%} the chosen server.
 *
 * @param sending  to every member of the group, as they are sent
 * @param noServer no server of the network takes the group now
 * @param failed   the chosen server did not answer, or the move failed
 * @param busy     a second join while the first one is still being placed
 * @since 1.785.0
 */
public record SeatMessages(
        @Comment("To every member of the group, as they are sent. %server%, %mode%.")
        String sending,
        @Comment("No server of the network takes the group now. %mode%.")
        String noServer,
        @Comment("The chosen server did not answer, or the move failed. %server%.")
        String failed,
        @Comment("A second join while the first one is still being placed.")
        String busy) {

    private static final String NO = "[sound:ENTITY_VILLAGER_NO|1.0|1.0]";

    /** The library's English lines. */
    public SeatMessages() {
        this("[sound:ENTITY_EXPERIENCE_ORB_PICKUP|1.0|1.2]%prefix% {letters}Sending you to {primary}%server% {letters}for {highlight}%mode%{letters}...",
                NO + "%prefix% {error}No server has room for {highlight}%mode% {error}right now.",
                NO + "%prefix% {error}Could not reach {highlight}%server%{error}. Try again in a moment.",
                NO + "%prefix% {error}Already finding you a server.");
    }
}
