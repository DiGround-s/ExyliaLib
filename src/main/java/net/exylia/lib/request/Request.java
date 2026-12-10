package net.exylia.lib.request;

import org.jetbrains.annotations.NotNull;

import java.util.UUID;

/**
 * One pending request: who sent it, to whom, and what it is about.
 *
 * @param from      the sender
 * @param fromName  the sender's name when it was sent
 * @param to        the player who answers it
 * @param toName    their name when it was sent
 * @param payload   what the plugin attached (a duel's kit, a teleport's direction)
 * @param sentAt    when it was sent, epoch millis
 * @param expiresAt when it stops waiting, epoch millis
 * @param <T>       the payload's type
 * @since 1.785.0
 */
public record Request<T>(@NotNull UUID from, @NotNull String fromName, @NotNull UUID to, @NotNull String toName,
                         @NotNull T payload, long sentAt, long expiresAt) {

    /** Whether a player sent or receives it. */
    public boolean involves(@NotNull UUID player) {
        return from.equals(player) || to.equals(player);
    }
}
