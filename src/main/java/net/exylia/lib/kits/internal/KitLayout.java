package net.exylia.lib.kits.internal;

import net.exylia.lib.util.editor.Loadout;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Where a player put each of a kit's stacks: for every loadout position, the
 * kit position its stack came from, or {@code -1}.
 *
 * <p>A layout holds positions, never items. A claim always hands over the
 * kit's current items, so a kit whose enchantments change still arrives
 * changed, in the player's places. A layout that no longer covers exactly the
 * kit's occupied positions (a stack was added or removed) is stale and the kit
 * arrives in its own order.
 *
 * <p>Pure data: no Bukkit, so the rules are unit-tested.
 */
@ApiStatus.Internal
public final class KitLayout {

    private final int[] sourceAt;

    private KitLayout(int[] sourceAt) {
        this.sourceAt = sourceAt;
    }

    /**
     * A layout from what a player arranged.
     *
     * @param sources  for each loadout position, the kit position of the stack
     *                 now there, or {@code null} when empty
     * @param occupied the kit positions that hold a stack
     * @return the layout, or {@code null} when it is not a rearrangement: a
     *         stack missing, seen twice, not the kit's, or something other
     *         than the kit's own piece in an armour slot
     */
    public static @Nullable KitLayout capture(@NotNull List<Integer> sources, @NotNull Set<Integer> occupied) {
        int[] sourceAt = new int[Loadout.SIZE];
        Arrays.fill(sourceAt, -1);
        Set<Integer> seen = new HashSet<>();
        for (int position = 0; position < sources.size(); position++) {
            Integer source = sources.get(position);
            if (source == null) continue;
            if (position >= Loadout.SIZE || !occupied.contains(source) || !seen.add(source)) return null;
            // An armour slot wears only the piece the kit puts there.
            if (position < Loadout.ARMOR_COUNT && source != position) return null;
            sourceAt[position] = source;
        }
        return seen.equals(occupied) ? new KitLayout(sourceAt) : null;
    }

    /**
     * Whether this layout still fits a kit.
     *
     * @param occupied the kit positions that hold a stack now
     * @return whether it covers each exactly once
     */
    public boolean fits(@NotNull Set<Integer> occupied) {
        Set<Integer> seen = new HashSet<>();
        for (int source : sourceAt) {
            if (source >= 0) seen.add(source);
        }
        return seen.equals(occupied);
    }

    /**
     * The kit's items in this layout's places, or in their own when the layout
     * no longer fits.
     *
     * @param items the kit, in loadout order; {@code null} entries are empty
     * @param <T>   the item type
     * @return a new list, one entry per loadout position up to the last item
     */
    public <T> @NotNull List<T> arrange(@NotNull List<T> items) {
        if (!fits(occupied(items))) return new ArrayList<>(items);
        List<T> arranged = new ArrayList<>(Loadout.SIZE);
        int last = -1;
        for (int position = 0; position < Loadout.SIZE; position++) {
            int source = sourceAt[position];
            arranged.add(source < 0 ? null : items.get(source));
            if (source >= 0) last = position;
        }
        return new ArrayList<>(arranged.subList(0, last + 1));
    }

    /**
     * The positions of a kit that hold something.
     *
     * @param items the kit, in loadout order
     * @param <T>   the item type
     * @return the occupied positions
     */
    public static <T> @NotNull Set<Integer> occupied(@NotNull List<T> items) {
        Set<Integer> occupied = new HashSet<>();
        for (int position = 0; position < items.size() && position < Loadout.SIZE; position++) {
            if (items.get(position) != null) occupied.add(position);
        }
        return occupied;
    }

    /**
     * The stored form: the source of every position, comma separated, the
     * empty tail dropped.
     *
     * @return the text
     */
    public @NotNull String encode() {
        int last = sourceAt.length - 1;
        while (last >= 0 && sourceAt[last] < 0) last--;
        StringBuilder text = new StringBuilder();
        for (int position = 0; position <= last; position++) {
            if (position > 0) text.append(',');
            text.append(sourceAt[position]);
        }
        return text.toString();
    }

    /**
     * Reads the stored form back.
     *
     * @param text what {@link #encode} wrote
     * @return the layout, or {@code null} when the text is not one
     */
    public static @Nullable KitLayout decode(@Nullable String text) {
        if (text == null || text.isBlank()) return null;
        String[] parts = text.split(",");
        if (parts.length > Loadout.SIZE) return null;
        List<Integer> sources = new ArrayList<>(parts.length);
        Set<Integer> occupied = new HashSet<>();
        try {
            for (String part : parts) {
                int source = Integer.parseInt(part.trim());
                sources.add(source < 0 ? null : source);
                if (source >= 0) occupied.add(source);
            }
        } catch (NumberFormatException broken) {
            return null;
        }
        return capture(sources, occupied);
    }
}
