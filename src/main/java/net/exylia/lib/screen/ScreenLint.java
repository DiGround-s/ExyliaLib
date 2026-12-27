package net.exylia.lib.screen;

import net.exylia.lib.screen.internal.Compile;
import net.exylia.lib.screen.internal.Layout;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * The one offline layout check for screens, for a plugin's tests: it lays a screen out on the 480 x 270 canvas and
 * returns readable problems, each with the box key. A test asserts the list is empty.
 *
 * <ul>
 *   <li>a clickable or a text outside the stage;</li>
 *   <li>two clickables on top of each other (one inside the other is fine);</li>
 *   <li>a clickable collapsed under 4 px (a {@code <grid source>} inside a {@code <row>} with no grow does this);</li>
 *   <li>a text cut vertically, or collapsed;</li>
 *   <li>a text running past the right edge;</li>
 *   <li>two texts on top of each other;</li>
 *   <li>a clickable bound to a key that never arrives (only w, a, s, d and space do; since 1.811.0);</li>
 *   <li>more drawn boxes than the budget.</li>
 * </ul>
 *
 * Boxes whose key starts with {@code ~} (modals) are judged among themselves: they may cover the screen under them.
 * Keys starting with {@code #rail-}, and the text inside them, may sit against the left edge.
 *
 * @since 1.739.0
 */
public final class ScreenLint {

    private ScreenLint() {
    }

    /**
     * Where the stage is and how many boxes a screen may draw.
     *
     * @param left   leftmost x a clickable or text may start at
     * @param top    topmost y
     * @param right  rightmost x a box may reach
     * @param bottom lowest y a box may reach
     * @param budget most drawn boxes (text, fill, outline, item, picture)
     */
    public record Options(double left, double top, double right, double bottom, int budget) {

        /** The full canvas minus a 4 px margin, and 400 drawn boxes. */
        public static Options defaults() {
            return new Options(4, 4, 476, 266, 400);
        }

        public Options stage(double left, double top, double right, double bottom) {
            return new Options(left, top, right, bottom, budget);
        }

        public Options budget(int budget) {
            return new Options(left, top, right, bottom, budget);
        }
    }

    /** One language of a screen: its code and its words file. */
    public record Lang(@NotNull String code, @NotNull Path words) {
    }

    /**
     * Lists {@code lang/<code>/screens/<id>.yml} under {@code resources}, by code (sorted).
     * A plugin test passes {@code Path.of("src/main/resources")}.
     */
    public static @NotNull List<Lang> languages(@NotNull Path resources, @NotNull String id) {
        Map<String, Path> found = new TreeMap<>();
        Path lang = resources.resolve("lang");
        if (Files.isDirectory(lang)) {
            try (Stream<Path> codes = Files.list(lang)) {
                for (Path code : codes.toList()) {
                    Path words = code.resolve("screens").resolve(id + ".yml");
                    if (Files.isRegularFile(words)) found.put(code.getFileName().toString(), words);
                }
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }
        List<Lang> out = new ArrayList<>();
        found.forEach((code, words) -> out.add(new Lang(code, words)));
        return out;
    }

    /**
     * Renders {@code markup} with the given session state (values, sources and actions must already be registered)
     * and checks it.
     *
     * @param name  put in front of every problem, e.g. {@code "de hub"}
     * @param state session state, for example the open section
     */
    public static @NotNull List<String> check(@NotNull String name, @NotNull ScreenMarkup markup,
                                              @NotNull Map<String, ?> state, @NotNull Options options) {
        Screen screen = markup.screen();
        Session session = new Session(screen);
        session.state.putAll(state);
        return problems(name, Layout.lay(screen.render().apply(session), 480, 270), options);
    }

    /** {@link #check(String, ScreenMarkup, Map, Options)} with the default options. */
    public static @NotNull List<String> check(@NotNull String name, @NotNull ScreenMarkup markup,
                                              @NotNull Map<String, ?> state) {
        return check(name, markup, state, Options.defaults());
    }

    /** Checks boxes already laid out with {@code Layout.lay(root, 480, 270)}. */
    public static @NotNull List<String> problems(@NotNull String name, @NotNull List<Layout.Placed> placed,
                                                 @NotNull Options o) {
        List<String> bad = new ArrayList<>();
        List<Layout.Placed> clicks = new ArrayList<>();
        List<Layout.Placed> texts = new ArrayList<>();
        int displays = 0;
        for (Layout.Placed box : placed) {
            Node node = box.node();
            boolean text = node.text() != null && !plain(box).isBlank();
            boolean drawn = node.text() != null || node.background() != null || node.outline() != null
                    || node.item() != null || node.pixels() != null;
            boolean modal = modal(box);
            String at = box.key() + " " + n(box.x()) + "," + n(box.y()) + " " + n(box.w()) + "x" + n(box.h());
            if (drawn) displays++;
            if (text && (box.w() < 1 || box.h() < 1)) {
                bad.add(name + " collapsed text " + at + " '" + plain(box) + "'");
            } else if (text) {
                if (node.wrap() <= 0 && node.height() <= 0 && box.h() + 0.01 < 0.8 * Layout.LINE * node.scale())
                    bad.add(name + " cut text " + at + " '" + plain(box) + "'");
                if (node.wrap() <= 0 && (node.background() != null || node.outline() != null)) {
                    double wanted = Math.max(node.height(), Layout.LINE * node.scale() + node.padTop() + node.padBottom());
                    if (box.h() + 0.01 < wanted) bad.add(name + " cut text " + at + " " + n(box.h()) + "/" + n(wanted));
                }
                if (box.w() < 470 && box.x() + box.w() > o.right() + 0.5)
                    bad.add(name + " text past the right edge " + at + " '" + plain(box) + "'");
                if (!modal && box.w() < 470 && outside(box, o, inRail(box, placed))) bad.add(name + " text outside the stage " + at);
                texts.add(box);
            }
            if (node.onClick() != null && node.key() != null && !node.key().isBlank() && !Compile.KEYS.contains(node.key()))
                bad.add(name + " unknown key '" + node.key() + "' on " + at + ": only " + String.join(", ", Compile.KEYS));
            if (node.pointable()) {
                if (box.w() < 4 || box.h() < 4) {
                    bad.add(name + " collapsed clickable " + at);
                    continue;
                }
                if (!modal && outside(box, o, String.valueOf(box.key()).startsWith("#rail-")))
                    bad.add(name + " clickable outside the stage " + at);
                clicks.add(box);
            }
        }
        for (int i = 0; i < texts.size(); i++) {
            for (int j = i + 1; j < texts.size(); j++) {
                Layout.Placed a = texts.get(i), b = texts.get(j);
                if (modal(a) != modal(b) || contains(a, b) || contains(b, a)) continue;
                if (overlap(a, b)) bad.add(name + " text overlap " + a.key() + " '" + plain(a) + "' / " + b.key() + " '" + plain(b) + "'");
            }
        }
        for (int i = 0; i < clicks.size(); i++) {
            for (int j = i + 1; j < clicks.size(); j++) {
                Layout.Placed a = clicks.get(i), b = clicks.get(j);
                if (modal(a) != modal(b) || contains(a, b) || contains(b, a)) continue;
                if (overlap(a, b)) bad.add(name + " clickable overlap " + a.key() + " / " + b.key());
            }
        }
        if (displays > o.budget()) bad.add(name + " draws " + displays + " boxes, over the budget of " + o.budget());
        return bad.stream().distinct().toList();
    }

    /** Text inside a {@code #rail-} entry may sit against the left edge, like the entry itself. */
    private static boolean inRail(Layout.Placed text, List<Layout.Placed> placed) {
        for (Layout.Placed rail : placed) {
            if (String.valueOf(rail.key()).startsWith("#rail-") && contains(rail, text)) return true;
        }
        return false;
    }

    private static boolean modal(Layout.Placed box) {
        // A markup <modal> is laid over everything at overlay depth; its boxes keep their own #id keys.
        return String.valueOf(box.key()).startsWith("~") || box.depth() >= Layout.OVERLAY - 1;
    }

    private static boolean outside(Layout.Placed b, Options o, boolean leftOk) {
        return (!leftOk && b.x() < o.left() - 0.5) || b.y() < o.top() - 0.5
                || b.x() + b.w() > o.right() + 0.5 || b.y() + b.h() > o.bottom() + 0.5;
    }

    private static boolean overlap(Layout.Placed a, Layout.Placed b) {
        return a.x() + 0.5 < b.x() + b.w() && b.x() + 0.5 < a.x() + a.w()
                && a.y() + 0.5 < b.y() + b.h() && b.y() + 0.5 < a.y() + a.h();
    }

    private static boolean contains(Layout.Placed outer, Layout.Placed inner) {
        return outer.x() <= inner.x() + 0.5 && outer.y() <= inner.y() + 0.5
                && outer.x() + outer.w() + 0.5 >= inner.x() + inner.w() && outer.y() + outer.h() + 0.5 >= inner.y() + inner.h();
    }

    private static String plain(Layout.Placed box) {
        return PlainTextComponentSerializer.plainText().serialize(box.node().text()).trim();
    }

    private static String n(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.format(java.util.Locale.ROOT, "%.1f", v);
    }

    /** A viewer that answers every question with an empty value, for screens whose values do not need a player. */
    private static final Player VIEWER = (Player) java.lang.reflect.Proxy.newProxyInstance(Player.class.getClassLoader(),
            new Class<?>[]{Player.class}, (proxy, method, args) -> {
                Class<?> type = method.getReturnType();
                if (type == boolean.class) return method.getName().equals("equals") && proxy == args[0];
                if (type == int.class || type == long.class || type == short.class || type == byte.class) return 0;
                if (type == double.class) return 0.0;
                if (type == float.class) return 0f;
                if (type == String.class) return "Steve";
                if (type == java.util.UUID.class) return new java.util.UUID(0, 1);
                return null;
            });

    private static final class Session implements ScreenSession {
        final Map<String, Object> state = new HashMap<>();
        final Screen screen;

        Session(Screen screen) {
            this.screen = screen;
            state.putAll(screen.state());
        }

        @Override public @NotNull Player viewer() { return VIEWER; }
        @Override public @NotNull Screen screen() { return screen; }
        @Override @SuppressWarnings("unchecked") public <T> @NotNull T state(@NotNull String key, @NotNull T fallback) {
            Object value = state.get(key);
            return value == null ? fallback : (T) value;
        }
        @Override public void set(@NotNull String key, Object value) { if (value == null) state.remove(key); else state.put(key, value); }
        @Override public void redraw() { }
        @Override public boolean open() { return true; }
        @Override public void close() { }
    }
}
