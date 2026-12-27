package net.exylia.lib.command.lamp;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Function;

/**
 * The rules {@link ExyliaLamp}'s arguments read by, with no Lamp type in them.
 *
 * <p>Kept apart so they can be tested without a server and called from a plugin that still builds its own
 * Lamp: an id typed in any casing answers with its own, a near miss is offered back, a name with a space is
 * quoted, and a player name is whatever the server calls them ({@code *Bedrock}, {@code .Bedrock}) but never a
 * vanilla selector.
 *
 * @since 1.730.0
 */
public final class Choices {

    private Choices() {
        throw new AssertionError("No instances.");
    }

    /**
     * The value as the set spells it.
     *
     * @param typed what was typed
     * @param ids   every accepted value
     * @return the accepted value equal to {@code typed} ignoring case, or {@code null}
     */
    public static @Nullable String canonical(@NotNull String typed, @NotNull Collection<String> ids) {
        if (ids.contains(typed)) {
            return typed;
        }
        for (String id : ids) {
            if (id.equalsIgnoreCase(typed)) {
                return id;
            }
        }
        return null;
    }

    /**
     * The accepted values closest to a miss: those starting with it, then those holding it, then those one or two
     * typos away.
     *
     * @param typed what was typed
     * @param ids   every accepted value
     * @param limit how many to return at most
     * @return the closest values, best first; empty when nothing is close
     */
    public static @NotNull List<String> closest(@NotNull String typed, @NotNull Collection<String> ids, int limit) {
        return closest(typed, ids, limit, typed.length() <= 3 ? 1 : 2);
    }

    /**
     * {@link #closest(String, Collection, int)} with how many typos a near miss may have.
     *
     * @param typos one or two; more than two are never matched
     * @since 1.811.0
     */
    public static @NotNull List<String> closest(@NotNull String typed, @NotNull Collection<String> ids, int limit, int typos) {
        String wanted = typed.toLowerCase(Locale.ROOT);
        record Scored(String id, int score) {
        }
        List<Scored> scored = new ArrayList<>();
        for (String id : ids) {
            String lower = id.toLowerCase(Locale.ROOT);
            int score;
            if (!wanted.isEmpty() && lower.startsWith(wanted)) score = 0;
            else if (!wanted.isEmpty() && lower.contains(wanted)) score = 1;
            else if (distance(wanted, lower) <= typos) score = 2;
            else continue;
            scored.add(new Scored(id, score));
        }
        return scored.stream()
                .sorted(Comparator.comparingInt(Scored::score).thenComparing(Scored::id, String.CASE_INSENSITIVE_ORDER))
                .limit(limit)
                .map(Scored::id)
                .toList();
    }

    /**
     * A suggestion as the client must send it back: quoted when it holds a space (a Bedrock name on a server that
     * keeps them), as is otherwise.
     *
     * @param value the value to offer
     * @return the value, quoted when needed
     */
    public static @NotNull String quoted(@NotNull String value) {
        return value.indexOf(' ') < 0 ? value : '"' + value.replace("\"", "") + '"';
    }

    /**
     * Whether a typed player argument is a vanilla selector ({@code @a}, {@code @p}...), which these arguments
     * never accept: no Minecraft name starts with {@code @}.
     *
     * @param typed what was typed
     * @return whether it starts with {@code @}
     */
    public static boolean isSelector(@NotNull String typed) {
        return typed.startsWith("@");
    }

    /** What a list argument takes for "every one": suggested in this order. */
    public static final List<String> ALL = List.of("all", "*");

    /**
     * Whether a list argument was given "every one" ({@code all} or {@code *}). A Bedrock name is {@code *Steve},
     * never a bare {@code *}, so nobody's name is taken by it.
     *
     * @param typed what was typed
     * @return whether it means all of them
     * @since 1.733.0
     */
    public static boolean isAll(@NotNull String typed) {
        return typed.equals("*") || typed.equalsIgnoreCase("all");
    }

    /**
     * Finds a player by what was typed: their exact name in any casing, or their id. Selectors and blanks find
     * nobody.
     *
     * @param typed  what was typed
     * @param byName the server's exact, case-insensitive name lookup
     * @param byId   the server's id lookup
     * @param <P>    the player type
     * @return the player, or {@code null}
     */
    public static <P> @Nullable P player(@NotNull String typed,
                                         @NotNull Function<String, P> byName,
                                         @NotNull Function<UUID, P> byId) {
        if (typed.isBlank() || isSelector(typed)) {
            return null;
        }
        P found = byName.apply(typed);
        if (found != null) {
            return found;
        }
        UUID id = uuid(typed);
        return id == null ? null : byId.apply(id);
    }

    /**
     * The id a typed value spells, if it is one.
     *
     * @param typed what was typed
     * @return the id, or {@code null}
     */
    public static @Nullable UUID uuid(@NotNull String typed) {
        if (typed.length() != 36) {
            return null;
        }
        try {
            return UUID.fromString(typed);
        } catch (IllegalArgumentException notAnId) {
            return null;
        }
    }

    private static int distance(String a, String b) {
        if (Math.abs(a.length() - b.length()) > 2) {
            return Integer.MAX_VALUE;
        }
        int[] previous = new int[b.length() + 1];
        int[] current = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) previous[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            current[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                current[j] = Math.min(Math.min(current[j - 1] + 1, previous[j] + 1), previous[j - 1] + cost);
            }
            int[] swap = previous;
            previous = current;
            current = swap;
        }
        return previous[b.length()];
    }
}
