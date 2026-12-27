import com.sun.source.tree.*;
import com.sun.source.util.*;

import javax.tools.*;
import java.io.*;
import java.net.URI;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import java.util.stream.*;

/**
 * "The library already does this": finds code in a plugin that ExyliaLib replaces.
 * Parse only, JDK compiler tree API, no dependency.
 *
 * Usage: java tools/lint/LintLib.java [options] <plugin-dir | file.java | file.yml>...
 *        java tools/lint/LintLib.java --self-test
 *   --update-baseline  records the current findings in the plugin's lib-lint.baseline
 *                      (rule, file, count). After the first run it only goes down.
 *   --strict           without a baseline, findings fail too
 *   --all              prints every finding, not only the ones over the baseline
 *   --tsv FILE         writes every finding as plugin, rule, file, line, detail
 *
 * Without a baseline the findings are warnings and the exit code is 0. With one, only a
 * finding over it exits 1. Suppress on the line, or in the comment right above it, always
 * with a reason:
 *   // lib-lint: allow player-teleport - bounce-back inside a move listener
 *
 * ponytail: receivers are typed from the declaration in the same file; one that
 * comes from a call chain is only recognised when it ends in getPlayer(). Attribute
 * with the plugin's classpath if misses matter more than running in a second.
 */
public class LintLib {

    record Rule(String id, String wrong, String use, String doc) {}
    record Finding(String rule, String file, int line, String detail) {}

    static final Map<String, Rule> RULES = new LinkedHashMap<>();
    static final Pattern ALLOW = Pattern.compile("lib-lint:\\s*allow\\s+([\\w-]+)\\s*[-:]?\\s*(.*)");
    /** An expression that reads the clock, by the names the suite gives it. */
    static final Pattern CLOCK = Pattern.compile("currentTimeMillis|nanoTime|Instant\\.now|\\bnow\\b|\\bnow\\(\\)");
    static final Pattern TEXT_HEX = Pattern.compile("(?:<|&|\\{)(#[0-9a-fA-F]{6})");
    static final Pattern GRADIENT = Pattern.compile("<gradient:([^>]+)>");
    static final Map<String, String> PALETTE = Map.ofEntries(
            Map.entry("#8a51c4", "primary"), Map.entry("#aa76de", "secondary"), Map.entry("#b48fd9", "secondary_light"),
            Map.entry("#e7cfff", "letters"), Map.entry("#a89ab5", "letters_black"), Map.entry("#a33b53", "error"),
            Map.entry("#d4617d", "error_light"), Map.entry("#8fffc1", "success"), Map.entry("#a1ffc3", "success_light"),
            Map.entry("#ff9500", "warning"), Map.entry("#ffd2a8", "warning_light"), Map.entry("#59a4ff", "info"),
            Map.entry("#7db7ff", "info_light"), Map.entry("#ff6b9d", "accent"), Map.entry("#6c757d", "neutral"),
            Map.entry("#ffd700", "highlight"), Map.entry("#868e96", "muted"));

    public static void main(String[] args) throws Exception {
        List<Path> targets = new ArrayList<>();
        boolean update = false, all = false, strict = false;
        Path tsv = null;
        for (int i = 0; i < args.length; i++) switch (args[i]) {
            case "--self-test" -> { selfTest(); return; }
            case "--update-baseline" -> update = true;
            case "--all" -> all = true;
            case "--strict" -> strict = true;
            case "--tsv" -> tsv = Path.of(args[++i]);
            default -> targets.add(Path.of(args[i]).toAbsolutePath().normalize());
        }
        if (targets.isEmpty()) { System.err.println("usage: LintLib [--update-baseline] [--strict] [--all] [--tsv FILE] <plugin-dir|file>..."); System.exit(2); }
        loadRules();

        boolean failed = false;
        List<String> rows = new ArrayList<>();
        for (Path target : targets) {
            Path root = Files.isDirectory(target) ? target : pluginRoot(target);
            if (Files.isDirectory(target) && !usesLibrary(root)) { System.out.println("skip  " + root.getFileName() + "  does not depend on ExyliaLib"); continue; }
            List<Path> files = Files.isDirectory(target) ? sources(root) : List.of(target);
            List<Finding> found = lint(root, files);
            for (Finding f : found) rows.add(String.join("\t", root.getFileName().toString(), f.rule, f.file, "" + f.line, f.detail));

            Path base = root.resolve("lib-lint.baseline");
            Map<String, Integer> allowed = readBaseline(base), counts = new TreeMap<>();
            for (Finding f : found) counts.merge(f.rule + "\t" + f.file, 1, Integer::sum);
            List<String> over = counts.entrySet().stream().filter(e -> e.getValue() > allowed.getOrDefault(e.getKey(), 0)).map(Map.Entry::getKey).toList();
            if (update) {
                if (!over.isEmpty() && Files.exists(base)) { System.out.println("baseline NOT raised for: " + over); failed = true; continue; }
                Files.write(base, Stream.concat(Stream.of("# rule, file, count. Only goes down: LintLib --update-baseline"),
                        counts.entrySet().stream().map(e -> e.getKey() + "\t" + e.getValue())).toList());
                System.out.println(root.getFileName() + ": baseline of " + found.size() + " findings");
                continue;
            }
            for (Finding f : found) {
                if (!all && !over.contains(f.rule + "\t" + f.file)) continue;
                Rule r = RULES.get(f.rule);
                System.out.println(f.file + ":" + f.line + "  [" + f.rule + "] " + (r == null ? f.detail : f.detail + "\n    " + r.wrong + "\n    use " + r.use + "  (ExyliaLib " + r.doc + ")"));
            }
            boolean fails = !over.isEmpty() && (strict || Files.exists(base));
            failed |= fails;
            long gone = allowed.entrySet().stream().filter(e -> Files.isDirectory(target) && counts.getOrDefault(e.getKey(), 0) < e.getValue()).count();
            System.out.println((over.isEmpty() ? "ok    " : fails ? "FAIL  " : "warn  ") + root.getFileName() + "  " + found.size() + " findings, " + over.size() + " file/rule over the baseline"
                    + (over.isEmpty() || Files.exists(base) ? "" : " (no baseline yet: --update-baseline records them)")
                    + (gone > 0 ? ", " + gone + " entries can go down (--update-baseline)" : ""));
        }
        if (tsv != null) Files.write(tsv, rows);
        System.exit(failed ? 1 : 0);
    }

    static void loadRules() throws Exception {
        // Next to this file, which the source launcher names; compiled, LIB_LINT_HOME says where.
        Path here = Path.of(System.getProperty("jdk.launcher.sourcefile", System.getenv().getOrDefault("LIB_LINT_HOME", ".") + "/LintLib.java")).toAbsolutePath().getParent();
        for (String l : Files.readAllLines(here.resolve("rules.tsv"))) {
            if (l.startsWith("#") || l.isBlank()) continue;
            String[] c = l.split("\t");
            RULES.put(c[0], new Rule(c[0], c[1], c[2], c[3]));
        }
    }

    static Path pluginRoot(Path file) {
        for (Path p = file.getParent(); p != null; p = p.getParent())
            if (Files.exists(p.resolve("build.gradle")) || Files.exists(p.resolve("build.gradle.kts"))) return p;
        return file.getParent();
    }

    static boolean usesLibrary(Path root) throws IOException {
        try (Stream<Path> s = Files.walk(root, 2)) {
            for (Path p : s.filter(p -> p.getFileName().toString().matches("build\\.gradle(\\.kts)?")).toList()) if (Files.readString(p).contains("ExyliaLib")) return true;
        }
        return false;
    }

    static List<Path> sources(Path root) throws IOException {
        // Multi-module plugins keep theirs one level down (paper/src/main).
        try (Stream<Path> s = Files.walk(root).filter(p -> root.relativize(p).toString().matches("([\\w-]+/)?src/main/.*"))) {
            // A translation repeats the colours of its English source: report the source once.
            return s.filter(p -> p.toString().endsWith(".java") || p.toString().endsWith(".yml"))
                    .filter(p -> !p.toString().matches(".*/lang/(?!en/)\\w+/.*")).sorted().toList();
        }
    }

    static Map<String, Integer> readBaseline(Path f) throws IOException {
        Map<String, Integer> m = new HashMap<>();
        if (Files.exists(f)) for (String l : Files.readAllLines(f)) {
            if (l.startsWith("#") || l.isBlank()) continue;
            int t = l.lastIndexOf('\t');
            m.put(l.substring(0, t), Integer.parseInt(l.substring(t + 1)));
        }
        return m;
    }

    static List<Finding> lint(Path root, List<Path> files) throws IOException {
        List<Finding> out = new ArrayList<>();
        List<Path> java = files.stream().filter(p -> p.toString().endsWith(".java")).toList();
        var compiler = ToolProvider.getSystemJavaCompiler();
        for (int i = 0; i < java.size(); i += 100) {
            try (StandardJavaFileManager fm = compiler.getStandardFileManager(d -> {}, null, null)) {
                scan(out, root, compiler, fm, fm.getJavaFileObjectsFromPaths(java.subList(i, Math.min(java.size(), i + 100))));
            }
        }
        for (Path p : files) if (p.toString().endsWith(".yml")) {
            String name = root.relativize(p).toString();
            String[] lines = Files.readString(p).split("\n", -1);
            List<Finding> f = new ArrayList<>();
            for (int i = 0; i < lines.length; i++) if (!lines[i].stripLeading().startsWith("#")) text(f, name, i + 1, lines[i], true);
            out.addAll(unsuppressed(f, lines));
        }
        out.sort(Comparator.comparing(Finding::file).thenComparingInt(Finding::line).thenComparing(Finding::rule));
        return out;
    }

    static void scan(List<Finding> out, Path root, JavaCompiler compiler, StandardJavaFileManager fm, Iterable<? extends JavaFileObject> units) throws IOException {
        JavacTask task = (JavacTask) compiler.getTask(new StringWriter(), fm, d -> {}, List.of("-proc:none"), null, units);
        Trees trees = Trees.instance(task);
        for (CompilationUnitTree unit : task.parse()) {
            String name = root == null ? unit.getSourceFile().getName() : root.relativize(Path.of(unit.getSourceFile().toUri())).toString();
            String src = unit.getSourceFile().getCharContent(true).toString();
            List<Finding> f = new ArrayList<>();
            new JavaRules(name, src, unit, trees, f).scan(unit, null);
            out.addAll(unsuppressed(f, src.split("\n", -1)));
        }
    }

    /** Palette colours, the same in a string of code and in a YAML value. A gradient is the author's art. */
    static void text(List<Finding> out, String file, int line, String s, boolean yaml) {
        Set<String> seen = new LinkedHashSet<>();
        Matcher m = TEXT_HEX.matcher(GRADIENT.matcher(s).replaceAll(""));
        while (m.find()) {
            String token = PALETTE.get(m.group(1).toLowerCase(Locale.ROOT));
            if (token != null) seen.add(m.group(1) + " is {" + token + "}");
        }
        if (!seen.isEmpty()) out.add(new Finding("hex-palette", file, line, String.join(", ", seen)));
    }

    static List<Finding> unsuppressed(List<Finding> found, String[] lines) {
        List<Finding> out = new ArrayList<>();
        for (Finding f : found) {
            String reason = null;
            for (int i = f.line - 1; i >= 0; i--) {
                String s = lines[i].strip();
                if (i < f.line - 1 && !(s.startsWith("//") || s.startsWith("#") || s.startsWith("*") || s.startsWith("/*") || s.startsWith("@"))) break;
                Matcher m = ALLOW.matcher(s);
                if (m.find() && m.group(1).equals(f.rule)) { reason = m.group(2).strip(); break; }
            }
            if (reason == null) out.add(f);
            else if (reason.length() < 10) out.add(new Finding(f.rule, f.file, f.line, f.detail + " (suppressed without a reason)"));
        }
        return out;
    }

    static final class JavaRules extends TreePathScanner<Void, Void> {
        final String file, src;
        final CompilationUnitTree unit;
        final Trees trees;
        final List<Finding> out;
        final boolean webhook;

        JavaRules(String file, String src, CompilationUnitTree unit, Trees trees, List<Finding> out) {
            this.file = file; this.src = src; this.unit = unit; this.trees = trees; this.out = out;
            this.webhook = src.toLowerCase(Locale.ROOT).contains("webhook");
        }

        void add(String rule, Tree at, String detail) {
            // The name of a chained call sits on the last line of its receiver, not the first.
            long pos = at instanceof MethodInvocationTree c ? trees.getSourcePositions().getEndPosition(unit, c.getMethodSelect()) - 1 : trees.getSourcePositions().getStartPosition(unit, at);
            out.add(new Finding(rule, file, (int) unit.getLineMap().getLineNumber(pos), detail.replaceAll("\\s+", " ")));
        }

        @Override public Void visitImport(ImportTree i, Void p) {
            String q = i.getQualifiedIdentifier().toString();
            if (q.startsWith("net.exylia.lib.") && q.contains(".internal.")) add("lib-internal", i, q);
            return null;
        }

        @Override public Void visitVariable(VariableTree v, Void p) {
            if (getCurrentPath().getParentPath().getLeaf() instanceof ClassTree && v.getType() != null
                    && v.getType().toString().matches("(java\\.util\\.)?(Concurrent)?(Hash|Weak|LinkedHash)?(Map|Cache|HashMap)<\\w+, ?(Long|Instant|Integer)>")
                    && isCooldown((ClassTree) getCurrentPath().getParentPath().getLeaf(), v.getName().toString())) add("cooldown-map", v, v.getType() + " " + v.getName());
            return super.visitVariable(v, p);
        }

        /**
         * Used as a cooldown, whatever its name: one method reads it, compares with the clock
         * and stores the clock back, which is Cooldowns.tryStart written by hand. Reading in one
         * method and storing in another is usually a timer or a "seen lately" window, so those
         * only count when the field says it is a cooldown. A double sneak has the same shape
         * and is not one.
         */
        static boolean isCooldown(ClassTree owner, String field) {
            if (field.toLowerCase(Locale.ROOT).contains("sneak")) return false;
            if (field.toLowerCase(Locale.ROOT).contains("cooldown")) return true;
            boolean[] gate = new boolean[1];
            new TreeScanner<Void, Void>() {
                boolean compared, stored;
                String names = field;
                @Override public Void visitMethod(MethodTree m, Void p) {
                    compared = stored = false;
                    names = field;
                    super.visitMethod(m, p);
                    gate[0] |= compared && stored;
                    return null;
                }
                @Override public Void visitMethodInvocation(MethodInvocationTree c, Void p) {
                    if (c.getMethodSelect() instanceof MemberSelectTree s && s.getExpression().toString().matches("(this\\.)?" + field)) {
                        String n = s.getIdentifier().toString();
                        if (n.matches("put|merge|compute|putIfAbsent") && CLOCK.matcher(c.getArguments().toString()).find()) stored = true;
                    }
                    return super.visitMethodInvocation(c, p);
                }
                /** A local holding what the map answered counts as the map. */
                @Override public Void visitVariable(VariableTree v, Void p) {
                    if (v.getInitializer() != null && v.getInitializer().toString().matches("(this\\.)?" + field + "\\.(get|getOrDefault|getIfPresent|put)\\((?s:.*)")) names += "|" + v.getName();
                    return super.visitVariable(v, p);
                }
                @Override public Void visitBinary(BinaryTree b, Void p) {
                    if (b.getKind().name().matches("(LESS|GREATER)_THAN(_EQUAL)?")) {
                        String text = b.toString();
                        compared |= CLOCK.matcher(text).find() && Pattern.compile("\\b(" + names + ")\\b").matcher(text).find();
                    }
                    return super.visitBinary(b, p);
                }
            }.scan(owner, null);
            return gate[0];
        }

        @Override public Void visitMethod(MethodTree m, Void p) {
            for (VariableTree v : m.getParameters())
                if (String.valueOf(v.getType()).matches("Player(Post)?RespawnEvent") && m.getModifiers().getAnnotations().toString().contains("EventHandler"))
                    add("respawn-event", v, v.getType() + " in " + m.getName());
            return super.visitMethod(m, p);
        }

        @Override public Void visitNewClass(NewClassTree n, Void p) {
            String t = n.getIdentifier().toString();
            if (t.equals("BukkitRunnable")) add("raw-scheduler", n, "new BukkitRunnable");
            if (t.equals("HikariDataSource")) add("raw-jdbc", n, "new HikariDataSource");
            return super.visitNewClass(n, p);
        }

        @Override public Void visitClass(ClassTree c, Void p) {
            if (String.valueOf(c.getExtendsClause()).equals("BukkitRunnable") && !c.getSimpleName().isEmpty()) add("raw-scheduler", c, c.getSimpleName() + " extends BukkitRunnable");
            return super.visitClass(c, p);
        }

        @Override public Void visitLiteral(LiteralTree l, Void p) {
            if (l.getValue() instanceof String s && !replacedHere(l)) text(out, file, (int) unit.getLineMap().getLineNumber(trees.getSourcePositions().getStartPosition(unit, l)), s, false);
            return null;
        }

        @Override public Void visitBinary(BinaryTree b, Void p) {
            if (b.getKind() == Tree.Kind.PLUS && b.getLeftOperand() instanceof MethodInvocationTree c && name(c).equals("remainingFormatted")
                    && c.getArguments().size() == 2 && b.getRightOperand() instanceof LiteralTree l && String.valueOf(l.getValue()).startsWith("s"))
                add("time-suffix", c, b.toString());
            if (b.getKind() == Tree.Kind.DIVIDE && b.getRightOperand().toString().matches("1000L?") && b.getLeftOperand().toString().matches("(?s).*\\.remaining\\(.*\\) \\+ 999L?\\)?"))
                add("seconds-by-hand", b, b.toString());
            return super.visitBinary(b, p);
        }

        @Override public Void visitMethodInvocation(MethodInvocationTree c, Void p) {
            String n = name(c);
            ExpressionTree on = c.getMethodSelect() instanceof MemberSelectTree s ? s.getExpression() : null;
            String receiver = on instanceof IdentifierTree || on instanceof MemberSelectTree ? on.toString() : "";
            List<? extends ExpressionTree> args = c.getArguments();
            switch (n) {
                case "teleport", "teleportAsync" -> { if (on != null && !args.isEmpty() && isPlayer(on)) add("player-teleport", c, on + "." + n); }
                case "getScheduler" -> { if (args.isEmpty() && (receiver.equals("Bukkit") || String.valueOf(on).endsWith("getServer()"))) add("raw-scheduler", c, c.toString()); }
                case "getGlobalRegionScheduler", "getRegionScheduler", "getAsyncScheduler" -> { if (args.isEmpty()) add("raw-scheduler", c, c.toString()); }
                case "builder" -> { if (receiver.equals("BukkitLamp")) add("lamp-builder", c, "BukkitLamp.builder"); }
                case "getOfflinePlayer" -> { if (args.size() == 1 && isString(args.getFirst())) add("offline-by-name", c, c.toString()); }
                case "getName" -> { if (on instanceof MethodInvocationTree o && name(o).equals("getOfflinePlayer")) add("offline-name-by-id", c, c.toString()); }
                case "getConnection" -> { if (receiver.equals("DriverManager")) add("raw-jdbc", c, "DriverManager.getConnection"); }
                case "newHttpClient", "newBuilder" -> { if (webhook && receiver.equals("HttpClient")) add("webhook-http", c, "HttpClient." + n); }
                case "openConnection" -> { if (webhook) add("webhook-http", c, "openConnection"); }
                case "ceil" -> { if (receiver.equals("Math") && args.size() == 1 && overThousand(args.getFirst())
                        && inText()) add("seconds-by-hand", c, c.toString()); }
                default -> {}
            }
            return super.visitMethodInvocation(c, p);
        }

        static String name(MethodInvocationTree c) {
            return c.getMethodSelect() instanceof MemberSelectTree s ? s.getIdentifier().toString() : c.getMethodSelect().toString();
        }

        static boolean overThousand(ExpressionTree e) {
            while (e instanceof ParenthesizedTree x) e = x.getExpression();
            return e.getKind() == Tree.Kind.DIVIDE && ((BinaryTree) e).getRightOperand().toString().matches("1000(\\.0?)?[DdFfL]?");
        }

        /** Part of "..." + x, casts and parentheses included. */
        boolean inText() {
            for (TreePath p = getCurrentPath().getParentPath(); p.getLeaf() instanceof ExpressionTree e; p = p.getParentPath()) {
                if (e instanceof BinaryTree b && b.getKind() == Tree.Kind.PLUS && b.toString().contains("\"")) return true;
                if (!(e instanceof BinaryTree || e instanceof ParenthesizedTree || e instanceof TypeCastTree)) return false;
            }
            return false;
        }

        /** A value inside an annotation or a migration names the old one on purpose. */
        boolean replacedHere(LiteralTree l) {
            for (TreePath p = getCurrentPath(); p != null; p = p.getParentPath())
                if (p.getLeaf() instanceof AnnotationTree || p.getLeaf() instanceof VariableTree v && String.valueOf(v.getType()).equals("Migration")) return true;
            return false;
        }

        boolean isPlayer(ExpressionTree on) {
            if (on instanceof MethodInvocationTree c) return name(c).equals("getPlayer");
            if (!(on instanceof IdentifierTree)) return false;
            String type = declared(on.toString());
            return type == null ? on.toString().matches("player|viewer|online") : type.equals("Player") || type.equals("ServerPlayer");
        }

        boolean isString(ExpressionTree e) {
            if (e instanceof LiteralTree) return true;
            return e instanceof IdentifierTree && "String".equals(declared(e.toString()));
        }

        /** The type the nearest declaration gives a name; null for a lambda parameter or an unknown one. */
        String declared(String name) {
            for (TreePath path = getCurrentPath(); path != null; path = path.getParentPath()) {
                Tree leaf = path.getLeaf();
                Stream<? extends Tree> in = switch (leaf) {
                    case BlockTree b -> b.getStatements().stream();
                    case MethodTree m -> m.getParameters().stream();
                    case LambdaExpressionTree l -> l.getParameters().stream();
                    case EnhancedForLoopTree f -> Stream.of(f.getVariable());
                    case ClassTree c -> c.getMembers().stream();
                    case CaseTree c when c.getStatements() != null -> c.getStatements().stream();
                    default -> Stream.empty();
                };
                VariableTree v = in.filter(t -> t instanceof VariableTree x && x.getName().contentEquals(name)).map(t -> (VariableTree) t).findFirst().orElse(null);
                if (v == null) {
                    // if (sender instanceof Player player): the pattern, wherever it sits in this statement or an earlier one
                    if (leaf instanceof MethodTree m && m.getBody() != null) {
                        String[] hit = new String[1];
                        new TreeScanner<Void, Void>() {
                            @Override public Void visitBindingPattern(BindingPatternTree b, Void x) {
                                if (b.getVariable().getName().contentEquals(name)) hit[0] = b.getVariable().getType().toString();
                                return null;
                            }
                        }.scan(m.getBody(), null);
                        if (hit[0] != null) return hit[0];
                    }
                    continue;
                }
                if (v.getType() != null && !v.getType().toString().equals("var")) return v.getType().toString().replaceAll("@\\w+(\\(\\))? ?", "").replaceAll(".*\\.", "");
                if (v.getInitializer() instanceof MethodInvocationTree c && name(c).equals("getPlayer")) return "Player";
                return null;
            }
            return null;
        }
    }

    /** One bad and one good line per rule: fails when a rule stops seeing or starts seeing too much. */
    static void selfTest() throws IOException {
        Map<String, String[]> cases = new LinkedHashMap<>();
        cases.put("cooldown-map", new String[]{"Map<UUID, Long> told; boolean a(UUID u, long now) { if (told.getOrDefault(u, 0L) > now) return false; told.put(u, now + 5000); return true; }",
                "Map<UUID, Long> balances; void a(UUID u, long n) { if (n > 0) balances.put(u, n); }"});
        cases.put("seconds-by-hand", new String[]{"void a(long ms) { say(Math.ceil(ms / 1000.0) + \"s\"); }", "void a(long ms) { render(Math.ceil(ms / 1000.0)); }"});
        cases.put("time-suffix", new String[]{"String a() { return cd.remainingFormatted(p, k) + \"s\"; }", "String a() { return cd.remainingFormatted(p, k, PRECISE) + \"!\"; }"});
        cases.put("player-teleport", new String[]{"void a(Player who, Location l) { who.teleport(l); }", "void a(ArmorStand player, Location l) { player.teleport(l); }"});
        cases.put("respawn-event", new String[]{"@EventHandler void on(PlayerRespawnEvent e) {}", "@EventHandler void on(PlayerQuitEvent e) {}"});
        cases.put("raw-scheduler", new String[]{"void a() { Bukkit.getScheduler().runTask(p, r); }", "void a() { tasks.getScheduler(); }"});
        cases.put("lamp-builder", new String[]{"Object l = BukkitLamp.builder(p);", "Object l = ExyliaLamp.of(p);"});
        cases.put("offline-by-name", new String[]{"void a(String n) { Bukkit.getOfflinePlayer(n); }", "void a(UUID n) { Bukkit.getOfflinePlayer(n); }"});
        cases.put("offline-name-by-id", new String[]{"String a(UUID n) { return Bukkit.getOfflinePlayer(n).getName(); }", "String a(Player n) { return n.getName(); }"});
        cases.put("raw-jdbc", new String[]{"Object c = DriverManager.getConnection(u);", "Object c = pool.getConnection();"});
        cases.put("webhook-http", new String[]{"String webhook; Object h = HttpClient.newHttpClient();", "String api; Object h = HttpClient.newHttpClient();"});
        cases.put("hex-palette", new String[]{"String s = \"<#8a51c4>hi\";", "String s = \"#8a51c4\"; String t = \"<#123456>hi\"; String u = \"<gradient:#8a51c4:#ffd700>art\";"});
        cases.put("lib-internal", new String[]{"import net.exylia.lib.text.internal.Shadows;", "import net.exylia.lib.text.Text;"});
        int bad = 0;
        for (var e : cases.entrySet()) {
            List<String> hit = rules(e.getValue()[0]), miss = rules(e.getValue()[1]);
            boolean ok = hit.equals(List.of(e.getKey())) && miss.isEmpty();
            if (!ok) { bad++; System.out.println("FAIL " + e.getKey() + " bad->" + hit + " good->" + miss); }
        }
        String allowed = "// lib-lint: allow player-teleport - bounce-back in a move listener\n";
        String call = "void a(Player p, Location l) {\n%sp.teleport(l); }";
        if (!rules(call.formatted(allowed)).isEmpty()) { bad++; System.out.println("FAIL suppression ignored"); }
        if (rules(call.formatted("// lib-lint: allow player-teleport\n")).isEmpty()) { bad++; System.out.println("FAIL suppression without a reason accepted"); }
        System.out.println(bad == 0 ? "self-test ok: " + cases.size() + " rules" : bad + " failures");
        if (bad > 0) System.exit(1);
    }

    static List<String> rules(String member) throws IOException {
        JavaFileObject o = new SimpleJavaFileObject(URI.create("string:///T.java"), JavaFileObject.Kind.SOURCE) {
            @Override public CharSequence getCharContent(boolean b) { return member.startsWith("import ") ? member + "\nclass T {}" : "class T {\n" + member + "\n}"; }
        };
        List<Finding> out = new ArrayList<>();
        var compiler = ToolProvider.getSystemJavaCompiler();
        try (StandardJavaFileManager fm = compiler.getStandardFileManager(d -> {}, null, null)) { scan(out, null, compiler, fm, List.of(o)); }
        return out.stream().map(Finding::rule).distinct().toList();
    }
}
