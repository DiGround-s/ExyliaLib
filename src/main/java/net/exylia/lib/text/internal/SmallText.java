package net.exylia.lib.text.internal;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;

import net.exylia.lib.text.CharMaps;

/**
 * Rewrites the letters of a line as small capitals.
 *
 * <p>The look ExyliaCommons called its {@code small} font: {@code WELCOME}
 * drawn as {@code ᴡᴇʟᴄᴏᴍᴇ}. It is not a Minecraft font — the client has one
 * default font and no way to switch it from a message — so the letters are
 * swapped for the Unicode small capital that looks like them. Every glyph is
 * in the basic multilingual plane and fits a single {@code char}, which is
 * what lets this run as an array lookup rather than as the map of strings
 * commons used.
 *
 * <p>The walk itself — what is a letter and what is a tag, a token, a
 * placeholder or a legacy code that must be copied through — is
 * {@link CharMaps}; this class is only the table.
 *
 * <p>Latin letters past ASCII, the accented ones above all, are drawn as their
 * lowercase letter ({@code Á} and {@code á} both give {@code á}), the way
 * {@code s} and {@code x} are. Unicode has no accented small capitals, and a
 * combining accent after one is no way out: the vanilla font has no glyph for
 * it and the client does not stack it, so it is drawn beside the letter. The
 * lowercase one is in the vanilla font, exactly as tall as a small capital with
 * the accent above it. Dropping the accent changed words: {@code año} read
 * {@code ano}.
 *
 * <p>Anything else with no small capital — digits, punctuation, the arrows
 * and bars Exylia lore is built from — is copied through. Two
 * letters have no small capital at all in Unicode, {@code s} and {@code x};
 * lowercase is what commons drew for them and what this draws too.
 *
 * <h2>Case</h2>
 * There is no separate "force uppercase" switch, because there is nothing for
 * it to do: {@code a} and {@code A} both map to {@code ᴀ}. Commons shipped
 * that flag in every server's config for years and it could not change a
 * single character of output.
 *
 * <h2>Per part</h2>
 * {@code <normal>…</normal>} leaves its letters as written and
 * {@code <small>…</small>} draws them small, whatever the server's switch says
 * (since 1.811.0). They open and close as every other MiniMessage tag: the
 * inner one wins, an unclosed one runs to the end, {@code <reset>} and the
 * closing tag of whatever is around them end them.
 */
public final class SmallText {

    /**
     * The small capital for each ASCII letter, indexed by the letter.
     *
     * <p>A zero means "no replacement, copy the character": that covers
     * everything that is not a letter, and the two letters Unicode has no
     * small capital for. The table runs past ASCII to lowercase the letters of
     * Latin-1 and Latin Extended-A/B, and on to Cyrillic for the uppercase of
     * {@code ғ}.
     */
    private static final char[] SMALL = new char[0x500];

    static {
        map('a', 'ᴀ');
        map('b', 'ʙ');
        map('c', 'ᴄ');
        map('d', 'ᴅ');
        map('e', 'ᴇ');
        map('f', 'ғ');
        map('g', 'ɢ');
        map('h', 'ʜ');
        map('i', 'ɪ');
        map('j', 'ᴊ');
        map('k', 'ᴋ');
        map('l', 'ʟ');
        map('m', 'ᴍ');
        map('n', 'ɴ');
        map('o', 'ᴏ');
        map('p', 'ᴘ');
        map('q', 'ǫ');
        map('r', 'ʀ');
        // Unicode has no small capital S, so lowercase stands in for it. Same
        // for X below. Commons drew them this way and the files were written
        // against that look.
        map('s', 's');
        map('t', 'ᴛ');
        map('u', 'ᴜ');
        map('v', 'ᴠ');
        map('w', 'ᴡ');
        map('x', 'x');
        map('y', 'ʏ');
        map('z', 'ᴢ');

        for (char c = 0xC0; c < 0x250; c++) {
            char lower = Character.toLowerCase(c);
            if (SMALL[c] == 0 && lower != c && lower < 0x250) {
                // İ is the one whose lowercase is a plain letter, i.
                SMALL[c] = lower < 0x80 ? SMALL[lower] : lower;
            }
        }
    }

    /**
     * Registers a glyph for both cases of a letter, since they share one.
     *
     * <p>Also for the uppercase of the glyph itself: a line already in small
     * capitals that someone uppercases turns {@code ʀ} into {@code Ʀ},
     * {@code ǫ} into {@code Ǫ} and {@code ғ} into {@code Ғ}, full-size letters
     * that stick out of the line. They are drawn back as the small capital.
     */
    private static void map(char lower, char small) {
        SMALL[lower] = small;
        SMALL[Character.toUpperCase(lower)] = small;
        char upper = Character.toUpperCase(small);
        if (upper < SMALL.length) {
            SMALL[upper] = small;
        }
    }

    private SmallText() {
        throw new AssertionError("No instances.");
    }

    /**
     * Rewrites the visible letters of a line as small capitals.
     *
     * <p>Single pass, no allocation until the first letter that actually
     * changes: a line of pure punctuation or an already-transformed line is
     * returned as the same instance.
     *
     * @param text the raw line, in any notation the text module accepts
     * @return the line with its letters as small capitals
     */
    static String apply(String text) {
        return CharMaps.transform(text, SmallText::smallOf);
    }

    /** The tag whose letters are left as written. */
    static final String NORMAL_TAG = "normal";

    /** The tag whose letters are drawn as small capitals. */
    public static final String SMALL_TAG = "small";

    /**
     * Rewrites a line, letting its own {@code <normal>} and {@code <small>}
     * decide over {@code small} for the letters inside them. The tags stay in
     * the line, and so does its length: every glyph replaces one character.
     *
     * @param text  the raw line
     * @param small whether letters outside those tags are drawn small
     * @return the line to parse
     */
    public static String apply(String text, boolean small) {
        boolean[] letters = letters(text, small);
        if (letters == null) {
            return small ? apply(text) : text;
        }
        String drawn = apply(text);
        StringBuilder result = new StringBuilder(text);
        for (int i = 0; i < letters.length; i++) {
            if (letters[i]) {
                result.setCharAt(i, drawn.charAt(i));
            }
        }
        return result.toString();
    }

    /** Whether a line says for itself, somewhere, how its letters are drawn. */
    public static boolean tagged(String text) {
        for (int open = text.indexOf('<'); open >= 0; open = text.indexOf('<', open + 1)) {
            if (text.regionMatches(true, open + 1, NORMAL_TAG, 0, NORMAL_TAG.length())
                    || text.regionMatches(true, open + 1, SMALL_TAG, 0, SMALL_TAG.length())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Which characters of a line sit where letters are drawn small.
     *
     * @return one answer per character, or {@code null} when the line has
     *         neither tag and {@code small} answers for all of it
     */
    public static boolean[] letters(String text, boolean small) {
        if (!tagged(text)) {
            return null;
        }
        boolean[] letters = new boolean[text.length()];
        read(text, 0, (char) 0, small, letters);
        return letters;
    }

    /** An open tag, and how letters were drawn before it. */
    private record Open(String name, boolean before) {
    }

    /**
     * Follows the tags the way MiniMessage does. A quoted argument (a hover's
     * text) is a line of its own: what it opens ends with it.
     *
     * @param quote what ends this line, or {@code 0} for the end of the text
     * @return where it ended
     */
    private static int read(String text, int from, char quote, boolean small, boolean[] letters) {
        Deque<Open> open = new ArrayDeque<>();
        boolean now = small;
        int index = from;
        while (index < text.length()) {
            char current = text.charAt(index);
            if (quote != 0 && current == quote) {
                return index;
            }
            letters[index] = now;
            if (current == '\\' && index + 1 < text.length()
                    && (text.charAt(index + 1) == '<' || text.charAt(index + 1) == '\\' || text.charAt(index + 1) == quote)) {
                letters[index + 1] = now;
                index += 2;
                continue;
            }
            // &r becomes <reset> after this.
            if ((current == '&' || current == '\u00a7') && index + 1 < text.length()
                    && Character.toLowerCase(text.charAt(index + 1)) == 'r') {
                open.clear();
                now = small;
            }
            int end = current == '<' ? endOfTag(text, index, quote, now, letters) : -1;
            if (end < 0) {
                index++;
                continue;
            }
            String name = text.substring(index + 1, end).toLowerCase(Locale.ROOT);
            int colon = name.indexOf(':');
            name = colon < 0 ? name : name.substring(0, colon);
            if (name.equals("reset")) {
                open.clear();
                now = small;
            } else if (name.startsWith("/")) {
                String closed = name.substring(1);
                if (open.stream().anyMatch(tag -> tag.name().equals(closed))) {
                    Open tag;
                    do {
                        tag = open.pop();
                        now = tag.before();
                    } while (!tag.name().equals(closed));
                }
            } else if (!name.endsWith("/")) {
                open.push(new Open(name, now));
                now = name.equals(SMALL_TAG) || !name.equals(NORMAL_TAG) && now;
            }
            index = end + 1;
        }
        return index;
    }

    /** Where the tag opened at {@code open} closes, or {@code -1} when it is text. */
    private static int endOfTag(String text, int open, char outer, boolean small, boolean[] letters) {
        int index = open + 1;
        while (index < text.length()) {
            char current = text.charAt(index);
            if (current == '>') {
                return index;
            }
            if (current == '<' || outer != 0 && current == outer) {
                return -1;
            }
            if ((current == '\'' || current == '"') && text.indexOf(current, index + 1) >= 0) {
                index = read(text, index + 1, current, small, letters);
            }
            index++;
        }
        return -1;
    }

    private static int smallOf(int codePoint) {
        if (codePoint >= SMALL.length) {
            return codePoint;
        }
        char small = SMALL[codePoint];
        return small == 0 ? codePoint : small;
    }

    /**
     * Returns the small capital for a letter, or {@code 0} when there is none.
     *
     * <p>For measuring: a centred line has to know how wide the glyph that
     * will be drawn is, not how wide the letter that was written is.
     *
     * @param character the character as written
     * @return its small capital, or {@code 0} when it is drawn unchanged
     */
    public static char glyphFor(char character) {
        return character < SMALL.length ? SMALL[character] : 0;
    }

    /** Whether small capitals are on, so measuring knows what will be drawn. */
    public static boolean enabled() {
        return TextEngine.smallText();
    }
}
