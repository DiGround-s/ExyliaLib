package net.exylia.lib.ui.internal;

import net.exylia.lib.action.ActionContext;
import net.exylia.lib.action.ActionSequence;
import net.exylia.lib.action.ActionStep;
import net.exylia.lib.action.Actions;
import net.exylia.lib.action.PluginActions;
import net.exylia.lib.effect.Effects;
import net.exylia.lib.item.Items;
import net.exylia.lib.item.PluginItems;
import net.exylia.lib.task.Tasks;
import net.exylia.lib.ui.UiDefinition;
import net.exylia.lib.ui.UiEntry;
import net.exylia.lib.ui.UiKeys;
import net.exylia.lib.ui.UiSession;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The menus of one plugin, and the ones its players have open.
 *
 * <p>One of these per consumer, so releasing a plugin releases its menus and
 * nothing else. Sessions are found through the inventory holder rather than
 * from a map keyed by player: a player can have a chest open on top of a menu,
 * and only one of those two is ours.
 */
public final class MenuRuntime {

    /**
     * One runtime per consumer, shared by every {@code Menus.of} call.
     *
     * <p>Two calls in one plugin must see the same registered menus and the
     * same history; asking twice is what a plugin does when two classes both
     * need menus.
     */
    private static final Map<String, MenuRuntime> RUNTIMES = new ConcurrentHashMap<>();

    /**
     * The window each player has of ours open, across every plugin's runtime.
     *
     * <p>Answering "what is this player looking at" from the inventory itself
     * means asking the platform for the open view, its top inventory and that
     * inventory's holder: three interface calls that every plugin's redraw pays
     * for every player it asks about, on every frame it asks. One window per
     * player is a fact this class already knows, because it is the class that
     * opened it.
     *
     * <p>Global rather than per runtime, so the answer stays exactly what
     * reading the holder gave: the session behind the open window, whichever
     * plugin owns it.
     */
    private static final Map<UUID, Session> OPEN = new ConcurrentHashMap<>();

    /** How many menu sounds each player has heard, so a click knows whether its button made one. */
    private static final Map<UUID, Long> HEARD = new ConcurrentHashMap<>();

    private final Plugin plugin;
    private final PluginItems items;

    /** The definitions this plugin registered, by id. */
    private volatile Map<String, UiDefinition> definitions = new ConcurrentHashMap<>();

    /** Where a player came from, so back can take them there. */
    private final Map<UUID, Trail> history = new ConcurrentHashMap<>();

    /**
     * Where a player was in each list of a menu they closed, by menu id.
     *
     * <p>Paging to the fifth screen of a list and being sent back to the first
     * for closing the window is the complaint every long menu earns. Held for
     * a few minutes rather than forever: after that they are somewhere else and
     * page five means nothing to them.
     */
    private final Map<UUID, Map<String, Remembered>> pages = new ConcurrentHashMap<>();

    /** How long a closed menu's pages are worth putting back. */
    private static final long PAGE_MEMORY_MILLIS = TimeUnit.MINUTES.toMillis(5);

    /**
     * Where one menu was, and until when that is worth knowing.
     *
     * @param pages   the page each list was showing
     * @param context the values the menu asked to have put back, such as the
     *                tab that was open
     */
    private record Remembered(Map<String, Integer> pages, Map<String, Object> context, long until) {

        boolean isFresh(long now) {
            return now < until;
        }

        boolean isEmpty() {
            return context.isEmpty() && pages.values().stream().allMatch(page -> page <= 1);
        }

        /**
         * Whether it was left in the menu opened about the same thing: one menu
         * shown for many shops must not open the next shop on the last one's page.
         */
        boolean about(Map<String, Object> opening) {
            for (Map.Entry<String, Object> kept : context.entrySet()) {
                Object now = opening.get(kept.getKey());
                if (now != null && !now.equals(kept.getValue())) return false;
            }
            return true;
        }
    }

    /** Bumped every time somebody opens something, so stale work knows it is stale. */
    private final AtomicInteger generations = new AtomicInteger();

    /** The action namespace the plugin's menus are written against; an explicit one wins over the derived one. */
    private volatile String namespace;

    private final Map<List<String>, net.exylia.lib.interaction.Interaction> interactions = new java.util.concurrent.ConcurrentHashMap<>();
    private volatile boolean windowsOnly;

    private SlotRenderer renderer;

    /** Whether the top of a view is the player's own grid. Replaced in tests, which have no menu registry. */
    static java.util.function.Predicate<Inventory> noWindow =
            top -> top.getType() == org.bukkit.event.inventory.InventoryType.CRAFTING;

    private MenuRuntime(Plugin plugin) {
        this.plugin = plugin;
        this.items = Items.of(plugin);
        this.renderer = items::renderIcon;
    }

    /** Draws with something else from now on: a test has no server to build an item with. */
    void renderer(SlotRenderer renderer) {
        this.renderer = renderer;
    }

    /** The runtime belonging to a plugin, created on first ask. */
    public static MenuRuntime of(Plugin plugin) {
        return RUNTIMES.computeIfAbsent(plugin.getName(), ignored -> new MenuRuntime(plugin));
    }

    /** Records the namespace a {@code Menus.of} call used; one other than the derived default sticks. */
    public void namespace(String used, String derived) {
        if (namespace == null || !used.equals(derived)) {
            namespace = used;
        }
    }

    /** The namespace a plugin's menus use, or {@code null} when it never asked for its menus. */
    public static @Nullable String namespaceOf(String pluginName) {
        MenuRuntime runtime = RUNTIMES.get(pluginName);
        return runtime == null ? null : runtime.namespace;
    }

    /**
     * The menu a player has open, whoever owns it.
     *
     * <p>Read off the window rather than searched for, so it costs the same
     * whether one plugin has menus or twenty.
     */
    public static @Nullable Session anySessionOf(Player viewer) {
        Session onScreen = OPEN.get(viewer.getUniqueId());
        if (onScreen != null && onScreen.headless()) return onScreen;
        Inventory top = viewer.getOpenInventory().getTopInventory();
        return net.exylia.lib.internal.Holders.of(top) instanceof MenuHolder holder ? holder.session() : null;
    }

    /**
     * Releases a plugin's menus.
     *
     * <p>Windows already on screen are closed: their buttons run actions from a
     * classloader that is going away, and a menu that answers a click with a
     * {@code NoClassDefFoundError} is worse than one that shut.
     */
    public static void release(String pluginName) {
        MenuRuntime runtime = RUNTIMES.remove(pluginName);
        if (runtime != null) {
            runtime.closeEverything();
        }
    }

    /** Releases every plugin's menus. */
    public static void releaseAll() {
        for (String name : List.copyOf(RUNTIMES.keySet())) {
            release(name);
        }
    }

    /** How many plugins have menus. */
    public static int count() {
        return RUNTIMES.size();
    }

    /** Forgets a player everywhere, on quit. */
    public static void forgetEverywhere(UUID id) {
        Session left = OPEN.remove(id);
        // A screen tells its menu it closed with a task of the player's, which never runs for one who left.
        MenuScreens.forget(id);
        if (left != null) {
            left.released();
        }
        for (MenuRuntime runtime : RUNTIMES.values()) {
            runtime.forget(id);
        }
        Titles.forget(id);
    }

    /**
     * Starts watching which window each player has open.
     *
     * <p>Only needed to retitle one, so a server without PacketEvents simply
     * never retitles: every menu still opens, draws and clicks.
     */
    public static void init(Plugin plugin) {
        Titles.init(plugin);
    }

    /** Compiled once for each list of lines, whichever slots write it; the same words compile to the same lines. */
    net.exylia.lib.interaction.Interaction interaction(List<String> lines) {
        return interactions.computeIfAbsent(lines, written ->
                net.exylia.lib.interaction.Interactions.compile(plugin, written, "a menu of " + plugin.getName()));
    }

    /** Whether this plugin's menus are windows whatever the player's menu style (1.548.0+). */
    public boolean windowsOnly() {
        return windowsOnly;
    }

    public void windowsOnly(boolean windowsOnly) {
        this.windowsOnly = windowsOnly;
    }

    public Plugin plugin() {
        return plugin;
    }

    /** Registers a compiled menu under its id. */
    public synchronized void register(UiDefinition definition) {
        definitions.put(definition.id(), definition);
    }

    /** Registers and forgets several menus in one write: a region opening one meanwhile sees all of it or none. */
    public synchronized void publish(Collection<UiDefinition> compiled, Collection<String> gone) {
        Map<String, UiDefinition> next = new ConcurrentHashMap<>(definitions);
        gone.forEach(next::remove);
        compiled.forEach(definition -> next.put(definition.id(), definition));
        definitions = next;
    }

    /** A registered menu, or {@code null}. */
    public @Nullable UiDefinition definition(String id) {
        return definitions.get(id);
    }

    /** Every menu this plugin registered. */
    public Map<String, UiDefinition> definitions() {
        return Map.copyOf(definitions);
    }

    /** Forgets the menus registered under a namespace, keeping open ones alive until they close. */
    public synchronized void clearDefinitions(String namespace) {
        definitions.keySet().removeIf(id -> id.startsWith(namespace + ':'));
    }

    /**
     * Opens a menu.
     *
     * <p>Must run on the thread that owns the player; {@code Menus} is what
     * makes sure of that, so callers do not have to.
     *
     * @param viewer     who to show it to
     * @param definition what to show
     * @param context    values the menu is about
     * @return the session
     */
    public Session open(Player viewer, UiDefinition definition, Map<String, Object> context) {
        return open(viewer, definition, context, Map.of());
    }

    /**
     * Opens a menu whose lists are already filled.
     *
     * <p>The rows go in before the first draw rather than after it. A caller
     * that has them either handed them over a statement later — drawing every
     * list slot twice, once as the pagination filler and once for real — or
     * accepted that filler flashing on screen. Neither is necessary when the
     * rows were there all along.
     *
     * @param viewer     who to show it to
     * @param definition what to show
     * @param context    values the menu is about
     * @param sections   the rows of each list, by section id
     * @return the session
     */
    public Session open(Player viewer, UiDefinition definition, Map<String, Object> context,
                        Map<String, ? extends Collection<UiEntry>> sections) {
        return open(viewer, definition, context, sections, null, true);
    }

    /**
     * Opens a menu.
     *
     * @param back what the player left there, when they are going back to it
     * @param step whether the menu they are leaving is somewhere to go back to
     */
    private Session open(Player viewer, UiDefinition definition, Map<String, Object> context,
                         Map<String, ? extends Collection<UiEntry>> sections,
                         @Nullable Session.Stop back, boolean step) {
        Session previous = sessionOf(viewer);
        Session.Stop left = null;
        if (previous != null && previous.runtime() == this) {
            // Remember where they were, so back has somewhere to go. Recorded
            // before the new window replaces the old one, because opening one
            // inventory over another fires a close for the first. Another
            // plugin's menu is not somewhere this one can go back to.
            if (step) {
                left = previous.stop();
                remember(viewer, left);
            }
            rememberPages(previous);
        }
        Trail trail = history.get(viewer.getUniqueId());
        if (trail != null) {
            if (trail.ended && step && (previous == null || previous.runtime() != this)) {
                history.remove(viewer.getUniqueId());
            }
            trail.ended = false;
        }

        Remembered where = take(viewer, definition.id());
        if (where != null && !where.about(context)) where = null;
        Map<String, Integer> pages = back != null ? back.pages() : where == null ? Map.of() : where.pages();

        MenuHolder holder = new MenuHolder();
        Inventory inventory = Session.inventoryFor(holder, definition, viewer, context, sections,
                pages);
        Session session = new Session(this, viewer, definition, renderer, inventory,
                generations.incrementAndGet(), context);
        holder.bind(session, inventory);
        // MenuStyle SCREEN: the menu runs as always and a screen draws it; the window never opens.
        boolean onScreen = MenuScreens.wanted(viewer, definition, this);
        if (onScreen) session.headless(() -> { }, MenuScreens.routed(session));

        // Before the seed, which clamps these against the rows this menu has.
        if (where != null) {
            session.remember(where.context().keySet().toArray(String[]::new));
        }
        if (back != null) {
            session.restore(back);
        }
        session.restorePages(pages);
        session.seed(sections);
        session.draw();
        if (previous != null && previous.headless()) {
            // A menu on a screen has no window whose close would say it ended: it ends here.
            previous.silenceClose(true);
            previous.runtime().closed(previous);
            MenuListener.runClose(previous, viewer);
        }
        // Held by a camera, nothing can show it: the session is made and let go, no window opens instead.
        if (onScreen && net.exylia.lib.screen.internal.ScreenRuntime.refused(viewer)) {
            forgetStep(viewer, left);
            return session;
        }
        if (onScreen) {
            // A chest still open (the click that changed the menu style) would stay in front of the screen.
            if (previous != null) previous.silenceClose(true);
            closeWindow(viewer);
        }
        if (onScreen && MenuScreens.show(session)) {
            OPEN.put(viewer.getUniqueId(), session);
            if (previous == null) {
                play(viewer, definition.sounds().open());
            }
            session.startRefreshing();
            runOpenActions(session, viewer, definition);
            return session;
        }
        if (onScreen) {
            boolean undrawn = MenuScreens.routed(session);
            session.headless(null);
            // A routed screen draws no slot of its own, and the window needs them all.
            if (undrawn) session.draw();
        }
        if (previous != null && previous.headless()) {
            MenuScreens.drop(viewer);
        }
        // One menu straight into another is one screen changing, not a close and
        // an open: the click, page turn or back that caused it is the only sound.
        if (previous != null) {
            previous.silenceClose(true);
        }
        viewer.openInventory(inventory);
        if (previous != null) {
            // Its close already fired inside openInventory. Cleared in case the
            // open was cancelled and the old menu is still on screen.
            previous.silenceClose(false);
        }
        Inventory top = viewer.getOpenInventory().getTopInventory();
        if (sessionOf(top) != session) {
            // Another plugin cancelled the opening. The menu before it is gone
            // too: the server closes that one before it asks, without telling
            // the client, which would keep showing a window that is not there.
            session.released();
            forgetStep(viewer, left);
            if (noWindow.test(top)) {
                viewer.closeInventory();
            }
            return session;
        }
        // After the open, not before: opening one window over another closes the
        // first, and that close arrives while this call is still running.
        OPEN.put(viewer.getUniqueId(), session);
        if (previous == null) {
            play(viewer, definition.sounds().open());
        }

        session.startRefreshing();
        runOpenActions(session, viewer, definition);
        return session;
    }

    /**
     * Opens a menu whose lists are filled from lambdas, asked again on every
     * timed redraw.
     *
     * <p>Each lambda is asked once here, so the window opens with its rows,
     * and then followed.
     *
     * @param viewer     who to show it to
     * @param definition what to show
     * @param context    values the menu is about
     * @param sources    reads the rows of each list, by section id
     * @return the session
     */
    public Session openFollowing(Player viewer, UiDefinition definition, Map<String, Object> context,
                                 Map<String, ? extends java.util.function.Supplier<? extends Collection<UiEntry>>> sources) {
        Map<String, Collection<UiEntry>> sections = new java.util.LinkedHashMap<>();
        sources.forEach((section, rows) -> {
            Collection<UiEntry> read = rows.get();
            sections.put(section, read == null ? List.of() : read);
        });
        Session session = open(viewer, definition, context, sections);
        sources.forEach(session::follow);
        return session;
    }

    /**
     * Runs a menu's {@code open-actions}, if it has any.
     *
     * <p>After the window is on screen, not before: an action that closes the
     * menu, or opens another, has to have something to act on.
     */
    private void runOpenActions(Session session, Player viewer, UiDefinition definition) {
        if (definition.openActions().isEmpty()) {
            return;
        }
        PluginActions compiler = Actions.of(plugin);
        List<ActionStep> steps = new ArrayList<>(definition.openActions().size());
        for (String line : definition.openActions()) {
            steps.add(new ActionStep(
                    compiler.template(line).resolveOrNoop(viewer, session.contextValues()), 0));
        }
        ActionContext context = ActionContext.forPlayer(viewer)
                .origin("menu")
                .put(UiKeys.SESSION, session)
                .put(UiKeys.MENU, definition.id())
                .build();
        session.cancelOnClose(ActionSequence.of(plugin, steps).execute(context));
    }

    /** One compared pass over an open menu; {@code false} for a session this class did not open. */
    public static boolean update(UiSession session, Map<String, ?> context, @Nullable Collection<UiEntry> rows) {
        if (!(session instanceof Session live)) {
            return false;
        }
        live.update(context, rows);
        return true;
    }

    /** The menu a player has open, if it is one of ours. */
    public @Nullable Session sessionOf(Player viewer) {
        return OPEN.get(viewer.getUniqueId());
    }

    /** The session behind an inventory, if it is one of ours. */
    public static @Nullable Session sessionOf(Inventory inventory) {
        return net.exylia.lib.internal.Holders.of(inventory) instanceof MenuHolder holder ? holder.session() : null;
    }

    /** Whether the player came to their open menu from another one (there is somewhere back to go). */
    public boolean hasHistory(Player viewer) {
        Trail trail = history.get(viewer.getUniqueId());
        return trail != null && !trail.stops.isEmpty();
    }

    /**
     * Takes a player back to where they were: the same menu, on the same page
     * and with its rows. A list the menu follows is asked for them again; rows
     * handed over once are the ones it had, unless the menus behind the last
     * one hold more than a thousand between them: then theirs are gone.
     *
     * @param viewer who to send back
     * @return whether there was anywhere to go
     */
    public boolean back(Player viewer) {
        Trail trail = history.get(viewer.getUniqueId());
        if (trail == null || trail.stops.isEmpty()) {
            // Nowhere they have been, but the file may still say where this
            // menu belongs. A player sent straight to a submenu by a command
            // has no history and still expects back to mean something.
            return toParent(viewer);
        }
        Session.Stop where = trail.stops.removeLast();
        UiDefinition definition = definitions.get(where.menuId());
        if (definition == null) {
            return false;
        }
        Map<String, Collection<UiEntry>> rows = new LinkedHashMap<>(where.entries());
        where.sources().forEach((section, source) -> {
            Collection<UiEntry> read = source.get();
            rows.put(section, read == null ? List.of() : read);
        });
        // Going back is not a step forward, so the menu being left is not
        // recorded.
        Session session = open(viewer, definition, where.context(), rows, where, false);
        where.sources().forEach(session::follow);
        return true;
    }

    /**
     * Opens the menu a file names as this one's parent.
     *
     * <p>The fallback for a player with no history: {@code parent: main} says
     * where a menu belongs regardless of how somebody arrived at it.
     */
    private boolean toParent(Player viewer) {
        Session current = sessionOf(viewer);
        if (current == null) {
            return false;
        }
        String parent = current.definition().parent();
        if (parent == null || parent.isBlank()) {
            return false;
        }
        UiDefinition definition = definitions.get(parent);
        if (definition == null) {
            definition = definitions.get(qualify(parent));
        }
        if (definition == null) {
            return false;
        }
        open(viewer, definition, current.context(), Map.of(), null, false);
        return true;
    }

    /** A parent named without its namespace still means one of this plugin's. */
    private String qualify(String id) {
        if (id.indexOf(':') >= 0) {
            return id;
        }
        for (String known : definitions.keySet()) {
            int colon = known.indexOf(':');
            if (colon >= 0 && known.substring(colon + 1).equals(id)) {
                return known;
            }
        }
        return id;
    }

    /** Forgets where a player has been. */
    public void clearHistory(Player viewer) {
        history.remove(viewer.getUniqueId());
    }

    /** Called when a window of ours closes. */
    void closed(Session session) {
        // Keyed on the session, not just the player: a menu opened over another
        // closes the first after the second is already the open one.
        OPEN.remove(session.viewer().getUniqueId(), session);
        rememberPages(session);
        session.released();
        if (!session.closeSilenced()) {
            play(session.viewer(), session.definition().sounds().close());
        }
    }

    /**
     * The player closed the menu themselves: the visit is over, and the next
     * menu they open does not lead back into it. What it held is let go now
     * rather than when they leave the server.
     *
     * <p>A plugin closing a window to ask something is not this; the menu it
     * opens afterwards is still part of the visit.
     */
    static void left(Player viewer) {
        UUID id = viewer.getUniqueId();
        if (OPEN.containsKey(id)) {
            return;
        }
        for (MenuRuntime runtime : RUNTIMES.values()) {
            Trail trail = runtime.history.get(id);
            if (trail != null) {
                trail.ended = true;
                trail.stops.replaceAll(Session.Stop::bare);
            }
        }
    }

    /** Notes where a menu was, for the next time the same player opens it. */
    private void rememberPages(Session session) {
        Remembered where = new Remembered(session.pageSnapshot(), session.contextSnapshot(),
                System.currentTimeMillis() + PAGE_MEMORY_MILLIS);
        UUID id = session.viewer().getUniqueId();
        if (where.isEmpty()) {
            // The first page of the first tab is where a menu opens anyway. Not
            // remembering it keeps a player who never moved out of this map.
            Map<String, Remembered> known = pages.get(id);
            if (known != null) known.remove(session.menuId());
            return;
        }
        pages.computeIfAbsent(id, ignored -> new ConcurrentHashMap<>())
                .put(session.menuId(), where);
    }

    /**
     * The context values a player left behind in a menu, for the menu to read
     * before it opens.
     *
     * <p>A read, not a restore. Which tab was open decides which rows a menu
     * builds, and it builds them before there is a session to put anything
     * back into — so the menu asks, and passes what it finds as ordinary
     * context. Nothing is overwritten underneath a caller that meant to open
     * somewhere specific.
     *
     * @param viewer who is opening it
     * @param menuId the menu about to open
     * @return what they left, empty when there is nothing fresh
     */
    public @NotNull Map<String, Object> remembered(@NotNull Player viewer, @NotNull String menuId) {
        Map<String, Remembered> known = pages.get(viewer.getUniqueId());
        if (known == null) return Map.of();
        Remembered where = known.get(menuId);
        return where != null && where.isFresh(System.currentTimeMillis()) ? where.context() : Map.of();
    }

    /**
     * Where the same player last left this menu, taken rather than read.
     *
     * <p>Putting them back is a one-off: an entry left behind would send them
     * there again the next time, long after they stopped meaning it.
     */
    private @Nullable Remembered take(Player viewer, String menuId) {
        Map<String, Remembered> known = pages.get(viewer.getUniqueId());
        if (known == null) return null;
        Remembered where = known.remove(menuId);
        return where != null && where.isFresh(System.currentTimeMillis()) ? where : null;
    }

    /** Forgets where a player left every list, without touching where they have been. */
    public void clearPages(Player viewer) {
        pages.remove(viewer.getUniqueId());
    }

    /** Forgets a player entirely, on quit. */
    public void forget(UUID id) {
        history.remove(id);
        pages.remove(id);
        HEARD.remove(id);
    }

    /** Plays one of a menu's sounds, if it has one. */
    void play(Player viewer, String sound) {
        if (sound == null || sound.isBlank()) {
            return;
        }
        HEARD.merge(viewer.getUniqueId(), 1L, Long::sum);
        Effects.soundFrom(sound).show(viewer);
    }

    static long soundsHeard(Player viewer) {
        return HEARD.getOrDefault(viewer.getUniqueId(), 0L);
    }

    /** Runs something on the thread that owns a player. */
    void atPlayer(Player viewer, Runnable action) {
        Tasks.of(plugin).runAtEntity(viewer, action);
    }

    /** Runs something once, later, beside a player. */
    net.exylia.lib.task.TaskHandle later(Player viewer, long delay, Runnable work) {
        return Tasks.of(plugin).runAtEntityLater(viewer, delay, work);
    }

    /**
     * Runs something repeatedly beside a player.
     *
     * <p>An entity timer, so it stops on its own when the player leaves — a
     * refresh redrawing a menu nobody is looking at has nothing to redraw.
     *
     * @param viewer who it belongs to
     * @param period ticks between runs
     * @param work   what to do, given its own handle so it can stop
     * @return the handle
     */
    net.exylia.lib.task.TaskHandle tick(Player viewer, long period,
                                        java.util.function.Consumer<net.exylia.lib.task.TaskHandle> work) {
        return Tasks.of(plugin).runAtEntityTimer(viewer, period, period, work);
    }

    PluginItems items() {
        return items;
    }

    private static final int TRAIL_ROWS = 1_000;

    private void remember(Player viewer, Session.Stop stop) {
        List<Session.Stop> stops = history.computeIfAbsent(viewer.getUniqueId(), ignored -> new Trail()).stops;
        // Bounded: a player clicking between two menus for an hour must not
        // grow a list forever.
        if (stops.size() >= 16) {
            stops.removeFirst();
        }
        stops.add(stop);
        // The step just left keeps its list whatever its size; the older ones share the limit.
        int kept = 0;
        for (int index = stops.size() - 2; index >= 0; index--) {
            int rows = stops.get(index).rows();
            if (kept + rows > TRAIL_ROWS) {
                stops.set(index, stops.get(index).withoutRows());
            } else {
                kept += rows;
            }
        }
    }

    /** Takes back a step that led nowhere. */
    private void forgetStep(Player viewer, @Nullable Session.Stop stop) {
        Trail trail = stop == null ? null : history.get(viewer.getUniqueId());
        if (trail != null) {
            trail.stops.removeIf(kept -> kept == stop);
        }
    }

    /** The menus one player came through, oldest first. */
    private static final class Trail {

        final List<Session.Stop> stops = new ArrayList<>();

        /** The player closed the last one themselves. */
        boolean ended;
    }

    /** For diagnostics: how many players have somewhere to go back to. */
    public int trackedHistories() {
        return history.size();
    }

    /** Shuts every window of this plugin that is still on screen. */
    private void closeEverything() {
        definitions.clear();
        history.clear();
        try {
            for (Player online : org.bukkit.Bukkit.getOnlinePlayers()) {
                Session session = sessionOf(online);
                if (session != null && session.runtime() == this) {
                    // A screen says it closed with a task of this plugin's, which is cancelled before it runs.
                    if (session.headless()) MenuScreens.end(session);
                    else session.close();
                }
            }
        } finally {
            OPEN.forEach((id, session) -> {
                if (session.runtime() == this && OPEN.remove(id, session)) {
                    MenuScreens.forget(id);
                    session.released();
                }
            });
        }
    }

    /** The session a menu API call is about, as the public type. */
    public @Nullable UiSession publicSessionOf(Player viewer) {
        // Only this plugin's: another's redraw written into this session would draw the wrong plugin's rows.
        Session session = sessionOf(viewer);
        return session != null && session.runtime() == this ? session : null;
    }

    /**
     * Every window of this plugin that is open right now.
     *
     * <p>For work that is about the open menus rather than about a player: a
     * plugin redrawing what it shows on a timer asks this instead of asking
     * about every player on the server, most of whom have nothing open.
     *
     * @return the open sessions, in no particular order
     */
    public @NotNull List<UiSession> publicSessions() {
        List<UiSession> mine = null;
        for (Session session : OPEN.values()) {
            if (session.runtime() != this) {
                continue;
            }
            if (mine == null) {
                mine = new ArrayList<>();
            }
            mine.add(session);
        }
        return mine == null ? List.of() : mine;
    }

    /** Closes whatever window the viewer has open over their own inventory, if any. On their thread. */
    private static void closeWindow(Player viewer) {
        var open = viewer.getOpenInventory();
        if (open == null) return;
        var type = open.getTopInventory().getType();
        // CREATIVE too: a creative player with no window open reads as that one.
        if (type != org.bukkit.event.inventory.InventoryType.CRAFTING
                && type != org.bukkit.event.inventory.InventoryType.CREATIVE) viewer.closeInventory();
    }
}
