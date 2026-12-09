package net.exylia.lib.util.internal;

import org.jetbrains.annotations.ApiStatus;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;

/**
 * The subset of Molang that animation keyframes use, compiled once into a tree
 * and evaluated many times without allocating (an assignment boxes its value).
 *
 * <p>Numbers, arithmetic, comparisons, {@code && || ! ?: ??}, the {@code math.}
 * functions (trigonometry in degrees, as Bedrock has it), {@code query.anim_time},
 * {@code query.life_time}, {@code query.ground_speed}, {@code variable.x},
 * {@code temp.x}, and statements with {@code v.x = expr;} and {@code return}.
 * Names are case-insensitive and have short forms ({@code q.}, {@code v.}, {@code t.}).
 *
 * <p>Whatever is not supported reads {@code 0} and is reported once when compiled;
 * evaluating never throws.
 */
@ApiStatus.Internal
public final class Molang {

    /** What an expression reads: the clip's time, the model's age and speed, and its variables. */
    public static final class Context {
        /** Seconds into the clip. */
        public double animTime;
        /** Seconds the model has existed. */
        public double lifeTime;
        /** Blocks a second. */
        public double groundSpeed;
        /** The model's variables, by lower case name without the {@code variable.} prefix. */
        public final Map<String, Double> variables = new ConcurrentHashMap<>();

        private double[] temps = new double[4];
        private boolean returned;
        private double result;

        /** Sets a variable; {@code variable.} or {@code v.} in front of the name is allowed. */
        public void variable(String name, double value) {
            variables.put(strip(name.toLowerCase(Locale.ROOT)), value);
        }

        private static String strip(String name) {
            if (name.startsWith("variable.")) {
                return name.substring(9);
            }
            return name.startsWith("v.") ? name.substring(2) : name;
        }
    }

    private interface Node {
        double eval(Context c);
    }

    private static final Node ZERO = c -> 0;

    private final Node root;
    private final int temps;
    private final double sign;

    private Molang(Node root, int temps, double sign) {
        this.root = root;
        this.temps = temps;
        this.sign = sign;
    }

    /** The same expression with its result negated. */
    public Molang negated() {
        return new Molang(root, temps, -sign);
    }

    /**
     * Compiles an expression. A parse error is reported and the result reads 0.
     *
     * @param where    what it is in, for the reports
     * @param problems where whatever is not supported is said
     */
    public static Molang compile(String source, String where, Consumer<String> problems) {
        Parser parser = new Parser(source.toLowerCase(Locale.ROOT), where, problems);
        try {
            Node root = parser.program();
            return new Molang(root, parser.temps.size(), 1);
        } catch (IllegalArgumentException broken) {
            problems.accept(where + ": \"" + source + "\" is Molang that could not be read (" + broken.getMessage()
                    + "); it reads 0");
            return new Molang(ZERO, 0, 1);
        }
    }

    /** Its value now: the {@code return}ed one, else the last statement's; {@code 0} if that is not a number. */
    public double eval(Context c) {
        if (c.temps.length < temps) {
            c.temps = new double[temps];
        } else {
            Arrays.fill(c.temps, 0, temps, 0);
        }
        c.returned = false;
        double value = root.eval(c);
        if (c.returned) {
            value = c.result;
            c.returned = false;
        }
        return Double.isFinite(value) ? value * sign : 0;
    }

    // ------------------------------------------------------------------ functions

    private static final Map<String, int[]> FUNCTIONS = new HashMap<>();
    private static final String[] NAMES = {"sin", "cos", "abs", "clamp", "lerp", "lerprotate", "pow", "sqrt", "floor",
            "ceil", "round", "trunc", "mod", "min", "max", "exp", "ln", "sign", "random", "random_integer", "die_roll",
            "hermite_blend", "asin", "acos", "atan", "atan2"};
    private static final int[] ARITY = {1, 1, 1, 3, 3, 3, 2, 1, 1, 1, 1, 1, 2, 2, 2, 1, 1, 1, 2, 2, 3, 1, 1, 1, 1, 2};

    static {
        for (int op = 0; op < NAMES.length; op++) {
            FUNCTIONS.put("math." + NAMES[op], new int[]{op, ARITY[op]});
        }
    }

    private static final class Call implements Node {
        private final int op;
        private final Node[] a;

        Call(int op, Node[] a) {
            this.op = op;
            this.a = a;
        }

        @Override
        public double eval(Context c) {
            double x = a.length > 0 ? a[0].eval(c) : 0;
            double y = a.length > 1 ? a[1].eval(c) : 0;
            double z = a.length > 2 ? a[2].eval(c) : 0;
            ThreadLocalRandom random = ThreadLocalRandom.current();
            return switch (op) {
                case 0 -> Math.sin(Math.toRadians(x));
                case 1 -> Math.cos(Math.toRadians(x));
                case 2 -> Math.abs(x);
                case 3 -> Math.min(Math.max(x, y), z);
                case 4 -> x + (y - x) * z;
                case 5 -> x + (((y - x) % 360 + 540) % 360 - 180) * z;
                case 6 -> Math.pow(x, y);
                case 7 -> Math.sqrt(x);
                case 8 -> Math.floor(x);
                case 9 -> Math.ceil(x);
                case 10 -> Math.floor(x + 0.5);
                case 11 -> x < 0 ? Math.ceil(x) : Math.floor(x);
                case 12 -> y == 0 ? 0 : x % y;
                case 13 -> Math.min(x, y);
                case 14 -> Math.max(x, y);
                case 15 -> Math.exp(x);
                case 16 -> Math.log(x);
                case 17 -> Math.signum(x);
                case 18 -> x + random.nextDouble() * (y - x);
                case 19 -> y < x ? x : Math.floor(x) + random.nextInt((int) (Math.floor(y) - Math.floor(x)) + 1);
                case 20 -> {
                    double sum = 0;
                    for (int roll = 0; roll < Math.min((int) x, 1000); roll++) {
                        sum += y + random.nextDouble() * (z - y);
                    }
                    yield sum;
                }
                case 21 -> x * x * (3 - 2 * x);
                case 22 -> Math.toDegrees(Math.asin(x));
                case 23 -> Math.toDegrees(Math.acos(x));
                case 24 -> Math.toDegrees(Math.atan(x));
                default -> Math.toDegrees(Math.atan2(x, y));
            };
        }
    }

    // ------------------------------------------------------------------ parsing

    private static final class Parser {
        private final String s;
        private final String where;
        private final Consumer<String> problems;
        private final Map<String, Integer> temps = new HashMap<>();
        private final Set<String> unknown = new HashSet<>();
        private int p;

        Parser(String s, String where, Consumer<String> problems) {
            this.s = s;
            this.where = where;
            this.problems = problems;
        }

        private IllegalArgumentException error(String what) {
            return new IllegalArgumentException(what + " at " + p);
        }

        private void space() {
            while (p < s.length() && Character.isWhitespace(s.charAt(p))) {
                p++;
            }
        }

        private boolean eat(String token) {
            space();
            if (s.startsWith(token, p)) {
                p += token.length();
                return true;
            }
            return false;
        }

        private boolean peek(String token) {
            space();
            return s.startsWith(token, p);
        }

        Node program() {
            List<Node> statements = new ArrayList<>();
            while (true) {
                space();
                if (p >= s.length()) {
                    break;
                }
                if (eat(";")) {
                    continue;
                }
                statements.add(statement());
                space();
                if (p < s.length() && !eat(";")) {
                    throw error("unexpected '" + s.charAt(p) + "'");
                }
            }
            if (statements.isEmpty()) {
                throw error("empty");
            }
            Node[] all = statements.toArray(new Node[0]);
            if (all.length == 1) {
                return all[0];
            }
            return c -> {
                double value = 0;
                for (Node statement : all) {
                    value = statement.eval(c);
                    if (c.returned) {
                        return c.result;
                    }
                }
                return value;
            };
        }

        private Node statement() {
            space();
            int start = p;
            if (word("return")) {
                Node value = expression();
                return c -> {
                    c.result = value.eval(c);
                    c.returned = true;
                    return c.result;
                };
            }
            String name = identifier();
            if (name != null) {
                space();
                if (p < s.length() && s.charAt(p) == '=' && !s.startsWith("==", p)) {
                    p++;
                    Node value = expression();
                    if (name.startsWith("variable.") || name.startsWith("v.")) {
                        String key = Context.strip(name);
                        return c -> {
                            c.variables.put(key, value.eval(c));
                            return 0;
                        };
                    }
                    if (name.startsWith("temp.") || name.startsWith("t.")) {
                        int slot = temps.computeIfAbsent(name.substring(name.indexOf('.') + 1), k -> temps.size());
                        return c -> {
                            if (c.temps.length <= slot) {
                                c.temps = Arrays.copyOf(c.temps, slot + 1);
                            }
                            c.temps[slot] = value.eval(c);
                            return 0;
                        };
                    }
                    throw error("cannot assign to " + name);
                }
            }
            p = start;
            return expression();
        }

        private boolean word(String word) {
            space();
            if (s.startsWith(word, p) && (p + word.length() >= s.length()
                    || !isNameChar(s.charAt(p + word.length())))) {
                p += word.length();
                return true;
            }
            return false;
        }

        private static boolean isNameChar(char ch) {
            return ch == '_' || ch == '.' || Character.isLetterOrDigit(ch);
        }

        private String identifier() {
            space();
            if (p >= s.length() || !(s.charAt(p) == '_' || Character.isLetter(s.charAt(p)))) {
                return null;
            }
            int start = p;
            while (p < s.length() && isNameChar(s.charAt(p))) {
                p++;
            }
            return s.substring(start, p);
        }

        Node expression() {
            Node condition = coalesce();
            if (eat("?")) {
                Node yes = expression();
                Node no = eat(":") ? expression() : ZERO;
                return c -> condition.eval(c) != 0 ? yes.eval(c) : no.eval(c);
            }
            return condition;
        }

        private Node coalesce() {
            Node left = or();
            while (peek("??")) {
                p += 2;
                Node right = or();
                if (left instanceof VarRead variable) {
                    Node set = left;
                    left = c -> c.variables.containsKey(variable.key) ? set.eval(c) : right.eval(c);
                }
            }
            return left;
        }

        private Node or() {
            Node left = and();
            while (peek("||")) {
                p += 2;
                Node a = left;
                Node b = and();
                left = c -> a.eval(c) != 0 || b.eval(c) != 0 ? 1 : 0;
            }
            return left;
        }

        private Node and() {
            Node left = equality();
            while (peek("&&")) {
                p += 2;
                Node a = left;
                Node b = equality();
                left = c -> a.eval(c) != 0 && b.eval(c) != 0 ? 1 : 0;
            }
            return left;
        }

        private Node equality() {
            Node left = relation();
            while (true) {
                Node a = left;
                if (eat("==")) {
                    Node b = relation();
                    left = c -> a.eval(c) == b.eval(c) ? 1 : 0;
                } else if (eat("!=")) {
                    Node b = relation();
                    left = c -> a.eval(c) != b.eval(c) ? 1 : 0;
                } else {
                    return left;
                }
            }
        }

        private Node relation() {
            Node left = additive();
            while (true) {
                Node a = left;
                if (eat("<=")) {
                    Node b = additive();
                    left = c -> a.eval(c) <= b.eval(c) ? 1 : 0;
                } else if (eat(">=")) {
                    Node b = additive();
                    left = c -> a.eval(c) >= b.eval(c) ? 1 : 0;
                } else if (eat("<")) {
                    Node b = additive();
                    left = c -> a.eval(c) < b.eval(c) ? 1 : 0;
                } else if (eat(">")) {
                    Node b = additive();
                    left = c -> a.eval(c) > b.eval(c) ? 1 : 0;
                } else {
                    return left;
                }
            }
        }

        private Node additive() {
            Node left = multiplicative();
            while (true) {
                Node a = left;
                if (eat("+")) {
                    Node b = multiplicative();
                    left = c -> a.eval(c) + b.eval(c);
                } else if (eat("-")) {
                    Node b = multiplicative();
                    left = c -> a.eval(c) - b.eval(c);
                } else {
                    return left;
                }
            }
        }

        private Node multiplicative() {
            Node left = unary();
            while (true) {
                Node a = left;
                if (eat("*")) {
                    Node b = unary();
                    left = c -> a.eval(c) * b.eval(c);
                } else if (peek("/")) {
                    p++;
                    Node b = unary();
                    left = c -> {
                        double divisor = b.eval(c);
                        return divisor == 0 ? 0 : a.eval(c) / divisor;
                    };
                } else {
                    return left;
                }
            }
        }

        private Node unary() {
            if (eat("-")) {
                Node a = unary();
                return c -> -a.eval(c);
            }
            if (eat("+")) {
                return unary();
            }
            if (peek("!") && !peek("!=")) {
                p++;
                Node a = unary();
                return c -> a.eval(c) == 0 ? 1 : 0;
            }
            return primary();
        }

        private Node primary() {
            space();
            if (p >= s.length()) {
                throw error("unexpected end");
            }
            char ch = s.charAt(p);
            if (ch == '(') {
                p++;
                Node inner = expression();
                if (!eat(")")) {
                    throw error("missing ')'");
                }
                return inner;
            }
            if (Character.isDigit(ch) || ch == '.') {
                int start = p;
                while (p < s.length() && (Character.isDigit(s.charAt(p)) || s.charAt(p) == '.')) {
                    p++;
                }
                if (p < s.length() && s.charAt(p) == 'e' && p + 1 < s.length()
                        && (Character.isDigit(s.charAt(p + 1)) || s.charAt(p + 1) == '-')) {
                    p += 2;
                    while (p < s.length() && Character.isDigit(s.charAt(p))) {
                        p++;
                    }
                }
                if (p < s.length() && s.charAt(p) == 'f') {
                    p++;
                    double value = number(s.substring(start, p - 1));
                    return c -> value;
                }
                double value = number(s.substring(start, p));
                return c -> value;
            }
            String name = identifier();
            if (name == null) {
                throw error("unexpected '" + ch + "'");
            }
            if (peek("(")) {
                p++;
                List<Node> args = new ArrayList<>();
                if (!eat(")")) {
                    do {
                        args.add(expression());
                    } while (eat(","));
                    if (!eat(")")) {
                        throw error("missing ')'");
                    }
                }
                int[] function = FUNCTIONS.get(name);
                if (function == null) {
                    unsupported(name + "()");
                    return ZERO;
                }
                if (args.size() != function[1]) {
                    throw error(name + " takes " + function[1] + " arguments");
                }
                return new Call(function[0], args.toArray(new Node[0]));
            }
            return value(name);
        }

        private double number(String text) {
            try {
                return Double.parseDouble(text);
            } catch (NumberFormatException bad) {
                throw error("\"" + text + "\" is not a number");
            }
        }

        private Node value(String name) {
            switch (name) {
                case "true":
                    return c -> 1;
                case "false":
                    return c -> 0;
                case "math.pi":
                    return c -> Math.PI;
                case "query.anim_time", "q.anim_time":
                    return c -> c.animTime;
                case "query.life_time", "q.life_time":
                    return c -> c.lifeTime;
                case "query.ground_speed", "q.ground_speed":
                    return c -> c.groundSpeed;
                default:
                    break;
            }
            if (name.startsWith("variable.") || name.startsWith("v.")) {
                return new VarRead(Context.strip(name));
            }
            if (name.startsWith("temp.") || name.startsWith("t.")) {
                int slot = temps.computeIfAbsent(name.substring(name.indexOf('.') + 1), k -> temps.size());
                return c -> slot < c.temps.length ? c.temps[slot] : 0;
            }
            unsupported(name);
            return ZERO;
        }

        private void unsupported(String name) {
            if (unknown.add(name)) {
                problems.accept(where + ": Molang " + name + " is not supported; it reads 0");
            }
        }
    }

    private static final class VarRead implements Node {
        private final String key;

        VarRead(String key) {
            this.key = key;
        }

        @Override
        public double eval(Context c) {
            Double value = c.variables.get(key);
            return value == null ? 0 : value;
        }
    }
}
