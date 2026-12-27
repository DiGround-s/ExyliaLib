package net.exylia.lib.text.internal;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import net.exylia.lib.text.Palette;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.minimessage.Context;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.ParsingException;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.ArgumentQueue;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.minimessage.tag.standard.StandardTags;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.UnaryOperator;

/**
 * Turns text into components, as cheaply as the text allows.
 *
 * <p>The pipeline is deliberately staged so that most calls skip most of it:
 * <ol>
 *   <li>scan once for formatting characters;</li>
 *   <li>if there are none, build a plain component and stop;</li>
 *   <li>otherwise expand palette tokens, rewrite legacy codes to MiniMessage,
 *       and parse once;</li>
 *   <li>cache the result, because the same strings recur constantly.</li>
 * </ol>
 *
 * <p>The cache is what makes scoreboards and action bars affordable: a line that
 * is rebuilt every tick is parsed once and then reused until its text actually
 * changes. It is bounded and expiring, so a plugin that generates unique strings
 * forever cannot turn it into a leak.
 */
public final class TextEngine {

    /**
     * Everything parsed with one look. A change of look replaces it whole: a parse that began under the
     * old one finishes into the set nobody reads any more, instead of handing its colours to the new one.
     */
    private static final class Parsed {

        /**
         * Cached parses, keyed by the raw text.
         *
         * <p>Sized for the working set of a busy server: scoreboard lines, menu
         * titles, repeated messages. Entries expire so that text from a since
         * unloaded menu does not sit there forever, and the bound caps the worst
         * case regardless.
         */
        private final Cache<String, Component> templates = Caffeine.newBuilder()
                .maximumSize(4096)
                .expireAfterAccess(Duration.ofMinutes(10))
                // Upkeep on the reading thread. The default hands it to the common
                // pool, and waking a pool thread showed up under every redraw of a
                // live bar: a futex call on the server thread for a cache hit.
                .executor(Runnable::run)
                .build();

        /**
         * Cached parses of text that must reach the screen exactly as written.
         *
         * <p>Its own cache rather than a shared one: the same string parses into
         * two different components depending on whether small capitals were
         * applied, and one key cannot hold both.
         */
        private final Cache<String, Component> exact = Caffeine.newBuilder()
                .maximumSize(1024)
                .expireAfterAccess(Duration.ofMinutes(10))
                .executor(Runnable::run)
                .build();

        /**
         * Formatted values, cached apart from the templates.
         *
         * <p>A value substituted with formatting — {@code <#FF4444>14.3❤} — is
         * short and recurs: a health reading has a few hundred spellings and a
         * bar redraws it every tick for every player. They get a cache of their
         * own so they neither pay a MiniMessage parse each redraw nor evict the
         * templates from {@link #templates}.
         */
        private final Cache<String, Component> values = Caffeine.newBuilder()
                .maximumSize(1024)
                .expireAfterAccess(Duration.ofMinutes(10))
                .executor(Runnable::run)
                .build();
    }

    private static volatile Parsed parsed = new Parsed();

    /**
     * Tags a plugin added, tried before a tag is reported unknown.
     *
     * <p>MiniMessage can write down a colour, a gradient and a click, but not
     * everything a component can be: a head drawn from a skin nobody wears is
     * a profile property, and no standard tag carries one. A plugin that
     * builds such a component has no way to write it into a menu's lore or
     * send it through a placeholder, because both of those are strings that
     * get parsed again. A tag of its own is that way.
     */
    private static final List<TagResolver> EXTRA = new CopyOnWriteArrayList<>();

    private static final MiniMessage MINI_MESSAGE = MiniMessage.builder()
            .editTags(builder -> builder.resolver(new ExtraTags()).resolver(Paint.RESOLVER)
                    // Read by SmallText before the parse; here they only have to be tags.
                    .resolver(TagResolver.resolver(SmallText.NORMAL_TAG, Tag.styling()))
                    .resolver(TagResolver.resolver(SmallText.SMALL_TAG, Tag.styling())))
            .build();

    /**
     * The parser for values nobody on the server wrote: what a placeholder
     * answers, a nickname, a clan tag.
     *
     * <p>Colours and styles only. Click, hover, insertion, fonts, translations,
     * selectors, NBT, scores, heads and line breaks are all refused, so a
     * player who names themselves {@code <click:run_command:/op me>} shows up
     * as that text instead of as a button every viewer can press. Sprites stay:
     * they draw a fixed icon and do nothing else, and rank prefixes use them.
     */
    private static final MiniMessage RESTRICTED = MiniMessage.builder()
            .tags(restrictedTags())
            .build();

    private static TagResolver restrictedTags() {
        TagResolver.Builder tags = TagResolver.builder().resolvers(
                StandardTags.color(), StandardTags.decorations(), StandardTags.gradient(),
                StandardTags.rainbow(), StandardTags.transition(), StandardTags.reset());
        // Newer than some servers' Adventure: added when the server has them.
        for (String optional : new String[]{"shadowColor", "sprite"}) {
            try {
                tags.resolver((TagResolver) StandardTags.class.getMethod(optional).invoke(null));
            } catch (ReflectiveOperationException | LinkageError absent) {
                // Not on this server; nothing to allow.
            }
        }
        return tags.build();
    }

    /** Palette tokens mapped to the MiniMessage tag they expand to. */
    private static volatile Map<String, String> tokens = tokensOf(new Palette());

    /** Tokens that stand for text rather than a colour, such as {@code {server-ip}}. */
    private static volatile Map<String, String> words = wordsOf(new Palette());

    /** Whether every line is drawn as small capitals. */
    private static volatile boolean smallText;

    /**
     * What is drawn under every line, or {@code null} for whatever the client
     * draws by itself.
     *
     * <p>{@link Shadows} owns the type that names a shadow colour: it arrived
     * with Minecraft 1.21.4, and mentioning it here would load it on a server
     * that has never heard of it.
     */
    private static volatile Shadows.Spec shadow;

    private TextEngine() {
    }

    /**
     * Turns small capitals on or off for the whole server.
     *
     * <p>Cached components were built in the other style, so the cache is
     * dropped — the same reason a palette change drops it. Called by ExyliaLib
     * when its config is loaded or reloaded; nothing else should.
     *
     * @param enabled whether letters are drawn as small capitals
     */
    public static void smallText(boolean enabled) {
        if (smallText == enabled) {
            return;
        }
        smallText = enabled;
        invalidate();
    }

    /**
     * Adds a MiniMessage tag of a plugin's own, for the whole server.
     *
     * <p>Tried after every standard tag, so a plugin cannot take
     * {@code <red>} away from the rest of the server, and only when the
     * resolver says it knows the name.
     *
     * <p>Every cached parse was built without it, so the caches are dropped
     * — the same reason a palette change drops them. Registered once at
     * enable rather than per use: nothing removes a tag, because a line
     * parsed with it may already be on somebody's screen.
     *
     * @param resolver what the tag resolves to
     */
    public static void addResolver(TagResolver resolver) {
        if (resolver == null || EXTRA.contains(resolver)) {
            return;
        }
        EXTRA.add(resolver);
        invalidate();
    }

    /** Returns whether small capitals are on. */
    public static boolean smallText() {
        return smallText;
    }

    /**
     * Sets the shadow drawn under every line, for the whole server.
     *
     * <p>Cached components carry the shadow they were built with, so the
     * caches are dropped — the same reason a palette change drops them.
     * Silently does nothing on a server whose Adventure predates shadow
     * colours; there is no shadow to set there.
     *
     * @param spec what to draw, or {@code null} to leave every line as the
     *             client draws it
     */
    public static void shadow(Shadows.Spec spec) {
        Shadows.Spec wanted = Shadows.supported() ? spec : null;
        if (java.util.Objects.equals(shadow, wanted)) {
            return;
        }
        shadow = wanted;
        invalidate();
    }

    /** What is drawn under every line, or {@code null} when the client decides. */
    public static Shadows.Spec shadow() {
        return shadow;
    }

    /**
     * The line with the server's shadow under it.
     *
     * <p>Applied where the result is built rather than where it is handed
     * out, so a cached line is shadowed once instead of on every read.
     */
    /**
     * The server's shadow under a component.
     *
     * <p>Public because anything painted after the parse — a gradient laid
     * over a name, an animation frame, a colour a player chose — has to ask
     * for it once the colour is on: an automatic shadow is a function of the
     * colour, and there is nothing to derive it from before that.
     */
    public static Component shadowed(Component component) {
        Shadows.Spec spec = shadow;
        return spec == null ? component : Shadows.apply(component, spec);
    }

    /**
     * Replaces the active palette.
     *
     * <p>Every cached component was built with the previous colours, so the
     * cache is dropped. Reloading a palette is rare; parsing is not.
     *
     * @param palette the new palette
     */
    public static void palette(Palette palette) {
        tokens = tokensOf(palette);
        words = wordsOf(palette);
        // Chest backgrounds in the resource pack are drawn in the palette (1.764.0).
        net.exylia.lib.pack.ResourcePacks.rebuildSoon();
        invalidate();
    }

    /** Returns the current token table, for diagnostics and tests. */
    public static Map<String, String> tokens() {
        return tokens;
    }

    /**
     * Parses text into a component, using the cache.
     *
     * @param text the raw text
     * @return the parsed component
     */
    public static Component parse(String text) {
        if (text.isEmpty()) {
            return Component.empty();
        }
        // The body is what is cached; the frame is drawn from the clock on top.
        TextEffects.Split effects = TextEffects.split(text);
        if (effects != null) {
            return effects.dress(parse(effects.body()));
        }

        Cache<String, Component> cache = parsed.templates;
        int flags = FormatScanner.scan(text);
        if (FormatScanner.isPlain(flags)) {
            // The common case: no formatting at all. Not worth a cache entry,
            // since building a plain component is cheaper than hashing the key.
            return shadowed(Component.text(smallText ? SmallText.apply(text) : text));
        }

        Component cached = cache.getIfPresent(text);
        if (cached != null) {
            return cached;
        }

        Component fresh = parseUncached(text, flags);
        cache.put(text, fresh);
        return fresh;
    }

    /**
     * Parses without touching the cache.
     *
     * <p>Used for text that is known to be unique, such as a line that already
     * had per-player values substituted into it. Caching those would evict the
     * entries that actually repeat.
     *
     * @param text the raw text
     * @return the parsed component
     */
    public static Component parseUncached(String text) {
        if (text.isEmpty()) {
            return Component.empty();
        }
        TextEffects.Split effects = TextEffects.split(text);
        if (effects != null) {
            return effects.dress(parseUncached(effects.body()));
        }
        int flags = FormatScanner.scan(text);
        if (FormatScanner.isPlain(flags)) {
            return shadowed(Component.text(smallText ? SmallText.apply(text) : text));
        }
        return parseUncached(text, flags);
    }

    /**
     * Parses a substituted value, using the values cache.
     *
     * @param text the value as written
     * @return the parsed component
     */
    public static Component parseValue(String text) {
        if (text.isEmpty()) {
            return Component.empty();
        }
        Cache<String, Component> cache = parsed.values;
        int flags = FormatScanner.scan(text);
        if (FormatScanner.isPlain(flags)) {
            return shadowed(Component.text(smallText ? SmallText.apply(text) : text));
        }
        Component cached = cache.getIfPresent(text);
        if (cached != null) {
            return cached;
        }
        Component fresh = parseUncached(text, flags);
        cache.put(text, fresh);
        return fresh;
    }

    /**
     * Parses a value nobody on the server wrote, honouring only its colours
     * and styles.
     *
     * <p>For whatever a placeholder answers and anything else a player can
     * influence: palette tokens, legacy codes, colours, gradients and
     * decorations work; every interactive or structural tag is left as text.
     *
     * @param text  the value as written
     * @param exact whether the letters stay as written whatever
     *              {@code small-text} says
     * @return the parsed component
     */
    public static Component parseRestricted(String text, boolean exact) {
        return restricted(text, smallText && !exact);
    }

    /** The same, in small capitals whatever {@code small-text} says: a value inside {@code <small>}. */
    public static Component parseRestrictedSmall(String text) {
        return restricted(text, true);
    }

    private static Component restricted(String text, boolean small) {
        if (text.isEmpty()) {
            return Component.empty();
        }
        Cache<String, Component> cache = parsed.values;
        int flags = FormatScanner.scan(text);
        if (FormatScanner.isPlain(flags)) {
            return shadowed(Component.text(small ? SmallText.apply(text) : text));
        }
        // Shares the values cache under a prefix no real value starts with.
        String key = (small ? '\u0001' : '\u0002') + text;
        Component cached = cache.getIfPresent(key);
        if (cached != null) {
            return cached;
        }
        // <normal> and <small> are text here, like every tag but the colours.
        Component fresh = parseUncached(text, flags, RESTRICTED, small ? SmallText::apply : prepared -> prepared);
        cache.put(key, fresh);
        return fresh;
    }

    /**
     * Parses text that must read as written, whatever the small-text setting
     * says.
     *
     * <p>For words a player typed and words that are somebody's name: the
     * small-capitals look belongs to what the server writes, not to what is
     * written through it. Everything else about the parse is the same, so a
     * colour or a legacy code still works.
     *
     * @param text the raw text
     * @return the parsed component, in the letters it was written in
     */
    public static Component parseExact(String text) {
        if (text.isEmpty()) {
            return Component.empty();
        }
        // With the transform off there is one answer, so it shares the cache
        // that everything else already fills.
        if (!smallText) {
            return parse(text);
        }
        TextEffects.Split effects = TextEffects.split(text);
        if (effects != null) {
            return effects.dress(parseExact(effects.body()));
        }
        Cache<String, Component> cache = parsed.exact;
        int flags = FormatScanner.scan(text);
        if (FormatScanner.isPlain(flags)) {
            return shadowed(Component.text(text));
        }
        Component cached = cache.getIfPresent(text);
        if (cached != null) {
            return cached;
        }
        Component fresh = parseUncached(text, flags, false);
        cache.put(text, fresh);
        return fresh;
    }

    /**
     * {@link #parseExact} for reading the words rather than drawing them: a
     * {@code <small>} in the text is dropped with the other tags instead of
     * redrawing its letters.
     */
    public static Component parseWords(String text) {
        if (!SmallText.tagged(text)) {
            return parseExact(text);
        }
        TextEffects.Split effects = TextEffects.split(text);
        String body = effects == null ? text : effects.body();
        return parseUncached(body, FormatScanner.scan(body), MINI_MESSAGE, prepared -> prepared);
    }

    private static Component parseUncached(String text, int flags) {
        return parseUncached(text, flags, smallText);
    }

    private static Component parseUncached(String text, int flags, boolean small) {
        return parseUncached(text, flags, MINI_MESSAGE, prepared -> SmallText.apply(prepared, small));
    }

    private static Component parseUncached(String text, int flags, MiniMessage parser, UnaryOperator<String> letters) {
        // Before anything expands: a palette token is left alone here, but
        // once it becomes "<#8a51c4>" it is indistinguishable from a tag the
        // author wrote, and the hex digits inside it are letters.
        // A text token is the opposite: it is words, so it expands first and
        // is drawn in small capitals like the rest of the line.
        boolean braces = FormatScanner.has(flags, FormatScanner.BRACE);
        String prepared = braces ? TokenResolver.resolve(text, words) : text;
        prepared = letters.apply(prepared);

        if (braces) {
            // After small capitals, which leave a token alone, so a glyph
            // standing in for a sprite is drawn as written.
            prepared = Icons.expand(prepared);
            prepared = TokenResolver.resolve(prepared, tokens);
            // Expanding a token introduces '<', which the next stage must see.
            flags |= FormatScanner.ANGLE;
        }

        prepared = LegacyTranslator.toMiniMessage(prepared, flags);
        prepared = Icons.withoutRawSprites(prepared);

        try {
            return shadowed(shallow(parser.deserialize(prepared)));
        } catch (RuntimeException exception) {
            // A malformed tag must not cost the caller its message. Showing the
            // raw text is far more useful than an exception in the log.
            return shadowed(Component.text(text));
        }
    }

    /** Deeper than this, a parsed line is flattened before it is handed out. */
    static final int MAX_DEPTH = 32;

    /**
     * The same line, with its nesting kept shallow.
     *
     * <p>MiniMessage nests every colour tag inside the one before it, since
     * nothing closes them, so a long panel with a colour per word comes out
     * hundreds of levels deep. The client reads chat as NBT and drops the
     * connection past 512 levels ("Failed to decode packet system_chat"),
     * which a busy {@code /exylialib} panel crossed. Each piece keeps the
     * style it inherited, so the line looks identical one level down.
     */
    static Component shallow(Component component) {
        if (depth(component, 0) <= MAX_DEPTH) {
            return component;
        }
        List<Component> pieces = new ArrayList<>();
        flatten(component, Style.empty(), pieces);
        return Component.text().append(pieces).build();
    }

    private static int depth(Component component, int above) {
        int deepest = above + 1;
        if (deepest > MAX_DEPTH) {
            return deepest;
        }
        for (Component child : component.children()) {
            deepest = Math.max(deepest, depth(child, above + 1));
        }
        return deepest;
    }

    private static void flatten(Component component, Style inherited, List<Component> pieces) {
        Style style = component.style().merge(inherited, Style.Merge.Strategy.IF_ABSENT_ON_TARGET);
        if (!(component instanceof TextComponent text) || !text.content().isEmpty()) {
            pieces.add(component.children(List.of()).style(style));
        }
        for (Component child : component.children()) {
            flatten(child, style, pieces);
        }
    }

    private static Map<String, String> wordsOf(Palette palette) {
        return Map.of("server-ip", palette.serverIp().trim());
    }

    private static Map<String, String> tokensOf(Palette palette) {
        Map<String, String> result = new HashMap<>(32);
        put(result, "primary", palette.primary());
        put(result, "secondary", palette.secondary());
        put(result, "secondary_light", palette.secondaryLight());
        put(result, "letters", palette.letters());
        put(result, "letters_black", palette.lettersBlack());
        put(result, "error", palette.error());
        put(result, "error_light", palette.errorLight());
        put(result, "success", palette.success());
        put(result, "success_light", palette.successLight());
        put(result, "warning", palette.warning());
        put(result, "warning_light", palette.warningLight());
        put(result, "info", palette.info());
        put(result, "info_light", palette.infoLight());
        put(result, "accent", palette.accent());
        put(result, "neutral", palette.neutral());
        put(result, "highlight", palette.highlight());
        put(result, "muted", palette.muted());
        return Map.copyOf(result);
    }

    /**
     * Registers a token under both its canonical name and a camelCase alias, so
     * {@code {secondary_light}} and {@code {secondaryLight}} both work.
     */
    private static void put(Map<String, String> target, String name, String hex) {
        String tag = "<" + normaliseHex(hex) + ">";
        target.put(name, tag);
        int underscore = name.indexOf('_');
        if (underscore > 0) {
            StringBuilder camel = new StringBuilder(name.length());
            boolean upper = false;
            for (int i = 0; i < name.length(); i++) {
                char character = name.charAt(i);
                if (character == '_') {
                    upper = true;
                } else {
                    camel.append(upper ? Character.toUpperCase(character) : character);
                    upper = false;
                }
            }
            target.put(camel.toString(), tag);
        }
    }

    /**
     * Accepts the ways people write a colour, so a palette edited by hand still
     * works: {@code #8a51c4}, {@code 8a51c4}, or a named colour.
     */
    private static String normaliseHex(String value) {
        String trimmed = value.trim();
        if (trimmed.startsWith("<") && trimmed.endsWith(">")) {
            trimmed = trimmed.substring(1, trimmed.length() - 1);
        }
        if (trimmed.startsWith("#")) {
            return trimmed.toLowerCase(Locale.ROOT);
        }
        if (trimmed.length() == 6 && isHex(trimmed)) {
            return "#" + trimmed.toLowerCase(Locale.ROOT);
        }
        // A named colour such as "red", left for MiniMessage to resolve.
        return trimmed.toLowerCase(Locale.ROOT);
    }

    private static boolean isHex(String candidate) {
        for (int i = 0; i < candidate.length(); i++) {
            char character = candidate.charAt(i);
            boolean valid = (character >= '0' && character <= '9')
                    || (character >= 'a' && character <= 'f')
                    || (character >= 'A' && character <= 'F');
            if (!valid) {
                return false;
            }
        }
        return true;
    }

    /** Empties the cache. Used when the palette changes and by tests. */
    public static void invalidate() {
        parsed = new Parsed();
        // Last: whoever reads the new number has to find the caches empty.
        generation++;
    }

    /**
     * Bumped whenever what a string parses into can change: a palette, the
     * small-text toggle, a cache drop.
     */
    private static volatile int generation;

    /**
     * Returns a number that changes whenever parsed text would.
     *
     * <p>For anyone holding a built component: equal generation, still
     * current; different, build again.
     */
    public static int generation() {
        return generation;
    }

    /** Returns how many parses are currently cached, for diagnostics. */
    public static long cacheSize() {
        Cache<String, Component> cache = parsed.templates;
        cache.cleanUp();
        return cache.estimatedSize();
    }

    /**
     * The tags plugins added, as one resolver.
     *
     * <p>Asks each in turn and hands the arguments back untouched when one
     * looks at them and declines, so a second resolver of the same name reads
     * the same arguments the first did.
     */
    private static final class ExtraTags implements TagResolver {

        @Override
        public Tag resolve(String name, ArgumentQueue arguments, Context context) throws ParsingException {
            for (TagResolver resolver : EXTRA) {
                if (!resolver.has(name)) {
                    continue;
                }
                Tag tag = resolver.resolve(name, arguments, context);
                if (tag != null) {
                    return tag;
                }
                arguments.reset();
            }
            return null;
        }

        @Override
        public boolean has(String name) {
            for (TagResolver resolver : EXTRA) {
                if (resolver.has(name)) {
                    return true;
                }
            }
            return false;
        }
    }
}
