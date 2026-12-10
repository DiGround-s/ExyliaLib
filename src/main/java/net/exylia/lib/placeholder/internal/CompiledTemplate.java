package net.exylia.lib.placeholder.internal;

import net.exylia.lib.placeholder.Request;
import net.exylia.lib.placeholder.Template;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

/**
 * A template whose parts are known, so rendering only resolves and joins.
 */
public final class CompiledTemplate implements Template {

    private final String raw;
    // Re-split when a placeholder is registered after this was compiled: a holder that keeps its template
    // (a hologram line, a scoreboard row) otherwise keeps a name it read as unknown for the whole boot.
    private volatile List<Part> parts;
    private volatile List<String> names;
    private volatile int generation;
    private final boolean dynamic;

    /** Set when the text has no placeholders, so rendering returns it directly. */
    private final String constant;

    private final Logger logger;

    CompiledTemplate(String raw, List<Part> parts, Logger logger) {
        this(raw, parts, logger, TemplateCache.generation());
    }

    CompiledTemplate(String raw, List<Part> parts, Logger logger, int generation) {
        this.raw = raw;
        this.parts = parts;
        this.logger = logger;
        this.generation = generation;

        List<String> found = namesOf(parts);
        this.names = found;
        this.dynamic = !found.isEmpty();

        if (dynamic) {
            this.constant = null;
        } else {
            // Built from the parts rather than from raw: text with no
            // placeholders can still have changed, because "%%" collapses to a
            // single percent sign.
            StringBuilder fixed = new StringBuilder(raw.length());
            for (Part part : parts) {
                fixed.append(part.literal());
            }
            this.constant = fixed.toString();
        }
    }

    private static List<String> namesOf(List<Part> parts) {
        List<String> found = new ArrayList<>(4);
        for (Part part : parts) {
            if (!part.isLiteral()) {
                found.add(part.name());
            }
        }
        return List.copyOf(found);
    }

    /** The parts, split again first when the registry changed since they were. */
    private List<Part> parts() {
        int now = TemplateCache.generation();
        if (!dynamic || generation == now) {
            return parts;
        }
        List<Part> fresh = TemplateCompiler.compile(raw, Registry::known, Registry::verbatim);
        names = namesOf(fresh);
        parts = fresh;
        generation = now;
        return fresh;
    }

    @Override
    public @NotNull String render() {
        return constant != null ? constant : renderFor(Request.EMPTY);
    }

    @Override
    public @NotNull String render(@Nullable Player viewer) {
        if (constant != null) {
            return constant;
        }
        return renderFor(new Request(viewer, viewer, List.of(), Map.of()));
    }

    @Override
    public @NotNull String render(@Nullable Player viewer, @NotNull Map<String, Object> data) {
        if (constant != null) {
            return constant;
        }
        return renderFor(new Request(viewer, viewer, List.of(), data));
    }

    @Override
    public @NotNull String render(@Nullable Player viewer, @Nullable OfflinePlayer target) {
        if (constant != null) {
            return constant;
        }
        return renderFor(new Request(viewer, target, List.of(), Map.of()));
    }

    @Override
    public @NotNull String renderSafe(@Nullable Player viewer, @Nullable OfflinePlayer target) {
        if (constant != null) {
            return constant;
        }
        return renderFor(new Request(viewer, target, List.of(), Map.of()), false, net.exylia.lib.text.Text::safe);
    }

    @Override
    public @NotNull String renderFor(@NotNull Request request) {
        return renderFor(request, false);
    }

    /**
     * Renders, optionally letting the caller's values shadow a registered name.
     *
     * <p>A menu row is what needs this: a list of players draws each row's
     * {@code %player_name%} rather than the viewer's, which is how the item is
     * already rendered, and the button under it has to mean the same player as
     * the head above it.
     *
     * @param request     who is asking, about whom, and with what values
     * @param valuesFirst whether the attached values win over a registration
     * @return the finished text
     */
    public @NotNull String renderFor(@NotNull Request request, boolean valuesFirst) {
        return renderFor(request, valuesFirst, java.util.function.UnaryOperator.identity());
    }

    /**
     * Renders, passing every resolved value through a filter before it is
     * written in. The template's own text and fallbacks are not filtered.
     *
     * @param request     who is asking, about whom, and with what values
     * @param valuesFirst whether the attached values win over a registration
     * @param filter      what each resolved value goes through
     * @return the finished text
     */
    public @NotNull String renderFor(@NotNull Request request, boolean valuesFirst,
                                     @NotNull java.util.function.UnaryOperator<String> filter) {
        if (constant != null) {
            return constant;
        }

        // Sized from the source text, which is close enough that the builder
        // rarely has to grow.
        StringBuilder result = new StringBuilder(raw.length() + 16);

        for (Part part : parts()) {
            if (part.isLiteral()) {
                result.append(part.literal());
                continue;
            }

            // The arguments belong to the placeholder text, not to the caller,
            // so they are swapped in for this resolution only.
            Request scoped = part.args().isEmpty()
                    ? request
                    : new Request(request.viewer(), request.target(), part.args(), request.data());

            Object value = resolveWith(part, scoped, valuesFirst);

            if (value == null) {
                if (part.fallback() != null) {
                    result.append(part.fallback());
                } else {
                    // Report only what nobody owns: a registered resolver that
                    // answered "no value" — or failed and was already reported
                    // — is not an unknown placeholder, and calling it one sends
                    // its author looking for a registration that exists.
                    if (!isKnown(part, request)) {
                        Registry.reportUnknown(part.name(), logger);
                    }
                    // Leave it visible so the owner can see which placeholder
                    // is unknown.
                    result.append(part.original());
                }
                continue;
            }

            result.append(filter.apply(Formats.apply(value, part.format())));
        }

        return result.toString();
    }

    /**
     * Resolves one placeholder, from a registered resolver or from the values
     * the caller attached to this render.
     *
     * <p>A registered resolver wins. It is the considered registration, knows
     * about arguments and is what {@code %player_name%} means everywhere on the
     * server; a per-render value must not be able to shadow it by accident.
     *
     * <p>The attached values are consulted second, so
     * {@code apply(text, player, Map.of("class", "Warrior"))} fills in
     * {@code %class%} without anybody registering a resolver for a value that
     * only exists for the length of one message. Before this, that map was only
     * readable from inside a resolver, which meant the obvious call quietly did
     * nothing.
     *
     * @param part    the placeholder to resolve
     * @param request the request being rendered
     * @return the value, or {@code null} when nothing supplies one
     */
    private Object resolveWith(Part part, Request request) {
        return resolveWith(part, request, false);
    }

    private Object resolveWith(Part part, Request request, boolean valuesFirst) {
        if (valuesFirst && request.data().containsKey(part.name())) {
            return request.data().get(part.name());
        }
        Object value = Registry.resolve(part.name(), request, logger);
        if (value != null) {
            return value;
        }
        // Only when no resolver owns the name, so a registered placeholder that
        // legitimately resolved to nothing is not overridden by stray data.
        if (Registry.has(part.name())) {
            return null;
        }
        // Written with its plugin in front: %exyliasandbox_total_players%. Two
        // plugins may register one name, and only one of them can hold the bare
        // spelling; this is how the other one's own files still reach it, and it
        // is still a registration, so it comes before any per-render value.
        Registry.Entry owned = Registry.entry(part.name());
        if (owned != null) {
            return Registry.resolve(owned, part.name(), request, logger);
        }
        Object attached = request.data().get(part.name());
        if (attached != null || request.data().containsKey(part.name())) {
            return attached;
        }
        if (request.viewer() == null) {
            return null;
        }
        String asked = part.forPapi();
        String resolved = PapiBridge.apply(request.viewer(), asked);
        return resolved.equals(asked) ? null : resolved;
    }

    /** Whether anything claims this name: a resolver, or a value for this render. */
    private boolean isKnown(Part part, Request request) {
        return Registry.known(part.name())
                || request.data().containsKey(part.name())
                // PlaceholderAPI is installed but was not asked, because this
                // render is off the main thread. Nobody has answered "no" yet,
                // so calling it unregistered sends its author to the wrong
                // registry.
                || (request.viewer() != null && PapiBridge.deferred());
    }

    @Override
    public @NotNull List<String> placeholders() {
        parts();
        return names;
    }

    /** Every placeholder exactly as written, in order: {@code %name%}, arguments and all. */
    public @NotNull List<String> originals() {
        List<String> written = new ArrayList<>(parts().size());
        for (Part part : parts()) {
            if (!part.isLiteral()) written.add(part.original());
        }
        return written;
    }

    @Override
    public boolean isDynamic() {
        return dynamic;
    }

    @Override
    public @NotNull String raw() {
        return raw;
    }

    /**
     * Resolves every placeholder and returns them paired with the text they
     * were written as.
     *
     * <p>For callers that substitute into something other than a string, such as
     * the text module inserting values into an already parsed component. Doing
     * it this way keeps both caches usable: the component is parsed once for
     * everybody, and only the values differ per player.
     *
     * @param request who is asking
     * @return alternating original text and resolved value, empty when the
     *         template has no placeholders
     */
    public List<String> resolvePairs(Request request) {
        List<String> rich = resolveTriples(request, ValueRenderer.LITERAL, Set.of());
        if (rich.isEmpty()) {
            return rich;
        }
        // Public compatibility: resolvePairs has always returned alternating
        // original and value. The richer form is for the text module.
        List<String> pairs = new ArrayList<>((rich.size() / 3) * 2);
        for (int i = 0; i < rich.size(); i += 3) {
            pairs.add(rich.get(i));
            pairs.add(rich.get(i + 1));
        }
        return pairs;
    }

    /**
     * The form of {@link #resolvePairs} the text module uses: the caller says
     * how each value becomes a component and which names it substitutes itself.
     *
     * @param request     who is asking
     * @param renderer    literal for plain data, formatted for values that carry
     *                    their formatting, such as a display name from a config
     * @param handledHere names the caller replaces after this returns; an
     *                    unknown one of those is not a mistake worth reporting
     * @return alternating original text, rendered value, and "formatted" or
     *         "literal" for how the value should be inserted
     */
    public List<String> resolveTriples(Request request, ValueRenderer renderer,
                                       Set<String> handledHere) {
        if (!dynamic) {
            return List.of();
        }
        List<String> pairs = new ArrayList<>(parts().size() * 3);
        for (Part part : parts()) {
            if (part.isLiteral()) {
                continue;
            }
            // Text replaces exact tokens on the component tree after this pass,
            // so only that spelling is allowed to override a global resolver.
            if (handledHere.contains(part.original())) {
                continue;
            }
            Request scoped = part.args().isEmpty()
                    ? request
                    : new Request(request.viewer(), request.target(), part.args(), request.data());

            Object value = resolveWith(part, scoped);
            if (value == null) {
                if (part.fallback() == null) {
                    if (!handledHere.contains(part.original()) && !isKnown(part, request)) {
                        Registry.reportUnknown(part.name(), logger);
                    }
                    // Left alone either way: the caller substitutes it, or a
                    // typo in a config stays visible to its owner.
                    continue;
                }
                pairs.add(part.original());
                pairs.add(part.fallback());
                pairs.add("literal");
                continue;
            }
            pairs.add(part.original());
            pairs.add(Formats.apply(value, part.format()));
            pairs.add(renderer == ValueRenderer.LITERAL ? "literal" : "formatted");
        }
        return pairs;
    }

    /** Returns whether every placeholder used here is safe off the main thread. */
    public boolean isAsyncSafe() {
        for (Part part : parts()) {
            if (part.isLiteral()) {
                continue;
            }
            Registry.Entry entry = Registry.entry(part.name());
            if (entry == null || !entry.async()) {
                return false;
            }
        }
        return true;
    }

    /** Returns the placeholders this template could not match to a resolver. */
    public List<String> unresolved() {
        List<String> missing = new ArrayList<>();
        for (Part part : parts()) {
            if (!part.isLiteral() && !Registry.known(part.name())) {
                missing.add(part.name());
            }
        }
        return List.copyOf(missing);
    }

    @Override
    public String toString() {
        return "Template[" + raw + "]";
    }
}
