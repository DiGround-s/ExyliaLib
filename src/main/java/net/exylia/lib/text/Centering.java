package net.exylia.lib.text;

import net.exylia.lib.text.internal.SmallText;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * Centres a line in the chat window, the way ExyliaCommons did.
 *
 * <pre>{@code
 * Centering.center("{primary}WELCOME");
 * }</pre>
 *
 * <h2>How it works</h2>
 * Minecraft's default font is not monospaced: an {@code i} is one pixel wide
 * and a {@code W} is five. Centring by character count leaves text visibly
 * off-centre, so the width of every character is measured in pixels and the
 * line is padded with spaces until it sits around the middle of the chat
 * window (154 pixels of its 320).
 *
 * <p>Formatting is measured, not counted: MiniMessage tags and colour codes
 * take no space on screen, and bold text takes one pixel more per character.
 *
 * <p>Padding is spaces rather than a fixed offset because chat has no
 * concept of position — this is the same trick every centred Minecraft menu
 * uses, and the reason a centred line stops being centred if the player
 * changes their chat width.
 *
 * @since 1.17.0
 */
public final class Centering {

    /** Half the usable chat width, in pixels. */
    private static final int CENTRE_PX = 154;

    /** The full usable chat width, in pixels. */
    public static final int CHAT_WIDTH_PX = 320;

    private Centering() {
        throw new AssertionError("No instances.");
    }

    /**
     * Centres a line in the chat window.
     *
     * @param message the line, which may contain colour and formatting
     * @return the line padded to sit centred
     */
    public static @NotNull String center(@NotNull String message) {
        return centerWithin(message, CHAT_WIDTH_PX);
    }

    /**
     * Centres every line of a list.
     *
     * @param messages the lines
     * @return a new list, each line centred
     */
    public static @NotNull List<String> center(@NotNull List<String> messages) {
        return messages.stream().map(Centering::center).toList();
    }

    /**
     * Centres a line within a width of your choosing.
     *
     * <p>For a book, a sign, or a menu that is not the chat window. A line
     * wider than the space is returned unchanged rather than padded into
     * nonsense.
     *
     * @param message the line
     * @param width   the space to centre within, in pixels
     * @return the padded line
     */
    public static @NotNull String centerWithin(@NotNull String message, int width) {
        if (message.isEmpty()) {
            return message;
        }
        int messageWidth = pixelWidth(message);
        if (messageWidth > width) {
            return message;
        }
        return paddingFor(messageWidth, width) + message;
    }

    /**
     * How many pixels a character takes in the vanilla font, its one-pixel gap included.
     *
     * @param codePoint the character
     * @param bold      whether it is bold
     * @return its advance
     * @since 1.528.0
     */
    public static int pixelWidth(int codePoint, boolean bold) {
        char drawn = codePoint > Character.MAX_VALUE ? 'a' : (char) codePoint;
        return (bold ? FontWidths.boldWidthOf(drawn) : FontWidths.widthOf(drawn)) + 1;
    }

    /**
     * Returns the spaces that put a line of the given width in the middle.
     *
     * <p>Separate from {@link #centerWithin} because a line whose placeholders
     * have already been swapped for markers cannot be measured from its own
     * characters: the caller measures the values instead and asks for the
     * padding that width deserves.
     *
     * @param messageWidth how wide the line is on screen, in pixels
     * @param width        the space to centre within, in pixels
     * @return the padding, empty when the line does not fit
     */
    static @NotNull String paddingFor(int messageWidth, int width) {
        if (messageWidth > width) {
            return "";
        }
        int toCompensate = width / 2 - messageWidth / 2;
        // A space is three pixels, plus the one-pixel gap after every
        // character.
        int spaceWidth = FontWidths.SPACE + 1;

        StringBuilder padding = new StringBuilder();
        for (int compensated = 0; compensated < toCompensate; compensated += spaceWidth) {
            padding.append(' ');
        }
        return padding.toString();
    }

    /**
     * Returns how wide a line is on screen, in pixels.
     *
     * <p>Formatting is not counted: tags and colour codes are invisible, and
     * bold characters are one pixel wider.
     *
     * @param message the line
     * @return its width in pixels
     */
    public static int pixelWidth(@NotNull String message) {
        return pixelWidth(message, SmallText.enabled());
    }

    /**
     * Returns how wide a line is on screen, in pixels, saying whether small
     * capitals apply to it.
     *
     * <p>A placeholder value is inserted as a component of its own and never
     * meets the small-capitals transform, so it is measured as written even
     * while the line around it is not.
     *
     * @param message    the line
     * @param smallCaps  whether the line will be drawn as small capitals
     * @return its width in pixels
     */
    static int pixelWidth(@NotNull String message, boolean smallCaps) {
        return scan(message, smallCaps, new boolean[1]);
    }

    /**
     * Returns how wide a line is on screen when it starts in bold or not: a
     * value inserted after {@code &l} is drawn bold, and so is the template
     * text that follows a value.
     */
    static int pixelWidth(@NotNull String message, boolean smallCaps, boolean bold) {
        return scan(message, smallCaps, new boolean[] {bold});
    }

    /** Whether text written after this line is drawn bold. */
    static boolean boldAfter(@NotNull String message) {
        boolean[] bold = new boolean[1];
        scan(message, false, bold);
        return bold[0];
    }

    /** Measures a line, starting from and leaving the bold state in {@code state[0]}. */
    private static int scan(String message, boolean smallCaps, boolean[] state) {
        int width = 0;
        boolean bold = state[0];
        // <normal> and <small> answer for the letters inside them.
        boolean[] letters = SmallText.letters(message, smallCaps);

        for (int i = 0; i < message.length(); i++) {
            char current = message.charAt(i);

            // MiniMessage tag: <bold>, <gradient:#a:#b>, </bold>.
            if (current == '<') {
                int close = closingBracket(message, i);
                if (close != -1) {
                    String tag = tagName(message.substring(i + 1, close));
                    if (tag.equals("bold") || tag.equals("b")) {
                        bold = true;
                    } else if (tag.equals("/bold") || tag.equals("/b")
                            || tag.equals("reset") || tag.equals("r")) {
                        bold = false;
                    }
                    i = close;
                    continue;
                }
            }

            // Legacy code: &l turns bold on, and a colour or &r turns it off,
            // exactly as the client does. Either way the two characters take
            // no space on screen.
            if ((current == '&' || current == '\u00a7') && i + 1 < message.length()) {
                char code = Character.toLowerCase(message.charAt(i + 1));
                if (code == 'l') {
                    bold = true;
                } else if (code == 'r' || (code >= '0' && code <= '9')
                        || (code >= 'a' && code <= 'f')) {
                    bold = false;
                }
                if (isFormattingCode(code)) {
                    i++;
                    continue;
                }
            }

            // A palette token such as {primary} is replaced by a colour, so
            // it takes no space either.
            if (current == '{') {
                int close = message.indexOf('}', i);
                if (close != -1 && Colors.names().contains(message.substring(i + 1, close))) {
                    i = close;
                    continue;
                }
            }

            // Measure the glyph that will be drawn, not the letter that was
            // written: with small capitals on, "WELCOME" reaches the screen as
            // "ᴡᴇʟᴄᴏᴍᴇ", and a capital is five pixels where a small capital is
            // not. Measuring the source would push every centred line right.
            char drawn = current;
            if (letters == null ? smallCaps : letters[i]) {
                char small = SmallText.glyphFor(current);
                if (small != 0) {
                    drawn = small;
                }
            }

            width += bold ? FontWidths.boldWidthOf(drawn) : FontWidths.widthOf(drawn);
            // Every character is followed by a one-pixel gap.
            width++;
        }
        state[0] = bold;
        return width;
    }

    /**
     * Returns how wide a parsed line is drawn, in pixels: the widest of its
     * lines when it holds a line break.
     *
     * <p>Measures what reaches the screen, so colours and placeholders cost
     * nothing and bold, set anywhere up the tree, adds a pixel per character.
     * The same count the client makes for a text display's background, which
     * is {@code pixelWidth + 1} pixels wide.
     *
     * @param component the parsed line
     * @return its width in pixels
     * @since 1.303.0
     */
    public static int pixelWidth(@NotNull net.kyori.adventure.text.Component component) {
        int[] widths = {0, 0};
        measure(component, false, widths);
        return Math.max(widths[0], widths[1]);
    }

    /** Adds a component and its children to {@code widths}: the current line, then the widest so far. */
    private static void measure(net.kyori.adventure.text.Component component, boolean inheritedBold,
                                int[] widths) {
        net.kyori.adventure.text.format.TextDecoration.State state =
                component.style().decoration(net.kyori.adventure.text.format.TextDecoration.BOLD);
        boolean bold = state == net.kyori.adventure.text.format.TextDecoration.State.NOT_SET
                ? inheritedBold : state == net.kyori.adventure.text.format.TextDecoration.State.TRUE;
        if (isSprite(component)) {
            // A sprite is drawn as one eight-pixel glyph, its gap included.
            widths[0] += SPRITE_WIDTH;
        }
        String content = component instanceof net.kyori.adventure.text.TextComponent text ? text.content()
                : isSprite(component) ? ""
                : component instanceof net.kyori.adventure.text.KeybindComponent ? "Left Shift"
                : net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(component.children(List.of()));
        for (int i = 0; i < content.length(); i++) {
            char drawn = content.charAt(i);
            if (drawn == '\n') {
                widths[1] = Math.max(widths[1], widths[0]);
                widths[0] = 0;
                continue;
            }
            widths[0] += (bold ? FontWidths.boldWidthOf(drawn) : FontWidths.widthOf(drawn)) + 1;
        }
        for (net.kyori.adventure.text.Component child : component.children()) {
            measure(child, bold, widths);
        }
    }

    /** How wide a sprite is drawn, its one-pixel gap included. */
    private static final int SPRITE_WIDTH = 9;

    /**
     * Whether a part is a sprite (an object component, Minecraft 1.21.9+).
     * Matched by name: the API this compiles against may predate the type.
     */
    private static boolean isSprite(net.kyori.adventure.text.Component component) {
        return component.getClass().getSimpleName().startsWith("ObjectComponent");
    }

    private static boolean isFormattingCode(char code) {
        return (code >= '0' && code <= '9')
                || (code >= 'a' && code <= 'f')
                || code == 'k' || code == 'l' || code == 'm'
                || code == 'n' || code == 'o' || code == 'r';
    }

    /**
     * Finds the {@code >} that closes a tag, ignoring quoted content.
     *
     * <p>A gradient can carry a quoted argument containing {@code >}, and
     * treating that as the end of the tag would measure the rest of the tag
     * as visible text.
     */
    private static int closingBracket(String text, int openIndex) {
        int depth = 0;
        boolean quoted = false;
        char quote = 0;

        for (int i = openIndex; i < text.length(); i++) {
            char current = text.charAt(i);

            if ((current == '\'' || current == '"')
                    && (i == 0 || text.charAt(i - 1) != '\\')) {
                if (!quoted) {
                    quoted = true;
                    quote = current;
                } else if (current == quote) {
                    quoted = false;
                }
            }

            if (!quoted) {
                if (current == '<') {
                    depth++;
                } else if (current == '>') {
                    depth--;
                    if (depth == 0) {
                        return i;
                    }
                }
            }
        }
        return -1;
    }

    private static String tagName(String tagContent) {
        int colon = tagContent.indexOf(':');
        String name = colon == -1 ? tagContent : tagContent.substring(0, colon);
        return name.toLowerCase(java.util.Locale.ROOT);
    }
}
