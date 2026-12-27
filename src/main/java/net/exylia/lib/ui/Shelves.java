package net.exylia.lib.ui;

import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Lays a list out on shelves: every line of the window opens with a card saying what stands on it (yours, for sale,
 * still to get), so the state of each row is read from its place and its own icon stays untouched.
 *
 * <pre>
 * sections:
 *   shelves:
 *     slots: "10-16,19-25,28-34"     # lines of the same width
 *     item_template:        { ... }
 *     shelf_owned_template: { ... }  # the card of the shelf "owned"; %shelf_count% is how many rows it holds
 *     shelf_gap_template:   { ... }  # what fills a line its rows do not reach the end of
 * </pre>
 *
 * <pre>{@code
 * session.entries(Shelves.SECTION, Shelves.of(section, rows, List.of("owned", "locked"),
 *         row -> "locked".equals(row.template()) ? "locked" : "owned"));
 * }</pre>
 *
 * @since 1.811.0
 */
public final class Shelves {

    /** The section that holds shelves by convention; a menu file without it draws the plugin's plain list. */
    public static final String SECTION = "shelves";

    private static final String SIGN = "shelf_";
    private static final String GAP = "shelf_gap";

    private Shelves() {
    }

    /**
     * Lays shelves out one under another; one that is empty is not drawn, and one that goes on keeps its card on
     * every line.
     *
     * @param section where they are drawn
     * @param shelves the rows of each, by the name its {@code shelf_<name>} template has, in order
     * @return the rows to hand to the section
     */
    public static @NotNull List<UiEntry> of(@NotNull UiSection section, @NotNull Map<String, List<UiEntry>> shelves) {
        int goods = width(section) - 1;
        List<UiEntry> placed = new ArrayList<>();
        shelves.forEach((name, rows) -> {
            for (int from = 0; from < rows.size(); from += goods) {
                List<UiEntry> line = rows.subList(from, Math.min(rows.size(), from + goods));
                placed.add(UiEntry.row().with("shelf_count", rows.size()).template(SIGN + name).build());
                placed.addAll(line);
                for (int gap = line.size(); gap < goods; gap++) {
                    placed.add(UiEntry.row().template(GAP).build());
                }
            }
        });
        return placed;
    }

    /**
     * Splits a list by the shelf each row stands on and lays it out. A row drawn with a template that ends in
     * {@code selected} comes first on its shelf.
     *
     * @param section where they are drawn
     * @param rows    every row
     * @param names   the shelves, in order; one a row names that is not here comes after them
     * @param shelf   which shelf a row stands on
     * @return the rows to hand to the section
     */
    public static @NotNull List<UiEntry> of(@NotNull UiSection section, @NotNull List<UiEntry> rows,
                                            @NotNull List<String> names, @NotNull Function<UiEntry, String> shelf) {
        Map<String, List<UiEntry>> shelves = new LinkedHashMap<>();
        names.forEach(name -> shelves.put(name, new ArrayList<>()));
        for (UiEntry row : rows) {
            List<UiEntry> line = shelves.computeIfAbsent(shelf.apply(row), name -> new ArrayList<>());
            if (row.template() != null && row.template().endsWith("selected")) {
                line.add(0, row);
            } else {
                line.add(row);
            }
        }
        return of(section, shelves);
    }

    /** How many slots stand side by side on the section's first line, its card included; two at least. */
    public static int width(@NotNull UiSection section) {
        List<Integer> slots = section.slots();
        int width = 1;
        while (width < slots.size() && slots.get(width) == slots.get(width - 1) + 1 && slots.get(width) % 9 != 0) {
            width++;
        }
        return Math.max(2, width);
    }

    /**
     * The rows that are about something, without cards, gaps or the lines an empty list shows: what a 2D screen
     * draws. Each says the template the chest draws it with as {@code row_template}.
     *
     * @param rows the section's rows, laid out or not
     * @return the goods alone, in order
     */
    public static @NotNull List<UiEntry> goods(@NotNull List<UiEntry> rows) {
        return goods(rows, UiEntry::item);
    }

    /**
     * The same, each bringing an item to be drawn with, such as the one
     * {@link UiSession#render(String, UiEntry) the chest draws}.
     *
     * @param rows  the section's rows, laid out or not
     * @param drawn the item of a row, or {@code null} for none
     * @return the goods alone, in order
     */
    public static @NotNull List<UiEntry> goods(@NotNull List<UiEntry> rows, @NotNull Function<UiEntry, ItemStack> drawn) {
        return rows.stream().filter(row -> row.value() != null).map(row -> stated(row, drawn.apply(row))).toList();
    }

    private static UiEntry stated(UiEntry row, @Nullable ItemStack item) {
        Map<String, String> values = new LinkedHashMap<>(row.values());
        values.putIfAbsent("row_template", row.template() == null ? "" : row.template());
        return new UiEntry(row.value(), values, row.formatted(), row.verbatim(), row.template(), item, row.live());
    }
}
