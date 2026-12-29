package net.exylia.lib.text;

import net.exylia.lib.placeholder.Request;
import net.exylia.lib.placeholder.Template;
import net.exylia.lib.placeholder.internal.CompiledTemplate;
import net.exylia.lib.placeholder.internal.Loggers;
import net.exylia.lib.placeholder.internal.TemplateCache;
import net.exylia.lib.placeholder.internal.ValueRenderer;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.exylia.lib.text.internal.EffectTag;
import net.exylia.lib.text.internal.EffectTagPlayer;
import net.exylia.lib.text.internal.Paint;
import net.exylia.lib.text.internal.SmallText;
import net.exylia.lib.text.internal.TextEffects;
import net.exylia.lib.text.internal.TextEngine;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.TranslatableComponent;
import net.kyori.adventure.text.TranslationArgument;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.renderer.ComponentRenderer;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Turns text into Adventure components, understanding every notation Exylia
 * uses.
 *
 * <p>This is the single door every player-facing string goes through: chat,
 * titles, action bars, item names, lore, scoreboards.
 *
 * <h2>Notations</h2>
 * All three work, mixed freely in one string:
 * <pre>{@code
 * Text.of("{primary}&lWELCOME &8[{success}online&8]");
 * Text.of("<gradient:#8a51c4:#ff6b9d>Exylia</gradient>");
 * Text.of("&#ff9500Careful");
 * }</pre>
 *
 * <table border="1">
 *   <caption>Supported notations</caption>
 *   <tr><th>Form</th><th>Example</th></tr>
 *   <tr><td>Palette token</td><td>{@code {primary}}, {@code {error}}</td></tr>
 *   <tr><td>Legacy code</td><td>{@code &a}, {@code &l}</td></tr>
 *   <tr><td>Legacy hex</td><td>{@code &#8a51c4}, {@code &x&8&a&5&1&c&4}</td></tr>
 *   <tr><td>MiniMessage</td><td>{@code <bold>}, {@code <gradient:...>}</td></tr>
 * </table>
 *
 * <h2>Performance</h2>
 * Text with no formatting characters skips the parser entirely, and everything
 * else is parsed once and cached, so re-sending the same line every tick costs a
 * cache lookup rather than a parse. That is what makes this safe to call from a
 * scoreboard or action bar loop.
 *
 * <p>When a line contains values that differ per player, use
 * {@link #with(String, Object)} so the shared part still benefits from the
 * cache:
 *
 * <pre>{@code
 * Text.of("{letters}Coins: {highlight}%coins%")
 *     .with("%coins%", player.getCoins())
 *     .send(player);
 * }</pre>
 *
 * <h2>Thread safety</h2>
 * Building text is safe from any thread. Sending it must happen on the thread
 * that owns the receiver, which is what
 * {@link net.exylia.lib.task.TaskScheduler#runAtEntity} is for.
 *
 * @since 1.2.0
 */
public final class Text {

    /** The one placeholder the text module resolves itself, since it owns prefixes. */
    private static final String PREFIX_TOKEN = "%prefix%";

    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();
    private static final LegacyComponentSerializer SECTION = LegacyComponentSerializer.legacySection();
    private static final LegacyComponentSerializer SECTION_RGB = LegacyComponentSerializer.builder()
            .character(LegacyComponentSerializer.SECTION_CHAR).hexColors()
            .useUnusualXRepeatedCharacterHexFormat().build();

    private final String raw;

    /**
     * A value to substitute: the exact text it replaces and how it is inserted.
     *
     * @param formatted whether the value is parsed rather than inserted as it stands
     * @param verbatim  whether that parse leaves the letters alone; see {@link #withVerbatim}
     */
    private record Substitution(String key, String value, boolean formatted, boolean verbatim,
                                boolean restricted) {

        Substitution(String key, String value, boolean formatted, boolean verbatim) {
            this(key, value, formatted, verbatim, false);
        }

        // Written out: a live bar compares its values once per redraw, and the
        // generated forms went through method-handle chains the profile caught
        // uninlined under every one of those comparisons.
        @Override
        public boolean equals(Object other) {
            return this == other || other instanceof Substitution that
                    && formatted == that.formatted && verbatim == that.verbatim
                    && restricted == that.restricted && key.equals(that.key) && value.equals(that.value);
        }

        @Override
        public int hashCode() {
            return (key.hashCode() * 31 + value.hashCode()) * 8
                    + (restricted ? 4 : 0) + (formatted ? 2 : 0) + (verbatim ? 1 : 0);
        }
    }

    private final List<Substitution> substitutions;

    /** Who the placeholders are resolved for, or {@code null} to leave them alone. */
    private final Player viewer;

    /** The plugin this text belongs to, so {@code %prefix%} knows whose to use. */
    private final Plugin owner;

    private Text(String raw, List<Substitution> substitutions, Player viewer, Plugin owner) {
        this(raw, substitutions, viewer, owner, false, false);
    }

    private Text(String raw, List<Substitution> substitutions, Player viewer, Plugin owner,
                 boolean resolveFormatted) {
        this(raw, substitutions, viewer, owner, resolveFormatted, false);
    }

    /**
     * Prepares a piece of text.
     *
     * <p>Nothing is parsed until the text is used, so building one is free.
     *
     * @param text the raw text, in any supported notation
     * @return the prepared text
     */
    public static @NotNull Text of(@NotNull String text) {
        return new Text(text, List.of(), null, null);
    }

    /**
     * Prepares a message belonging to a plugin, so {@code %prefix%} resolves to
     * that plugin's prefix.
     *
     * <p>For the ordinary case of a message read from a plugin's own messages
     * file:
     *
     * <pre>{@code
     * Prefixes.set(this, messages.prefix());
     * Text.from(this, messages.warmup().ready()).send(player);
     * }</pre>
     *
     * <p>{@link #of} leaves {@code %prefix%} untouched, because text that does
     * not say which plugin it came from has no prefix to use.
     *
     * @param plugin the plugin the message belongs to
     * @param text   the raw text, in any supported notation
     * @return the prepared text
     */
    public static @NotNull Text from(@NotNull Plugin plugin, @NotNull String text) {
        return new Text(text, List.of(), null, plugin);
    }

    /**
     * Builds a component directly, for when there is nothing to substitute.
     *
     * <p>The shortest path from a string to a component, and the one to use on
     * hot paths.
     *
     * @param text the raw text
     * @return the parsed component
     */
    public static @NotNull Component component(@NotNull String text) {
        return TextEngine.parse(text);
    }

    /**
     * Parses text in the letters it was written in, whatever
     * {@code small-text} says.
     *
     * <p>The small-capitals look belongs to what the server writes — menus,
     * messages, scoreboards — not to what is written through it. A chat
     * message a player typed, the name of a player, a tag somebody wrote for
     * themselves: those are somebody else's words, and turning WELCOME into
     * \u1D21\u1D07\u029F\u1D04\u1D0F\u1D0D\u1D07 is the server's own accent, not theirs.
     *
     * <p>Colours, legacy codes and palette tokens work exactly as they do in
     * {@link #component(String)}; only the letters are left alone.
     *
     * @param text the raw text
     * @return the parsed component, as written
     */
    public static @NotNull Component verbatim(@NotNull String text) {
        return TextEngine.parseExact(text);
    }

    /**
     * Parses text somebody wrote with only its colours honoured, in the letters
     * it was written in.
     *
     * <p>The parse {@link #withColored} gives a value, as a component of its
     * own: palette tokens, legacy codes, colours, gradients and decorations
     * work; click, hover, insertion, fonts, translations, selectors, NBT, heads
     * and line breaks stay text. For checking what a player's styled name reads
     * as before it is stored, and for drawing it where no template is involved.
     *
     * @param text what was written
     * @return the parsed component
     * @since 1.399.0
     */
    public static @NotNull Component colored(@NotNull String text) {
        return TextEngine.parseRestricted(text, true);
    }

    /**
     * Serializes a component to section-sign legacy text that keeps full RGB.
     *
     * <p>{@link #legacy()} rounds every hex colour to the nearest of the
     * sixteen named ones. This writes hex as {@code \u00a7x\u00a7r\u00a7r\u00a7g\u00a7g\u00a7b\u00a7b},
     * the form Bukkit, TAB and scoreboard plugins read, so a gradient handed
     * to PlaceholderAPI arrives as a gradient. Click and hover are lost, as in
     * any legacy string.
     *
     * @param component what to serialize
     * @return the legacy string
     * @since 1.399.0
     */
    public static @NotNull String legacyRgb(@NotNull Component component) {
        return SECTION_RGB.serialize(component);
    }

    /**
     * Adds a MiniMessage tag of this plugin's own, for the whole server.
     *
     * <p>For what a component can be and a string cannot say: a head drawn
     * from a skin nobody wears, or anything else a plugin builds that no
     * standard tag writes down. A menu's lore and a placeholder are strings
     * that get parsed again, so a component that cannot be written into one
     * arrives somewhere as nothing; a tag of the plugin's own is how it
     * survives the trip.
     *
     * <pre>{@code
     * Text.tag(TagResolver.resolver("myplugin_head",
     *         (args, ctx) -> Tag.selfClosingInserting(head(args.popOr("a skin").value()))));
     * }</pre>
     *
     * <p>Registered once, while the plugin enables. Standard tags are tried
     * first, so nothing here can take {@code <red>} away from the rest of the
     * server, and nothing removes a tag afterwards: a line parsed with it may
     * already be on somebody's screen.
     *
     * @param resolver what the tag resolves to
     * @since 1.115.0
     */
    public static void tag(@NotNull TagResolver resolver) {
        TextEngine.addResolver(resolver);
    }

    /**
     * Puts the server's configured shadow under a component somebody else
     * built.
     *
     * <p>Everything parsed here is shadowed already. This is for what is
     * painted <em>after</em> the parse — a gradient laid over a name, an
     * animation frame, a colour a player picked — where an automatic shadow
     * has nothing to derive itself from until the colour is on.
     *
     * <p>A part that already carries a shadow keeps it, so calling this twice
     * costs a walk and changes nothing.
     *
     * @param component the finished component
     * @return the same component, shadowed
     */
    public static @NotNull Component shadowed(@NotNull Component component) {
        return TextEngine.shadowed(component);
    }

    /**
     * Builds a component from template text with resolved placeholders in it.
     *
     * <p>For the renderers that parse the template once and substitute per
     * player — scoreboards and holograms — so the parse stays a cache hit while
     * the values change every tick.
     *
     * <p>Each placeholder is stood in for by a single private-use character
     * before the text is parsed, the same way {@link #build()} does it, and for
     * the same reason: a placeholder written inside a gradient, or one that
     * carries a colour of its own such as
     * {@code %changeoutput_..._ifmatch:{error}Missing%}, comes back out of the
     * parser as several components, and matching the whole token against the
     * parsed tree then matches nothing — which left the placeholder on the
     * screen exactly as written.
     *
     * @param raw   the template text, before resolution
     * @param pairs alternating placeholder as written and its resolved value,
     *              as {@code Placeholders.resolvePairs} returns them
     * @return the parsed text with the values in place
     */
    public static @NotNull Component component(@NotNull String raw, @NotNull List<String> pairs) {
        if (pairs.isEmpty()) {
            return TextEngine.parse(raw);
        }
        // Moved after the values are in, so a flow runs across them too.
        TextEffects.Split effects = TextEffects.split(raw);
        String source = effects == null ? raw : effects.body();
        // What a placeholder answered: a nickname or a clan tag a player chose
        // may be in it, so only its colours are honoured.
        List<Marked> values = new ArrayList<>(pairs.size() / 2);
        for (int i = 0; i < pairs.size(); i += 2) {
            String placeholder = pairs.get(i);
            if (!source.contains(placeholder)) {
                continue;
            }
            source = inlineInTags(source, placeholder, pairs.get(i + 1));
            if (!source.contains(placeholder)) {
                continue;
            }
            String marker = String.valueOf((char) (MARKER_BASE + values.size()));
            source = source.replace(placeholder, marker);
            values.add(new Marked(marker, pairs.get(i + 1), true, false, true, false, false));
        }
        source = byLetters(source, TextEngine.smallText(), values);
        String labelled = values.isEmpty() ? source : Paint.mark(source, MARKER_BASE, MARKER_LAST);
        boolean painted = labelled != source;
        Component component = TextEngine.parse(labelled);
        Component[] replacements = new Component[values.size()];
        for (int i = 0; i < values.size(); i++) {
            replacements[i] = values.get(i).drawn();
        }
        Component substituted = substituteMarkers(component, replacements);
        Component result = painted ? Paint.apply(substituted) : substituted;
        return effects == null ? result : effects.dress(result);
    }

    /**
     * Substitutes a value into the text.
     *
     * <p>Substitution happens <em>after</em> parsing, on the component tree, so
     * the surrounding text still hits the parse cache no matter how often the
     * value changes. That is the difference between a scoreboard costing a cache
     * lookup per tick and costing a full parse per tick.
     *
     * <p>Because the value is inserted as literal text, it cannot inject
     * formatting: a player who names themselves {@code &cX} shows up as
     * {@code &cX}, not as red text.
     *
     * @param placeholder the exact text to replace, such as {@code %coins%}
     * @param value       the value to insert; {@code null} becomes an empty string
     * @return a new prepared text; the original is unchanged
     */
    public @NotNull Text with(@NotNull String placeholder, Object value) {
        int last = placeholder.length() - 1;
        if (last >= 2 && placeholder.charAt(0) == '%' && placeholder.charAt(last) == '%') {
            // A count: %name:key|keys% in the line becomes the word for it (since 1.473.0).
            String words = Plurals.wordsFor(raw, placeholder.substring(1, last), value);
            if (!words.equals(raw)) {
                return new Text(words, substitutions, viewer, owner, resolveFormatted, verbatim)
                        .substitute(placeholder, value, false);
            }
        }
        return substitute(placeholder, value, false);
    }

    /**
     * Substitutes a value that carries its own formatting.
     *
     * <p>For values that come from a config and say what they look like, such
     * as a class's display name written as {@code <#c8c8c8><bold>ARCHER</bold>}.
     * The value goes through the same parser as the message itself, so its
     * colours and styles are honoured — which {@link #with} deliberately
     * refuses, because a value typed by a player is data, not formatting.
     *
     * @param placeholder the exact text to replace, such as {@code %class%}
     * @param value       the value to parse and insert
     * @return a new prepared text; the original is unchanged
     */
    public @NotNull Text withFormatted(@NotNull String placeholder, Object value) {
        return substitute(placeholder, value, true);
    }

    /**
     * Substitutes a value that carries its own formatting and its own letters.
     *
     * <p>{@link #withFormatted} for a value that is somebody's words rather
     * than the server's: a chat line drawn into a menu's lore, a tag a player
     * wrote. The value's colours are honoured, and the small-capitals look is
     * not applied to it — while the text around it, which the server did
     * write, keeps whatever {@code small-text} says.
     *
     * @param placeholder the exact text to replace, such as {@code %sample%}
     * @param value       the value to parse and insert, as written
     * @return a new prepared text; the original is unchanged
     */
    public @NotNull Text withVerbatim(@NotNull String placeholder, Object value) {
        return substitute(placeholder, value, true, true);
    }

    /**
     * Substitutes a value whose colours are honoured and nothing else.
     *
     * <p>For a value a player had a hand in that is still meant to be
     * coloured: a clan tag, a nickname, a prefix. Palette tokens, legacy
     * codes, colours, gradients and decorations work; click, hover, insertion,
     * fonts, translations, selectors, NBT, heads and line breaks stay text, so
     * the value cannot turn into a button somebody else presses.
     *
     * @param placeholder the exact text to replace, such as {@code %tag%}
     * @param value       the value to parse and insert
     * @return a new prepared text; the original is unchanged
     * @since 1.236.0
     */
    public @NotNull Text withColored(@NotNull String placeholder, Object value) {
        List<Substitution> updated = new ArrayList<>(substitutions.size() + 1);
        updated.addAll(substitutions);
        updated.add(new Substitution(placeholder, value == null ? "" : String.valueOf(value), true, false, true));
        return new Text(raw, updated, viewer, owner, resolveFormatted, verbatim);
    }

    /**
     * Turns text somebody typed into text that reads exactly as typed wherever
     * the library parses it.
     *
     * <p>For a value that has to travel as a string into something that will
     * be parsed: a line written into a config, a message handed to another
     * plugin. Tags, legacy codes and palette tokens in it are neutralised, so
     * {@code <click:run_command:/op me>} reaches the screen as those
     * characters. When the value can be inserted as a component instead,
     * {@link #with} or {@code Component.text} need no escaping at all.
     *
     * @param typed what the player typed; {@code null} becomes an empty string
     * @return the same text, safe to parse
     * @since 1.236.0
     */
    public static @NotNull String escape(@Nullable String typed) {
        if (typed == null || typed.isEmpty()) {
            return "";
        }
        // Nothing that starts formatting: the parser never runs on it, and a
        // backslash escaped here would then reach the screen doubled.
        if (typed.indexOf('<') < 0 && typed.indexOf('&') < 0 && typed.indexOf('{') < 0
                && typed.indexOf('\u00a7') < 0) {
            return typed;
        }
        StringBuilder out = new StringBuilder(typed.length() + 16);
        for (int i = 0; i < typed.length(); i++) {
            char character = typed.charAt(i);
            switch (character) {
                // MiniMessage's own escape.
                case '\\', '<' -> out.append('\\').append(character);
                // A legacy code or a palette token only exists when the next
                // character follows directly; an empty tag in between breaks it.
                case '&', '{' -> out.append(character).append("<b></b>");
                // Nothing a player types legitimately, and the parser refuses it.
                case '\u00a7' -> { }
                default -> out.append(character);
            }
        }
        return out.toString();
    }

    /**
     * Makes a value nobody on the server wrote safe to splice into text that
     * will be parsed, keeping its colours.
     *
     * <p>Where {@link #escape} turns everything into plain characters, this
     * keeps what {@link #colored} honours (palette tokens, legacy codes,
     * colours, gradients, decorations) and leaves every other tag (newline,
     * click, hover, font, insertion...) as text; line breaks become spaces.
     * For values spliced into a string another API parses whole, such as a
     * tab list line: a player's clan named {@code <newline><red>[OWNER]}
     * reads as written instead of adding a line.
     *
     * @param value what a placeholder answered; {@code null} becomes empty
     * @return MiniMessage text that draws only the value's colours and letters
     * @since 1.785.0
     */
    public static @NotNull String safe(@Nullable String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        String flat = value.indexOf('\n') < 0 && value.indexOf('\r') < 0 ? value
                : value.replace('\r', ' ').replace('\n', ' ');
        if (flat.indexOf('<') < 0 && flat.indexOf('&') < 0 && flat.indexOf('{') < 0
                && flat.indexOf('\u00a7') < 0 && flat.indexOf('\\') < 0) {
            return flat;
        }
        Component parsed = TextEngine.parseRestricted(flat, true);
        try {
            return SAFE_WRITER.serialize(parsed);
        } catch (RuntimeException unwritable) {
            return escape(PLAIN.serialize(parsed));
        }
    }

    private static final net.kyori.adventure.text.minimessage.MiniMessage SAFE_WRITER =
            net.kyori.adventure.text.minimessage.MiniMessage.miniMessage();

    /**
     * Removes every piece of formatting from text somebody typed, for good.
     *
     * <p>{@link #plain()} is one parse: {@code \<click:...>} is an escaped tag,
     * and one parse turns it into a live {@code <click:...>} for whoever
     * parses the result next. This parses until nothing changes any more, so
     * what it returns reads the same parsed or not. For a name, a description
     * or a message to be stored without its formatting.
     *
     * @param typed what the player typed; {@code null} becomes an empty string
     * @return the text with no formatting left in it
     * @since 1.236.0
     */
    public static @NotNull String strip(@Nullable String typed) {
        if (typed == null || typed.isEmpty()) {
            return "";
        }
        String current = typed;
        for (int pass = 0; pass < 8; pass++) {
            String next = PLAIN.serialize(TextEngine.parseWords(current));
            if (next.equals(current)) {
                return current;
            }
            current = next;
        }
        // Still turning into something else: escapes nested on purpose.
        return current.replaceAll("[<>&{}\\\\\u00a7]", "");
    }

    /**
     * Substitutes a whole map of values in one go.
     *
     * <p>The same as calling {@link #with}, {@link #withFormatted} or
     * {@link #withVerbatim} once per entry, without the list copy each of those
     * makes: a menu row carries the whole screen's context, so chaining them was
     * quadratic in the number of values, per line, per slot, per redraw.
     *
     * <p>Keys are bare names; each becomes {@code %name%}. A key named in
     * {@code formatted} is parsed rather than inserted as text, and one also
     * named in {@code verbatim} keeps its own letters as written.
     *
     * @param values    the values, by bare name
     * @param formatted which of them carry their own formatting
     * @param verbatim  which of the formatted ones are somebody's own words
     * @return a new prepared text; the original is unchanged
     */
    public @NotNull Text withAll(@NotNull Map<String, String> values, @NotNull Set<String> formatted,
                                 @NotNull Set<String> verbatim) {
        if (values.isEmpty()) {
            return this;
        }
        // A menu row carries the whole screen's context, twenty values or so, and
        // each lore line names one or two of them: building a substitution for
        // every one, per line, per slot, per redraw, was the largest share of what
        // a redrawn menu allocated. Only what the line names can be substituted,
        // unless something other than the line can bring a name in: the owner's
        // prefix, or a value written into a tag that itself holds one.
        boolean every = owner != null || anyHoldsPercent(values);
        List<Substitution> updated = null;
        for (Map.Entry<String, String> entry : values.entrySet()) {
            if (!every && !names(raw, entry.getKey())) continue;
            if (updated == null) {
                updated = new ArrayList<>(substitutions.size() + Math.min(values.size(), 8));
                updated.addAll(substitutions);
            }
            boolean parsed = formatted.contains(entry.getKey());
            updated.add(new Substitution('%' + entry.getKey() + '%',
                    entry.getValue() == null ? "" : entry.getValue(),
                    parsed, parsed && verbatim.contains(entry.getKey())));
        }
        // The words a count picks, %keys:key|keys%: only a name some value holds, so a line without one is
        // read once and never copied.
        String text = raw;
        for (int colon = text.indexOf(':'); colon > 0; colon = text.indexOf(':', colon + 1)) {
            int open = text.lastIndexOf('%', colon - 1);
            String value = open < 0 ? null : values.get(text.substring(open + 1, colon));
            if (value == null) continue;
            String words = Plurals.wordsFor(text, text.substring(open + 1, colon), value);
            if (!words.equals(text)) {
                text = words;
                colon = open;
            }
        }
        if (updated == null) {
            // Nothing named here: the same text, unless a count changed its words.
            return text.equals(raw) ? this : new Text(text, substitutions, viewer, owner, resolveFormatted, this.verbatim);
        }
        return new Text(text, updated, viewer, owner, resolveFormatted, this.verbatim);
    }

    /** Whether {@code text} holds {@code %name%}, without building the token. */
    private static boolean names(String text, String name) {
        int length = name.length();
        for (int at = text.indexOf(name); at >= 0; at = text.indexOf(name, at + 1)) {
            if (at > 0 && text.charAt(at - 1) == '%' && at + length < text.length()
                    && text.charAt(at + length) == '%') {
                return true;
            }
        }
        return false;
    }

    private static boolean anyHoldsPercent(Map<String, String> values) {
        for (String value : values.values()) {
            if (value != null && value.indexOf('%') >= 0) return true;
        }
        return false;
    }

    private Text substitute(String placeholder, Object value, boolean formatted) {
        return substitute(placeholder, value, formatted, false);
    }

    private Text substitute(String placeholder, Object value, boolean formatted, boolean verbatimValue) {
        List<Substitution> updated = new ArrayList<>(substitutions.size() + 1);
        updated.addAll(substitutions);
        updated.add(new Substitution(placeholder, value == null ? "" : String.valueOf(value), formatted, verbatimValue));
        return new Text(raw, updated, viewer, owner, resolveFormatted, verbatim);
    }

    /**
     * Resolves registered placeholders in this text for a player.
     *
     * <p>Placeholders are filled in <em>after</em> parsing, on the component
     * tree, for the same reason {@link #with} works that way: the text itself is
     * identical for everybody, so it is parsed once and shared, and only the
     * values differ per player. Resolving them into the string first would
     * produce a different string per player and miss the parse cache entirely.
     *
     * <pre>{@code
     * Text.of("{letters}Coins: {highlight}%eco_balance:comma%").forPlayer(player).send(player);
     * }</pre>
     *
     * <p>Values are inserted as literal text, so a placeholder cannot inject
     * colour codes into a message.
     *
     * @param player who to resolve for; {@code null} leaves placeholders alone
     * @return a new prepared text; the original is unchanged
     */
    public @NotNull Text forPlayer(Player player) {
        return new Text(raw, substitutions, player, owner, resolveFormatted, verbatim);
    }

    /**
     * Resolves registered placeholders for a player, honouring formatting in
     * the values they return.
     *
     * <p>For placeholders that answer with a display name from a config — a
     * class shown as {@code <#c8c8c8><bold>ARCHER</bold>} — where inserting the
     * answer as literal text would print the raw tags to chat. Values typed by
     * players should come back through a resolver that strips formatting, not
     * through this.
     *
     * @param player who to resolve for
     * @return a new prepared text; the original is unchanged
     */
    public @NotNull Text forPlayerFormatted(Player player) {
        return new Text(raw, substitutions, player, owner, true, verbatim);
    }

    /** Whether resolved placeholder values are parsed for formatting. */
    private final boolean resolveFormatted;

    /** Whether the letters reach the screen as written; see {@link #verbatim()}. */
    private final boolean verbatim;

    private Text(String raw, List<Substitution> substitutions, Player viewer, Plugin owner,
                 boolean resolveFormatted, boolean verbatim) {
        this.raw = raw;
        this.substitutions = substitutions;
        this.viewer = viewer;
        this.owner = owner;
        this.resolveFormatted = resolveFormatted;
        this.verbatim = verbatim;
    }

    /**
     * Draws this text in the letters it was written in, whatever
     * {@code small-text} says.
     *
     * <p>For lines that are somebody's words rather than the server's: a chat
     * message and everything wrapped around it, a name, a tag a player wrote.
     * The small-capitals look is an accent the server speaks in, and a
     * message is not the server speaking. See {@link #verbatim(String)} for
     * text with nothing to substitute.
     *
     * @return a new prepared text; the original is unchanged
     */
    public @NotNull Text verbatim() {
        return new Text(raw, substitutions, viewer, owner, resolveFormatted, true);
    }

    /**
     * Builds the component.
     *
     * @return the parsed component, with every substitution applied
     */
    public @NotNull Component build() {
        // The tag is an instruction, not text: it never reaches the screen,
        // a log, or an item name.
        EffectTag.Parsed parsed = EffectTag.parse(raw);

        // Before parsing and before centring: the prefix carries its own colours
        // and its width counts towards a centred line.
        TextEffects.Split effects = TextEffects.split(parsed.message());
        String source = applyPrefix(effects == null ? parsed.message() : effects.body());

        // Every value is stood in for by a single private-use character before
        // the text is parsed. A gradient colours one character at a time, so
        // "%streak%" written inside one comes back as eight components and
        // matchLiteral on the whole token matches nothing — which is how a
        // streak announcement reached players with the token still in it. A
        // one-character marker is always a component of its own, whatever the
        // formatting around it. The marker does not carry the value, so the
        // parse still caches per template rather than per player.
        List<Marked> marked = new ArrayList<>();
        for (Substitution substitution : allValues()) {
            if (!source.contains(substitution.key())) {
                continue;
            }
            source = inlineInTags(source, substitution.key(), substitution.value());
            if (!source.contains(substitution.key())) {
                continue;
            }
            String marker = String.valueOf((char) (MARKER_BASE + marked.size()));
            source = source.replace(substitution.key(), marker);
            marked.add(new Marked(marker, substitution.value(), substitution.formatted(),
                    verbatim || substitution.verbatim(), substitution.restricted(),
                    substitution.verbatim(), false));
        }
        source = byLetters(source, TextEngine.smallText() && !verbatim, marked);

        // Centring is measured on what the player will read, not on the
        // template: "%players%/%max%" is nine pixels per token wide and "0/32"
        // is not, so padding a line that still carries its placeholders leaves
        // it visibly off-centre once the values are in. Each marker is worth
        // the width of the value standing behind it, and a literal value is
        // measured as written because it is inserted as a component and never
        // passes through the small-capitals transform.
        if (parsed.centered()) {
            source = centreLines(source, marked);
        }

        // A gradient over a value has to run across the value's letters, which
        // only exist after the substitution: it is labelled now, painted then.
        String labelled = marked.isEmpty() ? source : Paint.mark(source, MARKER_BASE, MARKER_LAST);
        boolean painted = labelled != source;
        source = labelled;

        Component component = verbatim ? TextEngine.parseExact(source) : TextEngine.parse(source);

        // What has to be substituted into a click's command as well as into the
        // text: replaceText only walks what is read, and a run_command is not.
        boolean clickable = source.contains("click:");
        Map<String, String> commands = clickable ? new java.util.LinkedHashMap<>() : Map.of();

        Component[] replacements = new Component[marked.size()];
        for (int i = 0; i < marked.size(); i++) {
            Marked value = marked.get(i);
            replacements[i] = value.drawn();
            if (clickable) {
                // A command runs the words, never the formatting around them:
                // a styled clan name in /clan join is the name.
                commands.put(value.marker(), value.formatted()
                        ? PLAIN.serialize(TextEngine.parseWords(value.value())) : value.value());
            }
        }
        component = substituteMarkers(component, replacements);
        if (painted) {
            component = Paint.apply(component);
        }
        if (effects != null) {
            component = effects.dress(component);
        }
        return commands.isEmpty() ? component : fillClicks(component, commands);
    }

    /**
     * Gives a formatted value of its own to each marker that {@code <normal>}
     * or {@code <small>} draws differently from the rest of the line: a value
     * is parsed apart from the text, so it does not see the tag around it.
     *
     * <p>A literal value is drawn as given in any of them, and so is one asked
     * for as somebody's own words.
     *
     * @param source the text, values already stood in for by markers
     * @param small  how the line draws letters outside those tags
     * @param marked the values; the ones drawn differently are added
     * @return the text, with those markers swapped for the added ones
     */
    private static String byLetters(String source, boolean small, List<Marked> marked) {
        boolean[] letters = marked.isEmpty() ? null : SmallText.letters(source, small);
        if (letters == null) {
            return source;
        }
        StringBuilder result = new StringBuilder(source);
        int written = marked.size();
        int[] added = new int[written];
        for (int at = 0; at < letters.length; at++) {
            int index = source.charAt(at) - MARKER_BASE;
            if (index < 0 || index >= written || letters[at] == small) {
                continue;
            }
            Marked value = marked.get(index);
            if (!value.formatted() || value.own()) {
                continue;
            }
            if (added[index] == 0) {
                if (MARKER_BASE + marked.size() > MARKER_LAST) {
                    break;
                }
                added[index] = marked.size();
                marked.add(value.as(String.valueOf((char) (MARKER_BASE + marked.size())), letters[at]));
            }
            result.setCharAt(at, (char) (MARKER_BASE + added[index]));
        }
        return result.toString();
    }

    /**
     * Writes a value straight into the tags that carry it, such as
     * {@code <head:%player_name%>}.
     *
     * <p>A marker is a character of text, so a tag argument holding one is a
     * different argument: the head of a player named {@code \uE000}, which the
     * parser refuses and prints as written. A value inside a tag is part of the
     * instruction, so it goes in before the parse. Angle brackets are dropped
     * from it, so a value cannot close the tag or open another. Click and hover
     * tags keep their markers: their values are put in after the parse, where a
     * command or a tooltip cannot be broken by them.
     *
     * @param source the text, before parsing
     * @param key    the placeholder as written
     * @param value  what it resolved to
     * @return the text with the value inside every tag that held the key
     */
    static String inlineInTags(String source, String key, String value) {
        int open = source.indexOf('<');
        if (open < 0) {
            return source;
        }
        String safe = value == null ? "" : value.replace("<", "").replace(">", "");
        StringBuilder result = new StringBuilder(source.length() + safe.length());
        int copied = 0;
        while (open >= 0) {
            int close = source.indexOf('>', open + 1);
            if (close < 0) {
                break;
            }
            String tag = source.substring(open + 1, close);
            if (tag.contains(key) && !tag.startsWith("click") && !tag.startsWith("hover")) {
                result.append(source, copied, open + 1).append(tag.replace(key, safe));
                copied = close;
            }
            open = source.indexOf('<', close + 1);
        }
        return copied == 0 ? source : result.append(source, copied, source.length()).toString();
    }

    /**
     * Pads every line the player will read so it sits in the middle of the chat.
     *
     * <p>A value may carry line breaks of its own, a rewards list or a top
     * three, while the template is one line to the parser either way. Padding
     * the template once would centre the first line on screen for the width of
     * all of them and leave the rest flush left. So each line on screen is
     * measured on its own, template text and value text alike, and the padding
     * for a line that starts inside a value is written into that value, right
     * after the break.
     *
     * @param source the template, values already stood in for by markers
     * @param marked the values; the ones that break lines are padded in place
     * @return the template with the first line's padding in front
     */
    private static String centreLines(String source, List<Marked> marked) {
        boolean breaks = false;
        for (Marked value : marked) {
            breaks |= value.value().indexOf('\n') >= 0;
        }
        if (!breaks) {
            int width = Centering.pixelWidth(source);
            for (Marked value : marked) {
                if (!shown(source, value.marker())) {
                    continue;
                }
                boolean bold = Centering.boldAfter(source.substring(0, source.indexOf(value.marker())));
                width -= Centering.pixelWidth(value.marker(), false, bold);
                width += Centering.pixelWidth(value.value(), value.measuredSmall(), bold);
            }
            return Centering.paddingFor(width, Centering.CHAT_WIDTH_PX) + source;
        }

        // The width of every line on screen, cutting the template wherever a
        // value breaks the line. Its letters are put in first when a tag decides
        // them: a cut loses the tag it stood inside of.
        boolean tagged = SmallText.tagged(source);
        boolean small = SmallText.enabled() && !tagged;
        String drawn = tagged ? SmallText.apply(source, SmallText.enabled()) : source;
        List<Integer> widths = new ArrayList<>();
        int width = 0;
        int from = 0;
        for (int at = 0; at < source.length(); at++) {
            char c = source.charAt(at);
            if (c < MARKER_BASE || c > MARKER_LAST) {
                continue;
            }
            Marked value = marked.get(c - MARKER_BASE);
            if (!shown(source, value.marker())) {
                continue; // before measuring: what is in front of it is counted by the next cut
            }
            width += Centering.pixelWidth(drawn.substring(from, at), small,
                    Centering.boldAfter(source.substring(0, from)));
            boolean bold = Centering.boldAfter(source.substring(0, at));
            from = at + 1;
            String[] lines = value.value().split("\n", -1);
            for (int i = 0; i < lines.length; i++) {
                if (i > 0) {
                    widths.add(width);
                    width = 0;
                }
                width += Centering.pixelWidth(lines[i], value.measuredSmall(), bold);
            }
        }
        widths.add(width + Centering.pixelWidth(drawn.substring(from), small,
                Centering.boldAfter(source.substring(0, from))));

        // The first line is padded in front of the template; every other line
        // starts inside a value, so its padding goes after that break.
        int line = 0;
        for (int at = 0; at < source.length(); at++) {
            char c = source.charAt(at);
            if (c < MARKER_BASE || c > MARKER_LAST) {
                continue;
            }
            int index = c - MARKER_BASE;
            Marked value = marked.get(index);
            String[] lines = value.value().split("\n", -1);
            if (lines.length == 1 || !shown(source, value.marker())) {
                continue;
            }
            StringBuilder padded = new StringBuilder(lines[0]);
            for (int i = 1; i < lines.length; i++) {
                padded.append('\n')
                        .append(Centering.paddingFor(widths.get(++line), Centering.CHAT_WIDTH_PX))
                        .append(lines[i]);
            }
            marked.set(index, value.withValue(padded.toString()));
        }
        return Centering.paddingFor(widths.get(0), Centering.CHAT_WIDTH_PX) + source;
    }

    /**
     * Whether a marker is read on screen rather than sitting inside a tag,
     * such as a click's command: only a value the player reads moves the
     * centre. A marker inside a tag is skipped by the measure, so taking it
     * out leaves the width as it was.
     */
    private static boolean shown(String source, String marker) {
        return Centering.pixelWidth(source) != Centering.pixelWidth(source.replace(marker, ""));
    }

    /** Where the private-use markers start, well clear of anything a font draws. */
    private static final char MARKER_BASE = '\uE000';

    /** Where the markers end. */
    private static final char MARKER_LAST = '\uE0FF';

    /** The marker walk, in the shape a hover event renders its text through. */
    private static final ComponentRenderer<Component[]> MARKERS = Text::replaceMarkers;

    /**
     * Puts the values in for their markers, walking the tree once.
     *
     * <p>This builds exactly the tree {@code replaceText} with a pattern
     * matching any marker built, and a test holds the two to it. It is written
     * out because a marker is a single known character: {@code replaceText}
     * runs a regex matcher over every node, and a gradient is a node per
     * letter, which put it at a quarter of what a live action bar costs to
     * redraw. A node with no marker in it is handed back as it was.
     */
    static Component substituteMarkers(Component component, Component[] replacements) {
        if (replacements.length == 0) {
            return component;
        }
        return replaceMarkers(component, replacements);
    }

    private static Component replaceMarkers(Component component, Component[] replacements) {
        List<Component> oldChildren = component.children();
        int oldChildrenSize = oldChildren.size();
        Style oldStyle = component.style();
        List<Component> children = null;
        Component modified = component;
        if (component instanceof TextComponent text) {
            String content = text.content();
            int length = content.length();
            int replacedUntil = 0;
            boolean firstMatch = true;
            for (int at = 0; at < length; at++) {
                char character = content.charAt(at);
                if (character < MARKER_BASE || character > MARKER_LAST) {
                    continue;
                }
                int index = character - MARKER_BASE;
                Component replacement = index < replacements.length
                        ? replacements[index] : Component.text(String.valueOf(character));
                if (at == 0) {
                    if (length == 1) {
                        modified = replacement;
                        if (modified.style().hoverEvent() != null) {
                            oldStyle = oldStyle.hoverEvent(null);
                        }
                        modified = modified.style(modified.style()
                                .merge(component.style(), Style.Merge.Strategy.IF_ABSENT_ON_TARGET));
                        children = new ArrayList<>(oldChildrenSize + modified.children().size());
                        children.addAll(modified.children());
                    } else {
                        modified = Component.text("", component.style());
                        children = new ArrayList<>(oldChildrenSize + 1);
                        children.add(replacement);
                    }
                } else {
                    if (children == null) {
                        children = new ArrayList<>(oldChildrenSize + 2);
                    }
                    if (firstMatch) {
                        modified = text.content(content.substring(0, at));
                    } else if (replacedUntil < at) {
                        children.add(Component.text(content.substring(replacedUntil, at)));
                    }
                    children.add(replacement);
                }
                firstMatch = false;
                replacedUntil = at + 1;
            }
            if (replacedUntil > 0 && replacedUntil < length) {
                children.add(Component.text(content.substring(replacedUntil)));
            }
        } else if (component instanceof TranslatableComponent translatable) {
            List<TranslationArgument> arguments = translatable.arguments();
            List<TranslationArgument> replaced = null;
            for (int i = 0; i < arguments.size(); i++) {
                TranslationArgument original = arguments.get(i);
                TranslationArgument argument = original;
                if (original.value() instanceof Component value) {
                    Component rendered = replaceMarkers(value, replacements);
                    if (rendered != value) {
                        argument = TranslationArgument.component(rendered);
                    }
                }
                if (argument != original && replaced == null) {
                    replaced = new ArrayList<>(arguments.subList(0, i));
                }
                if (replaced != null) {
                    replaced.add(argument);
                }
            }
            if (replaced != null) {
                modified = translatable.arguments(replaced);
            }
        }

        HoverEvent<?> hover = oldStyle.hoverEvent();
        if (hover != null) {
            HoverEvent<?> rendered = hover.withRenderedValue(MARKERS, replacements);
            if (rendered != hover) {
                modified = modified.style(style -> style.hoverEvent(rendered));
            }
        }

        for (int i = 0; i < oldChildrenSize; i++) {
            Component child = oldChildren.get(i);
            Component rendered = replaceMarkers(child, replacements);
            if (rendered != child && children == null) {
                children = new ArrayList<>(oldChildrenSize);
                children.addAll(oldChildren.subList(0, i));
            }
            if (children != null) {
                children.add(rendered);
            }
        }
        return children != null ? modified.children(children) : modified;
    }

    /** A value and the marker standing in for it while the text is parsed. */
    private record Marked(String marker, String value, boolean formatted, boolean verbatim,
                          boolean restricted, boolean own, boolean small) {
        /** The same value inside a tag that decides its letters. */
        Marked as(String marker, boolean small) {
            return new Marked(marker, value, formatted, !small, restricted, own, small);
        }

        /** The value as it is put in the text. */
        Component drawn() {
            if (!formatted) {
                return Component.text(value);
            }
            if (restricted) {
                return small ? TextEngine.parseRestrictedSmall(value) : TextEngine.parseRestricted(value, verbatim);
            }
            return small ? TextEngine.parseValue('<' + SmallText.SMALL_TAG + '>' + value)
                    : verbatim ? TextEngine.parseExact(value) : TextEngine.parseValue(value);
        }

        /** Whether the value is drawn as small capitals, and so measured as such. */
        boolean measuredSmall() {
            return formatted && (small || !verbatim && TextEngine.smallText());
        }

        Marked withValue(String value) {
            return new Marked(marker, value, formatted, verbatim, restricted, own, small);
        }
    }

    /**
     * Every value this text substitutes: the resolver's first, then the ones
     * given through {@link #with}.
     */
    private List<Substitution> allValues() {
        if (viewer == null) {
            return substitutions;
        }
        // The names this class substitutes itself are told to the resolver,
        // so a value supplied through with() is not reported as unknown
        // moments before being substituted — which is exactly the false
        // alarm that fired on a live server.
        // From the shared cache: compiling afresh here re-scanned the same
        // template on every build, which a profile put at a sixth of what a
        // live action bar costs to redraw.
        Template template = TemplateCache.get(raw, Loggers.get());
        // Nothing to resolve means nothing to exempt either, and handledNames()
        // builds a set: a lore line with no placeholder in it was allocating one
        // per render, on every line of every slot of every redraw.
        if (!template.isDynamic()) {
            return substitutions;
        }
        List<String> triples = template instanceof CompiledTemplate compiled
                ? compiled.resolveTriples(new Request(viewer, viewer, List.of(), Map.of()),
                        resolveFormatted ? FORMATTED_RENDERER : ValueRenderer.LITERAL,
                        handledNames())
                : List.of();
        if (triples.isEmpty()) {
            return substitutions;
        }
        List<Substitution> values = new ArrayList<>(triples.size() / 3 + substitutions.size());
        for (int i = 0; i < triples.size(); i += 3) {
            // What a placeholder answered is never trusted with more than colours.
            boolean formattedValue = triples.get(i + 2).equals("formatted");
            values.add(new Substitution(triples.get(i), triples.get(i + 1),
                    formattedValue, false, formattedValue));
        }
        values.addAll(substitutions);
        return values;
    }

    /**
     * Substitutes into the commands and links a click carries.
     *
     * <p>{@code <click:run_command:'/events join %event_id%'>} is the shape
     * every "click to join" line in Exylia is written in, and the command is not
     * text: {@code replaceText} renders what a player reads, so the value landed
     * in the message and the button still ran the placeholder verbatim.
     *
     * <p>The value goes in as a player-run command takes it
     * ({@link net.exylia.lib.command.CommandLine#asText}): one line, no control
     * characters. Spaces stay, as in every command a player runs: the clicker
     * runs it with their own permissions.
     */
    private static Component fillClicks(Component component, Map<String, String> values) {
        Component result = component;
        ClickEvent click = result.clickEvent();
        if (click != null) {
            String command = clickValue(click);
            if (command != null) {
                String filled = command;
                for (Map.Entry<String, String> value : values.entrySet()) {
                    if (filled.contains(value.getKey())) {
                        filled = filled.replace(value.getKey(), net.exylia.lib.command.CommandLine.asText(value.getValue()));
                    }
                }
                if (!filled.equals(command)) {
                    ClickEvent rebuilt = clickWith(click.action(), filled);
                    if (rebuilt != null) {
                        result = result.clickEvent(rebuilt);
                    }
                }
            }
        }
        List<Component> children = result.children();
        if (children.isEmpty()) {
            return result;
        }
        List<Component> filled = new ArrayList<>(children.size());
        for (Component child : children) {
            filled.add(fillClicks(child, values));
        }
        return result.children(filled);
    }


    /**
     * The command or link a click carries, on either Adventure.
     *
     * <p>Adventure 5 replaced {@code ClickEvent.value()} with a payload, and a
     * server running it threw {@code NoSuchMethodError} out of every message
     * with a click in it. Read reflectively rather than compiled against one of
     * the two, because the same jar runs on both.
     *
     * @param click the click
     * @return what it carries, or {@code null} when it is not text
     * @since 1.571.1
     */
    public static @Nullable String clickValue(ClickEvent click) {
        try {
            // Adventure 5: payload().value(), on the Payload.Text interface —
            // looked up there rather than on the implementation, which is not
            // a class this module is allowed to call into.
            Object payload = ClickEvent.class.getMethod("payload").invoke(click);
            return payload == null ? null : textOf(payload);
        } catch (NoSuchMethodException adventureFour) {
            try {
                return (String) ClickEvent.class.getMethod("value").invoke(click);
            } catch (ReflectiveOperationException | ClassCastException unreadable) {
                return null;
            }
        } catch (ReflectiveOperationException unreadable) {
            return null;
        }
    }

    /** A payload's string, when it has one. */
    private static @Nullable String textOf(Object payload) {
        for (Class<?> type : payload.getClass().getInterfaces()) {
            try {
                Object value = type.getMethod("value").invoke(payload);
                if (value instanceof String text) {
                    return text;
                }
            } catch (ReflectiveOperationException notThisOne) {
                // The next interface, or none of them.
            }
        }
        return null;
    }

    /**
     * The same click, carrying something else.
     *
     * <p>Built through the per-action factories rather than
     * {@code ClickEvent.clickEvent(action, String)}, which Adventure 5 replaced
     * with a payload overload: these five kept their signature across both.
     *
     * <p>Matched by name, not by constant: Adventure 5 turned {@code Action}
     * from an enum into a class whose constants are typed subclasses, so a
     * {@code getstatic} compiled against 4 throws {@code NoSuchFieldError} on 5.
     * {@code toString()} is the lowercase name on both.
     *
     * @param action what the click does
     * @param value  what it should carry
     * @return the click, or {@code null} for an action that carries no text
     */
    private static @Nullable ClickEvent clickWith(ClickEvent.Action action, String value) {
        return click(action.toString(), value);
    }

    /**
     * A click, built by the name of what it does.
     *
     * <p>The way to make one from configuration, and the reason this is not
     * a plugin's own switch over {@code ClickEvent.Action.RUN_COMMAND}:
     * Adventure 5 turned {@code Action} from an enum into a class whose
     * constants are typed subclasses, so a {@code getstatic} compiled against
     * Adventure 4 throws {@code NoSuchFieldError} the moment the server runs
     * 5. The per-action factories kept their signature across both, and so
     * did {@code toString()}, which is the lowercase name.
     *
     * @param action what the click does, in any case: {@code run_command},
     *               {@code suggest_command}, {@code open_url},
     *               {@code open_file}, {@code copy_to_clipboard}
     * @param value  what it carries
     * @return the click, or {@code null} for a name nothing answers to
     * @since 1.111.8
     */
    public static @Nullable ClickEvent click(@NotNull String action, @NotNull String value) {
        return switch (action.trim().toLowerCase(Locale.ROOT)) {
            case "run_command" -> ClickEvent.runCommand(value);
            case "suggest_command" -> ClickEvent.suggestCommand(value);
            case "open_url" -> ClickEvent.openUrl(value);
            case "open_file" -> ClickEvent.openFile(value);
            case "copy_to_clipboard", "copy" -> ClickEvent.copyToClipboard(value);
            default -> null;
        };
    }

    /** Parses a trusted value, honouring its formatting. */
    private static final ValueRenderer FORMATTED_RENDERER = value -> TextEngine.parseRestricted(value, false);

    /**
     * Whether a template has a placeholder that none of this text's own values
     * fills, so something else may read differently on the next build.
     *
     * <p>For the effect module. A bar written with every value through
     * {@link #with} reads the same until the plugin hands over new values, and
     * is built once rather than once a tick, which also kept it re-sent every
     * tick because each build was a new component.
     *
     * @param template the text to look at, usually this one's {@link #raw()}
     * @return {@code true} when a placeholder is left for the resolver
     */
    @ApiStatus.Internal
    public boolean leavesPlaceholders(@NotNull String template) {
        Template compiled = TemplateCache.get(template, Loggers.get());
        if (!compiled.isDynamic()) return false;
        if (!(compiled instanceof CompiledTemplate known)) return true;
        Set<String> own = handledNames();
        for (String written : known.originals()) {
            if (!own.contains(written)) return true;
        }
        return false;
    }

    /**
     * The placeholder tokens this text substitutes itself, so the resolver does
     * not report them as unknown.
     */
    private Set<String> handledNames() {
        // The common line has no substitutions and no owner, so there is nothing to
        // exempt and the set would be built empty on every render.
        if (substitutions.isEmpty() && owner == null) {
            return Set.of();
        }
        // A view, not a copy: the resolver only asks it whether it holds a name, a
        // handful of times per render, and building a hash set of every
        // substitution for each lore line of each slot was most of what asking cost.
        return new HandledNames(substitutions, owner != null);
    }

    /** The {@code %name%} tokens among the substitutions, and the prefix token when there is an owner. */
    private static final class HandledNames extends java.util.AbstractSet<String> {
        private final List<Substitution> substitutions;
        private final boolean prefix;
        private Set<String> copy;

        HandledNames(List<Substitution> substitutions, boolean prefix) {
            this.substitutions = substitutions;
            this.prefix = prefix;
        }

        private static boolean token(String key) {
            return key.length() > 2 && key.startsWith("%") && key.endsWith("%");
        }

        @Override
        public boolean contains(Object name) {
            if (!(name instanceof String wanted)) return false;
            if (prefix && PREFIX_TOKEN.equals(wanted)) return true;
            for (Substitution substitution : substitutions) {
                String key = substitution.key();
                if (key.equals(wanted) && token(key)) return true;
            }
            return false;
        }

        private Set<String> copy() {
            if (copy == null) {
                Set<String> names = new HashSet<>();
                for (Substitution substitution : substitutions) {
                    if (token(substitution.key())) names.add(substitution.key());
                }
                if (prefix) names.add(PREFIX_TOKEN);
                copy = names;
            }
            return copy;
        }

        @Override
        public java.util.Iterator<String> iterator() {
            return java.util.Collections.unmodifiableSet(copy()).iterator();
        }

        @Override
        public int size() {
            return copy().size();
        }
    }

    /**
     * Substitutes {@code %prefix%} with the owning plugin's prefix.
     *
     * <p>Done on the string rather than on the component tree, because a prefix
     * is formatting: {@code {primary}&lEXYLIA} has to go through the parser to
     * become bold and coloured, and a value inserted into a component is
     * deliberately literal.
     *
     * @param message the message, with the effect tag already removed
     * @return the message with the prefix in place
     */
    private String applyPrefix(String message) {
        if (owner == null || message.indexOf(PREFIX_TOKEN) < 0) {
            return message;
        }
        return Prefixes.fill(message, Prefixes.get(owner));
    }

    /**
     * Sends this text as a chat message.
     *
     * <p>Must be called on the thread that owns the receiver.
     *
     * @param receiver who to send it to
     */
    public void send(@NotNull CommandSender receiver) {
        // A console cannot hear a sound or see a firework, so it just gets
        // the message. The tag itself is dropped by build(), wherever the
        // text ends up.
        if (receiver instanceof Player player) {
            EffectTag.Parsed parsed = EffectTag.parse(raw);
            if (parsed.hasEffects()) {
                EffectTagPlayer.play(parsed, player);
            }
            if (parsed.hud() != null && !parsed.centered() && net.exylia.lib.hud.Huds.of(hudOwner()).drawable(player)) {
                hud(player, parsed.hud());
                return;
            }
        }
        receiver.sendMessage(build());
    }

    /**
     * Sends this text the way {@link #send(CommandSender)} does, to many receivers, building it once.
     *
     * <p>What a text builds to does not depend on who receives it, only on the viewer it was prepared for,
     * so an announcement to a full server is one build instead of one per player: a burst of crate
     * openings, each announced to everybody, was rebuilding the same line hundreds of times in a tick.
     *
     * @return a sender to hand every receiver to; any thread
     */
    @ApiStatus.Internal
    public @NotNull java.util.function.Consumer<CommandSender> sharedSender() {
        EffectTag.Parsed parsed = EffectTag.parse(raw);
        java.util.concurrent.atomic.AtomicReference<Component> built = new java.util.concurrent.atomic.AtomicReference<>();
        return receiver -> {
            if (receiver instanceof Player player) {
                if (parsed.hasEffects()) {
                    EffectTagPlayer.play(parsed, player);
                }
                if (parsed.hud() != null && !parsed.centered() && net.exylia.lib.hud.Huds.visible(player)) {
                    hud(player, parsed.hud());
                    return;
                }
            }
            Component component = built.get();
            if (component == null) {
                component = build();
                if (!built.compareAndSet(null, component)) component = built.get();
            }
            receiver.sendMessage(component);
        };
    }

    /**
     * Pops this text onto the player's HUD as a notice, without the chat prefix; repeats of {@code group} merge.
     */
    private void hud(Player player, String group) {
        String bare = raw.replace(PREFIX_TOKEN + " ", "").replace(PREFIX_TOKEN, "");
        Component text = new Text(bare, substitutions, viewer, owner, resolveFormatted, verbatim).build();
        net.exylia.lib.hud.Huds.of(hudOwner()).notify(player,
                net.exylia.lib.hud.HudNotice.of(text).group(group.isEmpty() ? null : group));
    }

    private Plugin hudOwner() {
        return owner != null ? owner : org.bukkit.plugin.java.JavaPlugin.getProvidingPlugin(Text.class);
    }

    /**
     * Returns the text with all formatting removed.
     *
     * <p>For logs, comparisons, and anywhere a console reads the value.
     *
     * <p><strong>Not a sanitiser.</strong> One parse turns an escaped
     * {@code \<click:...>} back into a live {@code <click:...>}. Text a player
     * typed goes through {@link #strip(String)} to lose its formatting, or
     * {@link #escape(String)} to keep it as written, before it is parsed again.
     *
     * @return the plain text
     */
    public @NotNull String plain() {
        return PLAIN.serialize(build());
    }

    /**
     * Returns the text in the legacy section-sign form.
     *
     * <p>Only for APIs that still demand a legacy string, such as older
     * scoreboard or inventory calls. Prefer components everywhere else: legacy
     * strings cannot carry hover text, click actions, or full RGB reliably.
     *
     * @return the legacy string
     */
    public @NotNull String legacy() {
        return SECTION.serialize(build());
    }

    /**
     * Returns the raw text this was built from, before any parsing.
     *
     * @return the original string
     */
    public @NotNull String raw() {
        return raw;
    }

    /** Separates the fields of {@link #wire()}: a control character no chat line may carry. */
    private static final char WIRE = '\u001F';

    /**
     * This text as one string that survives a {@link net.exylia.lib.redis.Channel}.
     *
     * <p>The template and every value given through {@link #with},
     * {@link #withFormatted} and {@link #withVerbatim}, unparsed: the server
     * that receives it builds the text there, so the prefix, the palette and
     * the sound tag are the receiving server's, and a value a player typed
     * stays the literal text it was. A viewer set through {@link #forPlayer}
     * does not travel; the placeholders it would have resolved are left as
     * written.
     *
     * @return the text, encoded
     * @since 1.155.0
     */
    public @NotNull String wire() {
        StringBuilder out = new StringBuilder(raw.length() + 16 * substitutions.size() + 4);
        out.append(raw).append(WIRE).append(flag(resolveFormatted)).append(flag(verbatim));
        for (Substitution substitution : substitutions) {
            out.append(WIRE).append(substitution.key())
                    .append(WIRE).append(substitution.value())
                    .append(WIRE).append(flag(substitution.formatted())).append(flag(substitution.verbatim()))
                    .append(flag(substitution.restricted()));
        }
        return out.toString();
    }

    /**
     * The text {@link #wire()} encoded, belonging to a plugin again.
     *
     * <p>Never throws: a string that is not one of ours is treated as a raw
     * template with nothing to substitute.
     *
     * @param plugin the plugin whose prefix {@code %prefix%} resolves to, or {@code null}
     * @param wire   what {@link #wire()} produced, possibly on another server
     * @return the prepared text
     * @since 1.155.0
     */
    public static @NotNull Text fromWire(@Nullable Plugin plugin, @NotNull String wire) {
        String[] parts = wire.split(String.valueOf(WIRE), -1);
        if (parts.length < 2) {
            return new Text(wire, List.of(), null, plugin);
        }
        List<Substitution> values = new ArrayList<>((parts.length - 2) / 3);
        for (int i = 2; i + 2 < parts.length; i += 3) {
            values.add(new Substitution(parts[i], parts[i + 1], flag(parts[i + 2], 0), flag(parts[i + 2], 1),
                    flag(parts[i + 2], 2)));
        }
        return new Text(parts[0], values, null, plugin, flag(parts[1], 0), flag(parts[1], 1));
    }

    private static char flag(boolean value) {
        return value ? '1' : '0';
    }

    private static boolean flag(String flags, int index) {
        return flags.length() > index && flags.charAt(index) == '1';
    }

    /**
     * Two texts are equal when they would build the same component: same
     * template, same values in the same order, same viewer, same owner.
     *
     * <p>What lets a display skip a redraw: a bar handed the same text again
     * has nothing new to show.
     */
    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof Text that)) {
            return false;
        }
        // A live bar compares one of these per redraw, per viewer, and its
        // values move: the hash separates two texts that differ without
        // walking a substitution list to find the one number that changed.
        if (hashCode() != that.hashCode()) {
            return false;
        }
        return raw.equals(that.raw)
                && substitutions.equals(that.substitutions)
                && viewer == that.viewer
                && owner == that.owner
                && resolveFormatted == that.resolveFormatted;
    }

    /** Memoised, the way a String memoises its own: a Text never changes. */
    private int hash;

    @Override
    public int hashCode() {
        int cached = hash;
        if (cached == 0) {
            cached = raw.hashCode() * 31 + substitutions.hashCode();
            hash = cached;
        }
        return cached;
    }

    @Override
    public String toString() {
        return "Text[" + raw + "]";
    }
}
