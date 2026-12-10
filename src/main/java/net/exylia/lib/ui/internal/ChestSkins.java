package net.exylia.lib.ui.internal;

import net.exylia.lib.pack.PackGlyph;
import net.exylia.lib.pack.PackOutput;
import net.exylia.lib.pack.ResourcePacks;
import net.exylia.lib.pack.internal.PackServer;
import net.exylia.lib.text.internal.TextEngine;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Chest menus over a background from the library's resource pack (1.764.0): the window drawn in the server's
 * palette through the title (a background character shifted to the window's corner), and the frame panes drawn with
 * an empty model so the background shows through. The cursor, clicks and tooltips stay the client's own.
 *
 * <p>Only for a viewer whose client has the pack; everybody else gets the vanilla chest unchanged.
 */
@ApiStatus.Internal
public final class ChestSkins {

    /** The contributor's id in the library's pack. */
    public static final String CONTRIBUTOR = "exylialib:chests";
    /** A chest window's width, in GUI pixels. */
    static final int WIDE = 176;
    /** Where the title is drawn in a chest window: its line's top, and how far right of the window's left edge. */
    static final int TITLE_X = 8, TITLE_Y = 6;
    /** The ascent that puts a background's top at the window's top: the title line's top is 7 - ascent below it. */
    static final int ASCENT = TITLE_Y + 7;
    private static final String EMPTY_ASSET = "chest/empty";
    private static final Pattern HEX = Pattern.compile("#([0-9a-fA-F]{6})");

    private ChestSkins() {
    }

    /** Puts the backgrounds in the library's pack. Called once by ExyliaLib on start. */
    public static void register() {
        ResourcePacks.contribute(CONTRIBUTOR, ChestSkins::write);
    }

    /** A chest window of this many slots is this tall, in GUI pixels, its player inventory included. */
    static int tall(int rows) {
        return 114 + rows * 18;
    }

    /**
     * The title a chest of {@code size} slots opens with for this viewer: over the pack's background when they have
     * it, else {@code title} as it is.
     */
    public static Component title(@Nullable Player viewer, int size, Component title) {
        if (viewer == null || size < 9 || size > 54 || size % 9 != 0 || !PackServer.chestBackgrounds()
                || ResourcePacks.mode() == ResourcePacks.Mode.OFF) {
            return title;
        }
        PackGlyph background = ResourcePacks.glyph(viewer, "chest/" + size / 9);
        if (background == null) return title;
        String back = ResourcePacks.shift(-TITLE_X);
        String forth = ResourcePacks.shift(TITLE_X - (background.width() + 1));
        return Component.text()
                .append(Component.text(back).font(PackServer.UI_FONT))
                .append(background.component())
                .append(Component.text(forth).font(PackServer.UI_FONT))
                .append(title)
                .build();
    }

    /** An item for this viewer's chest menu: a frame pane drawn with the empty model when they have the pack. */
    public static @Nullable ItemStack dress(@Nullable Player viewer, @Nullable ItemStack item) {
        if (viewer == null || item == null || !frame(item) || !PackServer.chestBackgrounds()
                || ResourcePacks.mode() == ResourcePacks.Mode.OFF || !ResourcePacks.holds(viewer, EMPTY_ASSET, "1")) {
            return item;
        }
        return EmptyModel.of(item);
    }

    /** A pane whose tooltip is hidden: the frame of a menu, never one of its contents. */
    static boolean frame(ItemStack item) {
        Material type = item.getType();
        if (type != Material.GLASS_PANE && !type.name().endsWith("_STAINED_GLASS_PANE")) return false;
        ItemMeta meta = item.getItemMeta();
        return meta != null && meta.isHideTooltip();
    }

    // ------------------------------------------------------------------ the pack's part

    private static void write(PackOutput out) {
        if (!PackServer.chestBackgrounds()) return;
        int primary = colour("primary", 0x8a51c4);
        int lettersBlack = colour("letters_black", 0xa89ab5);
        for (int rows = 1; rows <= 6; rows++) {
            out.glyph("chest/" + rows, png(background(rows, primary, lettersBlack)), tall(rows), ASCENT);
        }
        out.put("assets/exylia/items/empty.json",
                "{\n  \"model\": {\n    \"type\": \"minecraft:empty\"\n  }\n}\n".getBytes(StandardCharsets.UTF_8));
        out.asset(EMPTY_ASSET, "1");
    }

    /** A palette colour as RGB, or {@code fallback} when the token is missing or not a colour. */
    static int colour(String token, int fallback) {
        String value = TextEngine.tokens().get(token);
        if (value == null) return fallback;
        Matcher hex = HEX.matcher(value);
        return hex.find() ? Integer.parseInt(hex.group(1), 16) : fallback;
    }

    /**
     * The window of a chest with {@code rows} rows: a near-black panel with a thin primary edge, a header band for
     * the title, the menu's own area left plain for its cards, and the player's inventory in wells.
     */
    static BufferedImage background(int rows, int primary, int lettersBlack) {
        int tall = tall(rows);
        BufferedImage image = new BufferedImage(WIDE, tall, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            Color panel = new Color(0x15, 0x10, 0x1d);
            Color header = new Color(0x1c, 0x15, 0x27);
            Color edge = alpha(primary, 150);
            Color rule = alpha(primary, 70);
            Color well = new Color(0x0d, 0x0a, 0x13);
            Color wellEdge = alpha(lettersBlack, 40);
            g.setColor(panel);
            g.fill(new RoundRectangle2D.Double(0, 0, WIDE, tall, 8, 8));
            // The header the title sits in.
            g.setColor(header);
            g.fill(new RoundRectangle2D.Double(1, 1, WIDE - 2, 16, 6, 6));
            g.fillRect(1, 9, WIDE - 2, 8);
            g.setColor(rule);
            g.fillRect(4, 16, WIDE - 8, 1);
            // The rule between the menu and the player's inventory.
            int split = 17 + rows * 18 + 4;
            g.fillRect(7, split, WIDE - 14, 1);
            // The player's inventory and hotbar, in wells where the client puts their items.
            for (int row = 0; row < 4; row++) {
                int y = rows * 18 + 31 + row * 18 + (row == 3 ? 4 : 0);
                for (int col = 0; col < 9; col++) {
                    int x = 8 + col * 18;
                    g.setColor(well);
                    g.fillRect(x - 1, y - 1, 18, 18);
                    g.setColor(wellEdge);
                    g.drawRect(x - 1, y - 1, 17, 17);
                }
            }
            g.setColor(edge);
            g.setStroke(new BasicStroke(1f));
            g.draw(new RoundRectangle2D.Double(0.5, 0.5, WIDE - 1, tall - 1, 8, 8));
        } finally {
            g.dispose();
        }
        return image;
    }

    private static Color alpha(int rgb, int alpha) {
        return new Color(rgb >> 16 & 0xff, rgb >> 8 & 0xff, rgb & 0xff, alpha);
    }

    private static byte[] png(BufferedImage image) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            ImageIO.write(image, "png", bytes);
            return bytes.toByteArray();
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
    }
}
