package net.exylia.lib.config.internal;

import org.bukkit.configuration.InvalidConfigurationException;
import org.jetbrains.annotations.NotNull;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.error.Mark;
import org.yaml.snakeyaml.error.MarkedYAMLException;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;
import org.yaml.snakeyaml.nodes.Tag;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Where each key and each text sits in a YAML file, by one-based line.
 *
 * <p>Bukkit's sections forget it. Built by reading the text once more, so only when there is something to report.
 */
public final class YamlLines {

    /** Why a text is not YAML, in one sentence, and the line to look at; line 0 when the parser did not say. */
    public record Fault(int line, @NotNull String message) {
    }

    private final Map<String, Integer> keys = new HashMap<>();
    private final Map<String, Integer> texts = new HashMap<>();
    private final Map<String, Integer> repeated = new LinkedHashMap<>();

    /** A text that does not parse has no lines: every question answers 0. */
    public YamlLines(@NotNull String text) {
        try {
            Node root = compose(text);
            if (root != null) walk("", root);
        } catch (YAMLException notYaml) {
            keys.clear();
        }
    }

    /** The line of a dotted key, or 0 when the file does not write it. */
    public int of(@NotNull String path) {
        return keys.getOrDefault(path, 0);
    }

    /** The longest part of a dotted key the file writes, such as {@code items.back} for a slot it lacks; "" for none. */
    public @NotNull String written(@NotNull String path) {
        String at = path;
        while (!at.isEmpty() && !keys.containsKey(at)) at = at.substring(0, Math.max(0, at.lastIndexOf('.')));
        return at;
    }

    /** The line of a text written as a key's value, or as an entry of its list, or 0. */
    public int ofText(@NotNull String path, @NotNull String text) {
        return texts.getOrDefault(path + '\0' + text, 0);
    }

    /** Every key written twice in one block, to the line that wrote it first; {@link #of} is the one in force. */
    public @NotNull Map<String, Integer> repeated() {
        return repeated;
    }

    private void walk(String path, Node node) {
        switch (node) {
            case MappingNode map -> {
                // Of this block alone: a block pasted twice repeats itself, not everything inside it.
                Map<String, Integer> here = new HashMap<>();
                for (NodeTuple entry : map.getValue()) {
                    if (!(entry.getKeyNode() instanceof ScalarNode name) || mergesItself(map, entry)) continue;
                    String key = path.isEmpty() ? name.getValue() : path + '.' + name.getValue();
                    keys.put(key, line(name.getStartMark()));
                    Integer before = here.putIfAbsent(key, line(name.getStartMark()));
                    // Merging twice into one block is allowed, and both count.
                    if (before != null && !name.getValue().equals("<<")) repeated.putIfAbsent(key, before);
                    walk(key, entry.getValueNode());
                }
            }
            case SequenceNode list -> {
                for (int i = 0; i < list.getValue().size(); i++) {
                    Node entry = list.getValue().get(i);
                    walk(entry instanceof ScalarNode ? path : path + '[' + i + ']', entry);
                }
            }
            case ScalarNode scalar -> texts.putIfAbsent(path + '\0' + scalar.getValue(), line(scalar.getStartMark()));
            default -> { }
        }
    }

    /**
     * Refuses a text in which a block holds itself through an anchor, naming its line. Asked before Bukkit reads it:
     * Bukkit goes round for a minute before it gives up on a map, and accepts a list no later step can compare.
     */
    public static void refuseLoops(@NotNull String text) throws InvalidConfigurationException {
        if (text.indexOf('&') < 0 || text.indexOf('*') < 0) return;
        Node loop;
        try {
            Node root = compose(text);
            loop = root == null ? null : loop(root, new IdentityHashMap<>());
        } catch (YAMLException notYaml) {
            return; // Bukkit says why, and where.
        }
        if (loop != null) {
            throw new InvalidConfigurationException("a block holds itself, through an anchor (&) used inside it (*)",
                    new Loop(loop.getStartMark()));
        }
    }

    /** {@link #refuseLoops(String)} of a file. */
    public static void refuseLoops(@NotNull Path file) throws IOException, InvalidConfigurationException {
        refuseLoops(new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
    }

    /** With the limits Bukkit reads with: a text it accepts has to be readable here. */
    private static Node compose(String text) {
        LoaderOptions options = new LoaderOptions();
        options.setCodePointLimit(Integer.MAX_VALUE);
        options.setMaxAliasesForCollections(Integer.MAX_VALUE);
        options.setNestingDepthLimit(100);
        return new Yaml(options).compose(new StringReader(text));
    }

    private static final class Loop extends Exception {
        private final int line;

        private Loop(Mark mark) {
            this.line = line(mark);
        }
    }

    /** Adds nothing, and Bukkit reads it: neither a loop nor something to follow. */
    private static boolean mergesItself(MappingNode map, NodeTuple entry) {
        return entry.getValueNode() == map && Tag.MERGE.equals(entry.getKeyNode().getTag());
    }

    /** The first block met again inside itself; {@code open} holds true for those being walked, false for those done. */
    private static Node loop(Node node, Map<Node, Boolean> open) {
        if (node instanceof ScalarNode) return null;
        Boolean before = open.putIfAbsent(node, true);
        if (before != null) return before ? node : null;
        Node found = null;
        if (node instanceof MappingNode map) {
            for (NodeTuple entry : map.getValue()) {
                if (mergesItself(map, entry)) continue;
                if (found == null) found = loop(entry.getKeyNode(), open);
                if (found == null) found = loop(entry.getValueNode(), open);
            }
        } else if (node instanceof SequenceNode list) {
            for (Node entry : list.getValue()) {
                if (found == null) found = loop(entry, open);
            }
        }
        open.put(node, false);
        return found;
    }

    /** What the parser said, without the excerpt it draws: a dozen lines in a console for one that matters. */
    public static @NotNull Fault fault(@NotNull InvalidConfigurationException broken) {
        if (broken.getCause() instanceof Loop loop) return new Fault(loop.line, broken.getMessage());
        if (!(broken.getCause() instanceof MarkedYAMLException marked) || marked.getProblemMark() == null) {
            return new Fault(0, String.valueOf(broken.getMessage()).strip().lines().findFirst().orElse("not valid YAML"));
        }
        int line = line(marked.getProblemMark());
        String message = "not valid YAML, " + marked.getProblem();
        // An unclosed quote is only noticed far below it; where it opened is what has to be fixed.
        Mark opened = marked.getContextMark();
        return opened == null || line(opened) == line ? new Fault(line, message)
                : new Fault(line, message + " (" + marked.getContext() + " that starts on line " + line(opened) + ")");
    }

    private static int line(Mark mark) {
        return mark.getLine() + 1;
    }
}
