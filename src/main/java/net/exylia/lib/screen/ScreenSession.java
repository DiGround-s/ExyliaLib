package net.exylia.lib.screen;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * One open {@link Screen}: its viewer and its state.
 *
 * <pre>{@code
 * Node.text("{letters}Duels").onClick(event -> event.session().set("tab", "duels"));
 * ...
 * String tab = session.state("tab", "queue");   // inside the render function
 * }</pre>
 *
 * <p>State is what the screen itself remembers (the open tab, a page, a picked row); it lives as long as the
 * session and is gone when it closes. Every method is safe from any thread.
 *
 * @since 1.483.0
 */
public interface ScreenSession {

    /** Who is looking at it. */
    @NotNull Player viewer();

    /** The screen being shown. */
    @NotNull Screen screen();

    /**
     * One of the library's lines, in the language of the plugin this screen belongs to.
     *
     * @since 1.543.0
     */
    default @NotNull String phrase(@NotNull String english) {
        return net.exylia.lib.text.Phrases.tr(english);
    }

    /** A value this session remembers, or {@code fallback} when none is set. */
    <T> @NotNull T state(@NotNull String key, @NotNull T fallback);

    /** Remembers a value ({@code null} forgets it) and redraws. */
    void set(@NotNull String key, @Nullable Object value);

    /** Draws again now rather than at the next second. */
    void redraw();

    /** Whether it is still open. */
    boolean open();

    /** Closes it; its {@link Screen#onClose} runs. */
    void close();

    /**
     * Shows a short line at the top of the screen for three seconds, above everything, without taking the
     * pointer: feedback for something that just happened ("Joined the queue"). Written with {@code Text}.
     *
     * @since 1.488.0
     */
    default void toast(@NotNull String text) {
    }

    /**
     * Steps the screen aside while an input runs, so a chat prompt or a dialog is not drawn behind it, and brings
     * it back, with its state and page, once the input ends however it ends. Set values in {@code thenAccept} as
     * usual: they show when the screen comes back.
     *
     * <pre>{@code session.aside(() -> Inputs.of(plugin).text(player, "Search").open())
     *         .thenAccept(result -> result.ifCompleted(query -> session.set("query", query)));}</pre>
     *
     * @since 1.490.0
     */
    default <T> java.util.concurrent.@NotNull CompletionStage<T> aside(
            java.util.function.@NotNull Supplier<? extends java.util.concurrent.CompletionStage<T>> input) {
        return input.get();
    }

    /**
     * A toast in a tone: {@code success}, {@code error}, {@code info} or {@code warning} colour its edge and play a
     * quiet sound for success and error. Up to three show at once, newest at the bottom.
     *
     * @since 1.496.0
     */
    default void toast(@NotNull String tone, @NotNull String text) {
        toast(text);
    }

    /**
     * Asks a yes-or-no question in a dialog drawn on the screen itself (no window, no chat): {@code yes} runs on the
     * viewer's thread when they confirm; Cancel, a click outside or Shift does nothing.
     *
     * @param question  what is asked, written with {@code Text}
     * @param dangerous whether confirming destroys something: the button is drawn in the error tone
     * @param yesLabel  the confirm button's words, {@code null} for "Confirm"
     * @param noLabel   the cancel button's words, {@code null} for "Cancel"
     * @since 1.496.0
     */
    default void confirm(@NotNull String question, boolean dangerous, @Nullable String yesLabel,
                         @Nullable String noLabel, java.util.function.@NotNull Consumer<ScreenSession> yes) {
    }

    /**
     * Asks for a line of text through the library's inputs (a dialog from 1.21.6, a chat prompt before), the
     * screen stepped aside meanwhile. Completes with the answer, or {@code null} when they cancel.
     *
     * @param hint    a line under the prompt, or {@code null}
     * @param max     the longest answer taken
     * @param current what the field starts with
     * @since 1.496.0
     */
    default java.util.concurrent.@NotNull CompletionStage<String> ask(@NotNull String prompt, @Nullable String hint,
                                                                       int max, @NotNull String current) {
        return java.util.concurrent.CompletableFuture.completedFuture(null);
    }

    /**
     * Steps back, as the {@code back} action does: closes the open in-screen confirm or dialog, then goes back to
     * the menu this one was opened from (a chest menu shown as a screen). Does not close the screen. (Shift closes
     * the screen since 1.514.0; it no longer steps back.)
     *
     * @return whether it went back somewhere; {@code false} at the root
     * @since 1.496.0
     */
    default boolean back() {
        return false;
    }

    /**
     * Where the cursor is over the box whose id is {@code id} (a {@code <canvas id="pond">}, any box given an id):
     * {@code {x, y, width, height}} in layout pixels, {@code x} and {@code y} measured from the box's top left (outside
     * it when they are below 0 or past its size). {@code null} when no box on screen has that id, or the session cannot
     * tell (a test double). Memory only and safe from any thread: a game reads it every tick, for something the cursor
     * has to stay on.
     *
     * @since 1.725.0
     */
    default double @Nullable [] pointer(@NotNull String id) {
        return null;
    }

    /**
     * The sprite layer drawn by the {@code <canvas id="...">} of that id (or placed by a Java screen with
     * {@link ScreenScene#node}): made empty the first time, kept for as long as the session. A game moves its
     * sprites from Java and the client glides them. A session that cannot draw (a test double) answers a scene
     * nothing shows.
     *
     * @since 1.500.0
     */
    default @NotNull ScreenScene scene(@NotNull String id) {
        return new ScreenScene(id, () -> { });
    }

    /**
     * Plays {@code keyframes} once on the box whose {@link Node#id} is {@code id}, on top of its own transform: a
     * shake on a refused click, a pop on a purchase. A newer play on the same box replaces it; reduced motion skips
     * it. A session that cannot draw does nothing.
     *
     * @since 1.565.0
     */
    default void animate(@NotNull String id, @NotNull Motion.Keyframes keyframes) {
    }

    /**
     * {@code count} small squares (at most 12) fly out from the middle of the box whose {@link Node#id} is {@code id}
     * and are gone in about 10 ticks, drawn over the page in {@code colours} in turn ({@code {success}},
     * {@code #rrggbb}): a purchase, a claim. Nothing under reduced motion, past the motion ceiling, or when no box has
     * that id. Markup: the {@code burst [#id] [count] [colour...]} action. A session that cannot draw does nothing.
     *
     * @since 1.673.0
     */
    default void burst(@NotNull String id, int count, @NotNull String... colours) {
    }

    /**
     * One stop of a {@link #coach} tour: the box whose {@link Node#id} is {@code node} is lit and the rest dimmed, with
     * {@code text} (written with {@code Text}) beside it. A blank or missing node shows the words in the middle.
     *
     * @since 1.630.0
     */
    record Mark(@NotNull String node, @NotNull String text) {
    }

    /**
     * Walks the viewer through the screen, one {@link Mark} at a time, over everything else: a click anywhere goes on
     * to the next. {@code done} runs on the viewer's thread after the last, or never when the screen closes first. A
     * newer tour replaces this one; an empty list ends it.
     *
     * @since 1.630.0
     */
    default void coach(java.util.@NotNull List<Mark> marks, java.util.function.@Nullable Consumer<ScreenSession> done) {
        if (done != null && marks.isEmpty()) done.accept(this);
    }

    /** Whether a {@link #coach} tour is showing. @since 1.630.0 */
    default boolean coaching() {
        return false;
    }
}
