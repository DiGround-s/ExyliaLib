package net.exylia.lib.input;

import net.exylia.lib.task.TaskScheduler;
import net.exylia.lib.task.Tasks;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;

/**
 * Builder factory bound to one plugin owner.
 *
 * <p>Every request created here carries the exact Bukkit plugin name into its
 * session. That ownership is what lets {@link Inputs#release(String)} complete
 * pending futures before a disabled plugin's classloader can be retained.
 *
 * @since 1.31.0
 */
public final class PluginInputs {

    private final Plugin plugin;
    private final String pluginName;

    PluginInputs(Plugin plugin) {
        this.plugin = Inputs.require(plugin, "plugin");
        this.pluginName = Inputs.requireText(plugin.getName(), "plugin name");
    }

    /** Returns the plugin that owns requests created by this view. */
    public @NotNull Plugin plugin() {
        return plugin;
    }

    /**
     * Runs what to do with an answer on the player's own thread, and what to do
     * when they backed out.
     *
     * <p>A request finishes on whichever thread its transport answered on, and
     * the two things a caller does next — open a menu, edit what the player is
     * holding — belong to the player's thread. {@code abandoned} runs only for
     * {@link InputOutcome#CANCELLED}: the player chose to leave, so reopening
     * the screen they came from is what they expect. A timeout, a disconnect,
     * a newer request or a shutdown reopens nothing, because there is nobody
     * waiting for it or something else already owns the screen.
     *
     * <pre>{@code
     * inputs.answered(player, inputs.text(player, "Name the home").open(),
     *         name -> homes.create(player, name),
     *         () -> homesMenu.open(player));
     * }</pre>
     *
     * @param player    who was asked
     * @param asked     the request's {@code open()}
     * @param accepted  runs with the answer, on the player's thread
     * @param abandoned runs when the player cancelled, on the player's thread; may be {@code null}
     * @param <T>       the type asked for
     * @since 1.163.0
     */
    public <T> void answered(@NotNull Player player, @NotNull CompletionStage<InputResult<T>> asked,
                             @NotNull Consumer<? super T> accepted, @Nullable Runnable abandoned) {
        TaskScheduler tasks = Tasks.of(plugin);
        asked.thenAccept(result -> result
                .ifCompleted(value -> tasks.runAtEntity(player, () -> accepted.accept(value)))
                .otherwise(outcome -> {
                    if (abandoned != null && outcome == InputOutcome.CANCELLED) {
                        tasks.runAtEntity(player, abandoned);
                    }
                }));
    }

    /**
     * Closes the window, asks for a confirmation and runs one of two things: {@code yes} only on a yes,
     * {@code back} on a no or when the player left the question.
     *
     * <p>{@link #answered} hands a no over as the answer it is, so every caller has to remember to check it;
     * this is that check, written once. A timeout, a disconnect, a newer request or a shutdown runs neither.
     *
     * <pre>{@code
     * inputs.confirmed(player, inputs.confirm(player, "Delete the kit?").dangerous(),
     *         () -> { kits.delete(id); openList(player); },
     *         () -> openKit(player, id));
     * }</pre>
     *
     * @param player who is asked, called from their own thread
     * @param ask    the confirmation, not opened yet
     * @param yes    runs when they accepted, on the player's thread
     * @param back   runs when they said no or left, on the player's thread; may be {@code null}
     * @since 1.811.0
     */
    public void confirmed(@NotNull Player player, @NotNull ConfirmInput ask,
                          @NotNull Runnable yes, @Nullable Runnable back) {
        Inputs.require(yes, "yes");
        player.closeInventory();
        answered(player, ask.open(), accepted -> {
            if (accepted) {
                yes.run();
            } else if (back != null) {
                back.run();
            }
        }, back);
    }

    /** Starts a free-form text request. */
    public @NotNull TextInput text(@NotNull Player player, @NotNull String prompt) {
        return new TextInput(pluginName, player, prompt, InputParser.text());
    }

    /** Starts a strict lowercase identifier request. */
    public @NotNull TextInput id(@NotNull Player player, @NotNull String prompt) {
        return new TextInput(pluginName, player, prompt, InputParser.id());
    }

    /** Starts a forgiving slug request derived from display text. */
    public @NotNull TextInput slug(@NotNull Player player, @NotNull String prompt) {
        return new TextInput(pluginName, player, prompt, InputParser.slug());
    }

    /** Starts a whole-number request. */
    public @NotNull NumberInput<Long> integer(@NotNull Player player, @NotNull String prompt) {
        return new NumberInput<>(pluginName, player, prompt, InputParser.integer());
    }

    /** Starts an exact-decimal request, avoiding binary floating-point loss. */
    public @NotNull NumberInput<BigDecimal> decimal(@NotNull Player player,
                                                     @NotNull String prompt) {
        return new NumberInput<>(pluginName, player, prompt, InputParser.decimal());
    }

    /** Starts a player-formatted precise amount request. */
    public @NotNull AmountInput amount(@NotNull Player player, @NotNull String prompt) {
        return new AmountInput(pluginName, player, prompt);
    }

    /** Starts a duration request. */
    public @NotNull DurationInput duration(@NotNull Player player, @NotNull String prompt) {
        return new DurationInput(pluginName, player, prompt);
    }

    /** Starts a non-destructive yes-or-no request. */
    public @NotNull FlagInput flag(@NotNull Player player, @NotNull String prompt) {
        return new FlagInput(pluginName, player, prompt);
    }

    /** Starts an explicit confirmation that transports may render prominently. */
    public @NotNull ConfirmInput confirm(@NotNull Player player, @NotNull String prompt) {
        return new ConfirmInput(pluginName, player, prompt);
    }

    /** Starts a typed single-choice request over a non-empty snapshot. */
    public <T> @NotNull ChoiceInput<T> choice(@NotNull Player player,
                                               @NotNull String prompt,
                                               @NotNull Collection<T> choices) {
        return new ChoiceInput<>(pluginName, player, prompt, choices);
    }

    /** Starts a typed searchable request over a non-empty snapshot. */
    public <T> @NotNull SearchInput<T> search(@NotNull Player player,
                                               @NotNull String prompt,
                                               @NotNull Collection<T> choices) {
        return new SearchInput<>(pluginName, player, prompt, choices);
    }

    /**
     * Starts a searchable request whose results come from a paged source.
     *
     * <p>Nothing is held in memory but the page on screen, so this is the shape
     * for a catalogue rather than a list: a table, an HTTP API, a registry too
     * large to snapshot. The source is required before opening.
     */
    public <T> @NotNull SearchInput<T> search(@NotNull Player player,
                                               @NotNull String prompt) {
        return new SearchInput<>(pluginName, player, prompt);
    }

    /**
     * Starts a request for an icon: a material, the item in hand, or a head.
     *
     * <p>Answers with a {@code material} value, which is what a menu file
     * writes and what a column stores.
     */
    public @NotNull IconInput icon(@NotNull Player player, @NotNull String prompt) {
        return new IconInput(this, player, prompt);
    }

    /**
     * Starts a request for a colour: a palette token or a {@code #rrggbb}.
     *
     * @since 1.458.0
     */
    public @NotNull ColourInput colour(@NotNull Player player, @NotNull String prompt) {
        return new ColourInput(this, player, prompt);
    }

    /**
     * Starts a request for an item, answered with the item itself.
     *
     * <p>Use it where the stack matters rather than how it looks: a recipe's
     * input, a price, an amount somebody has to hold. {@link #icon} is the one
     * for something that is only drawn.
     *
     * @since 1.149.0
     */
    public @NotNull ItemInput item(@NotNull Player player, @NotNull String prompt) {
        return new ItemInput(this, player, prompt);
    }

    /**
     * Starts a request for a position in a menu, drawn as a grid of buttons.
     *
     * <p>Use it wherever a layout has numbered positions: the player points at
     * a free one instead of counting slots and typing the number.
     *
     * @param slots how many positions the layout has
     * @since 1.154.0
     */
    public @NotNull SlotInput slot(@NotNull Player player, @NotNull String prompt, int slots) {
        return new SlotInput(pluginName, player, prompt, slots);
    }

    /** Starts a multi-field form. */
    public @NotNull FormInput form(@NotNull Player player, @NotNull String prompt) {
        return new FormInput(pluginName, player, prompt);
    }
}
