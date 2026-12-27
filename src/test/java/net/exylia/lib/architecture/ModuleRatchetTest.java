package net.exylia.lib.architecture;

import com.google.gson.GsonBuilder;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Old coupling is accepted, new coupling is not. The accepted debt is in
 * {@code tools/architecture/module-baseline.json}; {@code tools/architecture/refresh.sh} is the only thing that writes it.
 */
class ModuleRatchetTest {

    private static final Path CLASSES = Path.of("build/classes/java/main");
    private static final Path BASELINE = Path.of("tools/architecture/module-baseline.json");

    /** The file. {@code layers} go from the bottom up: a module may use its own layer and the ones before it. */
    static final class Baseline {
        LinkedHashMap<String, List<String>> layers = new LinkedHashMap<>();
        /** Class pattern (after net/exylia/lib/) to the module it belongs to, when its package says otherwise. */
        LinkedHashMap<String, String> owners = new LinkedHashMap<>();
        /** Accepted edges from a lower layer to a higher one, with the class pairs that make each. */
        TreeMap<String, TreeSet<String>> upward = new TreeMap<>();
        /** Classes outside the bootstrap layer that may name {@code ExyliaLib}. */
        TreeSet<String> namesRoot = new TreeSet<>();
        /** Modules already on a cycle. */
        TreeSet<String> cyclic = new TreeSet<>();
        /** Accepted edges inside one layer between modules on the same cycle. */
        TreeSet<String> sameLayerCyclic = new TreeSet<>();
    }

    private record Result(Baseline base, List<String> violations, List<String> paidOff) {}

    private static Result cached;

    @Test
    void noNewDependencyAgainstTheLayers() throws IOException {
        Result result = result();
        if (!result.violations.isEmpty()) {
            fail("\n" + String.join("\n", result.violations)
                    + "\n\nDepend downwards instead: move the shared type to the lower layer, or have the lower module take an "
                    + "interface or callback that the bootstrap wires (as Respawns does).\nIf the debt is deliberate: "
                    + "tools/architecture/refresh.sh modules-accept, and justify the baseline diff in review.");
        }
    }

    /** Skipped, not failed, while the baseline lists debt that no longer exists. */
    @Test
    void theBaselineListsNoPaidDebt() throws IOException {
        Result result = result();
        String message = "Debt paid off; shrink the list with tools/architecture/refresh.sh modules\n  "
                + String.join("\n  ", result.paidOff);
        if (!result.paidOff.isEmpty()) System.out.println(message);
        assumeTrue(result.paidOff.isEmpty(), message);
    }

    private static Result result() throws IOException {
        if (cached != null) return cached;
        Baseline base = new GsonBuilder().create().fromJson(Files.readString(BASELINE), Baseline.class);
        Map<Pattern, String> owners = new LinkedHashMap<>();
        base.owners.forEach((pattern, module) -> owners.put(Pattern.compile(pattern), module));
        ModuleGraph graph = ModuleGraph.read(CLASSES, owners);
        Baseline now = debt(graph, base);

        String mode = System.getenv("EXYLIA_MODULE_BASELINE");
        if ("accept".equals(mode)) {
            save(now);
            base = now;
        } else if ("shrink".equals(mode)) {
            base.upward.forEach((edge, pairs) -> pairs.retainAll(now.upward.getOrDefault(edge, new TreeSet<>())));
            base.upward.values().removeIf(TreeSet::isEmpty);
            base.namesRoot.retainAll(now.namesRoot);
            base.sameLayerCyclic.retainAll(now.sameLayerCyclic);
            base.cyclic.retainAll(now.cyclic);
            save(base);
        }
        return cached = compare(graph, base, now);
    }

    private static Result compare(ModuleGraph graph, Baseline base, Baseline now) {
        Map<String, Integer> layer = ranks(base);
        List<String> names = List.copyOf(base.layers.keySet());
        List<String> bad = new ArrayList<>();
        List<String> paid = new ArrayList<>();
        for (String module : graph.modules) {
            if (!layer.containsKey(module)) bad.add("NEW MODULE " + module + ": add it to a layer in " + BASELINE);
        }
        now.upward.forEach((edge, pairs) -> {
            String[] m = edge.split(" -> ");
            for (String pair : pairs) {
                if (base.upward.getOrDefault(edge, new TreeSet<>()).contains(pair)) continue;
                bad.add("LAYER " + pair + "  (" + m[0] + " is " + names.get(layer.get(m[0])) + ", may not use " + m[1]
                        + " in " + names.get(layer.get(m[1])) + ")");
            }
        });
        for (String type : now.namesRoot) {
            if (!base.namesRoot.contains(type)) {
                bad.add("ROOT " + type + " -> ExyliaLib: only the bootstrap names the plugin class; take what you need "
                        + "as a parameter or have ExyliaLib install it.");
            }
        }
        for (String edge : now.sameLayerCyclic) {
            if (base.sameLayerCyclic.contains(edge)) continue;
            String[] m = edge.split(" -> ");
            bad.add("CYCLE " + edge + " closes " + m[0] + " -> " + String.join(" -> ", graph.path(m[1], m[0]))
                    + evidence(graph, m[0], m[1]));
        }
        for (String module : now.cyclic) {
            if (base.cyclic.contains(module) || !layer.containsKey(module)) continue;
            StringBuilder edges = new StringBuilder();
            for (String to : graph.edges.getOrDefault(module, new TreeMap<>()).keySet()) {
                if (graph.cycles().get(module).contains(to)) edges.append(evidence(graph, module, to));
            }
            bad.add("CYCLE GREW: " + module + " is on a cycle now, through" + edges);
        }
        base.upward.forEach((edge, pairs) -> pairs.forEach(pair -> {
            if (!now.upward.getOrDefault(edge, new TreeSet<>()).contains(pair)) paid.add("upward " + pair);
        }));
        for (String type : base.namesRoot) if (!now.namesRoot.contains(type)) paid.add(type + " no longer names ExyliaLib");
        for (String edge : base.sameLayerCyclic) if (!now.sameLayerCyclic.contains(edge)) paid.add("cycle edge " + edge);
        for (String module : base.cyclic) if (!now.cyclic.contains(module)) paid.add(module + " left the cycle");
        return new Result(base, bad, paid);
    }

    private static Map<String, Integer> ranks(Baseline base) {
        Map<String, Integer> layer = new java.util.HashMap<>();
        int rank = 0;
        for (var entry : base.layers.entrySet()) {
            for (String module : entry.getValue()) {
                if (layer.put(module, rank) != null) throw new IllegalStateException(module + " is in two layers");
            }
            rank++;
        }
        return layer;
    }

    /** What the graph owes today, under the layers and owners of {@code base}. */
    private static Baseline debt(ModuleGraph graph, Baseline base) {
        Map<String, Integer> layer = ranks(base);
        var cycles = graph.cycles();
        Baseline now = new Baseline();
        now.layers = base.layers;
        now.owners = base.owners;
        now.cyclic.addAll(cycles.keySet());
        graph.namesRoot.forEach((type, module) -> {
            if (layer.getOrDefault(module, -1) != base.layers.size() - 1) now.namesRoot.add(type);
        });
        graph.edges.forEach((from, targets) -> targets.forEach((to, pairs) -> {
            Integer a = layer.get(from), b = layer.get(to);
            if (a == null || b == null) return;
            if (a < b) now.upward.put(from + " -> " + to, new TreeSet<>(pairs));
            else if (a.equals(b) && cycles.getOrDefault(from, java.util.Set.of()).contains(to)) {
                now.sameLayerCyclic.add(from + " -> " + to);
            }
        }));
        return now;
    }

    private static String evidence(ModuleGraph graph, String from, String to) {
        List<String> pairs = List.copyOf(graph.edges.get(from).get(to));
        return "\n      " + String.join("\n      ", pairs.subList(0, Math.min(4, pairs.size())))
                + (pairs.size() > 4 ? "\n      and " + (pairs.size() - 4) + " more" : "");
    }

    private static void save(Baseline base) throws IOException {
        Files.writeString(BASELINE,
                new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(base) + "\n");
    }
}
