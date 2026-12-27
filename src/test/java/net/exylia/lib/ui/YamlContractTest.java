package net.exylia.lib.ui;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.exylia.lib.FakeServer;
import net.exylia.lib.action.ActionResult;
import net.exylia.lib.action.ActionTemplate;
import net.exylia.lib.action.Actions;
import net.exylia.lib.action.PluginActions;
import net.exylia.lib.ui.internal.MenuLoader;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.fail;

/**
 * A menu file that loaded once keeps loading, to the same menu.
 *
 * <p>Two nets: every accepted second spelling is read and compiles like the first
 * ({@code contracts/yaml-aliases.json}), and every bundled or copied menu compiles to the fingerprint stored in
 * {@code contracts/yaml-golden.tsv}. {@code tools/architecture/refresh.sh yaml} is the only thing that writes it;
 * the full compiled text of each run is left in {@code build/yaml-contract.txt} to diff between two commits.
 */
class YamlContractTest {

    private static final Path RESOURCES = Path.of("src/test/resources");
    private static final Path GOLDEN = RESOURCES.resolve("contracts/yaml-golden.tsv");
    private static final Path BUNDLED = Path.of("src/main/resources/lang/en/menus");
    /** Read by BundledFiles, not by the loader. */
    private static final Set<String> BOOKKEEPING = Set.of("menu-version", "defaults-version", "config-version");
    private static final Pattern IDENTITY = Pattern.compile("^[\\w.$/]+@[0-9a-f]{4,8}$");

    private Plugin plugin;
    private PluginActions actions;

    @BeforeEach
    void setUp() {
        FakeServer.install();
        FakeServer.reset();
        Actions.releaseAll();
        plugin = FakeServer.newPlugin("Contract", null);
        actions = Actions.of(plugin, "contract");
    }

    @AfterEach
    void tearDown() {
        Actions.releaseAll();
        FakeServer.reset();
    }

    private record Compiled(String text, int problems, Set<String> unread) {}

    @Test
    void everySpellingAndEveryMenuStillCompilesTheSame() throws Exception {
        List<String> failures = new ArrayList<>();
        Map<String, String> now = new TreeMap<>();
        StringBuilder full = new StringBuilder();

        for (JsonElement element : JsonParser.parseString(
                Files.readString(RESOURCES.resolve("contracts/yaml-aliases.json"))).getAsJsonArray()) {
            JsonObject pair = element.getAsJsonObject();
            String name = "alias " + pair.get("name").getAsString();
            Compiled first = compile(pair.get("a").getAsString());
            Compiled second = compile(pair.get("b").getAsString());
            if (!second.unread.isEmpty()) failures.add(name + ": the loader no longer reads " + second.unread);
            else if (!first.text.equals(second.text)) {
                failures.add(name + ": the two spellings compile differently\n      " + first.text + "\n      " + second.text);
            }
            record(name, second, now, full);
        }
        for (Path root : List.of(RESOURCES.resolve("ecosystem-menus"), RESOURCES.resolve("practice-menus"), BUNDLED)) {
            List<Path> files;
            try (Stream<Path> walk = Files.walk(root)) {
                files = walk.filter(file -> file.toString().endsWith(".yml")).sorted().toList();
            }
            String label = root.equals(BUNDLED) ? "bundled" : root.getFileName().toString();
            for (Path file : files) {
                record(label + "/" + root.relativize(file).toString().replace('\\', '/'),
                        compile(Files.readString(file)), now, full);
            }
        }
        Files.createDirectories(Path.of("build"));
        Files.writeString(Path.of("build/yaml-contract.txt"), full);

        List<String> lines = now.entrySet().stream().map(e -> e.getKey() + "\t" + e.getValue()).toList();
        if ("write".equals(System.getenv("EXYLIA_YAML_BASELINE"))) Files.write(GOLDEN, lines);
        Map<String, String> stored = new TreeMap<>();
        for (String line : Files.readAllLines(GOLDEN)) {
            int tab = line.indexOf('\t');
            stored.put(line.substring(0, tab), line.substring(tab + 1));
        }
        // A menu that is new has nothing to be compatible with yet; one that left the tree is a test resource, not a contract.
        stored.forEach((name, print) -> {
            String current = now.get(name);
            if (current != null && !current.equals(print)) {
                failures.add(name + ": compiles differently (fingerprint/problems " + print.replace('\t', '/')
                        + " -> " + current.replace('\t', '/') + ")");
            }
        });
        long matched = stored.keySet().stream().filter(now::containsKey).count();
        if (matched < stored.size() * 9 / 10) failures.add("only " + matched + " of " + stored.size() + " frozen menus found");
        if (!failures.isEmpty()) {
            fail(failures.size() + " YAML contract failures:\n  "
                    + String.join("\n  ", failures.subList(0, Math.min(20, failures.size())))
                    + "\n\nA server's menu file must keep meaning what it meant. If the change is deliberate (or only an "
                    + "additive UiDefinition component), run tools/architecture/refresh.sh yaml and list it in the release notes.");
        }
    }

    private static void record(String name, Compiled compiled, Map<String, String> out, StringBuilder full) throws Exception {
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(compiled.text.getBytes(StandardCharsets.UTF_8));
        out.put(name, HexFormat.of().formatHex(hash, 0, 8) + "\t" + compiled.problems);
        full.append(name).append('\t').append(compiled.text).append('\n');
    }

    private Compiled compile(String text) throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(text);
        Reads reads = new Reads(yaml);
        List<String> problems = new ArrayList<>();
        String compiled;
        try {
            Map<String, String> dump = new TreeMap<>();
            dump("", MenuLoader.load("contract:menu", reads.view, this::action, UiSounds.DEFAULTS,
                    (where, problem) -> problems.add(where + ": " + problem)), dump);
            // A head keeps the text it was written as; what it draws is in source.head.
            if (dump.keySet().stream().anyMatch(key -> key.contains(".source.head"))) {
                dump.keySet().removeIf(key -> key.endsWith(".source.raw"));
            }
            compiled = dump.toString().replace("\n", "\\n");
        } catch (RuntimeException broken) {
            compiled = broken.getClass().getSimpleName() + ": " + broken.getMessage();
        }
        Set<String> unread = new TreeSet<>();
        reads.unread("", unread);
        return new Compiled(compiled, problems.size(), unread);
    }

    /** Registers whatever a file names, so only the file's format is measured. */
    private ActionTemplate action(String raw) {
        try {
            return actions.template(raw);
        } catch (IllegalArgumentException unknown) {
            String id = raw.trim().split("\\s+")[0];
            int colon = id.indexOf(':');
            try {
                (colon < 0 ? actions : Actions.of(plugin, id.substring(0, colon)))
                        .registerSync(id.substring(colon + 1), (context, args) -> ActionResult.success());
            } catch (IllegalArgumentException | IllegalStateException notAnId) {
                throw unknown;
            }
            return actions.template(raw);
        }
    }

    /** {@code path=value} for everything a definition holds and is not empty. */
    private static void dump(String path, Object value, Map<String, String> out) throws Exception {
        if (value == null) return;
        if (value instanceof ClickBindings bindings) {
            for (ClickKind kind : ClickKind.values()) {
                List<String> bound = new ArrayList<>();
                bindings.forClick(kind).forEach(template -> bound.add(template.raw()));
                bindings.commandsForClick(kind).forEach(command -> bound.add("command " + command));
                if (!bound.isEmpty()) out.put(path + "." + kind, bound.toString());
            }
        } else if (value instanceof Record record) {
            for (var component : record.getClass().getRecordComponents()) {
                component.getAccessor().setAccessible(true);
                dump(path + "." + component.getName(), component.getAccessor().invoke(record), out);
            }
        } else if (value instanceof Map<?, ?> map) {
            for (var entry : map.entrySet()) dump(path + "[" + entry.getKey() + "]", entry.getValue(), out);
        } else if (value instanceof Set<?> set) {
            // Iteration order of an immutable set changes from one JVM to the next.
            if (!set.isEmpty()) out.put(path, set.stream().map(String::valueOf).sorted().toList().toString());
        } else if (value instanceof Collection<?> list) {
            int index = 0;
            for (Object entry : list) dump(path + "[" + index++ + "]", entry, out);
        } else {
            String text = String.valueOf(value);
            if (IDENTITY.matcher(text).find()) text = value.getClass().getSimpleName().replaceAll("[/@].*", "");
            if (!text.isEmpty()) out.put(path, text);
        }
    }

    /** Remembers what the loader asks a section for, so a key nothing reads shows up. */
    private static final class Reads {
        final ConfigurationSection view;
        private final ConfigurationSection real;
        private final Set<String> asked = new java.util.HashSet<>();
        private final Map<String, Reads> children = new LinkedHashMap<>();

        Reads(ConfigurationSection real) {
            this.real = real;
            this.view = (ConfigurationSection) Proxy.newProxyInstance(Reads.class.getClassLoader(),
                    new Class<?>[]{ConfigurationSection.class}, (proxy, method, args) -> {
                        try {
                            if (args == null || args.length == 0 || !(args[0] instanceof String path)) {
                                return method.invoke(real, args);
                            }
                            Reads owner = this;
                            String key = path;
                            for (int dot = key.indexOf('.'); dot > 0; dot = key.indexOf('.')) {
                                Reads child = owner.child(key.substring(0, dot));
                                if (child == null) return method.invoke(real, args);
                                owner = child;
                                key = key.substring(dot + 1);
                            }
                            owner.asked.add(key);
                            if (method.getName().equals("getConfigurationSection")) {
                                Reads child = owner.child(key);
                                return child == null ? null : child.view;
                            }
                            return method.invoke(real, args);
                        } catch (InvocationTargetException failure) {
                            throw failure.getCause();
                        }
                    });
        }

        private Reads child(String key) {
            Reads known = children.get(key);
            if (known == null) {
                ConfigurationSection section = real.getConfigurationSection(key);
                if (section == null) return null;
                children.put(key, known = new Reads(section));
            }
            return known;
        }

        void unread(String prefix, Set<String> out) {
            for (String key : real.getKeys(false)) {
                if (prefix.isEmpty() && BOOKKEEPING.contains(key)) continue;
                if (!asked.contains(key)) out.add(prefix + key);
                else if (children.containsKey(key)) children.get(key).unread(prefix + key + ".", out);
            }
        }
    }
}
