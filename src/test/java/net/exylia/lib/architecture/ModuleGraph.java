package net.exylia.lib.architecture;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipFile;

/**
 * The module graph of the library, read from its class files with the JDK alone.
 *
 * <p>A module is the first package segment after {@code net.exylia.lib} ({@code util.x} counts as its own),
 * unless {@code owners} names another one for the class. {@code ExyliaLib} itself is the composition root:
 * it may know everything, so its own references are left out.
 */
final class ModuleGraph {

    private static final String ROOT = "net/exylia/lib/";
    private static final Pattern TYPE = Pattern.compile("net/exylia/lib/[\\w/$]+");

    /** module -> module -> the class pairs that make the edge, as {@code a/A -> b/B}. */
    final TreeMap<String, TreeMap<String, TreeSet<String>>> edges = new TreeMap<>();
    final TreeSet<String> modules = new TreeSet<>();
    /** Classes that name the composition root, as {@code a/A}, with the module each belongs to. */
    final TreeMap<String, String> namesRoot = new TreeMap<>();

    static ModuleGraph read(Path classes, Map<Pattern, String> owners) throws IOException {
        Map<String, Set<String>> mentions = new TreeMap<>();
        if (Files.isDirectory(classes)) {
            try (Stream<Path> files = Files.walk(classes.resolve(ROOT))) {
                for (Path file : (Iterable<Path>) files.filter(f -> f.toString().endsWith(".class"))::iterator)
                    try (InputStream in = Files.newInputStream(file)) {
                        add(mentions, classes.relativize(file).toString().replace('\\', '/'), in);
                    }
            }
        } else {
            try (ZipFile jar = new ZipFile(classes.toFile())) {
                for (var entry : Collections.list(jar.entries()))
                    if (entry.getName().startsWith(ROOT) && entry.getName().endsWith(".class"))
                        try (InputStream in = jar.getInputStream(entry)) {
                            add(mentions, entry.getName(), in);
                        }
            }
        }
        ModuleGraph graph = new ModuleGraph();
        for (var e : mentions.entrySet()) {
            String from = module(e.getKey(), owners);
            if (from.equals("core")) continue;
            graph.modules.add(from);
            for (String target : e.getValue()) {
                if (target.equals(ROOT + "ExyliaLib")) graph.namesRoot.put(e.getKey().substring(ROOT.length()), from);
                String to = module(target, owners);
                if (!mentions.containsKey(target) || to.equals("core") || to.equals(from)) continue;
                graph.edges.computeIfAbsent(from, k -> new TreeMap<>()).computeIfAbsent(to, k -> new TreeSet<>())
                        .add(e.getKey().substring(ROOT.length()) + " -> " + target.substring(ROOT.length()));
            }
        }
        return graph;
    }

    /** Nested classes count as their top-level class. */
    private static String top(String type) {
        int nested = type.indexOf('$');
        return nested < 0 ? type : type.substring(0, nested);
    }

    static String module(String type, Map<Pattern, String> owners) {
        String name = type.substring(ROOT.length());
        for (var owner : owners.entrySet()) if (owner.getKey().matcher(name).matches()) return owner.getValue();
        String[] parts = name.split("/");
        if (parts.length == 1) return "core";
        return parts[0].equals("util") && parts.length > 2 ? "util." + parts[1] : parts[0];
    }

    /** Every library type a class file mentions: class entries, descriptors, signatures and Class.forName names. */
    private static void add(Map<String, Set<String>> mentions, String file, InputStream raw) throws IOException {
        Set<String> found = mentions.computeIfAbsent(top(file.substring(0, file.length() - 6)), k -> new TreeSet<>());
        DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(raw));
        in.readInt();
        in.readInt();
        int count = in.readUnsignedShort();
        for (int i = 1; i < count; i++) {
            int tag = in.readUnsignedByte();
            switch (tag) {
                case 1 -> {
                    String text = in.readUTF();
                    if (text.startsWith("net.exylia.lib.")) text = text.replace('.', '/');
                    if (!text.contains(ROOT)) continue;
                    Matcher type = TYPE.matcher(text);
                    while (type.find()) found.add(top(type.group()));
                }
                case 3, 4, 9, 10, 11, 12, 17, 18 -> in.skipNBytes(4);
                case 5, 6 -> {
                    in.skipNBytes(8);
                    i++;
                }
                case 7, 8, 16, 19, 20 -> in.skipNBytes(2);
                case 15 -> in.skipNBytes(3);
                default -> throw new IOException("Unknown constant " + tag + " in " + file);
            }
        }
    }

    boolean has(String from, String to) {
        return edges.getOrDefault(from, new TreeMap<>()).containsKey(to);
    }

    /** Modules on a cycle: those that can reach themselves, grouped by the component they share. */
    Map<String, Set<String>> cycles() {
        Map<String, Set<String>> reach = new TreeMap<>();
        for (String m : modules) reach.put(m, reachable(m));
        Map<String, Set<String>> cycles = new TreeMap<>();
        for (String m : modules) {
            Set<String> together = new TreeSet<>();
            for (String other : reach.get(m)) if (reach.get(other).contains(m)) together.add(other);
            if (!together.isEmpty()) cycles.put(m, together);
        }
        return cycles;
    }

    private Set<String> reachable(String start) {
        Set<String> seen = new HashSet<>();
        Deque<String> todo = new ArrayDeque<>(edges.getOrDefault(start, new TreeMap<>()).keySet());
        while (!todo.isEmpty()) {
            String at = todo.pop();
            if (seen.add(at)) todo.addAll(edges.getOrDefault(at, new TreeMap<>()).keySet());
        }
        return seen;
    }

    /** The shortest way back from {@code to} to {@code from}, to show the cycle a new edge closes. */
    List<String> path(String from, String to) {
        Map<String, String> cameFrom = new HashMap<>(Map.of(from, from));
        Deque<String> todo = new ArrayDeque<>(List.of(from));
        while (!todo.isEmpty()) {
            String at = todo.poll();
            if (at.equals(to)) {
                LinkedList<String> path = new LinkedList<>(List.of(to));
                while (!path.getFirst().equals(from)) path.addFirst(cameFrom.get(path.getFirst()));
                return path;
            }
            for (String next : edges.getOrDefault(at, new TreeMap<>()).keySet())
                if (cameFrom.putIfAbsent(next, at) == null) todo.add(next);
        }
        return List.of();
    }
}
