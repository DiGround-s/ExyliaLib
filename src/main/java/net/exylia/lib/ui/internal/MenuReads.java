package net.exylia.lib.ui.internal;

import net.exylia.lib.command.lamp.Choices;
import net.exylia.lib.config.internal.YamlLines;
import net.exylia.lib.item.Source;
import net.exylia.lib.ui.LoadReport.Problem;
import net.exylia.lib.ui.UiDefinition;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Remembers what the loader asks a menu for, so the loader itself is the list of keys a menu has: one in the file
 * nobody asked for does nothing, and those asked for beside it are what could have been meant.
 *
 * <p>Compiles the file a second time through a recording view, so it is used on files with something to say and
 * never for the definition that is registered.
 */
public final class MenuReads {

    /** How the menu is compiled, reporting its bad parts. */
    @FunctionalInterface
    public interface Compiler {
        UiDefinition compile(ConfigurationSection config, MenuLoader.Problems problems);
    }

    /** Read by the library to install the file, not to draw it. */
    private static final Set<String> BOOKKEEPING = Set.of("menu-version", "defaults-version", "config-version");
    private static final Set<String> PROBES = Set.of("contains", "isSet");
    private static final Pattern QUOTED = Pattern.compile("\"(.*)\"");

    private final MenuReads root;
    private final ConfigurationSection real;
    private final ConfigurationSection view;
    private final Map<String, MenuReads> children = new LinkedHashMap<>();
    /** Every key asked for, written or not, to the methods that asked. */
    private final Map<String, Set<String>> asked = new LinkedHashMap<>();
    /** The key being read, which is where a problem reported right now is. */
    private String last = "";

    private MenuReads(ConfigurationSection real, MenuReads parent) {
        this.real = real;
        this.root = parent == null ? this : parent.root;
        InvocationHandler handler = (proxy, method, args) -> {
            try {
                return args != null && args.length > 0 && args[0] instanceof String path
                        ? read(path, method.getName(), () -> method.invoke(real, args)) : method.invoke(real, args);
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            }
        };
        this.view = (ConfigurationSection) Proxy.newProxyInstance(MenuReads.class.getClassLoader(),
                new Class<?>[]{ConfigurationSection.class}, handler);
    }

    private interface Call {
        Object run() throws ReflectiveOperationException;
    }

    private Object read(String path, String how, Call call) throws ReflectiveOperationException {
        int dot = path.indexOf('.');
        if (dot > 0) {
            MenuReads child = child(path.substring(0, dot));
            return child == null ? call.run() : child.read(path.substring(dot + 1), how, call);
        }
        asked.computeIfAbsent(path, key -> new LinkedHashSet<>()).add(how);
        root.last = under(real.getCurrentPath(), path);
        if (!how.equals("getConfigurationSection")) return call.run();
        MenuReads child = child(path);
        return child == null ? null : child.view;
    }

    private MenuReads child(String key) {
        MenuReads known = children.get(key);
        if (known == null) {
            ConfigurationSection section = real.getConfigurationSection(key);
            if (section == null) return null;
            children.put(key, known = new MenuReads(section, this));
        }
        return known;
    }

    /**
     * Everything wrong with a menu file, each with its line. A file that is not a menu answers that alone, first and
     * only; a menu that opens answers its dead parts, the keys nothing reads and the values of the wrong kind.
     *
     * @param plugin   whose language and components the menu is read with
     * @param text     the file
     * @param change   what is laid over it before it compiles
     * @param compiler compiles it, registering nothing
     */
    public static @NotNull List<Problem> check(@NotNull Plugin plugin, @NotNull String text,
                                               @NotNull Consumer<YamlConfiguration> change,
                                               @NotNull Compiler compiler) {
        YamlConfiguration config;
        try {
            config = parse(text);
        } catch (InvalidConfigurationException broken) {
            YamlLines.Fault fault = YamlLines.fault(broken);
            return List.of(new Problem(fault.line(), "", fault.message()));
        }
        YamlLines lines = new YamlLines(text);
        List<Problem> found = new ArrayList<>();
        MenuReads[] reads = {new MenuReads(config, null)};
        try {
            change.accept(config);
            // Read with its components written out: `use` and its parameters are their keys, not the loader's.
            reads[0] = new MenuReads(MenuComponents.expand(plugin, config, (where, problem) ->
                    found.add(new Problem(lines.of(lines.written(where)), where, problem))), null);
            compiler.compile(reads[0].view, (where, problem) -> found.add(at(lines, reads[0].last, where, where + ": " + problem)));
        } catch (RuntimeException | StackOverflowError | LinkageError structural) {
            // The rest of the file was never asked for, so nothing can be said about it.
            Throwable reason = structural.getCause() instanceof IllegalArgumentException inner ? inner : structural;
            String message = reason.getMessage() == null || reason instanceof Error ? reason.toString() : reason.getMessage();
            return List.of(at(lines, reads[0].last, message, message));
        }
        lines.repeated().forEach((key, first) -> found.add(new Problem(lines.of(key), key,
                "written twice, first on line " + first + "; only this one is used")));
        reads[0].unused("", lines, found);
        return List.copyOf(found);
    }

    /** Reads a menu's text, refusing one with nothing in it: Bukkit reads that as a menu without a word. */
    public static @NotNull YamlConfiguration parse(@NotNull String text) throws InvalidConfigurationException {
        YamlConfiguration config = new YamlConfiguration();
        YamlLines.refuseLoops(text);
        config.loadFromString(text);
        if (config.getKeys(false).isEmpty()) throw new InvalidConfigurationException("the file is empty");
        return config;
    }

    private static Problem at(YamlLines lines, String key, String where, String message) {
        String written = lines.written(key);
        Matcher quoted = QUOTED.matcher(where);
        int line = quoted.find() ? lines.ofText(written, quoted.group(1)) : 0;
        return new Problem(line > 0 ? line : lines.of(written), written, message);
    }

    private void unused(String path, YamlLines lines, List<Problem> out) {
        for (String key : real.getKeys(false)) {
            String full = under(path, key);
            int line = lines.of(full);
            Set<String> how = asked.get(key);
            if (how == null) {
                Set<String> free = new LinkedHashSet<>(asked.keySet());
                free.removeAll(real.getKeys(false));
                String close = closest(key, free);
                // At the top a plugin may keep keys of its own; one from an overlay or the code is not in this file.
                if (line > 0 && !(path.isEmpty() && (close.isEmpty() || BOOKKEEPING.contains(key)))) {
                    out.add(new Problem(line, full, "nothing reads this key" + meant(close)));
                }
                continue;
            }
            Object value = real.get(key);
            String kind = wrongKind(how, value);
            if (line > 0 && kind != null) out.add(new Problem(line, full, "\"" + value + "\" is not " + kind + ", so it is ignored"));
            if (line > 0 && key.equals("material") && value instanceof String name && noMaterial(name)) {
                out.add(new Problem(line, full, "there is no material called \"" + name + "\"" + meant(closest(
                        name.trim().toUpperCase(java.util.Locale.ROOT), Stream.of(Material.values())
                                .filter(material -> !material.isLegacy()).map(Material::name).toList()))));
            }
            MenuReads child = children.get(key);
            if (child == null) continue;
            if (child.real.contains("material") && !child.asked.containsKey("material")) {
                out.add(new Problem(line, full, "is left out of the menu: it has no usable slot"));
            } else {
                child.unused(full, lines, out);
            }
        }
    }

    /** What a value should have been, when the only way it was read cannot read it. */
    private static String wrongKind(Set<String> how, Object value) {
        Set<String> ways = new LinkedHashSet<>(how);
        ways.removeAll(PROBES);
        if (value == null || ways.size() != 1) return null;
        return switch (ways.iterator().next()) {
            case "getConfigurationSection" -> value instanceof ConfigurationSection
                    || value instanceof Collection<?> list && list.isEmpty() ? null : "a block of keys";
            case "getInt", "getLong", "getDouble" -> value instanceof Number ? null : "a number";
            case "getBoolean" -> value instanceof Boolean ? null : "true or false";
            default -> null;
        };
    }

    private static boolean noMaterial(String name) {
        return !name.isBlank() && Source.of(name) instanceof Source.OfMaterial plain && !plain.isDynamic() && !plain.isCustom()
                && Material.matchMaterial(name.trim()) == null;
    }

    private static String under(String path, String key) {
        return path == null || path.isEmpty() ? key : path + '.' + key;
    }

    private static String meant(String close) {
        return close.isEmpty() ? "" : "; did you mean \"" + close + "\"?";
    }

    /** What a word was meant to be, or "": of nearly its length, and one typo away when it is short. */
    private static String closest(String wrong, Collection<String> candidates) {
        List<String> near = candidates.stream().filter(one -> Math.abs(one.length() - wrong.length()) <= 1).toList();
        return Choices.closest(wrong, near, 1, wrong.length() < 6 ? 1 : 2).stream().findFirst().orElse("");
    }
}
