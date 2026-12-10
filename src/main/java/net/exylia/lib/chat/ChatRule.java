package net.exylia.lib.chat;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.UUID;

/**
 * Decides whether one player may read another's chat message.
 *
 * <p>Asked once per receiver while a message is on its way out, so it must be
 * cheap and must not touch the world: it runs on the chat thread, which is not
 * the main thread.
 *
 * <p>The question is asymmetric on purpose. A rule is free to let a spectator
 * read the players of a match while the players read nothing back.
 *
 * @since 1.89.0
 */
@FunctionalInterface
public interface ChatRule {

    /**
     * Returns whether {@code listener} may read what {@code speaker} said.
     *
     * <p>Never asked about a speaker reading themselves: whoever writes a
     * message always sees it.
     *
     * @param listener the player who would read the message
     * @param speaker  the player who wrote it
     * @return {@code false} to keep the message from this listener
     */
    boolean canHear(@NotNull Player listener, @NotNull Player speaker);

    /**
     * Returns whether {@code listener} may read a line written on another
     * server by {@code speaker}, who is not online here.
     *
     * <p>Asked by {@link Chats#canHear(Player, UUID)} for cross-server chat.
     * The speaker is in no arena, match or event of this server, so a rule
     * that isolates players here usually answers with the listener alone
     * ({@code !inMatch(listener)}). A rule that does not override this has no
     * say over remote lines: the default is {@code true}, which is how
     * cross-server chat behaved before this existed.
     *
     * @param listener the player who would read the message
     * @param speaker  the player who wrote it, on another server
     * @return {@code false} to keep the message from this listener
     * @since 1.786.0
     */
    default boolean canHearRemote(@NotNull Player listener, @NotNull UUID speaker) {
        return true;
    }
}
