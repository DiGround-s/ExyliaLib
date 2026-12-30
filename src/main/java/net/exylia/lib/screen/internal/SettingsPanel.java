package net.exylia.lib.screen.internal;

import net.exylia.lib.screen.Motion;
import net.exylia.lib.screen.Node;
import net.exylia.lib.screen.ScreenEvent;
import net.exylia.lib.text.Phrases;
import net.exylia.lib.text.Text;
import net.exylia.lib.ui.MenuStyle;
import net.exylia.lib.ui.MenuStyles;
import org.bukkit.entity.Player;

import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * The in-screen settings a player reaches from the button every screen draws at its bottom right, or with
 * {@link LiveScreen#SETTINGS_KEYS}: how large screens are, how the cursor moves, how much they move, how menus open.
 * Everything is kept per player by {@link ScreenPreferences}.
 *
 * <p>Internal: free to change without notice.
 */
final class SettingsPanel {

    private static final double LABEL = 0.8;

    private SettingsPanel() {
    }

    static Node of(LiveScreen live) {
        Player player = live.viewer();
        UUID id = player.getUniqueId();
        Node panel = Node.column().id("~settings").padding(10, 14).gap(5).align(Node.Align.STRETCH)
                .background("{primary}20").outline("{primary}60", 1).overlay(true)
                .onDismiss(session -> live.settings(false))
                .enter(Motion.Tween.of(Motion.Transform.scale(0.94), 4, Motion.Ease.OUT))
                .leave(Motion.Tween.of(Motion.Transform.scale(0.96), 2, Motion.Ease.IN));
        panel.add(words("{primary}&l" + Phrases.tr("Screen settings")).textAlign(Node.Align.CENTER));

        if (live.canFit()) {
            panel.add(row("Fit to window", button("fit", "{info}" + Phrases.tr("FOV") + " "
                            + Math.round(ScreenPreferences.fov(id)), event -> {
                        live.settings(false);
                        live.fit(1);
                    }).width(70)
                    .tooltip("{letters}" + Phrases.tr("Match screens and the HUD to your FOV and window"))));
        }

        // A board's cursor is the player's own crosshair: nothing here moves it.
        if (!live.board()) cursor(panel, player, id);

        boolean reduced = ScreenPreferences.reducedMotionChosen(id);
        panel.add(row("Reduced motion", button("motion", (reduced ? "{success}" : "{letters_black}")
                        + Phrases.tr(reduced ? "On" : "Off"), event -> ScreenPreferences.reducedMotion(player, !reduced)).width(70)));

        boolean light = ScreenPreferences.light(id);
        panel.add(row("Lighter screens", button("light", (light ? "{success}" : "{letters_black}")
                        + Phrases.tr(light ? "On" : "Off"), event -> ScreenPreferences.light(player, !light)).width(70)
                .tooltip("{letters}" + Phrases.tr("Less detail on full-screen menus, for a faster game"))));

        boolean hud = !net.exylia.lib.hud.Huds.hidden(player);
        panel.add(row("Show HUD", button("hud", (hud ? "{success}" : "{letters_black}")
                        + Phrases.tr(hud ? "On" : "Off"), event -> net.exylia.lib.hud.Huds.hidden(player, hud)).width(70)
                .tooltip("{letters}" + Phrases.tr("Money, quests and notices kept on your screen while you play"))));

        if (MenuStyles.choosable()) {
            MenuStyle style = MenuStyles.choice(player);
            panel.add(row("Menu style", button("style", "{info}" + styleName(style),
                    event -> MenuStyles.choose(player, nextStyle(style))).width(70)));
        }

        panel.add(Node.row(
                button("reset", "{error}" + Phrases.tr("Reset"), event -> ScreenPreferences.reset(player)).grow(1).assist(false),
                button("done", "{letters}" + Phrases.tr("Done"), event -> live.settings(false)).background("{primary}").grow(1))
                .gap(4));
        if (!live.board()) panel.add(words("{letters_black}" + Phrases.tr("Ctrl + Space opens this from anywhere")).scale(0.7)
                .textAlign(Node.Align.CENTER));
        return panel;
    }

    /** How the cursor moves, for a screen that draws one. */
    private static void cursor(Node panel, Player player, UUID id) {
        double speed = ScreenPreferences.sensitivity(id);
        panel.add(row("Cursor speed",
                stepper("speed", String.format(Locale.ROOT, "%.1f", speed),
                        event -> ScreenPreferences.sensitivity(player, Math.round((speed - 0.1) * 10) / 10.0),
                        event -> ScreenPreferences.sensitivity(player, Math.round((speed + 0.1) * 10) / 10.0))));

        CursorLead.Mode cursor = ScreenPreferences.cursorMode(id);
        panel.add(row("Cursor", button("cursor", "{info}" + Phrases.tr(cursor.label),
                event -> ScreenPreferences.cursorMode(player, cursor.next())).width(70)
                .tooltip("{letters}" + Phrases.tr(cursor.about))));

        boolean assist = ScreenPreferences.cursorAssist(id);
        panel.add(row("Cursor assist", button("assist", (assist ? "{success}" : "{letters_black}")
                        + Phrases.tr(assist ? "On" : "Off"), event -> ScreenPreferences.cursorAssist(player, !assist)).width(70)
                .tooltip("{letters}" + Phrases.tr("Makes buttons easier to hit, never on a game board"))));
    }

    /** The small button at a screen's bottom right. */
    static Node button(LiveScreen live) {
        Node icon;
        try {
            icon = Node.item(new org.bukkit.inventory.ItemStack(org.bukkit.Material.COMPARATOR));
        } catch (RuntimeException | LinkageError noServer) {
            // No item registry outside a server (a unit test).
            icon = words("{letters}*");
        }
        // In the world there is no backdrop behind it.
        if (live.board()) icon.background("{primary}20");
        return icon.id("~gear").padding(3)
                .hover("{primary}40").outline("{primary}30", 1).tooltip("{letters}" + Phrases.tr("Screen settings"))
                .onClick(event -> live.settings(true));
    }

    /** The small button at a screen's top right: closes it, as Shift does. */
    static Node closeButton(LiveScreen live) {
        Node close = words("{letters}✕").textAlign(Node.Align.CENTER);
        if (live.board()) close.background("{error}20");
        return close.id("~close").padding(3)
                .hover("{error}50").outline("{error}30", 1).tooltip("{letters}" + Phrases.tr("Close"))
                .onClick(event -> {
                    if (live.open()) live.close();
                });
    }

    private static MenuStyle nextStyle(MenuStyle style) {
        if (style == null) return MenuStyle.CLASSIC;
        if (style == MenuStyle.CLASSIC) return MenuStyle.SCREEN;
        return style == MenuStyle.SCREEN ? MenuStyle.BOARD : null;
    }

    private static String styleName(MenuStyle style) {
        if (style == null) return Phrases.tr("Server's choice");
        return Phrases.tr(switch (style) {
            case CLASSIC -> "Chest windows";
            case SCREEN -> "Screens";
            case BOARD -> "3D screens";
        });
    }

    private static Node row(String label, Node control) {
        return Node.row(words("{letters}" + Phrases.tr(label)).scale(LABEL).grow(1).textAlign(Node.Align.START), control)
                .gap(14).align(Node.Align.CENTER);
    }

    private static Node stepper(String id, String value, Consumer<ScreenEvent> less, Consumer<ScreenEvent> more) {
        return Node.row(button(id + "-", "{letters}-", less).width(16), words("{highlight}" + value).scale(LABEL).width(38)
                .textAlign(Node.Align.CENTER), button(id + "+", "{letters}+", more).width(16))
                .align(Node.Align.CENTER);
    }

    private static Node button(String id, String label, Consumer<ScreenEvent> click) {
        return words(label).scale(LABEL).id("~set." + id).padding(2, 5).textAlign(Node.Align.CENTER)
                .background("{letters_black}20").hover("{primary}50")
                .active(null, Motion.Transform.scale(0.95)).onClick(click);
    }

    private static Node words(String text) {
        return Node.text(Text.of(text).build());
    }
}
