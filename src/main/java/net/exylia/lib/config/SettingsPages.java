package net.exylia.lib.config;

import net.exylia.lib.action.ActionResult;
import net.exylia.lib.action.PluginActions;
import net.exylia.lib.ui.ClickKind;
import net.exylia.lib.ui.PluginMenus;
import net.exylia.lib.ui.UiKeys;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * The wiring every plugin's settings screens repeat, around {@link ConfigEdits}: a hub with one card per page,
 * each page a menu of hand-written cards (guide: {@code docs/config-menus.md}, "Settings pages").
 *
 * <pre>{@code
 * SettingsPages settings = SettingsPages.of(plugin, GraveSettings::file, menus, "menus/admin/settings")
 *         .page("graves", "graves.expire-time", "graves.max-per-player")   // the keys its hub card shows
 *         .page("collect", "collect.right-click", "collect.shared-window");
 * settings.register(actions, Permissions.ADMIN);
 * }</pre>
 *
 * <p>Page {@code p} is the menu {@code <hub>_<p>}; its values are {@code %p_<key>%} ({@link ConfigEdits#placeholders}),
 * and the hub carries each page's listed keys under the same names. Actions: {@code settings_hub} opens the hub,
 * {@code settings_page <p>} a page, {@code setting <p> <key>} is every card's click ({@link ConfigEdits#card}).
 *
 * @since 1.785.0
 */
public final class SettingsPages {

    private final Plugin plugin;
    private final Supplier<? extends ConfigFile<?>> file;
    private final PluginMenus menus;
    private final String hub;
    private final Map<String, List<String>> pages = new LinkedHashMap<>();
    private Supplier<Map<String, Object>> hubValues = Map::of;

    private SettingsPages(Plugin plugin, Supplier<? extends ConfigFile<?>> file, PluginMenus menus, String hub) {
        this.plugin = plugin;
        this.file = file;
        this.menus = menus;
        this.hub = hub;
    }

    /**
     * @param file  the {@code Configs.define} file the pages edit, read on every call
     * @param menus the plugin's menus
     * @param hub   the hub's menu id; pages are {@code <hub>_<page>}
     */
    public static @NotNull SettingsPages of(@NotNull Plugin plugin, @NotNull Supplier<? extends ConfigFile<?>> file,
                                            @NotNull PluginMenus menus, @NotNull String hub) {
        return new SettingsPages(plugin, file, menus, hub);
    }

    /** Adds a page, with the keys its hub card shows (none: the card shows no value). */
    public @NotNull SettingsPages page(@NotNull String id, @NotNull String... hubKeys) {
        pages.put(id, List.of(hubKeys));
        return this;
    }

    /** More values for the hub, such as a toggle the plugin words itself; read on each open. */
    public @NotNull SettingsPages hubValues(@NotNull Supplier<Map<String, Object>> values) {
        this.hubValues = values;
        return this;
    }

    /** The edits of the file, for a page the plugin opens itself. */
    public @NotNull ConfigEdits edits() {
        return ConfigEdits.of(plugin, file);
    }

    public void openHub(@NotNull Player admin) {
        ConfigEdits edits = edits();
        Map<String, Object> context = new LinkedHashMap<>();
        pages.forEach((id, keys) -> {
            if (!keys.isEmpty()) context.putAll(edits.placeholders(id + "_", keys));
        });
        context.putAll(hubValues.get());
        menus.open(admin, hub, context);
    }

    /** Opens a page; an unknown page does nothing. */
    public void openPage(@NotNull Player admin, @NotNull String page) {
        if (pages.containsKey(page)) menus.open(admin, hub + "_" + page, new LinkedHashMap<>(edits().placeholders(page + "_")));
    }

    /** A card's click on a page, which reopens the page after a prompt; an unknown page does nothing. */
    public void click(@NotNull Player admin, @NotNull String page, @NotNull String key, @Nullable ClickKind click) {
        if (pages.containsKey(page)) edits().card(admin, key, click, () -> openPage(admin, page));
    }

    /** Registers {@code settings_hub}, {@code settings_page <page>} and {@code setting <page> <key>}. */
    public @NotNull SettingsPages register(@NotNull PluginActions actions, @NotNull String permission) {
        actions.registerSync("settings_hub", permission, (ctx, args) -> {
            openHub(ctx.player());
            return ActionResult.success();
        });
        actions.registerSync("settings_page", permission, (ctx, args) -> {
            openPage(ctx.player(), args.string(0, ""));
            return ActionResult.success();
        });
        actions.registerSync("setting", permission, (ctx, args) -> {
            click(ctx.player(), args.string(0, ""), args.string(1, ""), ctx.get(UiKeys.CLICK).orElse(null));
            return ActionResult.success();
        });
        return this;
    }
}
