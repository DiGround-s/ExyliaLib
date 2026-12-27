package net.exylia.lib.internal;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The static collections of the library and who empties them, read from its class files with the JDK alone.
 *
 * <p>It does not see a plugin's lambda held inside a record, and takes a removal from another collection of the same
 * declared type in the same method for one of this field.
 */
final class StaticState {

    private static final String ROOT = "net/exylia/lib/";
    private static final Pattern LIB_TYPE = Pattern.compile("L(net/exylia/lib/[\\w/$]+)");
    private static final Pattern CONTAINER = Pattern.compile(
            "L(?:java/util/(?:concurrent/)?\\w*(?:Map|Set|List|Collection|Queue|Deque)|com/github/benmanes/caffeine/cache/\\w+"
                    + "|net/exylia/lib/internal/PerPlugin)<");
    private static final Pattern PLUGIN = Pattern.compile("Lorg/bukkit/plugin/(?:java/Java)?Plugin;");
    /** Work handed over under a key: whose lambda it is cannot be read, so it counts as a plugin's. */
    private static final Pattern WORK = Pattern.compile("L(?:java/util/function/\\w+|java/lang/Runnable)[<;]");
    private static final Set<String> EMPTIES = Set.of("remove", "removeIf", "removeAll", "retainAll", "clear", "release",
            "invalidate", "invalidateAll", "computeIfPresent", "poll");
    /** What hands out a collection's own entries, and the types those come as. */
    private static final Set<String> VIEWS = Set.of("values", "keySet", "entrySet", "iterator", "asMap");
    private static final Set<String> VIEW_TYPES = Set.of("java/util/Collection", "java/util/Set", "java/util/Iterator",
            "java/util/Map", "java/util/concurrent/ConcurrentMap");
    private static final Set<String> FILLS = Set.of("put", "putIfAbsent", "computeIfAbsent", "compute", "merge", "add");

    /** Where a disabled plugin is let go: the library's own two phases, and modules that listen for it themselves. */
    static final Predicate<String> DISABLE = method -> method.contains("(Lorg/bukkit/event/server/PluginDisableEvent;)")
            || method.startsWith("net/exylia/lib/ExyliaLib.releaseAfterDisable(");
    /** Where a leaving player is let go. */
    static final Predicate<String> QUIT = method -> method.contains("(Lorg/bukkit/event/player/PlayerQuitEvent;)");

    /** One method: the static fields it reads, the methods it calls (lambdas included), in order. */
    private record Code(List<String> events) {
    }

    private record Type(String parent, List<String> interfaces, Map<String, String> statics, List<String> held) {
    }

    private final Map<String, Type> types = new TreeMap<>();
    /** {@code owner.name+descriptor} to its code. */
    private final Map<String, Code> methods = new TreeMap<>();
    private final Map<String, Set<String>> subtypes = new HashMap<>();
    private final Map<String, Boolean> holds = new HashMap<>();

    static StaticState read(Path classes) throws IOException {
        StaticState state = new StaticState();
        try (Stream<Path> files = Files.walk(classes.resolve(ROOT))) {
            for (Path file : (Iterable<Path>) files.filter(f -> f.toString().endsWith(".class"))::iterator) {
                state.parse(Files.readAllBytes(file));
            }
        }
        return state;
    }

    /** Static collections that keep something of a consumer plugin: its object, or an entry under its name. */
    Set<String> perPlugin() {
        Set<String> found = new TreeSet<>();
        types.forEach((name, type) -> type.statics().forEach((field, signature) -> {
            if (CONTAINER.matcher(signature).lookingAt() && (PLUGIN.matcher(signature).find()
                    || WORK.matcher(signature).find() || reaches(signature))) {
                found.add(name + "." + field);
            }
        }));
        for (Code code : methods.values()) {
            String last = null;
            boolean named = false;
            for (String event : code.events()) {
                if (event.startsWith("get ")) {
                    last = event.substring(4);
                    named = false;
                } else if (event.equals("call org/bukkit/plugin/Plugin.getName()Ljava/lang/String;")) {
                    named = true;
                } else if (named && last != null && FILLS.contains(name(event))) {
                    if (CONTAINER.matcher(signature(last)).lookingAt()) found.add(last);
                    last = null;
                }
            }
        }
        return found;
    }

    /** Static collections keyed by a player or a player's id. */
    Set<String> perPlayer() {
        Pattern keyed = Pattern.compile("^L[\\w/]+<L(?:java/util/UUID|org/bukkit/entity/Player);");
        Set<String> found = new TreeSet<>();
        types.forEach((name, type) -> type.statics().forEach((field, signature) -> {
            if (CONTAINER.matcher(signature).lookingAt() && keyed.matcher(signature).find()) found.add(name + "." + field);
        }));
        return found;
    }

    /**
     * The fields something reachable from {@code roots} takes entries out of: the removal comes after the read and is
     * called on the field's own type or a view of it, so clearing something else nearby does not count.
     */
    Set<String> emptiedFrom(Predicate<String> roots) {
        Set<String> seen = new HashSet<>();
        Deque<String> open = new ArrayDeque<>();
        methods.keySet().stream().filter(roots).forEach(open::add);
        Set<String> emptied = new TreeSet<>();
        while (!open.isEmpty()) {
            String method = open.pop();
            if (!seen.add(method)) continue;
            Code code = methods.get(method);
            String last = null;
            boolean view = false;
            for (String event : code.events()) {
                if (event.startsWith("get ")) {
                    last = event.substring(4);
                    view = false;
                    continue;
                }
                open.addAll(targets(event.substring(5)));
                if (last == null) continue;
                String on = event.substring(5, event.lastIndexOf('.', event.indexOf('(')));
                boolean own = signature(last).startsWith("L" + on + "<");
                if (EMPTIES.contains(name(event)) && (own || view && VIEW_TYPES.contains(on))) emptied.add(last);
                view |= own && VIEWS.contains(name(event));
            }
        }
        return emptied;
    }

    /** Library calls written directly in these methods of a class, not inside a lambda of theirs, bar {@code allowed}. */
    List<String> calls(String owner, List<String> in, List<String> allowed) {
        List<String> found = new ArrayList<>();
        methods.forEach((method, code) -> {
            if (!method.startsWith(owner + ".") || !in.contains(name(method))) return;
            for (String event : code.events()) {
                if (!event.startsWith("call net/exylia/lib/") || name(event).startsWith("lambda$")) continue;
                String called = event.substring(5);
                // What the class inherits (its logger, isEnabled) is written as its own.
                if (called.startsWith(owner + ".") && !methods.containsKey(called)) continue;
                if (allowed.stream().noneMatch(called::startsWith)) found.add(called);
            }
        });
        return found;
    }

    private static String name(String event) {
        int dot = event.lastIndexOf('.', event.indexOf('('));
        return event.substring(dot + 1, event.indexOf('('));
    }

    private String signature(String field) {
        int dot = field.lastIndexOf('.');
        Type type = types.get(field.substring(0, dot));
        return type == null ? "" : type.statics().getOrDefault(field.substring(dot + 1), "");
    }

    /** The library methods a call may land in: the declared one and every override of it. */
    private Set<String> targets(String call) {
        int dot = call.lastIndexOf('.', call.indexOf('('));
        String rest = call.substring(dot);
        Set<String> found = new HashSet<>();
        for (String owner = call.substring(0, dot); owner != null && types.containsKey(owner); owner = types.get(owner).parent()) {
            if (methods.containsKey(owner + rest)) {
                found.add(owner + rest);
                break;
            }
        }
        if (rest.startsWith(".<init>")) return found;
        Deque<String> open = new ArrayDeque<>(subtypes().getOrDefault(call.substring(0, dot), Set.of()));
        while (!open.isEmpty()) {
            String type = open.pop();
            if (methods.containsKey(type + rest)) found.add(type + rest);
            open.addAll(subtypes().getOrDefault(type, Set.of()));
        }
        return found;
    }

    private Map<String, Set<String>> subtypes() {
        if (subtypes.isEmpty()) {
            types.forEach((name, type) -> {
                if (type.parent() != null) subtypes.computeIfAbsent(type.parent(), k -> new TreeSet<>()).add(name);
                type.interfaces().forEach(each -> subtypes.computeIfAbsent(each, k -> new TreeSet<>()).add(name));
            });
        }
        return subtypes;
    }

    /** Whether an object of a library type named in {@code signature} holds a Plugin, directly or through its fields. */
    private boolean reaches(String signature) {
        Matcher named = LIB_TYPE.matcher(signature);
        while (named.find()) if (holdsPlugin(named.group(1))) return true;
        return false;
    }

    private boolean holdsPlugin(String type) {
        Boolean known = holds.get(type);
        if (known != null) return known;
        holds.put(type, false);
        Type read = types.get(type);
        boolean result = false;
        if (read != null) {
            for (String field : read.held()) {
                if (PLUGIN.matcher(field).find() || reaches(field)) {
                    result = true;
                    break;
                }
            }
            result |= read.parent() != null && holdsPlugin(read.parent());
        }
        holds.put(type, result);
        return result;
    }

    // ------------------------------------------------------------------ class files

    private void parse(byte[] bytes) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
        in.readInt();
        in.readInt();
        Object[] pool = new Object[in.readUnsignedShort()];
        for (int i = 1; i < pool.length; i++) {
            int tag = in.readUnsignedByte();
            switch (tag) {
                case 1 -> pool[i] = in.readUTF();
                case 3, 4 -> in.readInt();
                case 5, 6 -> {
                    in.readLong();
                    i++;
                }
                case 7, 8, 16, 19, 20 -> pool[i] = new int[]{in.readUnsignedShort()};
                case 15 -> pool[i] = new int[]{in.readUnsignedByte(), in.readUnsignedShort()};
                default -> pool[i] = new int[]{in.readUnsignedShort(), in.readUnsignedShort()};
            }
        }
        in.readUnsignedShort();
        String self = type(pool, in.readUnsignedShort());
        int parent = in.readUnsignedShort();
        List<String> interfaces = new ArrayList<>();
        for (int n = in.readUnsignedShort(); n > 0; n--) interfaces.add(type(pool, in.readUnsignedShort()));
        Type type = new Type(parent == 0 ? null : type(pool, parent), interfaces, new TreeMap<>(), new ArrayList<>());
        types.put(self, type);
        for (int n = in.readUnsignedShort(); n > 0; n--) {
            boolean constant = (in.readUnsignedShort() & 0x0008) != 0;
            String name = (String) pool[in.readUnsignedShort()];
            String signature = (String) pool[in.readUnsignedShort()];
            for (int a = in.readUnsignedShort(); a > 0; a--) {
                String attribute = (String) pool[in.readUnsignedShort()];
                byte[] body = in.readNBytes(in.readInt());
                if (attribute.equals("Signature")) signature = (String) pool[u2(body, 0)];
            }
            if (constant) type.statics().put(name, signature);
            else type.held().add(signature);
        }
        Map<String, byte[]> bodies = new TreeMap<>();
        for (int n = in.readUnsignedShort(); n > 0; n--) {
            in.readUnsignedShort();
            String method = pool[in.readUnsignedShort()] + "" + pool[in.readUnsignedShort()];
            bodies.put(method, new byte[0]);
            for (int a = in.readUnsignedShort(); a > 0; a--) {
                String attribute = (String) pool[in.readUnsignedShort()];
                byte[] body = in.readNBytes(in.readInt());
                if (attribute.equals("Code")) bodies.put(method, body);
            }
        }
        List<int[]> bootstraps = new ArrayList<>();
        for (int a = in.readUnsignedShort(); a > 0; a--) {
            String attribute = (String) pool[in.readUnsignedShort()];
            byte[] body = in.readNBytes(in.readInt());
            if (!attribute.equals("BootstrapMethods")) continue;
            for (int n = u2(body, 0), at = 2; n > 0; n--) {
                int[] arguments = new int[u2(body, at + 2)];
                for (int i = 0; i < arguments.length; i++) arguments[i] = u2(body, at + 4 + i * 2);
                bootstraps.add(arguments);
                at += 4 + arguments.length * 2;
            }
        }
        bodies.forEach((method, body) -> methods.put(self + "." + method, code(pool, bootstraps, body)));
    }

    private static Code code(Object[] pool, List<int[]> bootstraps, byte[] body) {
        List<String> events = new ArrayList<>();
        if (body.length == 0) return new Code(events);
        int start = 8;
        int end = start + (int) u4(body, 4);
        for (int at = start; at < end; ) {
            int op = body[at] & 0xff;
            switch (op) {
                case 0xb2 -> events.add("get " + member(pool, u2(body, at + 1)));
                case 0xb6, 0xb7, 0xb8, 0xb9 -> events.add("call " + member(pool, u2(body, at + 1)));
                case 0xba -> {
                    for (int argument : bootstraps.get(((int[]) pool[u2(body, at + 1)])[0])) {
                        if (pool[argument] instanceof int[] handle && handle.length == 2 && handle[0] >= 5 && handle[0] <= 9
                                && pool[handle[1]] instanceof int[] target && target.length == 2
                                && pool[target[0]] instanceof int[] owner && owner.length == 1) {
                            events.add("call " + member(pool, handle[1]));
                        }
                    }
                }
                default -> { }
            }
            at += length(body, at, start);
        }
        return new Code(events);
    }

    private static int length(byte[] body, int at, int start) {
        int op = body[at] & 0xff;
        if (op == 0xaa || op == 0xab) {
            int aligned = at + 1 + (4 - (at + 1 - start) % 4) % 4;
            long cases = op == 0xaa ? u4(body, aligned + 8) - u4(body, aligned + 4) + 1 : u4(body, aligned + 4) * 2;
            return (int) (aligned - at + (op == 0xaa ? 12 : 8) + cases * 4);
        }
        if (op == 0xc4) return (body[at + 1] & 0xff) == 0x84 ? 6 : 4;
        if (op == 0x10 || op == 0x12 || op >= 0x15 && op <= 0x19 || op >= 0x36 && op <= 0x3a || op == 0xa9 || op == 0xbc) return 2;
        if (op == 0x11 || op == 0x13 || op == 0x14 || op == 0x84 || op >= 0x99 && op <= 0xa8 || op >= 0xb2 && op <= 0xb8
                || op == 0xbb || op == 0xbd || op == 0xc0 || op == 0xc1 || op == 0xc6 || op == 0xc7) return 3;
        if (op == 0xc5) return 4;
        if (op == 0xb9 || op == 0xba || op == 0xc8 || op == 0xc9) return 5;
        return 1;
    }

    private static String member(Object[] pool, int index) {
        int[] reference = (int[]) pool[index];
        int[] named = (int[]) pool[reference[1]];
        String descriptor = (String) pool[named[1]];
        return type(pool, reference[0]) + "." + pool[named[0]] + (descriptor.startsWith("(") ? descriptor : "");
    }

    private static String type(Object[] pool, int index) {
        return (String) pool[((int[]) pool[index])[0]];
    }

    private static int u2(byte[] b, int at) {
        return (b[at] & 0xff) << 8 | b[at + 1] & 0xff;
    }

    private static long u4(byte[] b, int at) {
        return (int) ((long) u2(b, at) << 16 | u2(b, at + 2));
    }

    /** Prints what each question answers: {@code java StaticState.java build/classes/java/main}. */
    public static void main(String[] args) throws IOException {
        StaticState state = read(Path.of(args[0]));
        Set<String> kept = new LinkedHashSet<>(state.perPlugin());
        System.out.println("per plugin: " + kept.size());
        kept.removeAll(state.emptiedFrom(DISABLE));
        kept.forEach(field -> System.out.println("  never released: " + field));
        Set<String> players = new LinkedHashSet<>(state.perPlayer());
        System.out.println("per player: " + players.size());
        players.removeAll(state.emptiedFrom(QUIT));
        players.forEach(field -> System.out.println("  not emptied on quit: " + field));
    }
}
