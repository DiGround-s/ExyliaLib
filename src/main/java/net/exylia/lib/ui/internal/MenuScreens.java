package net.exylia.lib.ui.internal;

import net.exylia.lib.action.ActionTemplate;
import net.exylia.lib.screen.Node;
import net.exylia.lib.screen.Screen;
import net.exylia.lib.screen.ScreenEvent;
import net.exylia.lib.screen.ScreenSession;
import net.exylia.lib.screen.ScreenSettings;
import net.exylia.lib.screen.Screens;
import net.exylia.lib.screen.internal.ScreenRoutes;
import net.exylia.lib.ui.ClickBindings;
import net.exylia.lib.ui.ClickKind;
import net.exylia.lib.kitroom.internal.KitRoomMenu;
import net.exylia.lib.ui.MenuStyles;
import net.exylia.lib.ui.UiDefinition;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.exylia.lib.text.Text;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Chest menus shown on screens (MenuStyle SCREEN): the menu runs as always but its window is never opened, and
 * either the screen its id is routed to ({@code <screen routes>}) or the chest skin draws it. The skin keeps the
 * chest's slot grid but draws only its items, as cards (icon, name, first lore line) with the whole lore as their
 * tooltip, its title as a header and its last row as a bar, and hands every click to the chest menu, so actions,
 * pages and redraws all work as in the window.
 *
 * <p>Internal: free to change without notice.
 */
final class MenuScreens {

    /** One player's screen and the chest menu behind it. */
    private static final class Shown {
        final Plugin plugin;
        final @Nullable ScreenRoutes.Route route;
        volatile Session menu;
        volatile ScreenSession screen;

        Shown(Plugin plugin, @Nullable ScreenRoutes.Route route, Session menu) {
            this.plugin = plugin;
            this.route = route;
            this.menu = menu;
        }
    }

    private static final Map<UUID, Shown> SHOWN = new ConcurrentHashMap<>();

    private static final String PANEL = "#17131f";
    private static final String CARD = "#201a2b";
    private static final String CARD_HOVER = "#2e2541";

    /** Puts a screen up; a test has no client to show one to. */
    interface Opener {
        @Nullable ScreenSession open(Plugin plugin, Player viewer, Screen screen, boolean board);
    }

    static Opener opener = (plugin, viewer, screen, board) -> board
            ? net.exylia.lib.screen.internal.ScreenRuntime.open(plugin, viewer, screen, true, MenuStyles.of(plugin).boards())
            : Screens.of(plugin).open(viewer, screen);

    private MenuScreens() {
    }

    /** Whether this open should be drawn on a screen rather than in a window. */
    static boolean wanted(Player viewer, UiDefinition definition, MenuRuntime runtime) {
        if (runtime.windowsOnly()) return false;
        // A window the player puts items into, or one that is not a chest, keeps its window.
        if (definition.kind().type() != null || !definition.inputSlots().isEmpty()) return false;
        // The kit room hands items into the inventory the player is building in, so that inventory has to show.
        if (definition.id().endsWith(":" + KitRoomMenu.ID)) return false;
        MenuStyles styles = MenuStyles.of(runtime.plugin());
        // Admin menus stay windows, unless the viewer asked for screens with /exylialib style.
        if (ScreenSettings.get().adminWindows() && admin(definition.id())
                && styles.staffOverride(viewer) != net.exylia.lib.ui.MenuStyle.SCREEN
                && styles.staffOverride(viewer) != net.exylia.lib.ui.MenuStyle.BOARD) return false;
        if (!styles.screens(viewer)) return false;
        return ScreenRoutes.find(runtime.plugin(), definition.id()) != null || ScreenSettings.get().chestSkin();
    }

    /**
     * Whether a menu id is an admin screen: a part of its path is {@code admin}, or starts or ends with
     * {@code admin_}/{@code _admin} ({@code menus/admin/kits}, {@code admin_hub}), or it is the library's own
     * settings screens.
     */
    static boolean admin(String id) {
        String path = id.substring(id.indexOf(':') + 1).toLowerCase(java.util.Locale.ROOT);
        if (id.startsWith("exylialib:") && path.startsWith("config_")) return true;
        for (String part : path.split("/")) {
            if (part.equals("admin") || part.startsWith("admin_") || part.endsWith("_admin")) return true;
        }
        return false;
    }

    /**
     * On the viewer's thread: shows a menu already marked headless, reusing the screen on show when it is the
     * same one (another menu of the skin, another route of the same screen).
     *
     * @return whether a screen shows it; {@code false} when screens cannot open, and the caller opens the window
     */
    static boolean show(Session menu) {
        Player viewer = menu.viewer();
        Plugin plugin = menu.runtime().plugin();
        ScreenRoutes.Route route = ScreenRoutes.find(plugin, menu.menuId());
        Shown now = SHOWN.get(viewer.getUniqueId());
        if (now != null && now.screen != null && now.screen.open() && now.plugin == plugin
                && (now.route == null ? route == null : route != null && now.route.markup() == route.markup())) {
            Session before = now.menu;
            now.menu = menu;
            ScreenSession screen = now.screen;
            menu.headless(screen::redraw, route != null);
            if (route != null) {
                if (!sameList(before, menu)) {
                    // Where the last menu's lists stood says nothing about this one's.
                    for (Session of : List.of(before, menu)) {
                        for (String list : of.definition().sections().keySet()) {
                            for (String key : LIST_STATE) screen.set(key + list, null);
                        }
                    }
                }
                route.state(menu.contextValues()).forEach(screen::set);
                menu.scroll().forEach(screen::set);
                screen.set(ScreenRoutes.MENU, menu);
            }
            screen.redraw();
            return true;
        }
        Shown shown = new Shown(plugin, route, menu);
        Screen screen;
        if (route == null) {
            screen = Screen.of(session -> skin(shown.menu));
        } else {
            Map<String, Object> state = new LinkedHashMap<>(route.state(menu.contextValues()));
            state.putAll(menu.scroll());
            state.put(ScreenRoutes.MENU, menu);
            screen = route.markup().screen(state);
        }
        screen.onClose(session -> closed(shown));
        // The back action goes to the menu this one was opened from, as the window's back button would.
        screen.onBack(session -> back(shown));
        SHOWN.put(viewer.getUniqueId(), shown);
        // A plugin that handles boards shows them floating in front of a player who chose them.
        ScreenSession opened = opener.open(plugin, viewer, screen,
                MenuStyles.of(plugin).resolve(viewer) == net.exylia.lib.ui.MenuStyle.BOARD);
        if (opened == null) {
            SHOWN.remove(viewer.getUniqueId(), shown);
            return false;
        }
        shown.screen = opened;
        menu.headless(opened::redraw, route != null);
        return true;
    }

    /** What a screen keeps about where a list stands: its first row, its page, and the page that offset stood for. */
    private static final List<String> LIST_STATE = List.of("scroll.", "page.", "pagesync.");

    /** Whether one menu opened over another is the same list again, by what the menu asked to be remembered. */
    private static boolean sameList(Session before, Session now) {
        if (!before.menuId().equals(now.menuId())) return false;
        Map<String, Object> about = now.context();
        for (Map.Entry<String, Object> kept : before.contextSnapshot().entrySet()) {
            Object value = about.get(kept.getKey());
            if (value != null && !value.equals(kept.getValue())) return false;
        }
        return true;
    }

    /** Where the lists of the menu a screen shows stand now; empty for one no screen shows. */
    static Map<String, Object> scrollOf(Session menu) {
        Shown shown = SHOWN.get(menu.viewer().getUniqueId());
        if (shown == null || shown.menu != menu || shown.route == null || shown.screen == null) return Map.of();
        Map<String, Object> out = new LinkedHashMap<>();
        for (String list : menu.definition().sections().keySet()) {
            Object at = shown.screen.<Object>state("scroll." + list, "");
            if (!"".equals(at)) out.put("scroll." + list, at);
        }
        return out;
    }

    /** Whether a screen of its own draws this menu, from its rows and context, rather than the chest skin. */
    static boolean routed(Session menu) {
        return ScreenRoutes.find(menu.runtime().plugin(), menu.menuId()) != null;
    }

    /**
     * The back action on the screen: back to the menu opened before this one. A routed screen goes back only through menus
     * the player really came from; the skin also follows the file's parent, as the back button does.
     */
    private static boolean back(Shown shown) {
        Session menu = shown.menu;
        Player viewer = menu.viewer();
        if (shown.route != null && !menu.runtime().hasHistory(viewer)) return false;
        return menu.runtime().back(viewer);
    }

    /** Closes the screen showing {@code menu}; its close closes the menu. */
    static void close(Session menu) {
        Shown shown = SHOWN.get(menu.viewer().getUniqueId());
        boolean mine = shown != null && shown.menu == menu;
        if (mine && shown.screen != null && shown.screen.open()) {
            shown.screen.close();
            return;
        }
        // Already closed, a screen has nothing left to say it with.
        if (mine) SHOWN.remove(menu.viewer().getUniqueId(), shown);
        if (menu.runtime().sessionOf(menu.viewer()) == menu) {
            menu.runtime().closed(menu);
            MenuListener.runClose(menu, menu.viewer());
        }
    }

    /** Ends a menu and its screen in this call, for a plugin whose tasks are about to be cancelled. */
    static void end(Session menu) {
        Shown shown = SHOWN.get(menu.viewer().getUniqueId());
        if (shown != null && shown.menu == menu) {
            SHOWN.remove(menu.viewer().getUniqueId(), shown);
            if (shown.screen != null && shown.screen.open()) shown.screen.close();
        }
        if (menu.runtime().sessionOf(menu.viewer()) == menu) {
            menu.runtime().closed(menu);
            if (menu.viewer().isOnline()) MenuListener.runClose(menu, menu.viewer());
        }
    }

    /** Lets go of a player who left. */
    static void forget(UUID id) {
        SHOWN.remove(id);
    }

    /** Takes the screen away without closing a menu: one opening in a window replaces it. */
    static void drop(Player viewer) {
        Shown shown = SHOWN.remove(viewer.getUniqueId());
        if (shown != null && shown.screen != null) shown.screen.close();
    }

    /** The screen closed (Shift, damage, a teleport, quit): so does the menu it showed, unless another replaced it. */
    private static void closed(Shown shown) {
        Session menu = shown.menu;
        Player viewer = menu.viewer();
        SHOWN.remove(viewer.getUniqueId(), shown);
        if (menu.runtime().sessionOf(viewer) == menu) {
            menu.runtime().closed(menu);
            if (viewer.isOnline()) MenuListener.runClose(menu, viewer);
        }
    }

    // ------------------------------------------------------------------
    // The skin
    // ------------------------------------------------------------------

    /** The layout area the skin fills, in screen pixels (the screen's default). */
    private static final double AREA_W = Screen.WIDTH;
    private static final double AREA_H = Screen.HEIGHT;
    private static final double GAP = 3;
    private static final double PAD = 8;
    private static final double TITLE = 9;
    private static final double BAR = 16;

    /**
     * The chest as a screen: its title, its items as cards where the chest has them (frames and empty slots left
     * out, so the cards stand on the panel rather than in a grid of cells), and its last row as a bar of buttons
     * when it holds the navigation (back, pages), as every Exylia layout does.
     */
    private static Node skin(Session menu) {
        Inventory inventory = menu.inventory();
        int rows = Math.max(1, inventory.getSize() / 9);
        boolean bar = rows >= 3 && rowShown(inventory, rows - 1);
        int bodyRows = bar ? rows - 1 : rows;
        List<Integer> shownRows = new ArrayList<>();
        int minCol = 9;
        int maxCol = -1;
        for (int r = 0; r < bodyRows; r++) {
            for (int c = 0; c < 9; c++) {
                if (!shown(inventory.getItem(r * 9 + c))) continue;
                if (shownRows.isEmpty() || shownRows.get(shownRows.size() - 1) != r) shownRows.add(r);
                minCol = Math.min(minCol, c);
                maxCol = Math.max(maxCol, c);
            }
        }
        Node panel = Node.column(Node.text(menu.currentTitle()).scale(0.9)).size(AREA_W, AREA_H).padding(PAD, PAD + 2).gap(6)
                .background(PANEL).outline("{primary}", 1);
        Node barRows = bar ? bar(menu, inventory, (rows - 1) * 9) : null;
        double barH = bar ? BAR + 7 : 0;
        if (shownRows.isEmpty()) {
            panel.add(emptyState(inventory, bodyRows));
        } else {
            // Columns kept symmetric about the chest's centre, so what the chest centres stays centred.
            int span = Math.max(4 - minCol, maxCol - 4);
            minCol = 4 - span;
            maxCol = 4 + span;
            int cols = maxCol - minCol + 1;
            double w = clamp(Math.floor((AREA_W - 2 * PAD - (cols - 1) * GAP) / cols), 34, 72);
            double h = clamp(Math.floor((AREA_H - 2 * PAD - TITLE - 6 - barH - (shownRows.size() - 1) * GAP)
                    / shownRows.size()), 22, 48);
            Node grid = Node.column().gap(GAP).align(Node.Align.CENTER).justify(Node.Justify.CENTER).grow(1);
            for (int r : shownRows) {
                Node row = Node.row().gap(GAP);
                for (int c = minCol; c <= maxCol; c++) {
                    int slot = r * 9 + c;
                    ItemStack item = inventory.getItem(slot);
                    row.add(shown(item) ? card(menu, slot, item, w, h) : Node.box().size(w, h));
                }
                grid.add(row);
            }
            panel.add(grid);
        }
        if (bar) {
            panel.add(Node.box().height(1).background("{primary}30"));
            panel.add(barRows);
        }
        return Node.column(panel).align(Node.Align.CENTER).justify(Node.Justify.CENTER);
    }

    /** Whether an item is drawn as a card: frames (glass panes) and empty slots are not. */
    private static boolean shown(@Nullable ItemStack item) {
        return item != null && !item.getType().isAir() && !item.getType().name().endsWith("GLASS_PANE");
    }

    private static boolean rowShown(Inventory inventory, int row) {
        for (int c = 0; c < 9; c++) if (shown(inventory.getItem(row * 9 + c))) return true;
        return false;
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    /** A card: the item, its name without its context, and its first lore line when there is room. */
    private static Node card(Session menu, int slot, ItemStack item, double w, double h) {
        List<Component> lines = lines(item);
        boolean live = clickable(menu, slot);
        // Every card keeps its name (a six-row chest leaves cards about 27 pixels tall): the icon gives way first.
        double icon = clamp(h - (lines != null ? 13 : 6), 10, h >= 40 ? 20 : 18);
        Node card = Node.column(Node.item(item).size(icon, icon)).size(w, h).padding(2, 3).gap(1)
                .align(Node.Align.CENTER).justify(Node.Justify.CENTER).background(CARD).tooltip(lines).id("s" + slot);
        if (lines != null) {
            card.add(Node.text(subject(lines.get(0))).scale(0.6).textAlign(Node.Align.CENTER));
            if (h >= 40 && lines.size() > 1) card.add(Node.text(lines.get(1)).scale(0.5).textAlign(Node.Align.CENTER));
        }
        if (!live) return card;
        return card.hover(CARD_HOVER).hoverOutline("{primary}").onClick(event -> click(menu, slot, event));
    }

    /** How wide the page arrows' cells are, and the centre (back) cell between them. */
    private static final double ARROW = 22;
    private static final double CENTRE = 74;

    /**
     * The last row as a bar that never moves: the centre cell (the chest's column 4, the back button) always in the
     * middle with the page arrows (columns 3 and 5) on either side at fixed widths, the left buttons (columns 0-2)
     * from the left edge and the right ones (6-8) from the right, both sides the same width. Nothing wraps: a side
     * whose labels do not fit shows its icons alone, the whole name in each tooltip.
     */
    private static Node bar(Session menu, Inventory inventory, int first) {
        double room = AREA_W - 2 * (PAD + 2);
        double side = Math.floor((room - 2 * ARROW - CENTRE - 4 * GAP) / 2);
        Node left = Node.row().gap(GAP).width(side).justify(Node.Justify.START);
        Node right = Node.row().gap(GAP).width(side).justify(Node.Justify.END);
        fill(left, menu, inventory, first, 0, 3, side);
        fill(right, menu, inventory, first, 6, 9, side);
        return Node.row(left, cell(menu, inventory, first + 3, ARROW, false), cell(menu, inventory, first + 4, CENTRE, true),
                cell(menu, inventory, first + 5, ARROW, false), right).gap(GAP).height(BAR).justify(Node.Justify.CENTER);
    }

    /** One side of the bar: its buttons in column order, labelled when every label fits, icons alone otherwise. */
    private static void fill(Node side, Session menu, Inventory inventory, int first, int from, int to, double width) {
        List<Integer> slots = new ArrayList<>();
        for (int c = from; c < to; c++) if (shown(inventory.getItem(first + c))) slots.add(first + c);
        double needed = -GAP;
        for (int slot : slots) needed += buttonWidth(inventory.getItem(slot)) + GAP;
        boolean labels = needed <= width;
        for (int slot : slots) side.add(button(menu, slot, inventory.getItem(slot), labels ? label(inventory.getItem(slot), false, false) : null));
    }

    /** A fixed cell of the bar's centre: an arrow (icon alone) or the back button (its "Back" word), or nothing. */
    private static Node cell(Session menu, Inventory inventory, int slot, double width, boolean centre) {
        ItemStack item = inventory.getItem(slot);
        Node box = Node.row().width(width).justify(Node.Justify.CENTER);
        if (!shown(item)) return box;
        Component label = centre ? fit(label(item, true, leadsBack(menu.renderedAt(slot))), width - 23) : null;
        return box.add(button(menu, slot, item, label));
    }

    /**
     * What a bar button says: its subject ({@code Back ▸ Job hub} reads {@code Job hub}); on the centre cell, a back
     * button says its context instead ({@code Back}), so it never reads as a way to another screen. One is told by
     * {@link #leadsBack}, or by its subject in the error tone, as every back button was written before 1.811.0.
     */
    static @Nullable Component label(@Nullable ItemStack item, boolean centre, boolean back) {
        List<Component> lines = item == null ? null : lines(item);
        return lines == null ? null : label(lines.get(0), centre, back);
    }

    static Component label(Component name, boolean centre, boolean back) {
        if (centre && (back || errorToned(subject(name)))) {
            Component context = context(name);
            if (context != null) return context;
        }
        return subject(name);
    }

    /**
     * Whether what a slot shows is the way back: the item is called {@code back} (or a list of one slot is), its
     * {@code role} is, or all a click does is the {@code back} action. One that does something else first, a
     * "save" that then goes back, is not.
     */
    static boolean leadsBack(@Nullable Rendered rendered) {
        if (rendered == null || rendered.item() == null) return false;
        if (rendered.item().back() || "back".equals(rendered.section())) return true;
        ClickBindings bindings = rendered.item().bindings();
        List<ActionTemplate> actions = bindings.forClick(ClickKind.LEFT);
        if (actions.size() != 1 || !bindings.commandsForClick(ClickKind.LEFT).isEmpty()) return false;
        String action = actions.get(0).raw().trim();
        return action.equals("back") || action.matches("[\\w-]+:back");
    }

    /** A name's part before {@code ▸}, trimmed; {@code null} when it has none. */
    static @Nullable Component context(Component name) {
        String plain = PlainTextComponentSerializer.plainText().serialize(name);
        int at = plain.indexOf('\u25b8');
        if (at <= 0) return null;
        List<Component> parts = new ArrayList<>();
        flatten(name, Style.empty(), parts);
        for (Component part : parts) {
            if (part instanceof TextComponent text && !text.content().isBlank()) {
                String word = text.content();
                int marker = word.indexOf('\u25b8');
                word = (marker >= 0 ? word.substring(0, marker) : word).strip();
                return word.isEmpty() ? null : text.content(word);
            }
        }
        return null;
    }

    /** Whether the first coloured run of a component is the palette's error colour. */
    static boolean errorToned(Component component) {
        TextColor error = firstColour(Text.component("{error}x"));
        TextColor first = firstColour(component);
        return error != null && first != null && error.asHexString().equalsIgnoreCase(first.asHexString());
    }

    private static @Nullable TextColor firstColour(Component component) {
        List<Component> parts = new ArrayList<>();
        flatten(component, Style.empty(), parts);
        for (Component part : parts) {
            if (part instanceof TextComponent text && !text.content().isBlank() && part.color() != null) return part.color();
        }
        return component.color();
    }

    /** A label cut with an ellipsis to fit {@code width} pixels at the bar's 0.6 scale. */
    private static @Nullable Component fit(@Nullable Component label, double width) {
        if (label == null || net.exylia.lib.text.Centering.pixelWidth(label) * 0.6 <= width) return label;
        String plain = PlainTextComponentSerializer.plainText().serialize(label);
        TextColor colour = firstColour(label);
        while (plain.length() > 1) {
            plain = plain.substring(0, plain.length() - 1);
            Component cut = Component.text(plain.strip() + "…", colour);
            if (net.exylia.lib.text.Centering.pixelWidth(cut) * 0.6 <= width) return cut;
        }
        return null;
    }

    /** What {@link #button} takes across: padding, icon, gap and name. */
    private static double buttonWidth(ItemStack item) {
        List<Component> lines = lines(item);
        return 23 + (lines == null ? 0 : net.exylia.lib.text.Centering.pixelWidth(subject(lines.get(0))) * 0.6);
    }

    private static Node button(Session menu, int slot, ItemStack item, @Nullable Component label) {
        List<Component> lines = lines(item);
        Node button = Node.row(Node.item(item).size(10, 10)).height(BAR).padding(3, 5).gap(3)
                .align(Node.Align.CENTER).background(CARD).tooltip(lines).id("s" + slot);
        if (label != null) button.add(Node.text(label).scale(0.6));
        if (!clickable(menu, slot)) return button;
        return button.hover(CARD_HOVER).hoverOutline("{primary}").onClick(event -> click(menu, slot, event));
    }

    /** A list with nothing in it: what its empty slots say ("No more kits"), or nothing. */
    private static Node emptyState(Inventory inventory, int bodyRows) {
        for (int slot = 0; slot < bodyRows * 9; slot++) {
            ItemStack item = inventory.getItem(slot);
            if (item == null || item.getType().isAir()) continue;
            List<Component> lines = lines(item);
            if (lines == null) continue;
            Node out = Node.column().gap(2).align(Node.Align.CENTER).padding(24, 0);
            for (Component line : lines) out.add(Node.text(line).scale(0.7).textAlign(Node.Align.CENTER));
            return out;
        }
        return Node.box().height(40);
    }

    /** Whether a click on the slot does anything. */
    private static boolean clickable(Session menu, int slot) {
        Rendered rendered = menu.renderedAt(slot);
        return rendered != null && rendered.item() != null && !rendered.item().bindings().isEmpty();
    }

    /**
     * An item name without its context: {@code Mine ▸ Reset} becomes {@code Reset}, the part a card has room for
     * (the tooltip keeps the whole name). A name without the marker is kept whole.
     */
    static Component subject(Component name) {
        List<Component> parts = new ArrayList<>();
        flatten(name, Style.empty(), parts);
        for (int i = 0; i < parts.size(); i++) {
            if (!(parts.get(i) instanceof TextComponent text)) continue;
            int at = text.content().indexOf('\u25b8');
            if (at < 0) continue;
            List<Component> tail = new ArrayList<>();
            String rest = text.content().substring(at + 1);
            if (!rest.isEmpty()) tail.add(text.content(rest));
            tail.addAll(parts.subList(i + 1, parts.size()));
            // The space after the marker belongs to it.
            while (!tail.isEmpty() && tail.get(0) instanceof TextComponent lead && lead.content().isBlank()) {
                tail.remove(0);
            }
            if (!tail.isEmpty() && tail.get(0) instanceof TextComponent lead) {
                tail.set(0, lead.content(lead.content().stripLeading()));
            }
            return tail.isEmpty() ? name : Component.empty().children(tail);
        }
        return name;
    }

    /** A component as its runs of text, each with the style it is drawn in. */
    private static void flatten(Component component, Style parent, List<Component> out) {
        Style style = component.style().merge(parent, Style.Merge.Strategy.IF_ABSENT_ON_TARGET);
        if (component instanceof TextComponent text) {
            if (!text.content().isEmpty()) out.add(Component.text(text.content(), style));
        } else {
            out.add(component.children(List.of()).style(style));
        }
        for (Component child : component.children()) flatten(child, style, out);
    }

    /** The item's name, enchantments and lore, as its tooltip in a chest would show them; nothing when hidden. */
    private static @Nullable List<Component> lines(ItemStack item) {
        return net.exylia.lib.item.ItemTexts.tooltip(item);
    }

    /** A click on a card, handed to the chest menu as the same click on that slot. */
    private static void click(Session menu, int slot, ScreenEvent event) {
        if (!menu.isOpen()) return;
        Rendered rendered = menu.renderedAt(slot);
        if (rendered == null || rendered.item() == null) return;
        ClickKind kind = kindOf(event.kind() == ScreenEvent.Kind.RIGHT, event.shift(), rendered.item().bindings());
        net.exylia.lib.screen.internal.ScreenRuntime.asChest(event.viewer().getUniqueId(),
                () -> MenuListener.handle(menu, event.viewer(), slot, kind, rendered, menu.inventory().getItem(slot)));
    }

    /**
     * The chest click a screen click stands for. Sprint held is the shift of a click on a screen, where Shift itself
     * closes it; a client with toggle sprint holds it all the time, so a shift click on a button that binds none
     * is the plain click, never a dead one.
     */
    static ClickKind kindOf(boolean right, boolean shift, ClickBindings bindings) {
        ClickKind plain = right ? ClickKind.RIGHT : ClickKind.LEFT;
        if (!shift) return plain;
        ClickKind shifted = right ? ClickKind.SHIFT_RIGHT : ClickKind.SHIFT_LEFT;
        return bindings.bound(shifted) ? shifted : plain;
    }
}
