package net.exylia.lib.tablist;

import net.exylia.lib.tablist.internal.TabRuntime;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.ToIntFunction;

/**
 * One plugin's tab list. Obtained from {@link TabLists#of}.
 *
 * <p>Every function returns MiniMessage text with palette tokens ({@code <nl>}
 * or a newline breaks a line) and is parsed whole, so a value it splices in
 * must not carry tags a player chose: build it with
 * {@link net.exylia.lib.placeholder.Placeholders#applySafe}, or pass a
 * template to {@link #header(String)}, {@link #footer(String)} or
 * {@link #name(String)}. It is resolved per player on that player's
 * entity thread, so it may read the player freely. Nothing is resent while the
 * rendered text is unchanged. A function that throws is reported once and its
 * field keeps the last value.
 *
 * @since 1.633.0
 */
public final class PluginTabList {

    private final String pluginName;
    private final Set<UUID> removed = ConcurrentHashMap.newKeySet();
    private volatile Function<Player, String> header;
    private volatile Function<Player, String> footer;
    private volatile Function<Player, String> name;
    private volatile ToIntFunction<Player> order;
    private volatile Function<Player, List<List<String>>> grid;
    private volatile Duration interval = Duration.ofSeconds(1);

    /** Internal: use {@link TabLists#of}. */
    public PluginTabList(@NotNull String pluginName) {
        this.pluginName = pluginName;
    }

    /**
     * Sets the header.
     *
     * @param header text per viewer
     * @return this
     */
    public @NotNull PluginTabList header(@NotNull Function<Player, String> header) {
        this.header = header;
        return changed();
    }

    /**
     * Sets the footer.
     *
     * @param footer text per viewer
     * @return this
     */
    public @NotNull PluginTabList footer(@NotNull Function<Player, String> footer) {
        this.footer = footer;
        return changed();
    }

    /**
     * Sets how each player is listed. The listed name is one per player, not
     * per viewer: the function receives the player being listed.
     *
     * @param name the listed name of a player
     * @return this
     */
    public @NotNull PluginTabList name(@NotNull Function<Player, String> name) {
        this.name = name;
        return changed();
    }

    /**
     * Sets the header from a template: its placeholders are resolved for each
     * viewer and their values keep only their colours
     * ({@link net.exylia.lib.placeholder.Placeholders#applySafe}). Prefer it to
     * the function form whenever a placeholder can answer text a player chose.
     *
     * @param template MiniMessage text with placeholders
     * @return this
     * @since 1.785.0
     */
    public @NotNull PluginTabList header(@NotNull String template) {
        return header(player -> net.exylia.lib.placeholder.Placeholders.applySafe(template, player));
    }

    /**
     * Sets the footer from a template, as {@link #header(String)}.
     *
     * @param template MiniMessage text with placeholders
     * @return this
     * @since 1.785.0
     */
    public @NotNull PluginTabList footer(@NotNull String template) {
        return footer(player -> net.exylia.lib.placeholder.Placeholders.applySafe(template, player));
    }

    /**
     * Sets how each player is listed from a template resolved for the listed
     * player, as {@link #header(String)}. A listed name is seen by everyone.
     *
     * @param template MiniMessage text with placeholders
     * @return this
     * @since 1.785.0
     */
    public @NotNull PluginTabList name(@NotNull String template) {
        return name(player -> net.exylia.lib.placeholder.Placeholders.applySafe(template, player));
    }

    /**
     * Sets the order of the list: a higher value is listed first. Needs
     * Paper 1.21.2+ and is ignored below that (see {@code docs/tablist.md}).
     *
     * @param order the rank of a player
     * @return this
     */
    public @NotNull PluginTabList order(@NotNull ToIntFunction<Player> order) {
        this.order = order;
        return changed();
    }

    /**
     * Fills the whole list with text, as the classic HCF tab: 4 columns of 20
     * cells, per viewer. Each inner list is a column, top to bottom; a column
     * or cell left out, or a cell that answers
     * {@link net.exylia.lib.text.Lines#OMIT}, is blank. While a grid is up the
     * real players drop off the list (it only ever shows 80 entries); the
     * header and footer stay. Only the cells whose text changed are resent.
     * Needs PacketEvents; without it nothing is drawn. See
     * {@code docs/tablist.md}.
     *
     * @param columns the columns for a viewer, up to 4 of up to 20 cells, or
     *                {@code null} for no grid for that viewer
     * @return this
     * @since 1.796.0
     */
    public @NotNull PluginTabList grid(@NotNull Function<Player, List<List<String>>> columns) {
        this.grid = columns;
        return changed();
    }

    /**
     * Sets the grid from templates resolved for each viewer, as
     * {@link #header(String)}: each cell keeps only the colours of its values.
     *
     * @param columns up to 4 columns of up to 20 templates
     * @return this
     * @since 1.796.0
     */
    public @NotNull PluginTabList grid(@NotNull List<List<String>> columns) {
        return grid(player -> {
            List<List<String>> out = new ArrayList<>(columns.size());
            for (List<String> column : columns) {
                List<String> cells = new ArrayList<>(column.size());
                for (String cell : column) {
                    cells.add(net.exylia.lib.placeholder.Placeholders.applySafe(cell, player));
                }
                out.add(cells);
            }
            return out;
        });
    }

    /**
     * Sets how often everything is re-resolved. Default one second, minimum
     * one tick. The fastest interval among all plugins is used.
     *
     * @param interval the period
     * @return this
     */
    public @NotNull PluginTabList every(@NotNull Duration interval) {
        this.interval = interval;
        return changed();
    }

    /**
     * Stops this plugin from managing one player's tab list and puts them
     * back to vanilla (or to another plugin's values). Forgotten on quit.
     *
     * @param player the player
     */
    public void remove(@NotNull Player player) {
        removed.add(player.getUniqueId());
        TabRuntime.refresh(player);
    }

    private PluginTabList changed() {
        TabRuntime.reschedule();
        return this;
    }

    // Read by the runtime.
    public @NotNull String pluginName() { return pluginName; }
    public Function<Player, String> header() { return header; }
    public Function<Player, String> footer() { return footer; }
    public Function<Player, String> name() { return name; }
    public ToIntFunction<Player> order() { return order; }
    public Function<Player, List<List<String>>> grid() { return grid; }
    public @NotNull Duration interval() { return interval; }
    public boolean removed(@NotNull UUID id) { return removed.contains(id); }
    public void forget(@NotNull UUID id) { removed.remove(id); }
}
