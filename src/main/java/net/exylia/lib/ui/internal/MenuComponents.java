package net.exylia.lib.ui.internal;

import net.exylia.lib.command.lamp.Choices;
import net.exylia.lib.config.Languages;
import net.exylia.lib.config.internal.BundledResources;
import net.exylia.lib.config.internal.YamlLines;
import net.exylia.lib.config.internal.MenuBlocks;
import net.exylia.lib.debug.Debug;
import net.exylia.lib.item.Problems;
import net.exylia.lib.ui.UiDefinition;
import org.bukkit.configuration.Configuration;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lays a named component under each block of a menu that asks for one with {@code use:}.
 *
 * <p>A step over the file before {@link MenuLoader} compiles it: a section goes in, a section with every {@code use}
 * written out comes out, and nothing of it is left at runtime. What the file writes beside {@code use} wins key by
 * key, a list replaces the component's list, and {@code []} drops what the component says. A menu that names no
 * component comes back as the same instance.
 */
public final class MenuComponents {

    private static final String USE = MenuBlocks.USE;
    private static final String PARAMS = "params";
    private static final String BOTTOM = "bottom+";

    /** The library's own components, and the words each language puts in them. */
    private static final String CATALOGUE = "menu-components.yml";
    /** The server's file in ExyliaLib's folder, and its words when under {@code lang/<code>/}. */
    private static final String SERVER = "components.yml";

    /** The parts of a menu that hold those blocks. */
    private static final List<String> PLACES = List.of("items", "filler", "pagination", "sections");

    /** The blocks of those that lie inside another one. */
    private static final Set<String> INNER = Set.of("previous", "next", "muted");
    /** Sections whose keys are names somebody chose, so two spellings are two names. */
    private static final Set<String> NAMES = Set.of(PARAMS, "nbt", "data");

    private static final List<String> PLACED = List.of("slot", "slots", "group");
    /** Keys, spelled by {@link #spelling}, that answer the same question: writing one drops the others from what is underneath. */
    private static final List<List<String>> EXCLUSIVE = List.of(
            PLACED, List.of("actions", "click", "commands"),
            List.of("glow", "glowing"), List.of("flags", "itemflags"), List.of("color", "colour", "leathercolor"),
            List.of("basetype", "base"), List.of("upgraded", "extended"), List.of("bannerdesign", "bannerpatterns"),
            List.of("potion", "potioneffects"), List.of("potion", "basepotiontype"), List.of("potion", "potioncolor"));

    /** The catalogue of each language, with what its files looked like when it was read. */
    private static final Map<String, Read> READ = new ConcurrentHashMap<>();

    private record Read(String stamp, MenuComponents components) { }

    private final Map<String, Map<String, Object>> components;

    private MenuComponents(Map<String, Map<String, Object>> components) {
        this.components = components;
    }

    /**
     * A plugin's menu with its components written out, in the language that plugin speaks.
     *
     * @param plugin   whose menu it is
     * @param menu     the file's root section
     * @param problems told of a component that does not exist or cannot be used where it is
     * @return the menu to compile; {@code menu} itself when it names no component
     */
    public static ConfigurationSection expand(Plugin plugin, ConfigurationSection menu, Problems problems) {
        return asks(menu) ? of(plugin).expand(menu, problems) : menu;
    }

    /** The catalogue as a plugin sees it, read again only when the server's files changed. */
    static MenuComponents of(Plugin plugin) {
        String code = Languages.code(plugin);
        File folder = new File(plugin.getDataFolder().getAbsoluteFile().getParentFile(), "ExyliaLib");
        File look = new File(folder, SERVER);
        File words = new File(folder, "lang/" + code + "/" + SERVER);
        String stamp = folder + "|" + look.lastModified() + "|" + look.length() + "|" + words.lastModified() + "|" + words.length();
        Read known = READ.get(code);
        if (known == null || !known.stamp().equals(stamp)) {
            Debug debug = Debug.of(plugin);
            known = new Read(stamp, of((where, problem) -> debug.warn("ExyliaLib " + where + ": " + problem),
                    packaged(CATALOGUE), packaged("lang/" + Languages.ENGLISH + "/" + CATALOGUE),
                    packaged("lang/" + code + "/" + CATALOGUE), onDisk(look, debug), onDisk(words, debug)));
            READ.put(code, known);
        }
        return known.components();
    }

    /** A catalogue from its layers, the later ones over the earlier. */
    public static MenuComponents of(Problems problems, ConfigurationSection... layers) {
        Map<String, Object> merged = Map.of();
        for (ConfigurationSection layer : layers) {
            if (layer != null) merged = over(merged, plain(layer), true);
        }
        Map<String, Map<String, Object>> read = new LinkedHashMap<>();
        merged.forEach((name, value) -> {
            if (value instanceof Map<?, ?> component) {
                read.put(name, withoutUse(cast(component), name, problems));
            } else {
                problems.found(SERVER + " " + name, "is not a component: it has no keys under it; ignored");
            }
        });
        return new MenuComponents(read);
    }

    /** The menu with every component written out; the same instance when it names none. */
    public ConfigurationSection expand(ConfigurationSection menu, Problems problems) {
        if (!asks(menu)) return menu;
        int size = size(menu);
        Map<String, Object> out = new LinkedHashMap<>();
        plain(menu).forEach((key, value) -> out.put(key, value instanceof Map<?, ?> place && PLACES.contains(key)
                ? blocks(cast(place), key, size, problems) : value));

        MemoryConfiguration result = new MemoryConfiguration();
        Configuration root = menu.getRoot();
        if (root != null) result.options().pathSeparator(root.options().pathSeparator());
        fill(result, out);
        return result;
    }

    /** The loader's size, without its refusal of one that is no row count: that is for it to say. */
    private static int size(ConfigurationSection menu) {
        UiDefinition.UiKind kind = MenuLoader.kindOf(menu.getString("type", "CHEST"));
        if (!kind.isSizeConfigurable()) return kind.sizeOf(0);
        int rows = menu.getInt("rows", 0);
        int fallback = rows > 0 ? rows * 9 : 54;
        return menu.contains("size") ? menu.getInt("size", fallback) : fallback;
    }

    // ------------------------------------------------------------------ writing one out

    private Map<String, Object> blocks(Map<String, Object> parent, String path, int size, Problems problems) {
        Map<String, Object> out = new LinkedHashMap<>();
        parent.forEach((key, value) -> {
            String at = path + "." + key;
            if (!(value instanceof Map<?, ?> written)) {
                out.put(key, value);
            } else if (!(written.get(USE) instanceof String name) || !MenuBlocks.takesComponent(at)) {
                out.put(key, blocks(cast(written), at, size, problems));
            } else {
                Map<String, Object> block = written(name.trim(), cast(written), at, size, problems);
                if (path.equals("items") && PLACED.stream().noneMatch(block::containsKey)) {
                    // The loader refuses the whole menu over an item with nowhere to go.
                    problems.found(at, "has no slot, and its component gives none; skipped");
                } else if (!block.isEmpty()) {
                    out.put(key, block);
                }
            }
        });
        return out;
    }

    /** What a block says once the component it names is under it. */
    private Map<String, Object> written(String name, Map<String, Object> block, String path, int size, Problems problems) {
        Map<String, Object> own = new LinkedHashMap<>(block);
        own.remove(USE);
        own = withoutUse(own, path, problems);

        Map<String, Object> component = components.get(name);
        if (component == null) {
            problems.found(path + "." + USE, "there is no component called \"" + name + "\""
                    + meant(name, components.keySet(), "; there are: " + String.join(", ", components.keySet())));
            return own;
        }
        Map<String, Object> params = component.get(PARAMS) instanceof Map<?, ?> declared
                ? new LinkedHashMap<>(cast(declared)) : new LinkedHashMap<>();
        Map<String, Object> top = new LinkedHashMap<>();
        own.forEach((key, value) -> {
            if (params.containsKey(key)) {
                params.put(key, value);
                return;
            }
            top.put(key, value);
            String close = component.containsKey(key) ? "" : meant(key, params.keySet(), "");
            if (!close.isEmpty()) {
                problems.found(path + "." + key, "component \"" + name + "\" takes no \"" + key + "\"" + close);
            }
        });
        Map<String, Object> base = new LinkedHashMap<>(component);
        base.remove(PARAMS);
        return over(cast(filled(base, params, size)), top, false);
    }

    /** A block with every {@code use} inside it taken out: a component is one step deep, so none can reach itself. */
    private static Map<String, Object> withoutUse(Map<String, Object> block, String path, Problems problems) {
        Map<String, Object> out = new LinkedHashMap<>();
        block.forEach((key, value) -> {
            if (key.equals(USE) && value instanceof String name) {
                problems.found(path + "." + USE, "a component cannot be used inside another, so \"" + name + "\" is ignored");
            } else {
                out.put(key, value instanceof Map<?, ?> nested && INNER.contains(key) ? withoutUse(cast(nested), path + "." + key, problems) : value);
            }
        });
        return out;
    }

    /** A component with {@code ${x}} replaced by its parameter, and {@code slot: bottom+4} by a slot of the last row. */
    private static Object filled(Object value, Map<String, Object> params, int size) {
        if (value instanceof Map<?, ?> nested) {
            Map<String, Object> out = new LinkedHashMap<>();
            cast(nested).forEach((key, one) -> out.put(key, key.equals("slot") ? slot(one, size) : filled(one, params, size)));
            return out;
        }
        if (value instanceof List<?> list) {
            List<Object> out = new ArrayList<>(list.size());
            for (Object one : list) out.add(filled(one, params, size));
            return out;
        }
        if (!(value instanceof String text)) return value;
        StringBuilder out = new StringBuilder();
        int at = 0;
        // One pass, so a value that itself reads ${x} is never filled again.
        for (int open = text.indexOf("${"); open >= 0; open = text.indexOf("${", at)) {
            int close = text.indexOf('}', open);
            if (close < 0) break;
            Object given = params.get(text.substring(open + 2, close));
            out.append(text, at, open).append(given == null ? text.substring(open, close + 1) : given);
            at = close + 1;
        }
        return out.append(text, at, text.length()).toString();
    }

    private static Object slot(Object written, int size) {
        return written instanceof String text && text.matches("bottom\\+[0-8]")
                ? (Object) ((size - 1) / 9 * 9 + (text.charAt(BOTTOM.length()) - '0')) : written;
    }

    /**
     * {@code top} laid over {@code base}: blocks merge, anything else replaces, and {@code []} takes a key away. A key
     * counts as written whichever of its spellings the item reader accepts it was written with.
     *
     * @param names whether the keys are names, which have one spelling
     */
    private static Map<String, Object> over(Map<String, Object> base, Map<String, Object> top, boolean names) {
        Map<String, Object> out = new LinkedHashMap<>(base);
        top.forEach((key, value) -> {
            Object below = base.get(key);
            if (!names) {
                for (String other : base.keySet()) {
                    if (other.equals(key) || !same(other, key)) continue;
                    if (below == null) below = base.get(other);
                    if (!top.containsKey(other)) out.remove(other);
                }
            }
            if (value instanceof List<?> none && none.isEmpty() && below != null && !(below instanceof List<?>)) {
                out.remove(key);
            } else {
                out.put(key, value instanceof Map<?, ?> above && below instanceof Map<?, ?> under
                        ? over(cast(under), cast(above), NAMES.contains(key)) : value);
            }
        });
        return out;
    }

    /** Whether two keys answer the same question. */
    private static boolean same(String one, String other) {
        String a = spelling(one);
        String b = spelling(other);
        return a.equals(b) || EXCLUSIVE.stream().anyMatch(keys -> keys.contains(a) && keys.contains(b));
    }

    /** {@code hide-tooltip}, {@code hide_tooltip} and {@code hideTooltip} are one key. */
    private static String spelling(String key) {
        return key.replace("-", "").replace("_", "").toLowerCase(Locale.ROOT);
    }

    private static String meant(String typed, Collection<String> known, String otherwise) {
        List<String> close = Choices.closest(typed, known, 1);
        return close.isEmpty() ? otherwise : "; did you mean \"" + close.getFirst() + "\"?";
    }

    // ------------------------------------------------------------------ reading

    private static YamlConfiguration packaged(String name) {
        try (InputStream file = BundledResources.open(MenuComponents.class.getClassLoader(), name)) {
            return file == null ? null : yaml(new String(file.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException | InvalidConfigurationException broken) {
            throw new IllegalStateException("ExyliaLib's own " + name + " cannot be read", broken);
        }
    }

    private static YamlConfiguration onDisk(File file, Debug debug) {
        if (!file.isFile()) return null;
        try {
            return yaml(Files.readString(file.toPath()));
        } catch (IOException | InvalidConfigurationException broken) {
            debug.warn("ExyliaLib " + file.getName() + " could not be read, so menus keep the library's components: "
                    + broken.getMessage());
            return null;
        }
    }

    private static YamlConfiguration yaml(String text) throws InvalidConfigurationException {
        YamlLines.refuseLoops(text);
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(text);
        return yaml;
    }

    // ------------------------------------------------------------------ plain trees

    private static boolean asks(ConfigurationSection menu) {
        for (String place : PLACES) {
            ConfigurationSection blocks = menu.getConfigurationSection(place);
            if (blocks != null && asks(blocks, place)) return true;
        }
        return false;
    }

    private static boolean asks(ConfigurationSection parent, String path) {
        for (Map.Entry<String, Object> entry : parent.getValues(false).entrySet()) {
            if (!(entry.getValue() instanceof ConfigurationSection block)) continue;
            String at = path + "." + entry.getKey();
            if (block.isString(USE) && MenuBlocks.takesComponent(at) || asks(block, at)) return true;
        }
        return false;
    }

    /** A section as nested maps, in the order it was written. */
    public static Map<String, Object> plain(ConfigurationSection section) {
        Map<String, Object> out = new LinkedHashMap<>();
        section.getValues(false).forEach((key, value) ->
                out.put(key, value instanceof ConfigurationSection nested ? plain(nested) : value));
        return out;
    }

    private static void fill(ConfigurationSection into, Map<String, Object> values) {
        values.forEach((key, value) -> {
            if (value instanceof Map<?, ?> nested) fill(into.createSection(key), cast(nested));
            else into.set(key, value);
        });
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cast(Object map) {
        return (Map<String, Object>) map;
    }
}
