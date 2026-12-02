package net.exylia.lib.imports.internal;

import net.exylia.lib.action.ActionResult;
import net.exylia.lib.action.Actions;
import net.exylia.lib.action.PluginActions;
import net.exylia.lib.imports.ImportPlan;
import net.exylia.lib.imports.ImportSource;
import net.exylia.lib.input.Inputs;
import net.exylia.lib.input.PluginInputs;
import net.exylia.lib.task.Tasks;
import net.exylia.lib.text.Lines;
import net.exylia.lib.text.Lore;
import net.exylia.lib.text.Phrases;
import net.exylia.lib.text.Text;
import net.exylia.lib.text.Values;
import net.exylia.lib.ui.PluginMenus;
import net.exylia.lib.ui.UiEntry;
import net.exylia.lib.ui.UiKeys;
import net.exylia.lib.ui.UiSession;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Files;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The two import screens: a plugin's sources, and one source's preview with
 * the button that imports it.
 *
 * <p>Compiled into the library's one {@link PluginMenus}, in the server's
 * language. What a screen is about (the plugin, the source, the read plan)
 * travels in the menu context, never in a per-player map.
 */
public final class ImportMenu {

    static final String SOURCES = "import_sources";
    static final String PREVIEW = "import_preview";

    private static final String PLUGIN_KEY = "import_plugin";
    private static final String SOURCE_KEY = "import_source";
    private static final String PLAN_KEY = "import_plan";
    private static final int SHOWN = 6;

    private static final String BACK_HEAD = "basehead-eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvMjIzZmI2NzQyOTcxNmIyMWJjNmU4ZTdkNjY5Y2VkZGY2NWIxM2UwNzkwYTVjZTU1YjJlMDc3YjgyZDE5ZTEyNCJ9fX0=";
    private static final String PREVIOUS_HEAD = "basehead-eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvZGExZDU1YjNmOTg5NDEwYTM0NzUyNjUwZTI0OGM5YjZjMTc4M2E3ZWMyYWEzZmQ3Nzg3YmRjNGQwZTYzN2QzOSJ9fX0=";
    private static final String NEXT_HEAD = "basehead-eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvZmE4N2UzZDk2ZTFjZmViOWNjZmIzYmE1M2EyMTdmYWY1MjQ5ZTI4NTUzM2IyNzFhMmZiMjg0YzMwZGJkOTgyOSJ9fX0=";

    private static volatile @Nullable Plugin library;
    private static volatile @Nullable PluginMenus menus;

    /** A source on the sources screen. */
    record Card(String plugin, String source) {
    }

    private ImportMenu() {
    }

    // ---------------------------------------------------------------- lifecycle

    /**
     * Registers the actions. Once, before the screens are loaded.
     *
     * @param plugin    the library
     * @param namespace the library's menu and action namespace
     */
    public static void init(@NotNull Plugin plugin, @NotNull String namespace) {
        library = plugin;
        PluginActions actions = Actions.of(plugin, namespace);
        actions.registerSync("import_preview", (context, arguments) -> {
            ImportRuntime runtime = ImportRuntime.find(arguments.string(0, ""));
            if (runtime == null || !runtime.allowed(context.player())) return ActionResult.stop("no imports");
            ImportSource source = runtime.source(arguments.string(1, ""));
            if (source == null) return ActionResult.stop("no source");
            context.player().closeInventory();
            runtime.run(context.player(), source.id(), net.exylia.lib.imports.Imports.Mode.PREVIEW);
            return ActionResult.success();
        });
        actions.registerSync("import_back", (context, arguments) -> {
            ImportRuntime runtime = ImportRuntime.find(arguments.string(0, ""));
            if (runtime == null) return ActionResult.stop("no imports");
            Consumer<Player> back = runtime.backTo();
            if (back != null) back.accept(context.player());
            else context.player().closeInventory();
            return ActionResult.success();
        });
        actions.registerSync("import_sources", (context, arguments) -> {
            ImportRuntime runtime = ImportRuntime.find(arguments.string(0, ""));
            if (runtime == null || !runtime.allowed(context.player())) return ActionResult.stop("no imports");
            sources(context.player(), runtime);
            return ActionResult.success();
        });
        actions.registerSync("import_confirm", (context, arguments) -> {
            UiSession session = context.require(UiKeys.SESSION);
            ImportRuntime runtime = session.context(PLUGIN_KEY, String.class).map(ImportRuntime::find).orElse(null);
            ImportSource source = runtime == null ? null
                    : session.context(SOURCE_KEY, String.class).map(runtime::source).orElse(null);
            ImportPlan plan = session.context(PLAN_KEY, ImportPlan.class).orElse(null);
            if (runtime == null || source == null || plan == null) return ActionResult.stop("no plan");
            confirm(context.player(), runtime, source, plan);
            return ActionResult.success();
        });
    }

    /** Compiles the screens into the library's menus. */
    public static void load(@NotNull PluginMenus target) {
        menus = target;
        target.load(SOURCES, sourcesScreen());
        target.load(PREVIEW, previewScreen());
    }

    /** Forgets the screens, when the library disables. */
    public static void release() {
        menus = null;
        library = null;
    }

    // ---------------------------------------------------------------- opening

    static void sources(Player viewer, ImportRuntime runtime) {
        Map<String, Object> context = new HashMap<>();
        context.put(PLUGIN_KEY, runtime.plugin().getName());
        context.put("import_has_back", runtime.backTo() != null);
        context.put("import_count", runtime.sources().size());
        show(viewer, SOURCES, context, () -> rows(runtime));
    }

    static List<UiEntry> rows(ImportRuntime runtime) {
        List<UiEntry> rows = new ArrayList<>();
        for (ImportSource source : runtime.sources()) {
            boolean found = Files.isDirectory(runtime.folder(source));
            boolean running = Bukkit.getPluginManager().isPluginEnabled(source.folder());
            long before = runtime.importedAt(source.id());
            String state = !found ? Phrases.tr("{muted}not found")
                    : running ? Phrases.tr("{success}installed") : Phrases.tr("{success}files found");
            rows.add(UiEntry.of(new Card(runtime.plugin().getName(), source.id()))
                    .with(PLUGIN_KEY, runtime.plugin().getName())
                    .with("import_id", source.id())
                    .with("import_name", source.name())
                    .with("import_icon", source.icon())
                    .with("import_folder", "plugins/" + source.folder())
                    .withFormatted("import_about", about(source))
                    .withFormatted("import_state", state)
                    .withFormatted("import_before", before > 0 ? "{warning}" + date(before) : Phrases.tr("{muted}never"))
                    .template(found ? null : "missing")
                    .build());
        }
        return rows;
    }

    static void preview(Player viewer, ImportRuntime runtime, ImportSource source, ImportPlan plan) {
        Map<String, Object> context = new HashMap<>();
        context.put(PLUGIN_KEY, runtime.plugin().getName());
        context.put(SOURCE_KEY, source.id());
        context.put(PLAN_KEY, plan);
        context.put("import_name", source.name());
        context.put("import_icon", source.icon());
        context.put("import_about", about(source));
        context.put("import_folder", Values.inert("plugins/" + source.folder()));
        long before = runtime.importedAt(source.id());
        context.put("import_before", before > 0 ? Lines.join(List.of("",
                "{warning}{icon:warning} " + Phrases.tr("Imported before"),
                " {letters}" + Phrases.tr("Imported here on {0}.", date(before)),
                " {letters}" + Phrases.tr("Running it again keeps what is here."))) : Lines.OMIT);
        List<String> found = new ArrayList<>();
        for (ImportPlan.Count count : plan.found()) {
            found.add("  {letters_black}· {letters}" + Values.inert(count.label()) + "{letters_black}: {info}" + count.count());
        }
        context.put("import_found", Lines.join(found));
        List<String> out = new ArrayList<>();
        for (String note : plan.notes()) out.add(" {letters}" + Values.inert(cut(note)));
        if (!plan.skipped().isEmpty()) {
            if (!out.isEmpty()) out.add("");
            out.add("  {letters_black}· {warning}" + Phrases.tr("Entries left out") + "{letters_black}: {warning}" + plan.skipped().size());
            for (String line : plan.skipped().subList(0, Math.min(SHOWN, plan.skipped().size()))) {
                out.add("  {letters_black}· {muted}" + Values.inert(cut(line)));
            }
            if (plan.skipped().size() > SHOWN) {
                out.add("  {letters_black}· {muted}" + Phrases.tr("+{0} more in the report", plan.skipped().size() - SHOWN));
            }
        }
        if (out.isEmpty()) out.add(" {letters}" + Phrases.tr("Everything found is imported."));
        context.put("import_left", Lines.join(out));
        context.put("import_report", Values.inert(runtime.reportName(source)));
        show(viewer, PREVIEW, context, null);
    }

    private static void confirm(Player player, ImportRuntime runtime, ImportSource source, ImportPlan plan) {
        PluginInputs inputs = Inputs.of(runtime.plugin());
        List<String> parts = new ArrayList<>();
        for (ImportPlan.Count count : plan.found()) parts.add(count.count() + " " + count.label());
        String prompt = Phrases.tr("Import {0} from {1}?", Text.escape(String.join(", ", parts)), source.name());
        player.closeInventory();
        inputs.answered(player, inputs.confirm(player, prompt).open(), yes -> {
            if (yes) runtime.confirmed(player, source, plan);
            else preview(player, runtime, source, plan);
        }, () -> preview(player, runtime, source, plan));
    }

    private static void show(Player viewer, String id, Map<String, Object> context,
                             @Nullable java.util.function.Supplier<List<UiEntry>> rows) {
        Plugin plugin = library;
        PluginMenus current = menus;
        if (plugin == null || current == null) return;
        Tasks.of(plugin).runAtEntity(viewer, () -> {
            if (!viewer.isOnline()) return;
            if (rows == null) current.open(viewer, id, context);
            else current.open(viewer, id, context, rows);
        });
    }

    private static String about(ImportSource source) {
        if (source.about().isEmpty()) return Lines.OMIT;
        List<String> lines = new ArrayList<>();
        for (String line : source.about()) lines.add(" {letters}" + Values.inert(line));
        return Lines.join(lines);
    }

    private static String cut(String line) {
        return line.length() > 40 ? line.substring(0, 39) + "…" : line;
    }

    private static String date(long millis) {
        return DateFormat.getDateInstance(DateFormat.MEDIUM).format(new Date(millis));
    }

    // ---------------------------------------------------------------- definitions

    static YamlConfiguration sourcesScreen() {
        YamlConfiguration yaml = frame(Phrases.tr("{primary}&lMIGRATION {letters_black}» {highlight}%import_plugin% {muted}%current_page%/%total_pages%"), 36);
        yaml.set("filler.pagination.material", "LIGHT_GRAY_STAINED_GLASS_PANE");
        yaml.set("filler.pagination.hide_tooltip", false);
        yaml.set("filler.pagination.name", Phrases.tr("{muted}No more sources"));
        yaml.set("filler.pagination.lore", List.of(Phrases.tr("{letters_black}Only plugins this one can read are listed.")));
        yaml.set("pagination.slots", "10-16,19-25");
        arrow(yaml, "previous", 30, PREVIOUS_HEAD, Lore.name(Lore.Tone.ERROR, Phrases.tr("Page"), "← " + Phrases.tr("Previous")), "previous_page");
        arrow(yaml, "next", 32, NEXT_HEAD, Lore.name(Lore.Tone.SUCCESS, Phrases.tr("Page"), Phrases.tr("Next") + " →"), "next_page");
        item(yaml, "header", 4, "HOPPER", Lore.name(Lore.Tone.PRIMARY, Phrases.tr("Migration")), Lore.of(Lore.Tone.PRIMARY)
                .subtitle(Phrases.tr("Import from another plugin"))
                .section(Phrases.tr("Information"))
                .line(Phrases.tr(" {letters}Brings a server's data over"))
                .line(Phrases.tr(" {letters}from the plugin it used before."))
                .line(Phrases.tr(" {letters}You see a {highlight}preview {letters}first."))
                .lines(), List.of());
        yaml.set("pagination.item_template.material", "%import_icon%");
        yaml.set("pagination.item_template.name", Lore.name(Lore.Tone.INFO, Phrases.tr("Import"), "%import_name%"));
        yaml.set("pagination.item_template.lore", Lore.of(Lore.Tone.INFO).subtitle(Phrases.tr("Source plugin"))
                .section(Phrases.tr("Information")).line("%import_about%")
                .section("✦", Phrases.tr("Status"))
                .stat("chest", "info", Phrases.tr("Folder"), "%import_folder%")
                .stat("redstone", "info", Phrases.tr("State"), "%import_state%")
                .stat("clock", "info", Phrases.tr("Imported"), "%import_before%")
                .action(Phrases.tr("Click to preview"))
                .note(Phrases.tr("Nothing is written until you confirm."))
                .lines());
        yaml.set("pagination.item_template.actions", List.of("exylialib:import_preview %import_plugin% %import_id%"));
        yaml.set("pagination.missing_template.material", "GRAY_DYE");
        yaml.set("pagination.missing_template.name", "{letters}" + Phrases.tr("Import") + " {letters_black}▸ {muted}%import_name%");
        yaml.set("pagination.missing_template.lore", Lore.of(Lore.Tone.INFO).subtitle(Phrases.tr("Source plugin · not found"))
                .section(Phrases.tr("Information")).line("%import_about%")
                .line(Phrases.tr(" {letters}Copy its folder into {highlight}%import_folder%"))
                .line(Phrases.tr(" {letters}to import it, no need to run it."))
                .lines());
        item(yaml, "back", 31, BACK_HEAD, Lore.name(Lore.Tone.ERROR, Phrases.tr("Back"), Phrases.tr("Admin panel")),
                List.of("{error}{icon:click} " + Phrases.tr("Click to go back")), List.of("exylialib:import_back %import_plugin%"));
        yaml.set("items.back.sound", "minecraft:item.bundle.remove_one|1.0|0.5");
        yaml.set("items.back.condition", "%import_has_back% == true");
        return yaml;
    }

    static YamlConfiguration previewScreen() {
        YamlConfiguration yaml = frame(Phrases.tr("{primary}&lIMPORT {letters_black}» {highlight}%import_name%"), 27);
        yaml.set("type", "SIMPLE");
        item(yaml, "header", 4, "%import_icon%", Lore.name(Lore.Tone.INFO, "%import_name%"), Lore.of(Lore.Tone.INFO)
                .subtitle(Phrases.tr("Import preview"))
                .section(Phrases.tr("Information")).line("%import_about%")
                .section("✦", Phrases.tr("Status"))
                .stat("chest", "info", Phrases.tr("Read from"), "%import_folder%")
                .line("%import_before%")
                .lines(), List.of());
        item(yaml, "found", 12, "CHEST", Lore.name(Lore.Tone.INFO, Phrases.tr("Import"), Phrases.tr("What comes over")),
                Lore.of(Lore.Tone.INFO).subtitle(Phrases.tr("Found in the source"))
                        .section("✦", Phrases.tr("Found")).line("%import_found%")
                        .lines(), List.of());
        item(yaml, "left", 13, "PAPER", Lore.name(Lore.Tone.WARNING, Phrases.tr("Import"), Phrases.tr("Worth knowing")),
                Lore.of(Lore.Tone.WARNING).subtitle(Phrases.tr("Notes and what stays behind"))
                        .section(Phrases.tr("Information")).line("%import_left%")
                        .section("✦", Phrases.tr("Report"))
                        .line(" {letters}%import_report%")
                        .lines(), List.of());
        item(yaml, "go", 14, "LIME_DYE", Lore.name(Lore.Tone.SUCCESS, Phrases.tr("Import"), Phrases.tr("Import now")),
                Lore.of(Lore.Tone.SUCCESS).subtitle(Phrases.tr("Migration"))
                        .section(Phrases.tr("Information"))
                        .line(Phrases.tr(" {letters}Writes what this screen lists."))
                        .line(Phrases.tr(" {letters}Files it replaces are {highlight}backed up{letters}."))
                        .action(Phrases.tr("Click to import"))
                        .note(Phrases.tr("You will be asked to confirm."))
                        .lines(), List.of("exylialib:import_confirm"));
        item(yaml, "back", 22, BACK_HEAD, Lore.name(Lore.Tone.ERROR, Phrases.tr("Back"), Phrases.tr("Migration")),
                List.of("{error}{icon:click} " + Phrases.tr("Click to go back")), List.of("exylialib:import_sources %import_plugin%"));
        yaml.set("items.back.sound", "minecraft:item.bundle.remove_one|1.0|0.5");
        return yaml;
    }

    private static YamlConfiguration frame(String title, int size) {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("title", title);
        yaml.set("size", size);
        yaml.set("type", "PAGINATION");
        yaml.set("filler.global.material", "GRAY_STAINED_GLASS_PANE");
        yaml.set("filler.global.hide_tooltip", true);
        return yaml;
    }

    private static void arrow(YamlConfiguration yaml, String key, int slot, String head, String name, String action) {
        String path = "pagination.navigation." + key;
        yaml.set(path + ".slot", slot);
        yaml.set(path + ".sound", "minecraft:item.book.page_turn|1.0|1.0");
        yaml.set(path + ".material", head);
        yaml.set(path + ".name", name);
        yaml.set(path + ".lore", List.of(
                Phrases.tr("  {letters_black}· {letters}Page{letters_black}: {info}%current_page%{letters_black}/{info}%total_pages%")));
        yaml.set(path + ".actions", List.of(action));
    }

    private static void item(YamlConfiguration yaml, String key, int slot, String material, String name,
                             List<String> lore, List<String> actions) {
        String path = "items." + key;
        yaml.set(path + ".slot", slot);
        yaml.set(path + ".material", material);
        yaml.set(path + ".name", name);
        yaml.set(path + ".lore", lore);
        if (!actions.isEmpty()) yaml.set(path + ".actions", actions);
    }
}
