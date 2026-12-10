package net.exylia.lib.clan;

import org.jetbrains.annotations.NotNull;

/**
 * A nation: several clans (towns) under one capital clan, whose leader is the king.
 *
 * <p>Only providers that have nations answer one (ExyliaClans does); every other
 * provider answers empty. Two clans of the same nation are allied, and so are the
 * clans of two allied nations: {@link Clans#areAllied} already sees both.
 *
 * @param id            the nation's id
 * @param name          what players read
 * @param capitalClanId the id of the clan that is its capital
 * @since 1.780.0
 */
public record Nation(@NotNull String id, @NotNull String name, @NotNull String capitalClanId) {
}
