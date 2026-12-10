package net.exylia.lib.util.loot.internal;

import net.exylia.lib.item.internal.CustomItems;
import net.exylia.lib.util.loot.LootEntry;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.function.BiConsumer;

/**
 * The compact grammar a loot table is written in inside a config file.
 *
 * <pre>{@code
 * MATERIAL MIN MAX WEIGHT [TIER]
 * DIAMOND_SWORD 1 1 5 RARE
 * SPLASH:HEALING 1 2 20
 * nexo:ruby_sword 1 1 2 EPIC
 * bytes:AAAB... 1 1 10
 * DIAMOND_SWORD{SHARPNESS:2,FIRE_ASPECT:1} 1 1 4
 * }</pre>
 *
 * <p>Everything here is decided before an item is built, so the whole grammar —
 * the token count, the numbers, the tier, what gets skipped — is tested against
 * a stand-in {@link LootItems} and never needs a server.
 *
 * <p>A bad line is skipped and reported, never fatal. One typo in a fifty-line
 * pool costs that line; refusing the file would cost the event.
 */
public final class LootLines {

    private LootLines() {
        throw new AssertionError("No instances.");
    }

    /** How many tokens a line must have before the optional tier. */
    private static final int REQUIRED_TOKENS = 4;

    /** The prefix of a serialised item, which is kept as written (Base64 is case-sensitive). */
    private static final String BYTES = "bytes:";

    /**
     * Reads one line.
     *
     * @param line     the line as written
     * @param items    how a token becomes an item
     * @param problems told what was wrong with the line, if anything
     * @return the entry, or {@code null} when the line could not be read
     */
    public static @Nullable LootEntry parse(@Nullable String line,
                                            @NotNull LootItems items,
                                            @NotNull BiConsumer<String, String> problems) {
        if (line == null || line.isBlank()) {
            return null;
        }
        String written = line.trim();
        // Limit five so a tier written with spaces survives whole, as commons
        // allowed and some tables use.
        String[] parts = written.split("\\s+", REQUIRED_TOKENS + 1);
        if (parts.length < REQUIRED_TOKENS) {
            problems.accept(written, "expected at least " + REQUIRED_TOKENS + " tokens");
            return null;
        }

        int min;
        int max;
        double weight;
        try {
            min = Integer.parseInt(parts[1]);
            max = Integer.parseInt(parts[2]);
            weight = Double.parseDouble(parts[3]);
        } catch (NumberFormatException notANumber) {
            problems.accept(written, "amounts and weight must be numbers");
            return null;
        }

        if (min <= 0 || max < min || weight <= 0) {
            problems.accept(written, "amounts must be positive, the range in order, the weight above zero");
            return null;
        }

        String snapshot;
        if (parts[0].regionMatches(true, 0, BYTES, 0, BYTES.length())) {
            // A whole item, as Loot.line writes one that carries a name, lore or enchantments.
            snapshot = BYTES + parts[0].substring(BYTES.length());
            if (items.build(snapshot) == null) {
                problems.accept(written, "the stored item could not be read");
                return null;
            }
        } else if (CustomItems.isCustom(parts[0])) {
            // Kept by id and built when it is rolled: ItemsAdder and Oraxen
            // load after the tables are read, and a stored copy would miss
            // every later change to the pack.
            snapshot = parts[0].trim();
        } else {
            String token = parts[0].toUpperCase(Locale.ROOT);
            // MATERIAL{NAME:LEVEL,...}: the item with those enchantments (1.756.0).
            String enchantments = null;
            int open = token.indexOf('{');
            if (open > 0 && token.endsWith("}")) {
                enchantments = token.substring(open + 1, token.length() - 1);
                token = token.substring(0, open);
            }
            ItemStack item = items.of(token);
            if (item == null) {
                problems.accept(written, "nothing named \"" + token + "\"");
                return null;
            }
            if (enchantments != null && !enchantments.isBlank()) {
                for (String part : enchantments.split(",")) {
                    String[] pair = part.trim().split(":");
                    int level;
                    try {
                        level = pair.length == 2 ? Integer.parseInt(pair[1].trim()) : -1;
                    } catch (NumberFormatException notANumber) {
                        level = -1;
                    }
                    if (level < 1) {
                        problems.accept(written, "an enchantment is written NAME:LEVEL, got \"" + part.trim() + "\"");
                        return null;
                    }
                    if (!items.enchant(item, pair[0].trim(), level)) {
                        problems.accept(written, "no enchantment called \"" + pair[0].trim() + "\"");
                        return null;
                    }
                }
            }
            snapshot = items.snapshot(item);
        }

        return LootEntry.item(snapshot)
                .minAmount(min)
                .maxAmount(max)
                .weight(weight)
                .tier(parts.length > REQUIRED_TOKENS ? parts[REQUIRED_TOKENS].toUpperCase(Locale.ROOT) : null)
                .build();
    }

    /**
     * Writes an entry back in the grammar {@link #parse} reads.
     *
     * <p>A stored item that is nothing but its material is written as the
     * material name, so a table saved from an editor stays readable; anything
     * else is written as its {@code bytes:} snapshot. A weight is written
     * without a trailing {@code .0}.
     *
     * @param entry the entry
     * @param items how a stored item is read
     * @return the line, or {@code null} for an entry the grammar cannot hold:
     *         a command or money line, an item line with no item, or a head
     * @since 1.433.0
     */
    public static @Nullable String write(@NotNull LootEntry entry, @NotNull LootItems items) {
        String snapshot = entry.itemSnapshot();
        if (!entry.isItem() || snapshot == null || snapshot.isBlank()) {
            return null;
        }
        String token;
        if (snapshot.regionMatches(true, 0, BYTES, 0, BYTES.length())) {
            String plain = items.plainName(snapshot);
            token = plain != null ? plain : snapshot;
        } else if (CustomItems.isCustom(snapshot)
                || items.of(snapshot.toUpperCase(Locale.ROOT)) != null) {
            token = snapshot;
        } else {
            return null;
        }
        String weight = java.math.BigDecimal.valueOf(entry.weight()).stripTrailingZeros().toPlainString();
        String line = token + " " + entry.minAmount() + " " + Math.max(entry.minAmount(), entry.maxAmount())
                + " " + weight;
        return entry.tier() == null || entry.tier().isBlank() ? line : line + " " + entry.tier();
    }
}
