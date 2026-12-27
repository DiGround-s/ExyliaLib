import com.sun.source.tree.*;
import com.sun.source.util.*;

import javax.lang.model.element.Modifier;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;
import java.util.stream.*;

/**
 * Builds the ExyliaLib capability catalogue from source: Javadoc and signatures of
 * the library, plus the task examples that compile with its tests. Parse only (no
 * classpath), JDK compiler tree API, no dependency.
 *
 * Usage, from the library root:
 *   java tools/catalog/Catalog.java --lib .             writes docs/index.md and docs/tasks.md (committed) and
 *                                                       build/capabilities/ (one page per capability, not committed)
 *   java tools/catalog/Catalog.java --lib . --check     writes nothing; exit 1 when the committed two are stale or a
 *                                                       new problem appears that tools/catalog/known.txt does not list
 *   --consumers DIR   re-reads the plugins under DIR and refreshes tools/catalog/usage.tsv (counts only, no
 *                     names, no code). The counts order entry points and methods.
 *   --internal DIR    also writes pages under DIR with who uses what and one real call each. They hold consumer
 *                     code, so DIR must be outside the library.
 *   --prefer A,B      consumers whose calls win ties for the real call.
 *
 * ponytail: names are resolved by import and declared type, not attributed, so a
 * chained call on an inferred type is not counted. Attribute with a classpath if
 * per-method counts ever have to be exact.
 */
public class Catalog {

    static final String ROOT = "net.exylia.lib";
    static final Set<String> REFERENCE = new HashSet<>();
    static final String TASKS = "src/test/java/examples/TaskExamples.java";
    static final Set<String> NOT_MODULE_DOCS = Set.of("index.md", "tasks.md", "agents.md");
    /** Lifecycle hooks the library calls itself; never something a plugin needs. */
    static final Set<String> PLUMBING = Set.of("release", "releaseAll", "shutdown", "start", "stop", "init", "bootstrap");

    record Member(String name, String signature, String summary, boolean isStatic, boolean deprecated, String returns) {}

    static final class Type {
        String pkg, name, kind, summary = "", since = "", deprecated, sample = "", file;
        int line;
        boolean hasPublicCtor, entry;
        final List<Member> members = new ArrayList<>();
        final List<String> constructors = new ArrayList<>();
        final Set<String> inheritedOrNested = new HashSet<>();
        final Set<String> consumers = new TreeSet<>();
        int users;
        final Map<String, Integer> calls = new HashMap<>();
        /** Best call seen per method; the page shows the one of the most used method. */
        final Map<String, Example> examples = new HashMap<>();
        Example example;
        String doc = "";
        int docMentions;

        String fqn() { return pkg + "." + name; }
        Member member(String n) { return members.stream().filter(m -> m.name.equals(n)).findFirst().orElse(null); }
    }

    record Example(String file, int line, String code, double score) {}

    /** A capability with more entry points than this gets one page each. */
    static final int SPLIT = 8;
    /** Names per capability in the index; `util` is a mixed bag, so all of its names show. */
    static final int INDEX_NAMES = 3;

    /** One compiled example: what it does, its body, the entry point it starts with. */
    record Task(String task, String code, String call, Type type) {}

    static final Map<String, Type> TYPES = new TreeMap<>();
    static final Map<String, List<Type>> BY_SIMPLE = new HashMap<>();

    public static void main(String[] args) throws Exception {
        Map<String, String> opt = new HashMap<>();
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--check")) opt.put("check", "1");
            else if (args[i].startsWith("--") && i + 1 < args.length) opt.put(args[i].substring(2), args[++i]);
            else throw new IllegalArgumentException("unknown argument " + args[i]);
        }
        Path lib = Path.of(need(opt, "lib")).toAbsolutePath().normalize(), out = lib.resolve("docs"), own = lib.resolve("tools/catalog");
        Path internal = opt.containsKey("internal") ? Path.of(opt.get("internal")).toAbsolutePath().normalize() : null;
        if (internal != null && (internal.startsWith(lib) || !opt.containsKey("consumers")))
            throw new IllegalArgumentException("--internal needs --consumers and a directory outside the library");
        if (opt.containsKey("prefer")) REFERENCE.addAll(List.of(opt.get("prefer").split(",")));

        List<Path> libFiles = java(lib.resolve("src/main/java")).stream().filter(f -> !f.endsWith("package-info.java")).toList();
        parse(libFiles, (unit, trees, src) -> readLibrary(lib, unit, trees));
        for (Type t : TYPES.values()) BY_SIMPLE.computeIfAbsent(t.name, k -> new ArrayList<>()).add(t);
        for (Type t : TYPES.values()) t.entry = isEntry(t);
        markBuilt();

        Path usage = own.resolve("usage.tsv");
        if (opt.containsKey("consumers")) {
            Path root = Path.of(opt.get("consumers")).toAbsolutePath().normalize();
            List<Path> files = new ArrayList<>();
            try (Stream<Path> s = Files.list(root)) {
                for (Path p : s.sorted().toList()) {
                    String name = p.getFileName().toString();
                    if (!name.startsWith("ExyliaLib") && !name.endsWith("-worktrees") && Files.isDirectory(p))
                        files.addAll(java(p).stream().filter(f -> root.relativize(f).toString().contains("/src/main/")).toList());
                }
            }
            parse(files, (unit, trees, src) -> readConsumer(root, unit, trees, src));
            pickExamples();
            for (Type t : TYPES.values()) t.users = t.consumers.size();
        } else if (Files.exists(usage)) readUsage(usage);

        List<String> problems = new ArrayList<>();
        linkDocs(lib, problems);
        List<Task> tasks = readTasks(lib.resolve(TASKS), problems);
        for (String f : List.of("tools/lint/rules.tsv", "docs/agents.md"))
            if (Files.exists(lib.resolve(f))) verify(Path.of(f).getFileName().toString(), Files.readString(lib.resolve(f)), problems);
        for (Type t : TYPES.values()) {
            if (!t.entry) continue;
            if (t.doc.isEmpty()) problems.add("no-doc " + t.fqn());
            if (t.summary.isEmpty()) problems.add("no-javadoc " + t.fqn());
            if (t.since.isEmpty()) problems.add("no-since " + t.fqn());
        }
        Collections.sort(problems);

        Map<String, List<Type>> caps = capabilities();
        Map<Path, String> committed = new LinkedHashMap<>();
        committed.put(Path.of("index.md"), index(caps, tasks));
        committed.put(Path.of("tasks.md"), tasksPage(tasks));
        Set<String> known = Files.exists(own.resolve("known.txt")) ? new HashSet<>(Files.readAllLines(own.resolve("known.txt"))) : Set.of();
        List<String> fresh = problems.stream().filter(p -> !known.contains(p)).toList();
        fresh.forEach(p -> System.out.println("NEW PROBLEM  " + p));

        if (opt.containsKey("check")) {
            List<String> stale = new ArrayList<>();
            for (var e : committed.entrySet()) {
                Path f = out.resolve(e.getKey());
                if (!Files.exists(f) || !Files.readString(f).equals(e.getValue())) stale.add(e.getKey().toString());
            }
            stale.stream().sorted().forEach(p -> System.out.println("STALE  docs/" + p));
            boolean ok = stale.isEmpty() && fresh.isEmpty();
            System.out.println(ok ? "catalogue ok" : "catalogue out of date: java tools/catalog/Catalog.java --lib .");
            System.exit(ok ? 0 : 1);
        }
        Map<Path, String> pages = pages(caps, tasks, false);
        for (var e : committed.entrySet()) Files.writeString(out.resolve(e.getKey()), e.getValue());
        write(lib.resolve("build/capabilities"), pages);
        if (opt.containsKey("consumers")) Files.writeString(usage, usage());
        if (internal != null) write(internal.resolve("capabilities"), pages(caps, tasks, true));

        long entries = TYPES.values().stream().filter(t -> t.entry).count();
        System.out.printf(Locale.ROOT, "%d files, %d public types, %d entry points, %d capabilities, %d tasks%n", libFiles.size(), TYPES.size(), entries, caps.size(), tasks.size());
        System.out.printf(Locale.ROOT, "entry points: with doc %d, with @since %d, with consumer %d, with Javadoc sample %d%n",
                count(t -> !t.doc.isEmpty()), count(t -> !t.since.isEmpty()), count(t -> t.users > 0), count(t -> !t.sample.isEmpty()));
        System.out.printf(Locale.ROOT, "index %d bytes, pages max %d / median %d bytes, problems %d (new %d)%n", committed.get(Path.of("index.md")).getBytes().length,
                sizes(pages).max().orElse(0), sizes(pages).sorted().skip(pages.size() / 2).findFirst().orElse(0), problems.size(), fresh.size());
    }

    static void write(Path dir, Map<Path, String> pages) throws IOException {
        Files.createDirectories(dir);
        try (Stream<Path> s = Files.list(dir)) { for (Path p : s.toList()) Files.delete(p); }
        for (var e : pages.entrySet()) Files.writeString(dir.resolve(e.getKey()), e.getValue());
    }

    static Map<Path, String> pages(Map<String, List<Type>> caps, List<Task> tasks, boolean internal) {
        Map<Path, String> files = new LinkedHashMap<>();
        for (var e : caps.entrySet()) {
            List<Type> entries = e.getValue().stream().filter(t -> t.entry).toList();
            if (entries.size() <= SPLIT) { files.put(Path.of(e.getKey() + ".md"), detail(e.getKey(), e.getValue(), tasks, internal)); continue; }
            StringBuilder b = new StringBuilder("# " + e.getKey() + "\n\nOne page per entry point.\n\n");
            for (Type t : entries) {
                String page = e.getKey() + "." + t.name;
                b.append("- [").append(t.name).append("](").append(page).append(".md): ").append(t.summary).append('\n');
                files.put(Path.of(page + ".md"), detail(page, List.of(t), tasks, internal));
            }
            files.put(Path.of(e.getKey() + ".md"), b.toString());
        }
        return files;
    }

    /** The clearest call of the method plugins use most. */
    static void pickExamples() {
        for (Type t : TYPES.values()) {
            int top = t.calls.values().stream().mapToInt(i -> i).max().orElse(1);
            Comparator<Map.Entry<String, Example>> by = Comparator.comparingDouble(e -> e.getValue().score + 6.0 * t.calls.getOrDefault(e.getKey(), 0) / top);
            t.example = t.examples.entrySet().stream().max(by.thenComparing(Map.Entry.comparingByKey())).map(Map.Entry::getValue).orElse(null);
        }
    }

    static String usage() {
        StringBuilder b = new StringBuilder("# type\tplugins using it\tcalls per method. Counts only; refreshed by --consumers\n");
        for (Type t : TYPES.values()) {
            if (t.users == 0) continue;
            b.append(t.fqn()).append('\t').append(t.users).append('\t')
                    .append(new TreeMap<>(t.calls).entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).collect(Collectors.joining(","))).append('\n');
        }
        return b.toString();
    }

    static void readUsage(Path file) throws IOException {
        for (String l : Files.readAllLines(file)) {
            String[] c = l.split("\t", -1);
            Type t = l.startsWith("#") ? null : TYPES.get(c[0]);
            if (t == null) continue; // removed from the library since the last refresh
            t.users = Integer.parseInt(c[1]);
            for (String m : c[2].split(",")) if (!m.isEmpty()) t.calls.put(m.substring(0, m.indexOf('=')), Integer.parseInt(m.substring(m.indexOf('=') + 1)));
        }
    }

    static IntStream sizes(Map<Path, String> files) {
        return files.entrySet().stream().mapToInt(e -> e.getValue().getBytes().length);
    }

    static long count(java.util.function.Predicate<Type> p) { return TYPES.values().stream().filter(t -> t.entry).filter(p).count(); }

    static String need(Map<String, String> o, String k) {
        if (!o.containsKey(k)) throw new IllegalArgumentException("--" + k + " is required");
        return o.get(k);
    }

    // ---- parsing ---------------------------------------------------------------------------

    interface Reader { void read(CompilationUnitTree unit, Trees trees, String source) throws IOException; }

    static List<Path> java(Path dir) throws IOException {
        try (Stream<Path> s = Files.walk(dir)) { return s.filter(p -> p.toString().endsWith(".java")).sorted().toList(); }
    }

    static void parse(List<Path> files, Reader reader) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(4);
        List<Future<?>> jobs = new ArrayList<>();
        for (int i = 0; i < files.size(); i += 60) {
            List<Path> batch = files.subList(i, Math.min(files.size(), i + 60));
            jobs.add(pool.submit(() -> {
                var compiler = ToolProvider.getSystemJavaCompiler();
                try (StandardJavaFileManager fm = compiler.getStandardFileManager(d -> {}, null, null)) {
                    JavacTask task = (JavacTask) compiler.getTask(new StringWriter(), fm, d -> {}, List.of("-proc:none"), null, fm.getJavaFileObjectsFromPaths(batch));
                    Trees trees = Trees.instance(task);
                    for (CompilationUnitTree unit : task.parse()) reader.read(unit, trees, unit.getSourceFile().getCharContent(true).toString());
                }
                return null;
            }));
        }
        pool.shutdown();
        for (Future<?> j : jobs) j.get();
    }

    static void readLibrary(Path lib, CompilationUnitTree unit, Trees trees) {
        String pkg = unit.getPackageName() == null ? "" : unit.getPackageName().toString();
        if (!pkg.startsWith(ROOT + ".") || (pkg + ".").contains(".internal.")) return;
        for (Tree d : unit.getTypeDecls()) {
            if (!(d instanceof ClassTree c) || !c.getModifiers().getFlags().contains(Modifier.PUBLIC)) continue;
            Type t = new Type();
            t.pkg = pkg;
            t.name = c.getSimpleName().toString();
            t.kind = c.getKind().name().toLowerCase(Locale.ROOT).replace('_', ' ');
            t.file = lib.relativize(Path.of(unit.getSourceFile().toUri())).toString();
            t.line = line(unit, trees, c);
            TreePath path = TreePath.getPath(unit, c);
            String doc = trees.getDocComment(path);
            t.summary = firstSentence(doc);
            t.since = tag(doc, "since");
            t.sample = sample(doc);
            if (annotated(c.getModifiers(), "Deprecated")) t.deprecated = orDefault(tag(doc, "deprecated"), "deprecated");
            boolean isInterface = c.getKind() == Tree.Kind.INTERFACE || c.getKind() == Tree.Kind.ANNOTATION_TYPE;
            boolean ctorSeen = false;
            if (c.getExtendsClause() != null) t.inheritedOrNested.add("*");
            for (Tree m : c.getMembers()) {
                if (m instanceof ClassTree n) t.inheritedOrNested.add(n.getSimpleName().toString());
                if (!(m instanceof MethodTree mt)) continue;
                boolean pub = isInterface || mt.getModifiers().getFlags().contains(Modifier.PUBLIC);
                if (mt.getName().contentEquals("<init>")) {
                    if (trees.getSourcePositions().getStartPosition(unit, mt) < 0) continue;
                    ctorSeen = true;
                    if (pub) t.constructors.add("new " + t.name + "(" + mt.getParameters().stream().map(x -> clean(x.getType().toString()) + " " + x.getName()).collect(Collectors.joining(", ")) + ")");
                    t.hasPublicCtor |= pub;
                    continue;
                }
                if (!pub) continue;
                String md = trees.getDocComment(new TreePath(path, mt));
                t.members.add(new Member(mt.getName().toString(), signature(mt), firstSentence(md),
                        mt.getModifiers().getFlags().contains(Modifier.STATIC), annotated(mt.getModifiers(), "Deprecated"),
                        simple(String.valueOf(mt.getReturnType()))));
            }
            if (!ctorSeen && t.kind.equals("class") && !c.getModifiers().getFlags().contains(Modifier.ABSTRACT)) t.hasPublicCtor = true;
            synchronized (TYPES) { TYPES.put(t.fqn(), t); }
        }
    }

    /** A facade: a class nobody instantiates, whose public statics are where a plugin starts. */
    static boolean isEntry(Type t) {
        return t.kind.equals("class") && !t.hasPublicCtor && t.deprecated == null
                && t.members.stream().anyMatch(m -> m.isStatic && !PLUMBING.contains(m.name));
    }

    /** A capability without a facade is started with `new`: its entry is the class named after the package. */
    static void markBuilt() {
        Set<String> covered = TYPES.values().stream().filter(t -> t.entry).map(Catalog::capability).collect(Collectors.toSet());
        for (Type t : TYPES.values())
            if (!covered.contains(capability(t)) && t.deprecated == null && (t.kind.equals("record") || t.kind.equals("class") && t.hasPublicCtor)
                    && norm(t.name).contains(norm(t.pkg.substring(t.pkg.lastIndexOf('.') + 1)))) t.entry = true;
    }

    static void readConsumer(Path root, CompilationUnitTree unit, Trees trees, String src) {
        Map<String, Type> imported = new HashMap<>();
        for (ImportTree i : unit.getImports()) {
            String q = i.getQualifiedIdentifier().toString();
            if (!q.startsWith(ROOT + ".")) continue;
            Type t = TYPES.get(q);
            if (t == null) t = TYPES.get(q.substring(0, q.lastIndexOf('.'))); // nested type or static import
            if (t != null) imported.put(t.name, t);
            if (q.endsWith(".*")) TYPES.values().stream().filter(x -> x.pkg.equals(q.substring(0, q.length() - 2))).forEach(x -> imported.put(x.name, x));
        }
        String file = root.relativize(Path.of(unit.getSourceFile().toUri())).toString();
        String plugin = file.substring(0, file.indexOf('/'));
        Map<String, String> declared = new HashMap<>();
        new TreeScanner<Void, Void>() {
            @Override public Void visitVariable(VariableTree v, Void p) {
                if (v.getType() != null) declared.merge(v.getName().toString(), simple(v.getType().toString()), (a, b) -> a.equals(b) ? a : "?");
                return super.visitVariable(v, p);
            }
        }.scan(unit, null);
        boolean fullyQualified = src.indexOf(ROOT + ".", unit.getImports().isEmpty() ? 0 : (int) trees.getSourcePositions().getEndPosition(unit, unit.getImports().getLast())) >= 0;
        if (imported.isEmpty() && !fullyQualified) return;
        synchronized (TYPES) { imported.values().forEach(t -> t.consumers.add(plugin)); }

        new TreePathScanner<Void, Void>() {
            @Override public Void visitMethodInvocation(MethodInvocationTree call, Void p) {
                // Printing a chained receiver is quadratic, and only a plain name can be resolved anyway.
                if (call.getMethodSelect() instanceof MemberSelectTree sel
                        && (sel.getExpression() instanceof IdentifierTree || sel.getExpression() instanceof MemberSelectTree)) {
                    String receiver = sel.getExpression().toString();
                    Type t = imported.get(receiver);
                    if (t == null && receiver.startsWith(ROOT + ".")) t = TYPES.get(receiver);
                    boolean stat = t != null;
                    if (t == null) {
                        String type = declared.get(receiver.startsWith("this.") ? receiver.substring(5) : receiver);
                        if (type != null) t = imported.get(type);
                    }
                    if (t != null) {
                        String method = sel.getIdentifier().toString();
                        Member m = t.member(method);
                        Example ex = stat && t.entry && m != null && !m.deprecated && !PLUMBING.contains(method) ? example(t, method) : null;
                        synchronized (TYPES) {
                            t.consumers.add(plugin);
                            t.calls.merge(method, 1, Integer::sum);
                            if (ex != null) t.examples.merge(method, ex, (a, b) -> better(a, b) ? a : b);
                        }
                    }
                }
                return super.visitMethodInvocation(call, p);
            }

            @Override public Void visitNewClass(NewClassTree n, Void p) {
                Type t = imported.get(simple(n.getIdentifier().toString()));
                if (t != null) {
                    Example ex = t.entry ? example(t, "new") : null;
                    synchronized (TYPES) {
                        t.calls.merge("new", 1, Integer::sum);
                        if (ex != null) t.examples.merge("new", ex, (a, b) -> better(a, b) ? a : b);
                    }
                }
                return super.visitNewClass(n, p);
            }

            /** The whole statement around the call, when it is short enough to teach something. */
            Example example(Type t, String method) {
                TreePath path = getCurrentPath();
                int chain = 0;
                boolean counting = true;
                while (path != null && !(path.getLeaf() instanceof StatementTree) && !(path.getLeaf() instanceof VariableTree)) {
                    TreePath up = path.getParentPath();
                    if (counting && up != null && up.getLeaf() instanceof MemberSelectTree) chain++;
                    else if (counting && up != null && !(up.getLeaf() instanceof MethodInvocationTree)) counting = false;
                    path = up;
                }
                if (path == null) return null;
                Tree leaf = path.getLeaf();
                SourcePositions pos = trees.getSourcePositions();
                int start = (int) pos.getStartPosition(unit, leaf), end = (int) pos.getEndPosition(unit, leaf);
                if (start < 0 || end <= start || end - start > 520) return null;
                String code = dedent(src, start, end);
                int lines = (int) code.lines().count();
                if (lines > 10) return null;
                double score = Math.min(chain, 4) * 3 + (lines >= 2 && lines <= 7 ? 3 : 0) + (code.contains("->") ? 2 : 0)
                        + (REFERENCE.contains(plugin) ? 2 : 0) + (leaf instanceof IfTree ? 1 : 0) - code.length() / 200.0;
                return new Example(file, (int) unit.getLineMap().getLineNumber(start), code, score);
            }
        }.scan(unit, null);
    }

    static boolean better(Example a, Example b) {
        int c = Double.compare(a.score, b.score);
        if (c != 0) return c > 0;
        return (a.file + ":" + a.line).compareTo(b.file + ":" + b.line) < 0; // deterministic with threads
    }

    // ---- docs ------------------------------------------------------------------------------

    static final Pattern FENCE = Pattern.compile("(?ms)^\\s*```java\\s*\\n(.*?)^\\s*```");
    static final Pattern STATIC_CALL = Pattern.compile("(?<![\\w.\"])([A-Z]\\w+)\\.([a-z]\\w*)\\(");

    static void linkDocs(Path lib, List<String> problems) throws IOException {
        Map<String, String> docs = new TreeMap<>();
        try (Stream<Path> s = Files.list(lib.resolve("docs"))) {
            for (Path p : s.filter(p -> p.toString().endsWith(".md") && !NOT_MODULE_DOCS.contains(p.getFileName().toString())).toList()) docs.put(p.getFileName().toString(), Files.readString(p));
        }
        String readme = docs.remove("README.md");
        for (String d : docs.keySet()) if (readme != null && !readme.contains("(" + d)) problems.add("doc-not-in-index " + d);
        Map<String, Map<String, Integer>> words = new HashMap<>();
        for (var e : docs.entrySet()) {
            Map<String, Integer> w = new HashMap<>();
            for (String x : e.getValue().split("\\W+")) w.merge(x, 1, Integer::sum);
            words.put(e.getKey(), w);
        }
        for (Type t : TYPES.values()) {
            String last = t.pkg.substring(t.pkg.lastIndexOf('.') + 1);
            for (var e : docs.entrySet()) {
                if (e.getKey().startsWith("migration-")) continue;
                int n = words.get(e.getKey()).getOrDefault(t.name, 0);
                if (n == 0) continue;
                String stem = norm(e.getKey().replace(".md", ""));
                int score = n + (stem.equals(norm(t.name)) ? 200 : 0) + (stem.equals(norm(last)) ? 100 : 0);
                if (score > t.docMentions) { t.docMentions = score; t.doc = "docs/" + e.getKey(); }
            }
        }
        // Snippets that call a static the library does not have.
        for (var e : docs.entrySet()) {
            Matcher f = FENCE.matcher(e.getValue());
            while (f.find()) verify(e.getKey(), f.group(1).replaceAll("//.*", ""), problems);
        }
        List<String> unique = problems.stream().distinct().toList();
        problems.clear();
        problems.addAll(unique);
    }

    static void verify(String where, String text, List<String> problems) {
        Matcher c = STATIC_CALL.matcher(text);
        while (c.find()) {
            List<Type> types = BY_SIMPLE.get(c.group(1));
            if (types == null || types.size() > 1) continue; // not ours, or two types share the name
            Type t = types.getFirst();
            if (t.inheritedOrNested.contains("*") || t.kind.equals("enum") || t.kind.equals("record")) continue;
            String p = "doc-calls-missing-method " + where + " " + t.name + "." + c.group(2);
            if (t.member(c.group(2)) == null && !problems.contains(p)) problems.add(p);
        }
    }

    static String norm(String s) {
        s = s.toLowerCase(Locale.ROOT).replace("-", "");
        return s.endsWith("ies") ? s.substring(0, s.length() - 3) + "y" : s.endsWith("s") ? s.substring(0, s.length() - 1) : s;
    }

    /**
     * The task list is the examples class itself: each documented method is one task, its body the example
     * and its first library call the place to start. It compiles with the tests, so it cannot rot.
     */
    static List<Task> readTasks(Path file, List<String> problems) throws Exception {
        List<Task> out = new ArrayList<>();
        if (!Files.exists(file)) return out;
        parse(List.of(file), (unit, trees, src) -> {
            for (Tree d : unit.getTypeDecls()) {
                if (!(d instanceof ClassTree c)) continue;
                for (Tree m : c.getMembers()) {
                    if (!(m instanceof MethodTree mt) || mt.getBody() == null) continue;
                    String task = firstSentence(trees.getDocComment(new TreePath(TreePath.getPath(unit, c), mt)));
                    if (task.isEmpty()) continue;
                    int from = (int) trees.getSourcePositions().getStartPosition(unit, mt.getBody()), to = (int) trees.getSourcePositions().getEndPosition(unit, mt.getBody());
                    String code = src.substring(from + 1, to - 1).replaceFirst("^\\R", "").stripTrailing().stripIndent();
                    Matcher call = STATIC_CALL.matcher(code);
                    Type type = null;
                    String first = "";
                    while (type == null && call.find()) {
                        List<Type> ts = BY_SIMPLE.getOrDefault(call.group(1), List.of());
                        if (!ts.isEmpty()) { type = ts.getFirst(); first = call.group(1) + "." + call.group(2); }
                    }
                    if (type == null) problems.add("task-without-library-call " + mt.getName());
                    else out.add(new Task(task.replaceAll("\\.$", ""), code, first, type));
                }
            }
        });
        return out;
    }

    static String tasksPage(List<Task> tasks) {
        StringBuilder b = new StringBuilder("# I want to...\n\nGenerated from `" + TASKS + "`, which compiles with the tests.\n");
        for (Task t : tasks) {
            b.append("\n## ").append(t.task).append("\n\n```java\n").append(t.code).append("\n```\n");
            if (!t.type.doc.isEmpty()) b.append("\nContract: ").append(link(t.type.doc)).append('\n');
        }
        return b.toString();
    }

    /** A link from a file in docs/ to a module doc. */
    static String link(String doc) { return "[" + doc.substring(5) + "](" + doc.substring(5) + ")"; }

    // ---- output ----------------------------------------------------------------------------

    /** net.exylia.lib.util.teleport.x -> util.teleport; everything else by its first package. */
    static String capability(Type t) {
        String[] p = t.pkg.substring(ROOT.length() + 1).split("\\.");
        return p[0].equals("util") && p.length > 1 ? p[0] + "." + p[1] : p[0];
    }

    static String page(Type t) {
        String cap = capability(t);
        return TYPES.values().stream().filter(x -> x.entry && capability(x).equals(cap)).count() > SPLIT ? cap + "." + t.name : cap;
    }

    static Map<String, List<Type>> capabilities() {
        Map<String, List<Type>> caps = new TreeMap<>();
        for (Type t : TYPES.values()) caps.computeIfAbsent(capability(t), k -> new ArrayList<>()).add(t);
        caps.values().forEach(l -> l.sort(Comparator.comparing((Type t) -> !t.entry).thenComparing(t -> -t.users).thenComparing(t -> t.name)));
        return caps;
    }

    static String index(Map<String, List<Type>> caps, List<Task> tasks) {
        StringBuilder b = new StringBuilder("# ExyliaLib: find it before writing it\n\n"
                + "Examples: [tasks.md](tasks.md). Contracts: the module doc linked below.\n"
                + "Signatures of one capability: `java tools/catalog/Catalog.java --lib .` writes `build/capabilities/<name>.md`.\n\n"
                + "## I want to\n\nTask | Start with | Doc\n--- | --- | ---\n");
        for (Task t : tasks) b.append(t.task).append(" | `").append(t.call).append("` | ").append(t.type.doc.isEmpty() ? "-" : link(t.type.doc)).append('\n');
        b.append("\n## Every capability: main entry points (+n)\n\n");
        for (var e : caps.entrySet()) {
            List<String> names = e.getValue().stream().filter(t -> t.entry).map(t -> t.name).toList();
            int max = e.getKey().equals("util") ? names.size() : INDEX_NAMES;
            if (names.size() > max) names = Stream.concat(names.stream().limit(max), Stream.of("+" + (names.size() - max))).toList();
            if (names.isEmpty()) names = e.getValue().stream().filter(t -> t.deprecated == null).limit(1).map(t -> t.name).toList();
            if (names.isEmpty()) continue;
            String doc = e.getValue().stream().map(t -> t.doc).filter(d -> !d.isEmpty()).findFirst().orElse("");
            b.append("- ").append(doc.isEmpty() ? e.getKey() : "[" + e.getKey() + "](" + doc.substring(5) + ")").append(": ").append(String.join(" ", names)).append('\n');
        }
        return b.toString();
    }

    static String detail(String cap, List<Type> types, List<Task> tasks, boolean internal) {
        StringBuilder b = new StringBuilder("# " + cap + "\n");
        List<Type> entries = types.stream().filter(t -> t.entry).toList();
        if (entries.isEmpty()) entries = types.stream().filter(t -> t.deprecated == null).limit(2).toList();
        for (Type t : entries) {
            b.append("\n## ").append(t.name).append("\n\n").append(t.summary).append("\n\n`").append(t.fqn()).append("` · since ").append(orDefault(t.since, "?"))
                    .append(" · ").append(t.doc.isEmpty() ? "no doc" : internal ? t.doc : "[" + t.doc + "](../../" + t.doc + ")").append(" · ").append(t.file);
            if (internal) b.append(':').append(t.line).append(" · used by ").append(t.consumers.size()).append(": ").append(String.join(", ", t.consumers));
            b.append('\n');
            tasks.stream().filter(x -> x.type == t).forEach(x -> b.append("\nTo ").append(Character.toLowerCase(x.task.charAt(0))).append(x.task.substring(1)).append(":\n\n```java\n").append(x.code).append("\n```\n"));
            Set<Type> shown = new LinkedHashSet<>(List.of(t));
            for (Member m : t.members) // the per-plugin object the facade hands out
                for (Type r : BY_SIMPLE.getOrDefault(m.returns, List.of())) if (m.isStatic && r != t && r.pkg.equals(t.pkg)) shown.add(r);
            int limit = entries.size() > 4 ? 4 : 8;
            shown.stream().limit(entries.size() > 4 ? 2 : 3).forEach(s -> {
                Map<String, List<Member>> byName = s.members.stream().filter(m -> !m.deprecated && !PLUMBING.contains(m.name))
                        .collect(Collectors.groupingBy(m -> m.name, LinkedHashMap::new, Collectors.toList()));
                List<List<Member>> ms = byName.values().stream()
                        .sorted(Comparator.comparingInt((List<Member> m) -> -s.calls.getOrDefault(m.getFirst().name, 0))).limit(limit).toList();
                if (ms.isEmpty()) return;
                b.append("\n```java\n");
                if (s != t) b.append("// ").append(s.name).append('\n');
                if (s == t && t.hasPublicCtor) t.constructors.forEach(c -> b.append(c).append(";\n"));
                ms.forEach(m -> b.append(m.getFirst().signature).append(m.size() > 1 ? ";  // " + m.size() + " overloads\n" : ";\n"));
                b.append("```\n");
                long rest = byName.size() - ms.size();
                if (rest > 0) b.append(rest).append(" more in ").append(s.name).append(".java\n");
            });
            if (!t.sample.isEmpty() && t.sample.length() <= 700) b.append("\nFrom its Javadoc\n\n```java\n").append(t.sample).append("\n```\n");
            if (internal && t.example != null) b.append("\nReal call, ").append(t.example.file).append(':').append(t.example.line).append("\n\n```java\n").append(t.example.code).append("\n```\n");
        }
        List<Type> old = types.stream().filter(t -> t.deprecated != null).toList();
        if (!old.isEmpty()) {
            b.append("\n## Deprecated, do not use\n\n");
            old.forEach(t -> b.append("- ").append(t.name).append(": ").append(t.deprecated).append('\n'));
        }
        return b.toString();
    }

    // ---- small helpers -----------------------------------------------------------------------

    static int line(CompilationUnitTree u, Trees t, ClassTree c) {
        long start = t.getSourcePositions().getStartPosition(u, c);
        try {
            int at = u.getSourceFile().getCharContent(true).toString().indexOf(" " + c.getSimpleName(), (int) start);
            return (int) u.getLineMap().getLineNumber(at < 0 ? start : at);
        } catch (IOException e) { return (int) u.getLineMap().getLineNumber(start); }
    }

    static boolean annotated(ModifiersTree m, String name) {
        return m.getAnnotations().stream().anyMatch(a -> a.getAnnotationType().toString().equals(name));
    }

    static String signature(MethodTree m) {
        String params = m.getParameters().stream().map(p -> clean(p.getType().toString()) + " " + p.getName()).collect(Collectors.joining(", "));
        String s = (m.getModifiers().getFlags().contains(Modifier.STATIC) ? "static " : "") + clean(String.valueOf(m.getReturnType())) + " " + m.getName() + "(" + params + ")";
        return s;
    }

    static String clean(String type) { return type.replaceAll("@[\\w.]+(\\([^)]*\\))?\\s*", "").replaceAll("\\b(?:[a-z]\\w*\\.)+(?=[A-Z])", "").trim(); }

    static String simple(String type) { return clean(type).replaceAll("<.*", "").replace("[]", ""); }

    static String orDefault(String s, String d) { return s == null || s.isEmpty() ? d : s; }

    static String tag(String doc, String name) {
        if (doc == null) return "";
        Matcher m = Pattern.compile("(?ms)^\\s*@" + name + "\\s+(.*?)(?=^\\s*@\\w|\\z)").matcher(doc);
        return m.find() ? plain(m.group(1)) : "";
    }

    static String firstSentence(String doc) {
        if (doc == null) return "";
        String body = doc.split("(?m)^\\s*(@\\w|<p>|<pre>|<h\\d>|<ul>)", 2)[0];
        String s = plain(body);
        Matcher m = Pattern.compile("^(.*?[.!?])(\\s|$)").matcher(s);
        return m.find() ? m.group(1) : s;
    }

    static String plain(String s) {
        return s.replaceAll("\\{@(?:code|link|linkplain|literal)\\s+([^}]*)}", "$1").replaceAll("<[^>]+>", "").replaceAll("#(?=\\w)", "")
                .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&").replaceAll("\\s+", " ").trim();
    }

    static String sample(String doc) {
        if (doc == null) return "";
        Matcher m = Pattern.compile("(?s)<pre>\\s*\\{@code\\s*\\n(.*?)\\n?\\s*}\\s*</pre>").matcher(doc);
        return m.find() && m.group(1).length() < 900 ? m.group(1).stripIndent().stripTrailing() : "";
    }

    static String dedent(String src, int start, int end) {
        int bol = src.lastIndexOf('\n', start) + 1;
        String pad = src.substring(bol, start);
        String code = src.substring(start, end);
        return pad.isBlank() ? (pad + code).stripIndent() : code;
    }
}
