package net.exylia.lib.screen;

import net.exylia.lib.screen.internal.Compile;
import net.exylia.lib.screen.internal.Css;
import net.exylia.lib.screen.internal.Markup;
import net.exylia.lib.screen.internal.MarkupRender;
import net.exylia.lib.ui.UiEntry;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * A {@link Screen} written as markup and CSS instead of Java: a server owner restyles it by editing two files.
 *
 * <pre>{@code
 * ScreenMarkup hub = ScreenMarkup.load(folder.resolve("practice_hub.html"), folder.resolve("theme.css"))
 *         .rows("kits", session -> kits.entries(session.viewer()))      // UiEntry rows: re-read every render
 *         .action("queue", (event, args) -> queues.join(event.viewer(), event.row(Kit.class).orElseThrow()));
 * hub.problems().forEach(plugin.getLogger()::warning);
 * Screens.of(plugin).open(player, hub.screen(Map.of("tab", "queue")));
 * }</pre>
 *
 * <pre>{@code
 * <screen size="400x225">
 *   <panel>
 *     <tabs state="tab" default="queue">
 *       <tab value="queue" t="tab.queue">Queue</tab>
 *       <tab value="duels" t="tab.duels">Duels</tab>
 *     </tabs>
 *     <grid if="tab == 'queue'" source="kits" columns="4" rows="2" track="%kit_id%">
 *       <card action="queue" selected="%kit_queued%">
 *         <icon>%kit_icon%</icon>
 *         <b>%kit_name%</b>
 *         <small>${kit_playing} playing</small>
 *       </card>
 *       <empty>No kits yet</empty>
 *     </grid>
 *     <pager for="kits"/>
 *   </panel>
 * </screen>
 * }</pre>
 *
 * <p>The library's base theme ({@code screens/base.css} in its jar) is read first, then each sheet in the
 * order given, so a plugin's theme overrides it. The supported tags, attributes, expressions and CSS subset are
 * listed in {@code docs/screens.md}; anything outside them is reported in {@link #problems()} with its file, line
 * and column, never thrown. Only markup that is not well-formed fails to load. For a plugin's own screens,
 * {@link Screens#files} reads them from its data folder with their words, updates and hot reload.
 *
 * <p>Sources, values and actions may be registered at any time and are safe to share between sessions;
 * they survive {@link #reload()}. Sources and values are called on the viewer's thread once per render and should
 * read memory.
 *
 * @since 1.485.0
 */
public final class ScreenMarkup {

    private static final String BASE = loadBase();
    /** The library's own components, known to every screen below the plugin's (since 1.496.0). */
    private static final List<String[]> LIBRARY = loadLibrary();
    /** Actions every screen knows without registering. */
    private static final Set<String> BUILT_IN = Set.of("close", "animate", "burst", "set", "clear", "toggle", "toast", "back", "sound",
            "confirm", "input");

    /** One read of the files: what a render draws until the next read. */
    record Compiled(Markup.El root, Css css, List<String> problems, List<Compile.Reference> references,
                    @Nullable Path images, Function<String, String> words) {
    }

    /** How the markup is read again: the same files, the same words. */
    @FunctionalInterface
    interface Reader {
        Compiled read() throws IOException;
    }

    private final String name;
    private final MarkupRender.Bindings bindings = MarkupRender.Bindings.create();
    private final Set<String> problems = Collections.synchronizedSet(new LinkedHashSet<>());
    private volatile Reader reader;
    private volatile Compiled compiled;
    private volatile Path images;

    private ScreenMarkup(String name, Reader reader, Compiled compiled) {
        this.name = name;
        this.reader = reader;
        this.compiled = compiled;
    }

    /** A markup that reads itself through {@code reader}, for {@link ScreenSet}. */
    static ScreenMarkup read(String name, Reader reader) throws IOException {
        return new ScreenMarkup(name, reader, reader.read());
    }

    /**
     * Reads markup and its sheets from strings.
     *
     * @param name what problems call the markup, such as its file name
     * @throws IllegalArgumentException when the markup is not well-formed XML, with the line
     */
    public static @NotNull ScreenMarkup parse(@NotNull String name, @NotNull String markup, @NotNull String... sheets) {
        Reader reader = () -> {
            List<String[]> list = new ArrayList<>();
            for (int i = 0; i < sheets.length; i++) list.add(new String[]{sheets[i], name + " sheet " + (i + 1)});
            return compile(name, markup, list, List.of(), relative -> null, key -> null, null);
        };
        try {
            return read(name, reader);
        } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /**
     * Reads a markup file and its sheets; a sheet that does not exist is skipped. {@code <include src>} and
     * {@code <img src>} read from the markup's folder, and the {@code <template>}s of every
     * {@code components/*.html} there are known to it (since 1.494.0).
     *
     * @throws IOException              when the markup cannot be read
     * @throws IllegalArgumentException when it is not well-formed, with the file and line
     */
    public static @NotNull ScreenMarkup load(@NotNull Path markup, @NotNull Path... sheets) throws IOException {
        Path folder = markup.toAbsolutePath().getParent();
        String file = markup.getFileName().toString();
        Reader reader = () -> {
            List<String[]> list = new ArrayList<>();
            for (Path sheet : sheets) {
                if (Files.isRegularFile(sheet)) {
                    list.add(new String[]{Files.readString(sheet, StandardCharsets.UTF_8), sheet.getFileName().toString()});
                }
            }
            return compile(file, Files.readString(markup, StandardCharsets.UTF_8), list, components(folder),
                    relative -> readInside(folder, relative), key -> null, folder);
        };
        return read(file, reader);
    }

    /**
     * Like {@link #load}, with the screen's words file ({@code lang/<code>/screens/<id>.yml}) read the way the
     * server reads it, so every {@code t="key"} shows its word. For offline layout tests: lay a screen out once per
     * language to measure translated labels and hints. A words file that does not exist gives no words.
     *
     * @since 1.735.0
     */
    public static @NotNull ScreenMarkup loadWithWords(@NotNull Path markup, @NotNull Path words, @NotNull Path... sheets)
            throws IOException {
        Path folder = markup.toAbsolutePath().getParent();
        String file = markup.getFileName().toString();
        Reader reader = () -> {
            List<String[]> list = new ArrayList<>();
            for (Path sheet : sheets) {
                if (Files.isRegularFile(sheet)) {
                    list.add(new String[]{Files.readString(sheet, StandardCharsets.UTF_8), sheet.getFileName().toString()});
                }
            }
            Map<String, String> flat = new java.util.HashMap<>();
            ScreenSet.read(words, flat);
            return compile(file, Files.readString(markup, StandardCharsets.UTF_8), list, components(folder),
                    relative -> readInside(folder, relative), flat::get, folder);
        };
        return read(file, reader);
    }

    private static List<String[]> loadLibrary() {
        try (InputStream in = ScreenMarkup.class.getResourceAsStream("/screens/components/library.html")) {
            if (in == null) return List.of();
            return List.<String[]>of(new String[]{new String(in.readAllBytes(), StandardCharsets.UTF_8),
                    "exylialib:components/library.html"});
        } catch (IOException unreadable) {
            return List.of();
        }
    }

    /** Every {@code components/*.html} of a folder, by name, as fragments' sources. */
    static List<String[]> components(Path folder) throws IOException {
        Path dir = folder.resolve("components");
        List<String[]> out = new ArrayList<>();
        if (!Files.isDirectory(dir)) return out;
        try (var files = Files.list(dir)) {
            for (Path one : files.filter(p -> p.getFileName().toString().endsWith(".html")).sorted().toList()) {
                out.add(new String[]{Files.readString(one, StandardCharsets.UTF_8), "components/" + one.getFileName()});
            }
        }
        return out;
    }

    /** A file under {@code folder}, or {@code null} when there is none or the path leaves it. */
    static String readInside(Path folder, String relative) {
        Path file = folder.resolve(relative).normalize();
        if (!file.startsWith(folder.normalize()) || !Files.isRegularFile(file)) return null;
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException unreadable) {
            return null;
        }
    }

    /**
     * Compiles one screen.
     *
     * @param sheets     each sheet's text and name, in cascade order after the base theme
     * @param components each component file's text and name
     */
    static Compiled compile(String name, String markup, List<String[]> sheets, List<String[]> components,
                            Compile.Files files, Function<String, String> words, @Nullable Path images) {
        Markup.El root;
        try {
            root = Markup.parse(markup, name);
        } catch (Markup.Malformed failure) {
            throw new IllegalArgumentException(name + ":" + failure.line + ": " + failure.getMessage(), failure);
        }
        List<String> problems = new ArrayList<>();
        List<Markup.El> fragments = new ArrayList<>();
        List<String[]> all = new ArrayList<>(LIBRARY);
        all.addAll(components);
        for (String[] component : all) {
            try {
                fragments.add(Markup.fragment(component[0], component[1]));
            } catch (Markup.Malformed failure) {
                problems.add(component[1] + ":" + failure.line + ": " + failure.getMessage());
            }
        }
        Compile.Result result = Compile.run(root, fragments, files, words);
        problems.addAll(result.problems());
        Css css = new Css();
        css.add(BASE, "base.css", problems::add);
        // @import "sections/home.css"; reads from the screen's folder, the imported rules first (1.672.0).
        for (String[] sheet : sheets) {
            for (String[] one : Css.imports(sheet[0], sheet[1], files::read, problems::add)) css.add(one[0], one[1], problems::add);
        }
        // Its pictures go into the library's resource pack when that is on (1.764.0); read only when the pack is built.
        net.exylia.lib.screen.internal.PackPictures.folder(images);
        return new Compiled(result.root(), css, List.copyOf(problems), result.references(), images, words);
    }

    /**
     * Reads the files again, keeping every source, value and action registered, so a server owner's edit shows
     * at the next render of every open session. When the markup no longer reads, the last good one stays and
     * {@link #problems()} says why.
     *
     * @return whether the files read
     * @since 1.494.0
     */
    public boolean reload() {
        try {
            Compiled fresh = reader.read();
            compiled = fresh;
            problems.clear();
            return true;
        } catch (IOException | IllegalArgumentException broken) {
            problems.add(String.valueOf(broken.getMessage()));
            return false;
        }
    }

    /** Takes a set's shared names it has none of its own for (see {@link ScreenBindings}). */
    void share(MarkupRender.Bindings from) {
        from.sources().forEach(bindings.sources()::putIfAbsent);
        from.entries().forEach(bindings.entries()::putIfAbsent);
        from.values().forEach(bindings.values()::putIfAbsent);
        from.texts().forEach(bindings.texts()::putIfAbsent);
        from.actions().forEach(bindings.actions()::putIfAbsent);
    }

    /** Rows a {@code source="name"} repeats over, each a map of the fields its template reads as {@code %field%}. */
    public @NotNull ScreenMarkup source(@NotNull String name,
                                       @NotNull Function<ScreenSession, List<? extends Map<String, ?>>> rows) {
        bindings.sources().put(name, rows);
        return this;
    }

    /**
     * Rows a {@code source="name"} (or {@code <for each="x in name">}) repeats over, as the chest menus' rows are
     * built: a value is drawn as plain text unless it was given with {@link UiEntry.Builder#withFormatted}, so a
     * player's name can never restyle the screen, and the row's {@link UiEntry#value()} reaches a click as
     * {@link ScreenEvent#row()}.
     *
     * <pre>{@code
     * hub.rows("kits", session -> kits.stream().map(kit -> UiEntry.of(kit)
     *         .with("kit_id", kit.id()).withFormatted("kit_name", kit.displayName()).build()).toList())
     *    .action("queue", (event, args) -> event.row(Kit.class).ifPresent(kit -> queues.join(event.viewer(), kit)));
     * }</pre>
     *
     * @since 1.494.0
     */
    public @NotNull ScreenMarkup rows(@NotNull String name, @NotNull Function<ScreenSession, List<UiEntry>> rows) {
        bindings.entries().put(name, rows);
        return this;
    }

    /**
     * A {@code %name%} readable anywhere in the markup, re-read every render. Its text is inserted as written, so
     * it may carry colours: for values the server owner wrote. A value a player could have typed goes through
     * {@link #text} instead.
     */
    public @NotNull ScreenMarkup value(@NotNull String name, @NotNull Function<ScreenSession, ?> value) {
        bindings.values().put(name, value);
        return this;
    }

    /**
     * A {@code %name%} readable anywhere in the markup, re-read every render, drawn as plain text: tags, colour
     * codes and palette tokens in it show as the characters they are. For anything a player typed (a name, a
     * search, a layout's title).
     *
     * @since 1.494.0
     */
    public @NotNull ScreenMarkup text(@NotNull String name, @NotNull Function<ScreenSession, ?> value) {
        bindings.texts().put(name, value);
        return this;
    }

    /**
     * What {@code action="name arg1 arg2"} does, on the viewer's thread; the screen redraws after it. The
     * built-ins {@code close}, {@code set <key> <value>}, {@code toggle <key>}, {@code clear <key>...} and
     * {@code toast <text>} need no registration, and an id with a namespace ({@code practice:join_queue}) runs
     * that ExyliaLib action. Each word of the action is one argument, however many spaces a value put in it.
     */
    public @NotNull ScreenMarkup action(@NotNull String name, @NotNull BiConsumer<ScreenEvent, List<String>> handler) {
        bindings.actions().put(name, handler);
        return this;
    }

    /**
     * What is wrong with the markup or its sheets, each said once with {@code file:line:col}: unknown tags,
     * attributes and properties, expressions that do not read, includes and templates that do not exist, and
     * (since 1.494.0) sources and actions the markup names that nothing registered. A screen with
     * {@code routes} reads the chest menu's own sections as sources, so an unregistered source is not reported
     * there (1.504.0). Then what went missing while rendering.
     */
    public @NotNull List<String> problems() {
        Compiled now = compiled;
        Set<String> out = new LinkedHashSet<>(now.problems());
        for (Compile.Reference reference : now.references()) {
            if (reference.kind().equals("source") && !bindings.hasSource(reference.name())
                    && !bindings.values().containsKey(reference.name()) && routes() == null) {
                out.add(reference.pos() + ": no source \"" + reference.name() + "\" is registered");
            } else if (reference.kind().equals("action") && !known(reference.name())) {
                out.add(reference.pos() + ": no action \"" + reference.name() + "\" is registered");
            }
        }
        synchronized (problems) {
            out.addAll(problems);
        }
        return List.copyOf(out);
    }

    /**
     * A word of this screen's {@code lang/<code>/screens/<id>.yml} (the server's language, then English), as
     * {@code t="key"} reads it, or {@code fallback} when neither has it: words for Java-made text on the screen,
     * such as {@link ScreenSession#confirm} labels.
     *
     * @since 1.497.0
     */
    public @NotNull String word(@NotNull String key, @NotNull String fallback) {
        String word = compiled.words().apply(key);
        return word == null ? fallback : word;
    }

    private boolean known(String action) {
        if (BUILT_IN.contains(action) || bindings.actions().containsKey(action) || action.contains("%")
                || net.exylia.lib.screen.internal.MarkupRender.isLine(action)
                || action.contains("${")) {
            return true;
        }
        if (!action.contains(":")) return false;
        try {
            net.exylia.lib.action.Actions.compile(action);
            return true;
        } catch (IllegalArgumentException unknown) {
            return false;
        } catch (RuntimeException | LinkageError noServer) {
            return true;
        }
    }

    /**
     * The folder {@code <img src>} reads pictures from. {@link #load} sets it to the markup's own folder.
     *
     * @since 1.489.0
     */
    public @NotNull ScreenMarkup images(@NotNull Path dir) {
        this.images = dir;
        return this;
    }

    /** The {@code state} keys marked {@code persist="player"} under {@code el}. */
    private static void persisted(Markup.El el, java.util.Set<String> out) {
        if (el.attr("state") != null && "player".equalsIgnoreCase(el.attr("persist"))) out.add(el.attr("state"));
        for (Markup.El child : el.elements()) persisted(child, out);
    }

    /**
     * The node tree this markup draws for {@code viewer} now, outside any screen: what a HUD widget shows
     * ({@code HudWidget.markup}). Values, texts, rows, {@code if}, {@code <for>} and placeholders read as on a screen;
     * state reads its defaults, and clicks, hovers and motion do nothing. On the viewer's thread.
     *
     * @since 1.582.0
     */
    public @NotNull Node node(@NotNull org.bukkit.entity.Player viewer) {
        Compiled now = compiled;
        Path folder = images != null ? images : now.images();
        MarkupRender.Parts parts = new MarkupRender.Parts(now.root(), now.css(), bindings,
                problem -> problems.add(name + ": " + problem), folder, now.words());
        return MarkupRender.render(parts, new Still(viewer));
    }

    /** A session that only looks: what {@link #node} renders with. */
    private static final class Still implements ScreenSession {
        private static final Screen NONE = Screen.of(session -> Node.box());
        private final org.bukkit.entity.Player viewer;

        Still(org.bukkit.entity.Player viewer) {
            this.viewer = viewer;
        }

        @Override
        public @NotNull org.bukkit.entity.Player viewer() {
            return viewer;
        }

        @Override
        public @NotNull Screen screen() {
            return NONE;
        }

        @Override
        public <T> @NotNull T state(@NotNull String key, @NotNull T fallback) {
            return fallback;
        }

        @Override
        public void set(@NotNull String key, @Nullable Object value) {
        }

        @Override
        public void redraw() {
        }

        @Override
        public boolean open() {
            return true;
        }

        @Override
        public void close() {
        }
    }

    /** A screen drawn from this markup; open it with {@link Screens#open}. */
    public @NotNull Screen screen() {
        return screen(Map.of());
    }

    /** A screen drawn from this markup, starting with {@code state} (the open tab, a preselected value). */
    public @NotNull Screen screen(@NotNull Map<String, ?> state) {
        Screen screen = Screen.of(session -> {
            // Read at every render, so a reload reaches screens already open.
            Compiled now = compiled;
            Path folder = images != null ? images : now.images();
            MarkupRender.Parts parts = new MarkupRender.Parts(now.root(), now.css(), bindings,
                    problem -> problems.add(name + ": " + problem), folder, now.words());
            return MarkupRender.render(parts, session);
        }).state(state);
        Markup.El root = compiled.root();
        screen.name(root.attr("id") != null ? root.attr("id") : name.replaceFirst("\\.[^.]*$", ""));
        java.util.Set<String> persisted = new java.util.HashSet<>();
        persisted(root, persisted);
        if (!persisted.isEmpty()) {
            String scope = root.attr("id") != null ? root.attr("id") : name.replaceFirst("\\.[^.]*$", "");
            screen.persist(scope, persisted);
        }
        String size = root.attr("size");
        if (size != null && size.matches("\\d+x\\d+")) {
            String[] wh = size.split("x");
            screen.size(Double.parseDouble(wh[0]), Double.parseDouble(wh[1]));
        }
        if (root.attr("backdrop") != null) screen.backdrop(root.attr("backdrop"));
        if ("true".equalsIgnoreCase(root.attr("wheel")) || "".equals(root.attr("wheel"))) screen.wheel(true);
        if ("true".equalsIgnoreCase(root.attr("flat")) || "".equals(root.attr("flat"))) screen.flat(true);
        String keys = root.attr("keys");
        if (keys != null && keys.trim().equalsIgnoreCase("navigate")) screen.navigate(true);
        String scene = root.attr("scene");
        Path folder = images != null ? images : compiled.images();
        if (scene != null && !scene.isBlank()) {
            if (folder == null) {
                problems.add(name + ": <screen scene> needs markup read with ScreenMarkup.load or given images(dir)");
            } else {
                try {
                    screen.scene(net.exylia.lib.screen.internal.Pictures.file(folder, scene.trim()).node());
                } catch (IOException failure) {
                    problems.add(name + ": <screen scene=\"" + scene + "\">: " + failure.getMessage());
                }
            }
        }
        if (root.attr("parallax") != null) {
            try {
                screen.parallax(Double.parseDouble(root.attr("parallax").replace("px", "").trim()));
            } catch (NumberFormatException bad) {
                problems.add(name + ": <screen parallax> is a number of pixels, not " + root.attr("parallax"));
            }
        }
        return screen;
    }

    /** The library's base theme, for the web editor's preview. */
    static String base() {
        return BASE;
    }

    /** The actions every screen knows without registering, for the web editor. */
    static Set<String> builtIns() {
        return BUILT_IN;
    }

    /** What was registered on this markup, the set's shared names included. */
    MarkupRender.Bindings bindings() {
        return bindings;
    }

    private static String loadBase() {
        try (InputStream in = ScreenMarkup.class.getResourceAsStream("/screens/base.css")) {
            return in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException failure) {
            return "";
        }
    }

    /** What {@code <screen routes="...">} declares, read from the current files; {@code null} when nothing. */
    /**
     * Whether a screen {@linkplain net.exylia.lib.screen expression} holds for {@code viewer} outside any screen:
     * {@code %placeholders%} from the library's placeholders (and PlaceholderAPI), the viewer functions
     * ({@code perm('x')}, {@code balance()}, {@code has_item('diamond', 4)}, {@code level()}, {@code world()}). For a
     * chest button that must agree with a screen's {@code require}. One that does not read is false.
     *
     * @since 1.502.0
     */
    public static boolean test(@NotNull String expression, @Nullable org.bukkit.entity.Player viewer) {
        return test(expression, viewer, viewer == null ? text -> net.exylia.lib.placeholder.Placeholders.apply(text, null)
                : text -> net.exylia.lib.placeholder.Placeholders.apply(text, viewer));
    }

    /**
     * What is wrong with a screen expression, or {@code null} when it reads: for a file loader reporting a typo.
     *
     * @since 1.548.0
     */
    public static @Nullable String problem(@NotNull String expression) {
        try {
            net.exylia.lib.screen.internal.Expr.compile(expression.trim());
            return null;
        } catch (net.exylia.lib.screen.internal.Expr.Bad bad) {
            return bad.getMessage();
        }
    }

    /**
     * {@link #test(String, org.bukkit.entity.Player)}, with {@code resolve} filling placeholders in: for a caller with
     * values of its own, as a menu's row and context. The values stay data: the expression is read before they arrive.
     *
     * @since 1.548.0
     */
    public static boolean test(@NotNull String expression, @Nullable org.bukkit.entity.Player viewer,
                               @NotNull java.util.function.UnaryOperator<String> resolve) {
        net.exylia.lib.screen.internal.Expr compiled;
        try {
            compiled = net.exylia.lib.screen.internal.Expr.compile(expression.trim());
        } catch (net.exylia.lib.screen.internal.Expr.Bad bad) {
            return false;
        }
        return compiled.test(new net.exylia.lib.screen.internal.Expr.Env() {
            @Override
            public Object name(String name) {
                return null;
            }

            @Override
            public Object placeholder(String name) {
                String written = "%" + name + "%";
                String resolved = resolve.apply(written);
                return resolved.equals(written) ? null : resolved;
            }

            @Override
            public String word(String key) {
                return null;
            }

            @Override
            public Object literal(String text) {
                return viewer == null ? text : resolve.apply(text);
            }

            @Override
            public org.bukkit.entity.Player viewer() {
                return viewer;
            }
        });
    }

    /**
     * An attribute of the {@code <screen>} root as written, or {@code null}: for the plugin that opens screens by
     * what their files say ({@code command}, {@code aliases}, {@code permission}, or any {@code data-*}).
     *
     * @since 1.502.0
     */
    public @Nullable String attribute(@NotNull String name) {
        return compiled.root().attr(name);
    }

    @Nullable String routes() {
        return compiled.root().attr("routes");
    }

    /** Names the screen. */
    @Override
    public String toString() {
        return "ScreenMarkup[" + name + "]";
    }
}
