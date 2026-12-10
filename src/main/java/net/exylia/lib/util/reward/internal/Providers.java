package net.exylia.lib.util.reward.internal;

import net.exylia.lib.economy.Economy;
import net.exylia.lib.economy.EconomyResponse;
import net.exylia.lib.economy.Transaction;
import net.exylia.lib.placeholder.Placeholders;
import net.exylia.lib.task.TaskScheduler;
import net.exylia.lib.text.Text;
import net.exylia.lib.util.Effects;
import net.exylia.lib.util.reward.RewardEntry;
import net.exylia.lib.util.reward.RewardOutcome;
import net.exylia.lib.util.reward.RewardResult;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandException;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.math.BigDecimal;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Handing one reward to one player.
 *
 * <p>Every method here runs on the thread that owns the player: the runtime puts
 * it there. None of them decide whether the reward <em>should</em> be given, only
 * how.
 *
 * <p>The one exception is a command reward. A regionised server dispatches
 * commands on the global tick thread and throws {@code IllegalStateException:
 * Dispatching command async} anywhere else, and the thread that owns a player is
 * their region's, not the global one. So a command is handed to the scheduler,
 * which runs it in place when this already is the global thread and hops when it
 * is not.
 */
public final class Providers {

    private Providers() {
        throw new AssertionError("No instances.");
    }

    /** What to do with an item that did not fit. Set by the runtime. */
    public interface Overflow {
        /**
         * Called with how many were left over.
         *
         * @param player    who was receiving it
         * @param entry     the reward
         * @param remaining how many did not fit
         * @return how the reward ended
         */
        @NotNull RewardOutcome leftOver(@NotNull Player player,
                                        @NotNull RewardEntry entry,
                                        int remaining);
    }

    /**
     * Gives a reward.
     *
     * @param entry    the reward
     * @param player   who gets it
     * @param amount   how many, already rolled
     * @param overflow what to do with an item that does not fit
     * @param items    how an item reaches a player
     * @param tasks    the owner's scheduler, for the one reward that cannot run here
     * @return how it ended
     */
    public static @NotNull RewardResult give(@NotNull RewardEntry entry,
                                             @NotNull Player player,
                                             int amount,
                                             @NotNull Overflow overflow,
                                             @NotNull ItemGiver items,
                                             @NotNull TaskScheduler tasks) {
        return give(entry, player, amount, overflow, items, tasks, null);
    }

    /**
     * As above, for a reward belonging to a plugin, so a message's
     * {@code %prefix%} is that plugin's.
     *
     * @param owner the plugin giving it; {@code null} leaves {@code %prefix%} alone
     */
    public static @NotNull RewardResult give(@NotNull RewardEntry entry,
                                             @NotNull Player player,
                                             int amount,
                                             @NotNull Overflow overflow,
                                             @NotNull ItemGiver items,
                                             @NotNull TaskScheduler tasks,
                                             @org.jetbrains.annotations.Nullable org.bukkit.plugin.Plugin owner) {
        try {
            return switch (entry.type()) {
                case COMMAND -> command(entry, player, tasks);
                case MESSAGE -> message(entry, player, owner);
                case ITEM -> item(entry, player, amount, overflow, items);
                case ECONOMY -> economy(entry, player, amount, owner);
                case EXPERIENCE -> experience(entry, player, amount);
                case POTION -> potion(entry, player);
            };
        } catch (RuntimeException failure) {
            // Per reward, so one bad row does not cost a player the rest of the
            // list. Commons caught this too, but only around the future, so a
            // cast that threw synchronously still killed the whole batch.
            return RewardResult.failed(entry, "could not be given", failure);
        }
    }

    // ------------------------------------------------------------------ types

    private static RewardResult command(RewardEntry entry, Player player, TaskScheduler tasks) {
        String command = entry.command();
        if (command == null || command.isBlank()) {
            return RewardResult.failed(entry, "names no command");
        }
        // Each value goes in as one argument: the console runs this with every permission, and a
        // nickname or clan tag with spaces in it must not add arguments of its own.
        String resolved = Placeholders.renderValuesFirst(Placeholders.compile(command), player, java.util.Map.of(),
                net.exylia.lib.command.CommandLine::asArgument).trim();
        if (resolved.startsWith("/")) {
            resolved = resolved.substring(1);
        }
        if (resolved.isEmpty()) {
            return RewardResult.failed(entry, "resolves to an empty command");
        }
        // Dispatched through the scheduler rather than called here: on a
        // regionised server this thread is the player's region and dispatching
        // from it throws. `execute` runs the command in place when this already
        // is the right thread, which is every ordinary server and most of a
        // regionised one, and only hops when it is not.
        String queued = resolved;
        AtomicReference<Boolean> ran = new AtomicReference<>();
        try {
            tasks.execute(() -> ran.set(Bukkit.dispatchCommand(Bukkit.getConsoleSender(), queued)));
        } catch (CommandException failure) {
            // The command's own plugin threw or is disabled. That is a fault in
            // the command, not in the library, so it is reported as one line
            // naming it, without a stack trace that repeats for every player.
            return RewardResult.failed(entry, "could not run \"" + queued + "\": " + failure.getMessage());
        }

        Boolean answer = ran.get();
        if (answer == null) {
            // It was queued for the global thread, so whether the console takes
            // it is not known yet and cannot be waited for without holding a
            // region tick. The reward counts as given; a command the console
            // refuses is reported by the server itself.
            return RewardResult.given(entry);
        }
        return answer
                ? RewardResult.given(entry)
                : RewardResult.failed(entry, "the console refused \"" + queued + "\"");
    }

    private static RewardResult message(RewardEntry entry, Player player, org.bukkit.plugin.Plugin owner) {
        String message = entry.message();
        if (message == null) {
            return RewardResult.failed(entry, "names no message");
        }
        (owner == null ? Text.of(message) : Text.from(owner, message)).forPlayer(player).send(player);
        return RewardResult.given(entry);
    }

    private static RewardResult item(RewardEntry entry, Player player, int amount,
                                     Overflow overflow, ItemGiver items) {
        String snapshot = entry.itemSnapshot();
        if (snapshot == null || snapshot.isBlank()) {
            return RewardResult.failed(entry, "names no item");
        }
        int remaining = items.give(player, snapshot, amount);
        if (remaining == ItemGiver.UNREADABLE) {
            return RewardResult.failed(entry, "has an item that could not be read");
        }
        if (remaining == 0) {
            return RewardResult.given(entry);
        }
        RewardOutcome outcome = overflow.leftOver(player, entry, remaining);
        return outcome == RewardOutcome.GIVEN
                ? RewardResult.given(entry)
                : RewardResult.skipped(entry, outcome);
    }

    private static RewardResult economy(RewardEntry entry, Player player, int amount,
                                        @Nullable org.bukkit.plugin.Plugin owner) {
        BigDecimal money = money(entry, amount);
        if (money == null) {
            return RewardResult.failed(entry, "has an amount that is not a number: " + entry.value());
        }
        if (money.signum() <= 0) {
            return RewardResult.failed(entry, "pays nothing");
        }
        if (!Economy.isAvailable()) {
            return RewardResult.failed(entry, "pays money but no economy is installed");
        }
        // Filed under the plugin giving it (rewards:reward, crates:reward), so the
        // ledger tells a daily reward from a quest from a crate instead of "api".
        Transaction why = owner == null ? Transaction.of("reward") : Transaction.of(owner, "reward");
        EconomyResponse response = Economy.of(entry.currency())
                .deposit(player.getUniqueId(), money, why);
        return response.isSuccess()
                ? RewardResult.given(entry)
                : RewardResult.failed(entry, "the economy refused it: " + response.message());
    }

    private static RewardResult experience(RewardEntry entry, Player player, int amount) {
        Integer points = entry.isRanged() ? amount : integer(entry.value());
        if (points == null) {
            return RewardResult.failed(entry, "has an amount that is not a number: " + entry.value());
        }
        if (points <= 0) {
            return RewardResult.failed(entry, "grants no experience");
        }
        player.giveExp(points);
        return RewardResult.given(entry);
    }

    private static RewardResult potion(RewardEntry entry, Player player) {
        String effect = entry.value();
        if (effect == null || effect.isBlank()) {
            return RewardResult.failed(entry, "names no effect");
        }
        // One effect per line since 1.210.0; a line nothing reads fails the reward before any is given.
        List<String> lines = effect.lines().filter(line -> !line.isBlank()).toList();
        for (String line : lines) {
            if (Effects.parse(line) == null) {
                return RewardResult.failed(entry, "has an effect that could not be read: " + line);
            }
        }
        Effects.apply(player, lines);
        return RewardResult.given(entry);
    }

    // ----------------------------------------------------------------- values

    private static @Nullable BigDecimal money(RewardEntry entry, int amount) {
        if (entry.isRanged()) {
            return BigDecimal.valueOf(amount);
        }
        String written = entry.value();
        if (written == null || written.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(written.trim());
        } catch (NumberFormatException notANumber) {
            return null;
        }
    }

    private static @Nullable Integer integer(@Nullable String written) {
        if (written == null || written.isBlank()) {
            return null;
        }
        try {
            return Integer.valueOf(written.trim());
        } catch (NumberFormatException notANumber) {
            return null;
        }
    }

}
