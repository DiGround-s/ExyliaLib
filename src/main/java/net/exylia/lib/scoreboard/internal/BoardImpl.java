package net.exylia.lib.scoreboard.internal;

import net.exylia.lib.placeholder.Placeholders;
import net.exylia.lib.placeholder.Request;
import net.exylia.lib.placeholder.Template;
import net.exylia.lib.placeholder.internal.PapiBridge;
import net.exylia.lib.scoreboard.Board;
import net.exylia.lib.scoreboard.SidebarConfig;
import net.exylia.lib.text.Centering;
import net.exylia.lib.text.Text;
import net.exylia.lib.text.internal.TextEffects;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

/**
 * The scoreboard engine: one instance per board shown to a player.
 *
 * <p>Every refresh renders the compiled templates, compares the result with
 * what the player already has, and sends only the difference. Resolving a
 * placeholder is cheap, but parsing text and writing packets are not, so the
 * diff happens on the rendered <em>strings</em>, before any of that.
 *
 * <p>Only the board at the top of the player's stack renders; a paused board
 * costs its map entry and nothing else.
 */
final class BoardImpl implements Board {

    /** Milliseconds between two ticks of the server clock. */
    private static final long TICK_MS = 50L;
    /** Ticks a first frame waits for PlaceholderAPI before drawing what it has. */
    private static final int MAX_FIRST_FRAME_WAITS = 10;

    private final String ownerName;
    private final Player player;
    private final SidebarConfig config;
    private final SidebarHandle sidebar;

    private final Template[] titleFrames;
    private final Template[] lineTemplates;
    private final boolean smart;

    private final long intervalMs;
    /**
     * Fixed offset derived from the player's id, so two hundred boards due at
     * the same second spread their renders across the interval instead of
     * piling into one tick.
     */
    private final long stagger;

    /**
     * Mutual exclusion for renders: a slow placeholder must not make the next
     * cycle pile up on this one, so an overlapping cycle is skipped instead.
     * Everything mutable below is guarded by it.
     */
    private final AtomicBoolean rendering = new AtomicBoolean();

    private volatile Map<String, Object> data;
    private volatile long lastRender;
    private volatile boolean stopped;
    private volatile boolean paused;
    /** Set to make the next render ignore the diff and re-send everything. */
    private volatile boolean invalidated = true;
    /** Whether a render failure has already been reported for this board. */
    private volatile boolean reportedFailure;

    private int frame;
    /** Driver ticks the first frame has waited for PlaceholderAPI; -1 once it is drawn. */
    private int firstFrameWaits;
    private String lastTitle;
    private String[] lastLines = new String[0];
    /**
     * What was last drawn for a text that moves with the clock: its string
     * stays the same while its frame does not, so the frames are compared.
     */
    private Component lastTitleShown;
    /** Each line as parsed, reused while its text holds still. */
    private Component[] lastLinesBuilt = new Component[0];
    /** Each line as drawn: padded to the board's width, centred where asked. */
    private Component[] lastLinesShown = new Component[0];
    private final BoardWidth width;

    BoardImpl(String ownerName, Player player, SidebarConfig config, SidebarHandle sidebar) {
        this.ownerName = ownerName;
        this.player = player;
        this.config = config;
        this.sidebar = sidebar;
        // The client centres the title itself, so a <center> on it is just dropped.
        this.titleFrames = compile(config.title().stream().map(BoardWidth::strip).toList());
        this.lineTemplates = compile(config.lines().stream().map(BoardWidth::strip).toList());
        this.width = new BoardWidth(config.lines());
        this.smart = config.update().smart();
        this.intervalMs = Math.max(TICK_MS, config.update().interval() * TICK_MS);
        this.stagger = Math.floorMod(player.getUniqueId().getLeastSignificantBits(), intervalMs);
        this.data = Map.of();
        markDue();
    }

    private static Template[] compile(List<String> texts) {
        if (texts.isEmpty()) {
            return new Template[]{Placeholders.compile("")};
        }
        Template[] templates = new Template[texts.size()];
        for (int i = 0; i < texts.size(); i++) {
            templates[i] = Placeholders.compile(texts.get(i) == null ? "" : texts.get(i));
        }
        return templates;
    }

    // ------------------------------------------------------------------
    // Board
    // ------------------------------------------------------------------

    @Override
    public @NotNull Player player() {
        return player;
    }

    @Override
    public @NotNull SidebarConfig config() {
        return config;
    }

    @Override
    public void refresh() {
        markDue();
    }

    @Override
    public void updateData(@NotNull Map<String, Object> data) {
        this.data = data == null ? Map.of() : data;
        refresh();
    }

    @Override
    public void stop() {
        BoardManager.stop(this);
    }

    @Override
    public boolean stopped() {
        return stopped;
    }

    // ------------------------------------------------------------------
    // Rendering
    // ------------------------------------------------------------------

    /**
     * Returns whether the board's slot in its staggered grid has been crossed.
     *
     * <p>Comparing grid slots instead of elapsed time keeps the spread between
     * players stable even when every board was created in the same tick, which
     * is exactly what a reload does.
     */
    boolean due(long now) {
        return Math.floorDiv(now - stagger, intervalMs)
                > Math.floorDiv(lastRender - stagger, intervalMs);
    }

    /**
     * Marks the board due at the next driver tick.
     *
     * <p>A whole interval behind the board's own stagger is always an earlier
     * grid slot than the present, whatever the clock counts from. Zero would
     * work too against a wall clock, but only because the epoch is far away;
     * this does not depend on that.
     */
    private void markDue() {
        lastRender = stagger - intervalMs;
    }

    /**
     * Renders the templates and sends what changed.
     *
     * <p>Runs on the refresh driver, off the main thread: the sidebar writes
     * packets asynchronously, and the placeholders used here are the plugin's
     * responsibility to mark {@code async()}.
     */
    void render() {
        if (stopped || paused || sidebar.closed() || !player.isOnline()) {
            return;
        }
        if (!rendering.compareAndSet(false, true)) {
            return;
        }
        try {
            lastRender = BoardManager.now();
            if (firstFrameWaitsForPapi()) {
                markDue();
                return;
            }
            boolean sendAll = invalidated || !smart;

            renderTitle(sendAll);
            renderLines(sendAll);

            invalidated = false;
        } catch (Throwable t) {
            // A board can be stopped while it renders: the driver renders
            // outside the manager's lock, so a close() lands between the guard
            // above and a write, and the sidebar refuses it. The board is gone
            // either way, so this is a lost render, not a failure.
            if (stopped || sidebar.closed()) {
                return;
            }
            // Once per board, with the stack: a board renders every interval
            // for as long as its player is online, so a message per tick per
            // player buries the one line that says where the failure came
            // from — and getMessage() alone never said.
            report(t);
        } finally {
            rendering.set(false);
        }
    }

    /**
     * Whether the first frame should wait a tick for PlaceholderAPI.
     *
     * <p>Off the main thread a PlaceholderAPI value is the one the main thread
     * remembered, and on join there is none: the first frame came out with
     * {@code %luckperms_prefix%} as written, the board grew to fit it and held
     * that width, so every {@code <center>} line sat far right until it let go.
     * Rendering the strings once registers what is asked; the next main tick
     * answers it.
     */
    private boolean firstFrameWaitsForPapi() {
        if (firstFrameWaits < 0) {
            return false;
        }
        titleFrames[frame % titleFrames.length].render(player, data);
        for (Template template : lineTemplates) {
            template.render(player, data);
        }
        if (firstFrameWaits < MAX_FIRST_FRAME_WAITS && PapiBridge.waiting(player)) {
            firstFrameWaits++;
            return true;
        }
        firstFrameWaits = -1;
        return false;
    }

    private void renderTitle(boolean sendAll) {
        Template current = titleFrames[frame % titleFrames.length];
        List<String> pairs = pairs(current);
        String text = text(current, pairs);
        frame = (frame + 1) % titleFrames.length;

        boolean changed = sendAll || !text.equals(lastTitle);
        if (changed || TextEffects.moves(text)) {
            Component title = componentFor(current, pairs, text);
            if (changed || !title.equals(lastTitleShown)) {
                sidebar.title(title);
            }
            lastTitleShown = title;
            lastTitle = text;
        }
    }

    private void renderLines(boolean sendAll) {
        List<String> rendered = new ArrayList<>(lineTemplates.length);
        // Which configured line produced each output line. A line that came
        // out of an expansion has none (-1): its text only exists as a string.
        List<Integer> sources = new ArrayList<>(lineTemplates.length);
        // Each configured line's values, resolved once for both the change check and the component.
        List<List<String>> resolved = new ArrayList<>(lineTemplates.length);

        for (int t = 0; t < lineTemplates.length; t++) {
            List<String> pairs = pairs(lineTemplates[t]);
            resolved.add(pairs);
            String text = text(lineTemplates[t], pairs);
            // A placeholder that returns Lines.OMIT hides its line, as in item lore.
            if (text.contains(net.exylia.lib.text.Lines.OMIT) && text.indexOf('\n') < 0) continue;
            if (text.indexOf('\n') < 0) {
                rendered.add(text);
                sources.add(t);
            } else {
                int before = rendered.size();
                // Expanded lines are parsed as text: their values keep only their colours.
                appendExpanded(pairs.isEmpty() ? text : fill(lineTemplates[t].raw(), pairs, BoardImpl::safeLines),
                        rendered);
                for (int i = before; i < rendered.size(); i++) {
                    sources.add(-1);
                }
            }
            if (rendered.size() >= SidebarHandle.MAX_LINES) {
                break;
            }
        }

        int count = rendered.size();
        int previous = lastLines.length;
        Component[] built = new Component[count];
        int[] origin = new int[count];
        for (int i = 0; i < count; i++) {
            String text = rendered.get(i);
            origin[i] = sources.get(i);
            boolean changed = sendAll || i >= previous || !text.equals(lastLines[i]);
            built[i] = changed || TextEffects.moves(text) || lastLinesBuilt[i] == null
                    ? origin[i] < 0 ? Text.component(text)
                    : componentFor(lineTemplates[origin[i]], resolved.get(origin[i]), text)
                    : lastLinesBuilt[i];
        }
        // Laid out together: one line growing can move the padding of another.
        int titleWidth = lastTitleShown == null ? 0 : Centering.pixelWidth(lastTitleShown);
        Component[] shown = width.layout(built, origin, titleWidth, BoardManager.now());
        for (int i = 0; i < count; i++) {
            if (sendAll || i >= lastLinesShown.length || !shown[i].equals(lastLinesShown[i])) {
                sidebar.line(i, shown[i]);
            }
        }
        // A placeholder can shrink the board between cycles; the leftover
        // lines the player still has have to be cleared explicitly.
        for (int i = count; i < previous; i++) {
            sidebar.line(i, null);
        }
        lastLinesBuilt = built;
        lastLinesShown = shown;
        lastLines = rendered.toArray(new String[0]);
    }

    /**
     * Builds the component for a line that changed.
     *
     * <p>Parsing is what a scoreboard actually spends its time on: resolving a
     * placeholder costs nanoseconds, parsing colours and MiniMessage costs
     * microseconds. So the template's <em>raw</em> text is what gets parsed —
     * it never changes, so it is a cache hit for every player and every tick —
     * and the resolved values are inserted into that parsed component.
     * Measured on a nine line board, that is 26.8µs against 4.2µs per changed
     * line.
     *
     * <p>Values are parsed too, so a placeholder that returns
     * {@code &c[VIP]} still comes out red. What it does not do is repaint the
     * rest of the line: the text after a placeholder keeps the colour the
     * template gave it.
     *
     * @param source the template the line came from, or {@code null} when the
     *               line came out of an expansion and only exists as text
     * @param text   the resolved line
     */
    private Component componentFor(Template source, List<String> pairs, String text) {
        if (pairs.isEmpty()) {
            return Text.component(text);
        }
        return Text.component(source.raw(), pairs);
    }

    /** A template's values for this render, resolved once: placeholder as written, then its value. */
    private List<String> pairs(Template template) {
        if (!template.isDynamic()) {
            return List.of();
        }
        return Placeholders.resolvePairs(template, new Request(player, player, List.of(), data));
    }

    /** The resolved line, from the values already resolved. */
    private String text(Template template, List<String> pairs) {
        if (pairs.isEmpty()) {
            // Static, or a template the pairs cannot express: render it the usual way.
            return template.isDynamic() ? template.render(player, data) : template.raw();
        }
        return fill(template.raw(), pairs, value -> value);
    }

    /**
     * Writes each value in place of the placeholder it answered, in one pass over the template, so a value that
     * happens to read like another placeholder stays as it is.
     */
    static String fill(String raw, List<String> pairs, java.util.function.UnaryOperator<String> filter) {
        StringBuilder out = new StringBuilder(raw.length() + 16);
        int i = 0;
        scan:
        while (i < raw.length()) {
            for (int p = 0; p < pairs.size(); p += 2) {
                String original = pairs.get(p);
                if (!original.isEmpty() && raw.startsWith(original, i)) {
                    out.append(filter.apply(pairs.get(p + 1)));
                    i += original.length();
                    continue scan;
                }
            }
            if (raw.startsWith("%%", i)) {
                // An escaped percent sign, as the template compiler reads it.
                out.append('%');
                i += 2;
                continue;
            }
            out.append(raw.charAt(i++));
        }
        return out.toString();
    }

    /** A value that fills several lines: each of its lines keeps only its colours. */
    static String safeLines(String value) {
        if (value.indexOf('\n') < 0) {
            return Text.safe(value);
        }
        String[] lines = value.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            lines[i] = Text.safe(lines[i]);
        }
        return String.join("\n", lines);
    }

    /**
     * Adds a rendered line to the output, expanding line breaks.
     *
     * <p>One placeholder can fill a whole leaderboard by returning its entries
     * separated by line breaks. The board is capped at {@link
     * SidebarHandle#MAX_LINES} rather than failing, because a long top-ten is
     * content, not an error.
     */
    private static void appendExpanded(String text, List<String> out) {
        int start = 0;
        int end = text.indexOf('\n');
        while (end >= 0 && out.size() < SidebarHandle.MAX_LINES) {
            String line = text.substring(start, end);
            if (!line.contains(net.exylia.lib.text.Lines.OMIT)) out.add(line);
            start = end + 1;
            end = text.indexOf('\n', start);
        }
        if (out.size() < SidebarHandle.MAX_LINES && !text.substring(start).contains(net.exylia.lib.text.Lines.OMIT)) {
            out.add(text.substring(start));
        }
    }

    // ------------------------------------------------------------------
    // Lifecycle, driven by BoardManager
    // ------------------------------------------------------------------

    /** Hides the board because another one sits on top, keeping its state. */
    void pause() {
        paused = true;
        sidebar.hide();
    }

    /** Brings a paused board back when the one on top goes away. */
    void resume() {
        paused = false;
        sidebar.show();
        invalidate();
    }

    /**
     * Makes the next render re-send everything.
     *
     * <p>Used when the text is unchanged but what it parses into is not, which
     * is what a palette reload does: the diff would otherwise decide there is
     * nothing to send and leave the old colours on screen.
     */
    void invalidate() {
        invalidated = true;
        markDue();
    }

    /**
     * Stops the board for good. Called by {@link BoardManager}.
     *
     * <p>The viewer is taken off the sidebar before it closes, and that order
     * matters: the library keeps one queue of sidebars per player and only the
     * one at its head is on screen, but closing a sidebar only takes it out of
     * that queue for the players it was already displaying to. A board closed
     * while it was still queued behind another one therefore stays in the
     * queue for good, reaches its head when the board in front goes away, and
     * every board shown afterwards waits behind a sidebar that no longer
     * ticks. The player has no scoreboard at all until they reconnect, which
     * is what builds them a new queue. Removing the viewer first empties it
     * whether the board was on screen or not.
     */
    void stopInternal() {
        stopped = true;
        try {
            if (!sidebar.closed()) {
                sidebar.hide();
            }
            sidebar.close();
        } catch (RuntimeException | LinkageError failure) {
            // The board is off the stack either way: the ones beside it still have to stop or come back.
            report(failure);
        }
    }

    /** Takes the sidebar slot back; a sidebar that cannot must not cost the boards of others theirs. */
    void reclaim() {
        try {
            sidebar.reclaim();
        } catch (RuntimeException | LinkageError failure) {
            if (!stopped && !sidebar.closed()) {
                report(failure);
            }
        }
    }

    private void report(Throwable failure) {
        if (!reportedFailure) {
            reportedFailure = true;
            BoardManager.logger().log(Level.WARNING, "Could not render the scoreboard of "
                    + player.getName() + ". Reported once per board.", failure);
        }
    }

    boolean paused() {
        return paused;
    }

    SidebarHandle sidebar() {
        return sidebar;
    }

    boolean ownedBy(String pluginName) {
        return ownerName.equals(pluginName);
    }

    boolean isFor(Player viewer) {
        return player.getUniqueId().equals(viewer.getUniqueId());
    }
}
