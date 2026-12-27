import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Binary compatibility of ExyliaLib, read from bytecode with nothing but the JDK.
 *
 * <p>Sibling of {@code CompatCheck.java}: that one asks "does this code run on an older SERVER?";
 * this one asks "does an already shipped PLUGIN run on this LIBRARY?".
 *
 * <pre>
 *   java LibCompat.java diff [--allow f] [--used f] &lt;old-lib.jar&gt; &lt;new-lib.jar&gt;    what a release would break
 *   java LibCompat.java link [--allow f] [--warn] [--server dir] &lt;lib.jar&gt; &lt;plugin.jar|classes-dir&gt;...  one finding per line
 *   java LibCompat.java used &lt;lib.jar&gt; &lt;plugin.jar|classes-dir&gt;...              the --used file, on stdout
 * </pre>
 *
 * <p>The {@code used} file says how many plugins name each library symbol and never which ones, so
 * it can live in a public repository. With it, {@code diff} says how many plugins a change
 * reaches, judges the {@code internal} members plugins name directly, and turns a method added to
 * an interface no plugin implements into a warning. Interfaces under {@code net.exylia.lib.api}
 * are always judged as implemented: they are the ones plugins exist to provide.
 *
 * <p>Nothing here reads the server API unless {@code link} is given its jars with {@code --server}.
 * {@code diff} does not need it: a member that leaves a library type is reported whatever the type
 * extends. One that really moved up to a server class needs an allow line.
 *
 * <p>Between two jars {@code diff} also compares what {@code plugin.yml} promises (api-version,
 * libraries) and the Java level of every class, shaded ones included.
 *
 * <p>An allow line is a finding's exact key ({@code CODE symbol}), then {@code #} and the reason.
 * No wildcards, no line without a reason; a line that matches nothing is reported.
 *
 * <p>Exit codes: 0 nothing breaks, 4 something does, 2 bad usage, 3 the check could not be made
 * (an unreadable or empty jar, an allow or used file that says nothing, a bug in here). 1 is what
 * the JVM itself answers when it cannot start this. Whoever calls it treats anything but 0 as a refusal.
 */
public final class LibCompat {

    static final String LIB = "net/exylia/lib/";
    private static final int BREAKS = 4;

    /** What makes the check impossible, as opposed to a finding. */
    static final class Unusable extends RuntimeException {
        Unusable(String message) { super(message); }
    }

    // ---------------------------------------------------------------- entry

    public static void main(String[] args) {
        int code;
        try {
            code = run(args);
        } catch (Throwable failure) {
            System.err.println("CANNOT CHECK: " + (failure instanceof Unusable ? failure.getMessage() : failure));
            if (!(failure instanceof Unusable)) failure.printStackTrace();
            code = 3;
        }
        System.out.flush();
        System.exit(code);
    }

    private static int run(String[] args) throws IOException {
        Deque<String> in = new ArrayDeque<>(List.of(args));
        String mode = in.isEmpty() ? "" : in.pop();
        Set<String> allow = new LinkedHashSet<>();
        boolean warn = false;
        Used used = null;
        while (!in.isEmpty() && in.peek().startsWith("--")) {
            String option = in.pop();
            if (option.equals("--warn")) warn = true;
            else if (in.isEmpty()) return usage();
            else if (option.equals("--allow")) allow = allowed(Path.of(in.pop()));
            else if (option.equals("--server")) server = serverApi(Path.of(in.pop()));
            else if (option.equals("--used")) used = Used.read(Path.of(in.pop()));
            else return usage();
        }
        List<Path> rest = in.stream().map(Path::of).toList();
        if (rest.size() < 2) return usage();
        switch (mode) {
            case "diff" -> {
                if (rest.size() != 2) return usage();
                Map<String, Cls> old = load(rest.get(0), false), now = load(rest.get(1), false);
                System.out.println("compared " + old.size() + " library classes of " + rest.get(0).getFileName()
                        + " with " + now.size() + " of " + rest.get(1).getFileName());
                if (old.size() * 2 < now.size()) {
                    throw new Unusable("the old jar holds " + old.size() + " library classes and the new one "
                            + now.size() + ": the baseline looks incomplete");
                }
                Diff diff = new Diff(old, now, used);
                Set<Finding> found = diff.run();
                if (Files.isRegularFile(rest.get(0)) && Files.isRegularFile(rest.get(1))) {
                    found.addAll(Jar.read(rest.get(0)).lost(Jar.read(rest.get(1))));
                }
                return report(found, allow, diff.judged) ? BREAKS : 0;
            }
            case "link" -> {
                Map<String, Cls> lib = load(rest.get(0), false);
                boolean broken = false;
                for (Path path : rest.subList(1, rest.size())) {
                    Link link = new Link(lib, load(path, true));
                    link.run();
                    String name = path.getFileName().toString();
                    for (Finding f : link.findings) {
                        boolean fine = allow.contains(f.key());
                        broken |= f.error && !fine;
                        if (f.error || warn) {
                            System.out.println((fine ? "allowed " : f.error ? "ERROR   " : "warn    ") + name + "  " + f.key()
                                    + (f.detail.isEmpty() ? "" : "  # " + f.detail));
                        }
                    }
                    System.out.println("# " + name + ": " + link.checked + " references checked, "
                            + link.undecided + " undecided (a server or third-party ancestor)");
                }
                return broken ? BREAKS : 0;
            }
            case "used" -> {
                Map<String, Cls> lib = load(rest.get(0), false);
                Map<String, Set<String>> by = new TreeMap<>();
                for (Path path : rest.subList(1, rest.size())) {
                    Link link = new Link(lib, load(path, true));
                    link.run();
                    String plugin = pluginName(path);
                    if (link.used.isEmpty()) System.err.println("nothing of the library in " + path);
                    link.used.keySet().forEach(symbol -> by.computeIfAbsent(symbol, k -> new HashSet<>()).add(plugin));
                }
                if (by.isEmpty()) throw new Unusable("none of those jars names the library");
                for (String symbol : by.keySet()) {
                    // The file is public: a type of a plugin in a signature would name it.
                    if (symbol.matches(".*net[./]exylia[./](?!lib[./]).*")) throw new Unusable("names a plugin: " + symbol);
                }
                by.forEach((symbol, plugins) -> System.out.println(plugins.size() + " " + symbol));
                return 0;
            }
            default -> { return usage(); }
        }
    }

    private static int usage() {
        System.err.println("usage: java LibCompat.java diff|link|used ... (see the class comment)");
        return 2;
    }

    private static Set<String> allowed(Path file) throws IOException {
        Set<String> out = new LinkedHashSet<>();
        int number = 0;
        for (String line : Files.readAllLines(file)) {
            number++;
            if (line.isBlank() || line.startsWith("#")) continue;
            String[] part = line.split("\\s+#\\s*", 2);
            String where = file.getFileName() + ":" + number + ": ";
            if (part.length < 2 || part[1].isBlank()) throw new Unusable(where + "an exception needs its reason after a #");
            String key = part[0].trim();
            if (!key.matches("[A-Z_]+ (net\\.exylia\\.lib\\.|plugin\\.yml#)[^\\s*?]+")) {
                throw new Unusable(where + "not an exact finding (CODE symbol, no wildcards): " + key);
            }
            if (!out.add(key)) throw new Unusable(where + "listed twice: " + key);
        }
        return out;
    }

    /** What a jar asks of the server that installs it, beyond its library classes. */
    record Jar(String api, Set<String> libraries, int level) {
        static Jar read(Path file) throws IOException {
            try (ZipFile zip = new ZipFile(file.toFile())) {
                ZipEntry entry = zip.getEntry("plugin.yml");
                if (entry == null) throw new Unusable("no plugin.yml in " + file);
                String api = "none";
                Set<String> libraries = new LinkedHashSet<>();
                boolean listing = false;
                for (String line : new String(zip.getInputStream(entry).readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).split("\\R")) {
                    String text = line.replaceAll("(^|\\s)#.*", "").strip();
                    if (text.isEmpty()) continue;
                    if (listing && text.startsWith("- ")) { libraries.add(text.substring(2).replaceAll("['\"\\s]", "")); continue; }
                    listing = text.equals("libraries:");
                    if (line.startsWith("libraries:") && !listing) throw new Unusable("libraries: is not a block list in " + file);
                    if (line.startsWith("api-version:")) api = text.substring(12).replaceAll("['\"\\s]", "");
                }
                int level = 0;
                for (ZipEntry e : zip.stream().toList()) {
                    // META-INF/versions is only read by the Java it names.
                    if (!e.getName().endsWith(".class") || e.getName().startsWith("META-INF/")) continue;
                    try (InputStream in = zip.getInputStream(e)) {
                        byte[] head = in.readNBytes(8);
                        if (head.length == 8) level = Math.max(level, (head[6] & 255) << 8 | head[7] & 255);
                    }
                }
                return new Jar(api, libraries, level);
            }
        }

        List<Finding> lost(Jar now) {
            List<Finding> out = new ArrayList<>();
            if (!api.equals(now.api)) out.add(new Finding(true, "API_VERSION_CHANGED", "plugin.yml#api-version:" + api + "->" + now.api,
                    "older servers refuse to load it, or the server rewrites its classes differently"));
            if (level < now.level) out.add(new Finding(true, "JAVA_RAISED", "plugin.yml#java:" + (level - 44) + "->" + (now.level - 44),
                    "servers on the older Java cannot load it"));
            for (String library : libraries) {
                if (now.libraries.contains(library)) continue;
                String name = library.replaceAll(":[^:]*$", ":");
                String other = now.libraries.stream().filter(l -> l.startsWith(name)).findFirst().orElse(null);
                if (other == null) {
                    out.add(new Finding(true, "LIBRARY_REMOVED", "plugin.yml#libraries:" + library, "plugins reach it through this jar"));
                } else {
                    String line = library.replaceAll("^(.*:\\d+\\.\\d+\\.)[^:]*$", "$1");
                    // A pre-release promises nothing, not even to the next one.
                    boolean patch = !line.equals(library) && !preview(library) && !preview(other) && other.startsWith(line);
                    out.add(new Finding(!patch, "LIBRARY_CHANGED", "plugin.yml#libraries:" + library, "plugins reach it through this jar; now " + other));
                }
            }
            return out;
        }
    }

    private static boolean preview(String library) {
        return library.matches("(?i).*:[^:]*([-.]|\\d)(a|alpha|b|beta|canary|cr|dev|ea|eap|experimental|m|milestone|nightly|pre|preview|rc|snapshot)[-.]?\\d*([-.+].*)?|.*-\\d{8}\\.\\d{6}-\\d+");
    }

    /** How many plugins name each symbol, and which types they provide a body for. */
    record Used(Map<String, Integer> symbols, Map<String, Integer> bodies) {
        static Used read(Path file) throws IOException {
            Used out = new Used(new HashMap<>(), new HashMap<>());
            for (String line : Files.readAllLines(file)) {
                String[] part = line.split(" ", 3);
                if (part.length != 3 || !part[0].matches("[1-9][0-9]*")) throw new Unusable(file + ": unreadable line: " + line);
                int n = Integer.parseInt(part[0]);
                out.symbols.merge(part[2], n, Math::max);
                out.symbols.merge(part[2].replaceAll("#.*", ""), n, Math::max);
                if (Set.of("extends", "implements", "lambda").contains(part[1])) out.bodies.merge(part[2].replaceAll("#.*", ""), n, Math::max);
            }
            // An empty file would quietly turn every "method added to an interface" into a warning.
            if (out.symbols.isEmpty()) throw new Unusable(file + " is empty: nobody would count as affected");
            return out;
        }
    }

    /** The name a plugin jar declares, so several versions of one plugin count once. */
    private static String pluginName(Path path) throws IOException {
        if (Files.isRegularFile(path)) {
            try (ZipFile zip = new ZipFile(path.toFile())) {
                for (String yml : List.of("plugin.yml", "paper-plugin.yml")) {
                    ZipEntry entry = zip.getEntry(yml);
                    if (entry == null) continue;
                    try (InputStream in = zip.getInputStream(entry)) {
                        for (String line : new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).split("\\R")) {
                            if (line.startsWith("name:")) return line.substring(5).replaceAll("['\"\\s]", "");
                        }
                    }
                }
            }
        }
        return path.toString();
    }

    /** Prints a release's findings for the person who has to act on them; true when one blocks. */
    private static boolean report(Set<Finding> findings, Set<String> allow, int judged) {
        List<Finding> blocking = findings.stream().filter(f -> f.error && !allow.contains(f.key())).toList();
        List<Finding> allowed = findings.stream().filter(f -> f.error && allow.contains(f.key())).toList();
        List<Finding> warnings = findings.stream().filter(f -> !f.error).toList();
        Set<String> stale = new LinkedHashSet<>(allow);
        findings.stream().filter(f -> f.error).forEach(f -> stale.remove(f.key()));

        for (Finding f : blocking) {
            System.out.println("\nBREAK   " + f.key());
            if (!f.detail.isEmpty()) System.out.println("        " + f.detail);
            System.out.println("        fix: " + fix(f.code));
            System.out.println("        or allow it: " + f.key() + "   # <why no installed plugin needs it>");
        }
        if (!allowed.isEmpty() || !warnings.isEmpty() || !stale.isEmpty()) System.out.println();
        for (Finding f : allowed) System.out.println("allowed " + f.key() + (f.detail.isEmpty() ? "" : "  # " + f.detail));
        for (Finding f : warnings) System.out.println("warn    " + f.key() + (f.detail.isEmpty() ? "" : "  # " + f.detail));
        for (String key : stale) System.out.println("STALE   " + key + "  # this exception matches nothing any more: delete the line");
        System.out.println("\n" + judged + " types judged: " + blocking.size() + " blocking, " + allowed.size() + " allowed, "
                + warnings.size() + " warnings, " + stale.size() + " stale exceptions");
        return !blocking.isEmpty();
    }

    private static String fix(String code) {
        return switch (code) {
            case "TYPE_REMOVED", "TYPE_NOT_PUBLIC" -> "put the type back, public and under its old name, even if it only delegates";
            case "METHOD_REMOVED" -> "put the old signature back, return type included, delegating to the new method";
            case "RECORD_CONSTRUCTOR_REMOVED" -> "add a constructor with the old components that fills in the new ones";
            case "FIELD_REMOVED" -> "put the field or enum constant back";
            case "ABSTRACT_ADDED" -> "make the method default, with an answer that is safe when the plugin knows nothing about it";
            case "CONSTANT_CHANGED" -> "installed plugins carry the old value inside; keep it and add a method for the new one";
            case "MEMBER_BECAME_STATIC", "MEMBER_BECAME_INSTANCE", "KIND_CHANGED" -> "keep the old member as it was and give the new one another name";
            case "ANNOTATION_DEFAULT_REMOVED", "ANNOTATION_ELEMENT_ADDED" -> "give the element a default: older uses do not name it and reading them throws";
            case "RETENTION_REDUCED" -> "keep it RUNTIME: reading it answers null, also on plugins already compiled";
            case "API_VERSION_CHANGED", "LIBRARY_REMOVED" -> "restore the old line in plugin.yml";
            case "LIBRARY_CHANGED" -> "check that plugins using it still work with the new version, then allow this line";
            case "JAVA_RAISED" -> "compile, and shade, for the Java level of the last stable release";
            case "SUPERTYPE_REMOVED" -> "keep extending or implementing the old type";
            default -> "undo the modifier change";
        };
    }

    record Finding(boolean error, String code, String symbol, String detail) implements Comparable<Finding> {
        String key() { return code + " " + symbol; }
        @Override public int compareTo(Finding o) {
            return Comparator.comparing((Finding f) -> !f.error).thenComparing(Finding::key).thenComparing(Finding::detail).compare(this, o);
        }
    }

    // ------------------------------------------------- link: plugin -> lib

    /** Resolves what a plugin names in the library the way the JVM would (JVMS 5.4.3). */
    static final class Link {
        final Map<String, Cls> lib;
        final Map<String, Cls> own;
        final Set<Finding> findings = new TreeSet<>();
        /** Lib symbol to one plugin class that names it. */
        final Map<String, String> used = new TreeMap<>();
        int checked, undecided;

        Link(Map<String, Cls> lib, Map<String, Cls> own) {
            this.lib = lib;
            this.own = own;
        }

        Cls get(String name) {
            Cls c = own.get(name);
            if (c == null) c = lib.get(name);
            return c != null ? c : jdk(name);
        }

        boolean isLib(String name) {
            return name.startsWith(LIB) && !own.containsKey(name);
        }

        void run() {
            for (Cls c : own.values()) {
                String from = dots(c.name);
                for (String type : c.classRefs) type(type, from);
                for (String descriptor : c.ownDescriptors) for (String type : types(descriptor)) type(type, from);
                for (Ref ref : c.refs) member(c, ref, from);
                for (String type : c.created) {
                    Cls t = isLib(type) ? lib.get(type) : null;
                    if (t != null && t.is(ABSTRACT)) error("INSTANTIATES_ABSTRACT", dots(type), from);
                }
                for (Lambda lambda : c.lambdas) lambda(lambda, from);
                inherit(c, from);
                exhaustive(c, from);
                for (String text : c.strings) {
                    if (text.matches("net\\.exylia\\.lib(\\.[a-z0-9]+)*\\.[A-Z][\\w$]*")) {
                        used.putIfAbsent("reflect " + text, from);
                        if (!lib.containsKey(text.replace('.', '/'))) warn("REFLECTS_MISSING_CLASS", text, from);
                    }
                }
            }
        }

        private void type(String type, String from) {
            if (!isLib(type)) return;
            used.putIfAbsent("type " + dots(type), from);
            Cls c = lib.get(type);
            checked++;
            if (c == null) error("MISSING_CLASS", dots(type), from);
            else if (!c.is(PUBLIC)) error("CLASS_NOT_PUBLIC", dots(type), from);
        }

        private void member(Cls caller, Ref ref, String from) {
            Cls owner = get(ref.owner);
            if (owner == null || !isLib(ref.owner) && !own.containsKey(ref.owner)) return;
            Found found = ref.field ? field(owner, ref.key(), this::get) : method(owner, ref.key(), this::get);
            if (!isLib(ref.owner)) {
                // A plugin class: ours to judge only when what it inherits comes from the lib.
                if (found.owner != null && !isLib(found.owner.name)) return;
                if (found.owner == null && ancestors(owner, this::get).noneMatch(a -> isLib(a.name))) return;
            }
            String symbol = dots(ref.owner) + "#" + ref.key();
            if (found.owner == null && found.unknown && !isLib(ref.owner)) { undecided++; return; }
            checked++;
            if (found.owner == null) {
                // Still a use: a fingerprint taken after the break must not forget who needed it.
                if (isLib(ref.owner)) used.putIfAbsent((ref.field ? "field " : "method ") + symbol, from);
                boolean renamed = (ref.field ? owner.fields : owner.methods).keySet().stream()
                        .anyMatch(k -> k.startsWith(ref.name + (ref.field ? ":" : "(")));
                error(ref.field ? "MISSING_FIELD" : "MISSING_METHOD", symbol, from + (renamed ? " (same name, other signature)" : "")
                        + (found.unknown ? " (or inherited from the server: pass --server <api-jars-dir>)" : ""));
                return;
            }
            if (isLib(found.owner.name)) {
                used.putIfAbsent((ref.field ? "field " : "method ") + dots(found.owner.name) + "#" + ref.key(), from);
            }
            if (!ref.field && ref.onInterface != owner.is(INTERFACE)) {
                error(owner.is(INTERFACE) ? "CLASS_BECAME_INTERFACE" : "INTERFACE_BECAME_CLASS", symbol, from);
                return;
            }
            Member m = found.member;
            if (!isLib(found.owner.name)) return;
            if (ref.isStatic != null && ref.isStatic != m.is(STATIC)) {
                error(m.is(STATIC) ? "MEMBER_BECAME_STATIC" : "MEMBER_BECAME_INSTANCE", symbol, from);
            }
            if (m.is(PRIVATE) || !m.is(PUBLIC) && !m.is(PROTECTED)
                    || m.is(PROTECTED) && ancestors(caller, this::get).noneMatch(a -> a == found.owner)) {
                error("MEMBER_NOT_ACCESSIBLE", symbol, from);
            }
            if (ref.write && m.is(FINAL)) error("FIELD_BECAME_FINAL", symbol, from);
        }

        /** What a plugin class owes to the lib types it extends or implements. */
        private void inherit(Cls c, String from) {
            for (String parent : c.parents()) {
                Cls p = isLib(parent) ? lib.get(parent) : null;
                if (p == null) continue;
                used.putIfAbsent((p.is(INTERFACE) ? "implements " : "extends ") + dots(parent), from);
                if (parent.equals(c.superName) && p.is(INTERFACE)) error("SUPERCLASS_BECAME_INTERFACE", dots(parent), from);
                if (!parent.equals(c.superName) && !p.is(INTERFACE)) error("INTERFACE_BECAME_CLASS", dots(parent), from);
                if (p.is(FINAL)) error("EXTENDS_FINAL", dots(parent), from);
                if (p.permitted != null && !p.permitted.contains(c.name)) error("EXTENDS_SEALED", dots(parent), from);
            }
            List<Cls> up = ancestors(c, this::get).toList();
            if (up.stream().noneMatch(a -> isLib(a.name))) return;
            for (Cls a : up) {
                if (!isLib(a.name)) continue;
                for (var e : a.methods.entrySet()) {
                    Member m = e.getValue();
                    if (m.is(FINAL) && !m.is(PRIVATE) && !m.is(STATIC) && a != c && c.methods.containsKey(e.getKey())) {
                        error("OVERRIDES_FINAL", dots(a.name) + "#" + e.getKey(), from);
                    }
                    if (m.is(ABSTRACT) && !c.is(ABSTRACT) && !c.is(INTERFACE) && !implemented(c, e.getKey())) {
                        error("ABSTRACT_NOT_IMPLEMENTED", dots(a.name) + "#" + e.getKey(), from);
                    }
                }
            }
        }

        private boolean implemented(Cls c, String key) {
            for (Cls s = c; s != null; s = s.superName == null ? null : get(s.superName)) {
                Member m = s.methods.get(key);
                if (m != null && !m.is(STATIC) && !m.is(PRIVATE)) return !m.is(ABSTRACT);
                if (s.superName != null && get(s.superName) == null) return true; // a server class, not ours to judge
            }
            return ancestors(c, this::get).anyMatch(a -> a.is(INTERFACE) && a.methods.containsKey(key)
                    && !a.methods.get(key).is(ABSTRACT) && !a.methods.get(key).is(STATIC))
                    || ancestors(c, this::get).flatMap(a -> a.parents().stream()).anyMatch(p -> get(p) == null)
                    && ancestors(c, this::get).noneMatch(a -> a.is(INTERFACE) && isLib(a.name) && a.methods.containsKey(key));
        }

        private void lambda(Lambda lambda, String from) {
            if (!isLib(lambda.type)) return;
            Cls type = lib.get(lambda.type);
            used.putIfAbsent("lambda " + dots(lambda.type) + "#" + lambda.method, from);
            if (type == null) return;
            if (!type.is(INTERFACE)) { error("INTERFACE_BECAME_CLASS", dots(lambda.type), from); return; }
            if (type.permitted != null) error("EXTENDS_SEALED", dots(lambda.type), from);
            Set<String> open = abstracts(type, this::get);
            for (String key : open) {
                if (key.equals(lambda.method)) continue;
                // altMetafactory adds bridges of the same name itself.
                if (lambda.bridged && key.startsWith(lambda.method.substring(0, lambda.method.indexOf('(') + 1))) continue;
                error("LAMBDA_MISSES_METHOD", dots(lambda.type) + "#" + key, from);
            }
            checked++;
        }

        /** A switch with no default over an enum or sealed type of the lib: a new case is a MatchException. */
        private void exhaustive(Cls c, String from) {
            for (Switch s : c.switches) {
                if (s.mapClass != null) {
                    int cut = s.mapField.indexOf("$SwitchMap$");
                    String type = s.mapField.substring(cut + 11).replace('$', '/');
                    Cls map = own.get(s.mapClass);
                    Cls e = lib.values().stream().filter(x -> x.name.replace('$', '/').equals(type)).findFirst().orElse(null);
                    if (map == null || e == null) continue;
                    Set<String> known = new HashSet<>();
                    for (Ref r : map.refs) if (r.field && r.owner.equals(e.name)) known.add(r.name);
                    for (var f : e.fields.entrySet()) {
                        String name = f.getKey().substring(0, f.getKey().indexOf(':'));
                        if (f.getValue().is(ENUM) && !known.contains(name)) warn("SWITCH_MISSES_CONSTANT", dots(e.name) + "#" + name, from);
                    }
                } else {
                    for (String label : s.labels) {
                        Cls l = lib.get(label);
                        if (l == null) continue;
                        for (String parent : l.parents()) {
                            Cls sealed = lib.get(parent);
                            if (sealed == null || sealed.permitted == null) continue;
                            for (String p : sealed.permitted) {
                                if (!covered(p, s.labels)) warn("SWITCH_MISSES_SUBTYPE", dots(p), from);
                            }
                        }
                    }
                }
            }
        }

        private boolean covered(String type, Set<String> labels) {
            if (labels.contains(type)) return true;
            Cls c = lib.get(type);
            return c != null && c.permitted != null && c.permitted.stream().allMatch(p -> covered(p, labels));
        }

        private void error(String code, String symbol, String from) { findings.add(new Finding(true, code, symbol, from)); }
        private void warn(String code, String symbol, String from) { findings.add(new Finding(false, code, symbol, from)); }
    }

    // -------------------------------------------------- diff: lib -> lib

    /** Changes to the public surface that break a plugin compiled before them (JLS 13). */
    static final class Diff {
        final Map<String, Cls> old, now;
        final Set<Finding> out = new TreeSet<>();
        /** Why an internal type is judged as API, empty for a type that is API by itself. */
        private String leakedBy = "";

        final Used usage;
        int judged;

        Diff(Map<String, Cls> old, Map<String, Cls> now, Used usage) {
            this.old = old;
            this.now = now;
            this.usage = usage;
        }

        Cls oldOf(String name) { Cls c = old.get(name); return c != null ? c : jdk(name); }
        Cls newOf(String name) { Cls c = now.get(name); return c != null ? c : jdk(name); }

        Set<Finding> run() {
            Map<String, String> api = exposed(old);
            if (api.isEmpty()) throw new Unusable("the old jar has no public API to compare");
            for (var e : api.entrySet()) {
                leakedBy = e.getValue();
                type(old.get(e.getKey()), now.get(e.getKey()));
            }
            leakedBy = "";
            judged = api.size();
            if (usage == null) return out;

            // Types plugins name although nothing public hands them out: only what they really name is a promise.
            Set<Finding> named = new TreeSet<>(out);
            for (Cls c : old.values()) {
                if (api.containsKey(c.name) || !usage.symbols.containsKey(dots(c.name))) continue;
                judged++;
                out.clear();
                type(c, now.get(c.name));
                out.stream().filter(f -> usage.symbols.containsKey(f.symbol.replaceAll("<:.*", "")) || f.code.equals("ABSTRACT_ADDED"))
                        .map(f -> new Finding(f.error, f.code, f.symbol, "internal, but plugins name it" + (f.detail.isEmpty() ? "" : "; " + f.detail)))
                        .forEach(named::add);
            }
            out.clear();
            for (Finding f : named) out.add(weigh(f));
            return out;
        }

        private Finding weigh(Finding f) {
            // A new case names no old symbol, and a constant is copied into its users: neither can be counted.
            if (Set.of("ENUM_CONSTANT_ADDED", "SEALED_SUBTYPE_ADDED", "CONSTANT_CHANGED").contains(f.code)) return f;
            // Annotating leaves no reference either, so nobody can say how many plugins do it.
            if (f.code.startsWith("ANNOTATION_") || f.code.equals("RETENTION_REDUCED")) return f;
            boolean body = f.code.equals("ABSTRACT_ADDED");
            int n = body ? usage.bodies.getOrDefault(f.symbol.replaceAll("#.*", ""), 0) : usage.symbols.getOrDefault(f.symbol.replaceAll("<:.*", ""), 0);
            boolean harmless = body && n == 0 && !f.symbol.startsWith("net.exylia.lib.api.");
            return new Finding(f.error && !harmless, f.code, f.symbol, (f.detail.isEmpty() ? "" : f.detail + "; ")
                    + (n == 0 ? "no known plugin " + (body ? "implements" : "uses") + " it" : (body ? "implemented" : "used") + " by " + n + " known plugin(s)"));
        }

        private void type(Cls a, Cls b) {
            String name = dots(a.name);
            if (b == null) { error("TYPE_REMOVED", name, ""); return; }
            if (!isPublic(b, now)) error("TYPE_NOT_PUBLIC", name, "");
            if (a.is(INTERFACE) != b.is(INTERFACE)) { error("KIND_CHANGED", name, a.is(INTERFACE) ? "interface to class" : "class to interface"); return; }
            if (a.runtime && !b.runtime) error("RETENTION_REDUCED", name, "was RUNTIME");
            boolean open = extendable(a);
            if (open && b.is(FINAL)) error("CLASS_FINAL", name, "");
            if (a.permitted == null && b.permitted != null) error("TYPE_SEALED", name, "");
            if (!a.is(ABSTRACT) && b.is(ABSTRACT) && a.methods.entrySet().stream().anyMatch(e -> e.getKey().startsWith("<init>") && e.getValue().is(PUBLIC))) {
                error("CLASS_ABSTRACT", name, "");
            }
            Set<String> kept = new HashSet<>();
            ancestors(b, this::newOf).forEach(c -> { kept.add(c.name); kept.addAll(c.parents()); });
            ancestors(a, this::oldOf).flatMap(c -> c.parents().stream()).distinct().filter(p -> !kept.contains(p))
                    .forEach(p -> {
                        Cls parent = old.get(p);
                        if (parent == null || isPublic(parent, old) && !p.contains("/internal/")) { error("SUPERTYPE_REMOVED", name + "<:" + dots(p), ""); return; }
                        // A parent plugins cannot name still gave the type its public members.
                        for (boolean field : new boolean[]{false, true}) {
                            (field ? parent.fields : parent.methods).forEach((key, m) -> {
                                if (!m.is(PUBLIC) || m.is(SYNTHETIC) || key.startsWith("<")) return;
                                Found found = field ? LibCompat.field(b, key, this::newOf) : method(b, key, this::newOf);
                                if (found.owner == null) {
                                    error(field ? "FIELD_REMOVED" : "METHOD_REMOVED", name + "#" + key, "was inherited from " + dots(p));
                                }
                            });
                        }
                    });
            if (open && a.permitted == null) {
                Set<String> before = abstracts(a, this::oldOf);
                for (String key : abstracts(b, this::newOf)) {
                    Member added = method(b, key, this::newOf).member;
                    if (before.contains(key) || added != null && added.optional) continue;
                    if (a.is(ANNOTATION)) { error("ANNOTATION_ELEMENT_ADDED", name + "#" + key, ""); continue; }
                    boolean known = usage != null && usage.bodies.containsKey(name);
                    out.add(new Finding(!b.nonExtendable || known, "ABSTRACT_ADDED", name + "#" + key,
                            why("breaks only plugins that implement or extend it")));
                }
            }
            for (var e : a.methods.entrySet()) member(a, b, e.getKey(), e.getValue(), false, open);
            for (var e : a.fields.entrySet()) member(a, b, e.getKey(), e.getValue(), true, open);
            for (var e : b.fields.entrySet()) {
                if (e.getValue().is(ENUM) && !a.fields.containsKey(e.getKey())) {
                    warn("ENUM_CONSTANT_ADDED", name + "#" + e.getKey().substring(0, e.getKey().indexOf(':')), "breaks a switch without default");
                }
            }
            if (a.permitted != null && b.permitted != null) {
                for (String p : b.permitted) if (!a.permitted.contains(p)) warn("SEALED_SUBTYPE_ADDED", name, dots(p) + ", breaks a switch without default");
            }
        }

        private void member(Cls a, Cls b, String key, Member m, boolean field, boolean open) {
            if (!m.is(PUBLIC) && !(m.is(PROTECTED) && open) || m.is(SYNTHETIC) && !m.is(BRIDGE)) return;
            String symbol = dots(a.name) + "#" + key;
            // Marked @Internal, but a plugin that calls it breaks all the same.
            if (m.internal && (usage == null || !usage.symbols.containsKey(symbol))) return;
            Found found = field ? LibCompat.field(b, key, this::newOf) : key.startsWith("<init>")
                    ? new Found(b.methods.containsKey(key) ? b : null, b.methods.get(key), false) : method(b, key, this::newOf);
            if (found.owner == null) {
                String name = key.substring(0, key.indexOf(field ? ':' : '('));
                boolean sameName = (field ? b.fields : b.methods).entrySet().stream()
                        .anyMatch(e -> e.getKey().startsWith(name + (field ? ":" : "(")) && e.getValue().is(PUBLIC));
                boolean record = "java/lang/Record".equals(a.superName) && name.equals("<init>");
                error(field ? "FIELD_REMOVED" : record ? "RECORD_CONSTRUCTOR_REMOVED" : "METHOD_REMOVED", symbol,
                        sameName ? "the name stays with another signature" : "");
                return;
            }
            Member n = found.member;
            if (m.is(STATIC) != n.is(STATIC)) error(n.is(STATIC) ? "MEMBER_BECAME_STATIC" : "MEMBER_BECAME_INSTANCE", symbol, "");
            if (m.is(PUBLIC) && !n.is(PUBLIC) || !n.is(PUBLIC) && !n.is(PROTECTED)) error("ACCESS_REDUCED", symbol, "");
            if (field) {
                if (!m.is(FINAL) && n.is(FINAL)) error("FIELD_FINAL", symbol, "");
                if (m.constant != null && !m.constant.equals(n.constant)) {
                    error("CONSTANT_CHANGED", symbol, m.constant + " to " + (n.constant == null ? "a value set at runtime" : n.constant));
                }
            } else {
                if (m.optional && !n.optional) error("ANNOTATION_DEFAULT_REMOVED", symbol, "");
                if (open && !m.is(FINAL) && n.is(FINAL) && !m.is(STATIC)) error("METHOD_FINAL", symbol, "");
            }
            if (!Objects.equals(m.signature, n.signature)) warn("GENERICS_CHANGED", symbol, "source only");
        }

        private void error(String code, String symbol, String detail) { out.add(new Finding(true, code, symbol, why(detail))); }
        private void warn(String code, String symbol, String detail) { out.add(new Finding(false, code, symbol, why(detail))); }
        private String why(String detail) {
            return leakedBy.isEmpty() ? detail : (detail.isEmpty() ? "" : detail + "; ") + "internal type handed out by " + leakedBy;
        }
    }

    /**
     * Every type a plugin can hold without naming {@code internal}: the API itself (empty value) and
     * the internal types its public signatures hand out, each with the symbol that exposes it.
     */
    static Map<String, String> exposed(Map<String, Cls> world) {
        Map<String, String> out = new TreeMap<>();
        Deque<Cls> todo = new ArrayDeque<>();
        for (Cls c : world.values()) if (isApi(c, world)) { out.put(c.name, ""); todo.add(c); }
        while (!todo.isEmpty()) {
            Cls c = todo.poll();
            boolean open = extendable(c);
            Map<String, String> next = new LinkedHashMap<>();
            for (Map<String, Member> members : List.of(c.fields, c.methods)) {
                members.forEach((key, m) -> {
                    if ((m.is(PUBLIC) || m.is(PROTECTED) && open) && !m.internal && !m.is(SYNTHETIC)) {
                        for (String type : types(key.substring(Math.max(key.indexOf('('), key.indexOf(':'))))) next.putIfAbsent(type, dots(c.name) + "#" + key);
                    }
                });
            }
            for (String parent : c.parents()) next.putIfAbsent(parent, dots(c.name) + " (supertype)");
            next.forEach((type, by) -> {
                Cls t = world.get(type);
                if (t != null && t.is(PUBLIC) && out.putIfAbsent(type, by) == null) todo.add(t);
            });
        }
        return out;
    }

    static boolean isPublic(Cls c, Map<String, Cls> world) {
        if (!c.is(PUBLIC) || c.innerAccess != null && (c.innerAccess & (PUBLIC | PROTECTED)) == 0) return false;
        int cut = c.name.lastIndexOf('$');
        Cls outer = cut < 0 ? null : world.get(c.name.substring(0, cut));
        return outer == null || isPublic(outer, world);
    }

    /** Public, outside {@code internal}, and not marked {@code @ApiStatus.Internal} itself or through its outer class. */
    static boolean isApi(Cls c, Map<String, Cls> world) {
        if (!c.name.startsWith(LIB) || c.name.contains("/internal/") || c.internal || !isPublic(c, world)) return false;
        int cut = c.name.lastIndexOf('$');
        Cls outer = cut < 0 ? null : world.get(c.name.substring(0, cut));
        return outer == null || isApi(outer, world);
    }

    static boolean extendable(Cls c) {
        return !c.is(FINAL) && (c.is(INTERFACE) || c.methods.entrySet().stream()
                .anyMatch(e -> e.getKey().startsWith("<init>") && (e.getValue().is(PUBLIC) || e.getValue().is(PROTECTED))));
    }

    // --------------------------------------------------------- resolution

    interface World { Cls get(String name); }

    /** Where a member was found; {@code unknown} when an ancestor outside our reach could still declare it. */
    record Found(Cls owner, Member member, boolean unknown) { }

    static Found field(Cls c, String key, World world) { return find(c, key, world, true); }
    static Found method(Cls c, String key, World world) { return find(c, key, world, false); }

    private static Found find(Cls c, String key, World world, boolean field) {
        if (key.startsWith("<init>")) return new Found(c.methods.containsKey(key) ? c : null, c.methods.get(key), false);
        boolean unknown = false;
        Found first = null;
        for (Cls a : ancestors(c, world).toList()) {
            Member m = (field ? a.fields : a.methods).get(key);
            // An interface's static methods are not inherited.
            if (m != null && !(a != c && a.is(INTERFACE) && m.is(STATIC) && !field)) { first = new Found(a, m, false); break; }
            for (String p : a.parents()) if (world.get(p) == null) unknown = true;
        }
        if (first == null && c.is(INTERFACE) && !field) {
            Cls object = jdk("java/lang/Object");
            if (object.methods.containsKey(key)) return new Found(object, object.methods.get(key), false);
        }
        return first != null ? first : new Found(null, null, unknown);
    }

    /** The type, its superclasses, then every interface: the order the JVM resolves in. */
    static Stream<Cls> ancestors(Cls c, World world) {
        Map<String, Cls> seen = new LinkedHashMap<>();
        for (Cls s = c; s != null; s = s.superName == null ? null : world.get(s.superName)) seen.put(s.name, s);
        Deque<Cls> todo = new ArrayDeque<>(seen.values());
        while (!todo.isEmpty()) {
            for (String i : todo.poll().interfaces) {
                Cls next = world.get(i);
                if (next != null && seen.putIfAbsent(i, next) == null) todo.add(next);
            }
        }
        return seen.values().stream();
    }

    /** Abstract methods nothing in the type's own hierarchy implements. */
    static Set<String> abstracts(Cls c, World world) {
        Set<String> open = new TreeSet<>(), done = new HashSet<>();
        List<Cls> up = ancestors(c, world).toList();
        for (Cls a : up) for (var e : a.methods.entrySet()) {
            if (!e.getValue().is(ABSTRACT) && !e.getValue().is(STATIC)) done.add(e.getKey());
        }
        for (Cls a : up) for (var e : a.methods.entrySet()) if (e.getValue().is(ABSTRACT)) open.add(e.getKey());
        open.removeAll(done);
        open.removeAll(jdk("java/lang/Object").methods.keySet());
        return open;
    }

    private static final Map<String, Cls> JDK = new HashMap<>();

    /** The server API given with {@code --server}, or null. */
    private static ClassLoader server;

    private static ClassLoader serverApi(Path dir) throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            List<java.net.URL> jars = new ArrayList<>();
            for (Path p : files.filter(f -> f.toString().endsWith(".jar")).toList()) jars.add(p.toUri().toURL());
            if (jars.isEmpty()) throw new Unusable("no jars in " + dir);
            return new java.net.URLClassLoader(jars.toArray(java.net.URL[]::new), null);
        }
    }

    /** A class of the JDK, or of the server API when there is one: what both jars run beside. */
    static Cls jdk(String name) {
        boolean java = name.startsWith("java");
        if (!java && (server == null || name.startsWith(LIB))) return null;
        return JDK.computeIfAbsent(name, n -> {
            try (InputStream in = !java ? server.getResourceAsStream(n + ".class") : ClassLoader.getSystemResourceAsStream(n + ".class")) {
                return in == null ? null : Cls.read(in.readAllBytes(), false);
            } catch (IOException unreadable) {
                return null;
            }
        });
    }

    static Map<String, Cls> load(Path target, boolean code) {
        Map<String, Cls> out = new HashMap<>();
        try {
            if (Files.isDirectory(target)) {
                try (Stream<Path> files = Files.walk(target)) {
                    for (Path f : files.filter(p -> p.toString().endsWith(".class")).toList()) add(out, f.toString(), Files.readAllBytes(f), code);
                }
            } else {
                if (!Files.isRegularFile(target) || Files.size(target) == 0) throw new Unusable("missing or empty: " + target);
                try (ZipFile zip = new ZipFile(target.toFile())) {
                    for (ZipEntry e : zip.stream().toList()) {
                        String n = e.getName();
                        if (!n.endsWith(".class") || n.startsWith("META-INF/") || n.endsWith("module-info.class")) continue;
                        if (!code && !n.startsWith(LIB)) continue;
                        try (InputStream in = zip.getInputStream(e)) { add(out, n, in.readAllBytes(), code); }
                    }
                }
            }
        } catch (IOException unreadable) {
            throw new Unusable("cannot read " + target + ": " + unreadable.getMessage());
        }
        if (out.isEmpty()) throw new Unusable("no " + (code ? "" : "library ") + "classes in " + target);
        return out;
    }

    private static void add(Map<String, Cls> out, String entry, byte[] bytes, boolean code) {
        try {
            Cls c = Cls.read(bytes, code);
            out.put(c.name, c);
        } catch (IOException | RuntimeException broken) {
            throw new Unusable("cannot parse " + entry + ": " + broken);
        }
    }

    static String dots(String type) { return type.replace('/', '.'); }

    static List<String> types(String descriptor) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < descriptor.length(); i++) {
            if (descriptor.charAt(i) == 'L') {
                int end = descriptor.indexOf(';', i);
                out.add(descriptor.substring(i + 1, end));
                i = end;
            }
        }
        return out;
    }

    // --------------------------------------------------------- class file

    static final int PUBLIC = 1, PRIVATE = 2, PROTECTED = 4, STATIC = 8, FINAL = 0x10, BRIDGE = 0x40,
            INTERFACE = 0x200, ABSTRACT = 0x400, SYNTHETIC = 0x1000, ANNOTATION = 0x2000, ENUM = 0x4000;

    static final class Member {
        int access;
        boolean internal;
        /** An annotation element with a default, which older uses may leave out. */
        boolean optional;
        String constant, signature;
        boolean is(int flag) { return (access & flag) != 0; }
    }

    /** {@code isStatic} is null when the opcode does not say (a method handle). */
    record Ref(boolean field, String owner, String name, String descriptor, boolean onInterface, Boolean isStatic, boolean write) {
        String key() { return field ? name + ":" + descriptor : name + descriptor; }
    }

    record Lambda(String type, String method, boolean bridged) { }

    /** A switch without default: over an enum (its synthetic map) or over types (its labels). */
    record Switch(String mapClass, String mapField, Set<String> labels) { }

    static final class Cls {
        String name, superName;
        int access;
        Integer innerAccess;
        boolean internal, nonExtendable;
        /** An annotation that can be read while the server runs. */
        boolean runtime;
        Set<String> permitted;
        final List<String> interfaces = new ArrayList<>();
        final Map<String, Member> fields = new LinkedHashMap<>(), methods = new LinkedHashMap<>();
        final Set<String> classRefs = new HashSet<>(), created = new HashSet<>(), strings = new HashSet<>(), ownDescriptors = new HashSet<>();
        final Set<Ref> refs = new HashSet<>();
        final Set<Lambda> lambdas = new HashSet<>();
        final List<Switch> switches = new ArrayList<>();

        boolean is(int flag) { return (access & flag) != 0; }

        List<String> parents() {
            List<String> out = new ArrayList<>(interfaces);
            if (superName != null) out.add(superName);
            return out;
        }

        static Cls read(byte[] bytes, boolean code) throws IOException {
            Reader r = new Reader(bytes);
            return r.read(code);
        }
    }

    private static final class Reader {
        final byte[] bytes;
        final DataInputStream in;
        Object[] pool;
        int[][] links;
        int[] tags;
        final List<int[]> bootstraps = new ArrayList<>();
        final List<int[]> bodies = new ArrayList<>();
        final Cls c = new Cls();

        Reader(byte[] bytes) {
            this.bytes = bytes;
            this.in = new DataInputStream(new ByteArrayInputStream(bytes));
        }

        String utf(int i) { return (String) pool[i]; }
        String cls(int i) { return utf(links[i][0]); }

        Cls read(boolean code) throws IOException {
            if (in.readInt() != 0xCAFEBABE) throw new IOException("not a class file");
            in.readInt();
            int count = in.readUnsignedShort();
            pool = new Object[count];
            links = new int[count][];
            tags = new int[count];
            for (int i = 1; i < count; i++) {
                int tag = tags[i] = in.readUnsignedByte();
                switch (tag) {
                    case 1 -> pool[i] = in.readUTF();
                    case 3 -> pool[i] = in.readInt();
                    case 4 -> pool[i] = in.readFloat();
                    case 5 -> pool[i++] = in.readLong();
                    case 6 -> pool[i++] = in.readDouble();
                    case 7, 8, 16, 19, 20 -> links[i] = new int[]{in.readUnsignedShort()};
                    case 9, 10, 11, 12, 17, 18 -> links[i] = new int[]{in.readUnsignedShort(), in.readUnsignedShort()};
                    case 15 -> links[i] = new int[]{in.readUnsignedByte(), in.readUnsignedShort()};
                    default -> throw new IOException("unknown constant pool tag " + tag);
                }
            }
            c.access = in.readUnsignedShort();
            c.name = cls(in.readUnsignedShort());
            int s = in.readUnsignedShort();
            c.superName = s == 0 ? null : cls(s);
            for (int n = in.readUnsignedShort(); n > 0; n--) c.interfaces.add(cls(in.readUnsignedShort()));
            members(c.fields, true);
            members(c.methods, false);
            for (int n = in.readUnsignedShort(); n > 0; n--) {
                String attribute = utf(in.readUnsignedShort());
                int length = in.readInt();
                switch (attribute) {
                    case "InnerClasses" -> {
                        for (int k = in.readUnsignedShort(); k > 0; k--) {
                            String inner = cls(in.readUnsignedShort());
                            in.readInt();
                            int flags = in.readUnsignedShort();
                            if (inner.equals(c.name)) c.innerAccess = flags;
                        }
                    }
                    case "PermittedSubclasses" -> {
                        c.permitted = new LinkedHashSet<>();
                        for (int k = in.readUnsignedShort(); k > 0; k--) c.permitted.add(cls(in.readUnsignedShort()));
                    }
                    case "BootstrapMethods" -> {
                        for (int k = in.readUnsignedShort(); k > 0; k--) {
                            int handle = in.readUnsignedShort();
                            int[] b = new int[in.readUnsignedShort() + 1];
                            b[0] = handle;
                            for (int j = 1; j < b.length; j++) b[j] = in.readUnsignedShort();
                            bootstraps.add(b);
                        }
                    }
                    case "RuntimeInvisibleAnnotations", "RuntimeVisibleAnnotations" -> {
                        Set<String> found = annotations(in.readNBytes(length));
                        c.internal |= found.contains("Lorg/jetbrains/annotations/ApiStatus$Internal;");
                        c.runtime |= found.contains("Ljava/lang/annotation/Retention;RUNTIME");
                        c.nonExtendable |= found.contains("Lorg/jetbrains/annotations/ApiStatus$NonExtendable;");
                    }
                    default -> in.skipNBytes(length);
                }
            }
            if (code) {
                for (int i = 1; i < count; i++) {
                    if (tags[i] == 7) {
                        String type = cls(i);
                        if (type.startsWith("[")) c.classRefs.addAll(types(type));
                        else c.classRefs.add(type);
                    } else if (tags[i] == 8) {
                        c.strings.add(utf(links[i][0]));
                    } else if (tags[i] == 15) {
                        int kind = links[i][0];
                        c.refs.add(ref(links[i][1], kind == 6 || kind == 2 || kind == 4, kind == 3 || kind == 4));
                    }
                }
                for (int[] body : bodies) walk(body[0], body[1]);
            }
            return c;
        }

        private void members(Map<String, Member> into, boolean field) throws IOException {
            for (int n = in.readUnsignedShort(); n > 0; n--) {
                Member m = new Member();
                m.access = in.readUnsignedShort();
                String name = utf(in.readUnsignedShort()), descriptor = utf(in.readUnsignedShort());
                into.put(field ? name + ":" + descriptor : name + descriptor, m);
                c.ownDescriptors.add(descriptor);
                for (int k = in.readUnsignedShort(); k > 0; k--) {
                    String attribute = utf(in.readUnsignedShort());
                    int length = in.readInt();
                    switch (attribute) {
                        case "Code" -> {
                            in.readInt();
                            int size = in.readInt();
                            bodies.add(new int[]{bytes.length - in.available(), size});
                            in.skipNBytes(length - 8);
                        }
                        case "ConstantValue" -> {
                            int i = in.readUnsignedShort();
                            m.constant = String.valueOf(tags[i] == 8 ? utf(links[i][0]) : pool[i]);
                        }
                        case "AnnotationDefault" -> {
                            m.optional = true;
                            in.skipNBytes(length);
                        }
                        case "Signature" -> m.signature = utf(in.readUnsignedShort());
                        case "RuntimeInvisibleAnnotations" ->
                                m.internal = annotations(in.readNBytes(length)).contains("Lorg/jetbrains/annotations/ApiStatus$Internal;");
                        default -> in.skipNBytes(length);
                    }
                }
            }
        }

        private Ref ref(int i, Boolean isStatic, boolean write) {
            int[] nt = links[links[i][1]];
            return new Ref(tags[i] == 9, cls(links[i][0]), utf(nt[0]), utf(nt[1]), tags[i] == 11, isStatic, write);
        }

        private int u2(int p) { return (bytes[p] & 255) << 8 | bytes[p + 1] & 255; }
        private int s4(int p) { return u2(p) << 16 | u2(p + 2); }

        /** Every member access, object creation, lambda and default-less switch of one method body. */
        private void walk(int start, int size) {
            Ref map = null;
            Set<String> labels = null;
            boolean unmatched = false;
            for (int p = start; p < start + size; ) {
                int op = bytes[p] & 255;
                switch (op) {
                    case 178, 179, 180, 181 -> {
                        Ref r = ref(u2(p + 1), op <= 179, op == 179 || op == 181);
                        c.refs.add(r);
                        if (r.name.startsWith("$SwitchMap$net$exylia$lib$")) map = r;
                    }
                    case 182, 183, 184, 185 -> c.refs.add(ref(u2(p + 1), op == 184, false));
                    case 186 -> {
                        int[] indy = links[u2(p + 1)];
                        int[] boot = bootstraps.get(indy[0]);
                        Ref factory = ref(links[boot[0]][1], null, false);
                        int[] nt = links[indy[1]];
                        String result = utf(nt[1]).substring(utf(nt[1]).indexOf(')') + 1);
                        if (factory.owner.equals("java/lang/invoke/LambdaMetafactory")) {
                            c.lambdas.add(new Lambda(result.substring(1, result.length() - 1),
                                    utf(nt[0]) + utf(links[boot[1]][0]), factory.name.equals("altMetafactory")));
                        } else if (factory.name.equals("typeSwitch")) {
                            labels = labels == null ? new HashSet<>() : labels;
                            for (int j = 1; j < boot.length; j++) if (tags[boot[j]] == 7) labels.add(cls(boot[j]));
                        }
                    }
                    case 187 -> {
                        String type = cls(u2(p + 1));
                        c.created.add(type);
                        unmatched |= type.equals("java/lang/MatchException");
                    }
                    default -> { }
                }
                p += length(op, p, start);
            }
            if (!unmatched) return;
            if (map != null) c.switches.add(new Switch(map.owner, map.name, Set.of()));
            if (labels != null) c.switches.add(new Switch(null, null, labels));
        }

        private int length(int op, int p, int start) {
            if (op == 170 || op == 171) {
                int q = p + 4 - (p - start) % 4;
                return op == 170 ? q + 12 + 4 * (s4(q + 8) - s4(q + 4) + 1) - p : q + 8 + 8 * s4(q + 4) - p;
            }
            if (op == 196) return (bytes[p + 1] & 255) == 132 ? 6 : 4;
            if (op == 16 || op == 18 || op >= 21 && op <= 25 || op >= 54 && op <= 58 || op == 169 || op == 188) return 2;
            if (op == 17 || op == 19 || op == 20 || op == 132 || op >= 153 && op <= 168 || op >= 178 && op <= 184
                    || op == 187 || op == 189 || op == 192 || op == 193 || op == 198 || op == 199) return 3;
            if (op == 197) return 4;
            if (op == 185 || op == 186 || op == 200 || op == 201) return 5;
            return 1;
        }

        private Set<String> annotations(byte[] body) throws IOException {
            DataInputStream a = new DataInputStream(new ByteArrayInputStream(body));
            Set<String> out = new HashSet<>();
            for (int n = a.readUnsignedShort(); n > 0; n--) {
                String type = annotation(a);
                out.add(type);
                if (type.equals("Ljava/lang/annotation/Retention;")) out.add(type + policy);
            }
            return out;
        }

        private String annotation(DataInputStream a) throws IOException {
            String type = utf(a.readUnsignedShort());
            for (int n = a.readUnsignedShort(); n > 0; n--) { a.readUnsignedShort(); value(a); }
            return type;
        }

        /** The last enum constant read: the value of a {@code @Retention}, which holds nothing else. */
        private String policy;

        private void value(DataInputStream a) throws IOException {
            switch (a.readUnsignedByte()) {
                case 'e' -> { a.readUnsignedShort(); policy = utf(a.readUnsignedShort()); }
                case '@' -> annotation(a);
                case '[' -> { for (int n = a.readUnsignedShort(); n > 0; n--) value(a); }
                default -> a.readUnsignedShort();
            }
        }
    }
}
