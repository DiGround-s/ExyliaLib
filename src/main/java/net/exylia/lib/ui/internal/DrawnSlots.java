package net.exylia.lib.ui.internal;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import net.exylia.lib.item.Item;
import net.exylia.lib.placeholder.internal.Loggers;
import net.exylia.lib.placeholder.internal.TemplateCache;
import net.exylia.lib.text.internal.TextEffects;
import net.exylia.lib.item.internal.ItemCache;
import net.exylia.lib.text.internal.TextEngine;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * What each slot of one open menu was last drawn from.
 *
 * <p>Rendering is the expensive part of a redraw: every name and lore line is
 * parsed and an item is built. A redraw mostly asks for the same item again,
 * so a slot is compared with what it was drawn from and left as it is when
 * nothing its item reads has moved. Only what the item reads: a menu's context
 * holds every value of the screen, and one of them moving says nothing about
 * the slots that show the others.
 *
 * <p>Only an item whose every placeholder is one of the values it was drawn
 * with can be judged this way. A placeholder nobody handed over — a
 * PlaceholderAPI one, a ping, a balance — is resolved by the renderer and can
 * change on its own, so such a slot is always drawn again. So is a line that
 * moves by the clock.
 *
 * <p>Not thread-safe: it belongs to a session, which runs on one thread.
 */
final class DrawnSlots {

    /** What each item reads, by the item itself (weak keys compare by identity): worked out once, not once per window. */
    private static final Cache<Item, Reads> READS = Caffeine.newBuilder().weakKeys().executor(Runnable::run).build();

    private final Map<Integer, Drawn> drawn = new HashMap<>();

    /**
     * The names an item's text can take a value for.
     *
     * @param names  every name a value would be written in for, whether or not anything supplies it
     * @param raw    those read outside plain text: a material, an amount, the inside of a tag. A value there
     *               is written in before the rest is read, so a percent sign of its own can name another value
     * @param asked  what the placeholder module would resolve in a name or a line
     * @param askedRaw the same, everywhere else
     * @param always whether the item depends on something no value shows
     */
    record Reads(Set<String> names, Set<String> raw, Set<String> asked, Set<String> askedRaw, boolean always) {
    }

    /** The values an item read when it was drawn, in the order of {@link Reads#names}. */
    private record Drawn(Item item, Reads reads, int generation, String[] values, byte[] kinds) {
    }

    /**
     * Returns whether drawing this into the slot would put back what is there.
     *
     * @param slot   where
     * @param item   what definition
     * @param values every value it is drawn with
     */
    boolean unchanged(int slot, Item item, SlotValues values) {
        Drawn last = drawn.get(slot);
        // The definition by identity: two equal definitions loaded from two files are still two buttons. The
        // generation moves with the palette, which repaints a slot whose values did not.
        if (last == null || last.item != item || last.generation != generation()) {
            return false;
        }
        int index = 0;
        for (String name : last.reads.names) {
            if (last.kinds[index] != values.kind(name) || !Objects.equals(last.values[index], values.get(name))) {
                return false;
            }
            index++;
        }
        return true;
    }

    /**
     * Records what a slot was just drawn from, when that is all it depends on.
     *
     * <p>A slot that depends on something else is forgotten instead, so the
     * next redraw draws it again.
     *
     * @param generation {@link #generation} from before the item was rendered: a pack that finishes loading
     *                   meanwhile leaves an old item in the slot
     */
    void record(int slot, Item item, SlotValues values, int generation) {
        if (!selfContained(item, values)) {
            drawn.remove(slot);
            return;
        }
        Reads reads = of(item);
        Set<String> names = reads.names;
        String[] read = new String[names.size()];
        byte[] kinds = new byte[read.length];
        int index = 0;
        for (String name : names) {
            read[index] = values.get(name);
            kinds[index++] = values.kind(name);
        }
        drawn.put(slot, new Drawn(item, reads, generation, read, kinds));
    }

    /** Moves with the palette and when an item pack finishes loading: both change items whose values did not. */
    static int generation() {
        return TextEngine.generation() + ItemCache.generation();
    }

    /** Forgets a slot something else drew into. */
    void forget(int slot) {
        drawn.remove(slot);
    }

    /** Forgets every slot, for a redraw that must draw everything. */
    void clear() {
        drawn.clear();
    }

    /** What an item reads, worked out once. */
    static Reads of(Item item) {
        return READS.get(item, DrawnSlots::readsOf);
    }

    /** Returns whether nothing but the values it reads decides what the item looks like. */
    static boolean selfContained(Item item, SlotValues values) {
        Reads reads = of(item);
        if (reads.always) {
            return false;
        }
        for (String name : reads.askedRaw) {
            if (!values.has(name)) return false;
        }
        for (String name : reads.asked) {
            if (!values.has(name) && !counted(name, values)) return false;
        }
        for (String name : reads.raw) {
            String value = values.get(name);
            if (value != null && value.indexOf('%') >= 0) return false;
        }
        // A formatted value is parsed, so a placeholder inside it is resolved
        // too, and that one is nobody's value.
        for (String name : reads.names) {
            if (values.formatted(name) && !placeholdersIn(values.get(name)).isEmpty()) return false;
        }
        return true;
    }

    /** Whether {@code keys:key|keys} is the word for a count a value holds, rather than a placeholder. */
    private static boolean counted(String name, SlotValues values) {
        int colon = name.indexOf(':');
        String count = colon <= 0 ? null : values.get(name.substring(0, colon));
        if (count == null) return false;
        try {
            Long.parseLong(count.strip());
            return true;
        } catch (NumberFormatException notACount) {
            return false;
        }
    }

    static Reads readsOf(Item item) {
        Set<String> names = new LinkedHashSet<>();
        Set<String> raw = new HashSet<>();
        Set<String> asked = new HashSet<>();
        Set<String> askedRaw = new HashSet<>();
        // A banner template or a trim pattern resolves on its own terms.
        boolean always = item.traits().isDynamic();

        for (String text : Arrays.asList(item.source().raw(), item.amount(), item.appearance().glow(),
                String.join("\n", item.enchantments().keySet()),
                String.valueOf(item.traits().potion()), String.valueOf(item.traits().data()))) {
            read(text, names, raw, true);
            askedRaw.addAll(placeholdersIn(text));
        }
        List<String> lines = new ArrayList<>(item.lore());
        if (item.name() != null) lines.add(item.name());
        for (String line : lines) {
            read(line, names, raw, false);
            asked.addAll(placeholdersIn(line));
            always |= TextEffects.split(line) != null;
        }
        return new Reads(names, raw, asked, askedRaw, always);
    }

    /** Every name a value would be written into {@code text} for. */
    static Set<String> namesIn(String text) {
        if (text.indexOf('%') < 0) {
            return Set.of();
        }
        Set<String> names = new HashSet<>();
        read(text, names, names, true);
        return names;
    }

    /**
     * Adds every name a value would be written into {@code text} for: whatever stands between one percent sign
     * and the next, prose included, and what precedes a colon in it ({@code %keys:key|keys%} reads {@code keys}).
     */
    private static void read(String text, Set<String> names, Set<String> raw, boolean everywhere) {
        if (text == null) return;
        int open = text.indexOf('%');
        for (int close; open >= 0 && (close = text.indexOf('%', open + 1)) >= 0; open = close) {
            String name = text.substring(open + 1, close);
            if (name.isEmpty()) continue;
            boolean inTag = everywhere || text.lastIndexOf('<', open) > text.lastIndexOf('>', open);
            names.add(name);
            if (inTag) raw.add(name);
            for (int colon = name.indexOf(':'); colon > 0; colon = name.indexOf(':', colon + 1)) {
                names.add(name.substring(0, colon));
            }
        }
    }

    /**
     * The placeholders in a piece of text, exactly as the resolver reads them and without their percent signs:
     * {@code 50% off 20%} holds none, {@code %money|no money%} holds one.
     */
    static Set<String> placeholdersIn(String text) {
        if (text == null || text.indexOf('%') == text.lastIndexOf('%')) {
            return Set.of();
        }
        Set<String> names = new LinkedHashSet<>();
        for (String written : TemplateCache.get(text, Loggers.get()).originals()) {
            names.add(written.substring(1, written.length() - 1));
        }
        return names;
    }
}
