package net.exylia.lib.tablist.internal;

import net.exylia.lib.text.Lines;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * Where each cell of a tab grid goes and which cells changed. No packets here.
 *
 * <p>Every client, 1.8 included, lists at most 80 entries and fills them top
 * to bottom, then left to right, in 4 columns of 20 once there are 80. A grid
 * is 80 fake entries that sort before any real player, so it fills the list
 * and pushes the real players off its end. They sort first by
 * {@link #order(int)} on 1.21.2+, and below that by profile name: no team,
 * and a name starting with {@code !}, which sorts before every name a player
 * can have.
 */
final class TabGrid {

    static final int ROWS = 20, COLUMNS = 4, SLOTS = ROWS * COLUMNS;

    private static final UUID[] IDS = new UUID[SLOTS];

    static {
        for (int i = 0; i < SLOTS; i++) {
            IDS[i] = UUID.nameUUIDFromBytes(("ExyliaLib tab grid " + i).getBytes(StandardCharsets.UTF_8));
        }
    }

    private TabGrid() {
    }

    /** The profile name of a slot: fixed width, so names sort in slot order. */
    static String name(int slot) {
        return slot < 10 ? "!0" + slot : "!" + slot;
    }

    static UUID id(int slot) {
        return IDS[slot];
    }

    /** The list order of a slot on 1.21.2+: higher is listed first. */
    static int order(int slot) {
        return Integer.MAX_VALUE - slot;
    }

    /**
     * Lays columns out as slots: column {@code c}, row {@code r} is slot
     * {@code c * 20 + r}. A missing cell, or one that says {@link Lines#OMIT},
     * is blank; a column past the 4th or a row past the 20th is dropped.
     */
    static String[] cells(List<List<String>> columns) {
        String[] cells = new String[SLOTS];
        Arrays.fill(cells, "");
        for (int c = 0; c < Math.min(COLUMNS, columns.size()); c++) {
            List<String> column = columns.get(c);
            if (column == null) {
                continue;
            }
            for (int r = 0; r < Math.min(ROWS, column.size()); r++) {
                String cell = column.get(r);
                cells[c * ROWS + r] = cell == null || cell.contains(Lines.OMIT) ? "" : cell;
            }
        }
        return cells;
    }

    /** The slots whose text differs; every slot when nothing was shown before. */
    static int[] changed(String[] before, String[] after) {
        if (before == null) {
            int[] all = new int[SLOTS];
            Arrays.setAll(all, i -> i);
            return all;
        }
        int[] out = new int[SLOTS];
        int n = 0;
        for (int i = 0; i < SLOTS; i++) {
            if (!before[i].equals(after[i])) {
                out[n++] = i;
            }
        }
        return Arrays.copyOf(out, n);
    }
}
