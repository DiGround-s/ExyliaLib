package net.exylia.lib.ui.internal;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * The values one slot is drawn with: a row's own on top of the menu's.
 *
 * <p>A view, so asking whether a slot changed copies nothing; the maps the renderer wants are only made for a
 * slot that is drawn.
 *
 * @param context         the menu's context as text, all of it parsed
 * @param contextVerbatim the context keys whose letters reach the screen as written
 * @param row             the row's values, which win over the context's
 * @param rowFormatted    the row values that are parsed
 * @param rowVerbatim     the row values that keep their own letters
 */
record SlotValues(Map<String, String> context, Set<String> contextVerbatim, Map<String, String> row,
                  Set<String> rowFormatted, Set<String> rowVerbatim) {

    /** How a value is put in the text: absent, literal, parsed, or parsed with its own letters. */
    byte kind(String name) {
        if (!has(name)) return 0;
        boolean kept = contextVerbatim.contains(name) || rowVerbatim.contains(name);
        return (byte) (1 + (formatted(name) ? 1 : 0) + (kept ? 2 : 0));
    }

    boolean has(String name) {
        return row.containsKey(name) || context.containsKey(name);
    }

    String get(String name) {
        String own = row.get(name);
        return own != null || row.containsKey(name) ? own : context.get(name);
    }

    boolean formatted(String name) {
        return rowFormatted.contains(name) || context.containsKey(name) && !row.containsKey(name);
    }

    /** Every value, row over context. */
    Map<String, String> all() {
        if (row.isEmpty()) return context;
        return context.isEmpty() ? row : Session.merged(context, row);
    }

    /** Which of {@link #all} are parsed rather than inserted as text. */
    Set<String> parsed() {
        return context.isEmpty() ? rowFormatted : Session.parsed(context, row, rowFormatted);
    }

    /** Which of {@link #all} keep their own letters. */
    Set<String> kept() {
        if (contextVerbatim.isEmpty()) return rowVerbatim;
        if (rowVerbatim.isEmpty()) return contextVerbatim;
        Set<String> all = new LinkedHashSet<>(contextVerbatim);
        all.addAll(rowVerbatim);
        return all;
    }

    /** Only the values named, in the order {@link #all} has them. */
    SlotValues only(Set<String> names) {
        Map<String, String> left = new LinkedHashMap<>();
        Set<String> parsed = new HashSet<>();
        for (Map<String, String> from : java.util.List.of(context, row)) {
            for (String name : from.keySet()) {
                if (!names.contains(name)) continue;
                left.put(name, get(name));
                if (formatted(name)) parsed.add(name);
            }
        }
        return left.isEmpty() ? NONE : new SlotValues(Map.of(), contextVerbatim, left, parsed, rowVerbatim);
    }

    private static final SlotValues NONE = new SlotValues(Map.of(), Set.of(), Map.of(), Set.of(), Set.of());
}
