package net.exylia.lib.architecture;

import net.exylia.lib.database.Column;
import net.exylia.lib.database.Id;
import net.exylia.lib.database.Owner;
import net.exylia.lib.database.Table;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * What a server has stored and an owner has written: tables, columns, config keys, Redis names and data files.
 * A line of {@code contracts/data.txt} the code no longer produces fails; new lines are free.
 * Reads annotations and source text only: no database is opened.
 */
class DataContractTest {

    private static final Path CLASSES = Path.of("build/classes/java/main");
    private static final Path SOURCES = Path.of("src/main/java");
    private static final Path STORED = Path.of("src/test/resources/contracts/data.txt");
    private static final Path ROOTS = Path.of("src/test/resources/contracts/config-roots.txt");

    /** A Redis key infix or channel suffix, a channel a plugin opens, and a file or folder under a data folder. */
    private static final List<Source> LITERALS = List.of(
            new Source("redis", Pattern.compile("\"(:[a-z][a-z:_-]*)\"")),
            new Source("channel", Pattern.compile("\\.channel\\(\\s*\"([^\"]+)\"")),
            new Source("path", Pattern.compile("(?:\\.resolve\\(|new (?:java\\.io\\.)?File\\([^\"()]*(?:\\([^()]*\\))?, )\\s*\"([^\"]+)\"")),
            new Source("file", Pattern.compile("\"([\\w./-]*\\.(?:yml|yaml|json|txt|db|dat|properties|gz|zip|schem|csv|lock))\"")));

    private record Source(String kind, Pattern pattern) {}

    @Test
    void nothingStoredIsRenamedOrLost() throws Exception {
        TreeSet<String> now = new TreeSet<>();
        tables(now);
        configs(now);
        literals(now);
        assertTrue(now.stream().anyMatch(line -> line.startsWith("table ")), "no tables read: compile first");

        if ("write".equals(System.getenv("EXYLIA_DATA_BASELINE"))) {
            Files.createDirectories(STORED.getParent());
            Files.writeString(STORED, String.join("\n", now) + "\n");
        }
        TreeSet<String> gone = new TreeSet<>(Files.readAllLines(STORED));
        gone.removeAll(now);
        TreeSet<String> added = new TreeSet<>(now);
        added.removeAll(Files.readAllLines(STORED));
        if (!added.isEmpty()) System.out.println("not frozen yet (tools/architecture/refresh.sh data):\n  "
                + String.join("\n  ", added));
        if (!gone.isEmpty()) {
            fail("\nStored names that the code no longer produces:\n  - " + String.join("\n  - ", gone)
                    + (added.isEmpty() ? "" : "\nNew names (a rename shows as one of each):\n  + " + String.join("\n  + ", added))
                    + "\n\nServers already hold data under the old names. Keep them, or migrate (@Table previous, @Key, Migration) "
                    + "and then record it on purpose with tools/architecture/refresh.sh data.");
        }
    }

    private static void tables(TreeSet<String> out) throws Exception {
        List<String> names;
        try (Stream<Path> walk = Files.walk(CLASSES)) {
            names = walk.filter(file -> file.toString().endsWith(".class")).filter(DataContractTest::mentionsTable)
                    .map(file -> CLASSES.relativize(file).toString().replaceAll("\\.class$", "").replace('\\', '.').replace('/', '.'))
                    .toList();
        }
        for (String name : names) {
            Class<?> type = Class.forName(name, false, DataContractTest.class.getClassLoader());
            Table table = type.getAnnotation(Table.class);
            if (table == null) continue;
            String at = "table " + table.value() + " ";
            out.add(at + "data " + table.data());
            for (RecordComponent component : type.getRecordComponents()) {
                Id id = component.getAnnotation(Id.class);
                Column column = component.getAnnotation(Column.class);
                if (id == null && column == null) continue;
                String declared = id != null ? id.value() : column.value();
                String stored = declared.isEmpty() ? component.getName() : declared;
                out.add(at + "column " + stored + " " + component.getType().getSimpleName() + (id != null ? " id" : ""));
                if (component.isAnnotationPresent(Owner.class)) out.add(at + "owner " + stored);
            }
        }
    }

    private static boolean mentionsTable(Path file) {
        try {
            return new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1).contains("Lnet/exylia/lib/database/Table;");
        } catch (IOException unreadable) {
            throw new java.io.UncheckedIOException(unreadable);
        }
    }

    private static void configs(TreeSet<String> out) throws Exception {
        var key = Class.forName("net.exylia.lib.config.internal.SchemaCache").getDeclaredMethod("keyOf", RecordComponent.class);
        key.setAccessible(true);
        for (String line : Files.readAllLines(ROOTS)) {
            if (line.isBlank()) continue;
            String[] root = line.trim().split("\\s+");
            yaml(root[0] + ".yml", Class.forName(root[1], false, DataContractTest.class.getClassLoader()), key, out,
                    new ArrayDeque<>());
        }
    }

    private static void yaml(String path, Class<?> type, java.lang.reflect.Method key, TreeSet<String> out,
                             Deque<Class<?>> open) throws Exception {
        if (open.contains(type)) return;
        open.push(type);
        for (RecordComponent component : type.getRecordComponents()) {
            String at = path + (path.endsWith(".yml") ? ": " : ".") + key.invoke(null, component);
            Class<?> nested = section(component.getGenericType());
            if (nested == null) {
                out.add("yaml " + at + " " + component.getGenericType().getTypeName().replaceAll("\\w+[.$]", ""));
            } else {
                yaml(at + (component.getType().isRecord() ? "" : ".*"), nested, key, out, open);
            }
        }
        open.pop();
    }

    /** The record a component nests: itself, or the value of a list or map of records. */
    private static Class<?> section(Type type) {
        if (type instanceof Class<?> c) return c.isRecord() ? c : null;
        if (type instanceof ParameterizedType p) {
            return section(p.getActualTypeArguments()[p.getActualTypeArguments().length - 1]);
        }
        return null;
    }

    private static void literals(TreeSet<String> out) throws IOException {
        List<Path> files;
        try (Stream<Path> walk = Files.walk(SOURCES)) {
            files = walk.filter(file -> file.toString().endsWith(".java")).toList();
        }
        for (Path file : files) {
            for (String line : Files.readAllLines(file)) {
                String code = line.strip();
                if (code.startsWith("*") || code.startsWith("//") || code.startsWith("/*")) continue;
                for (Source source : LITERALS) {
                    Matcher match = source.pattern.matcher(code);
                    while (match.find()) out.add(source.kind + " " + match.group(1));
                }
            }
        }
    }
}
