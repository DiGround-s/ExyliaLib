package net.exylia.lib.util.internal;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MolangTest {

    private final Molang.Context ctx = new Molang.Context();
    private final List<String> problems = new ArrayList<>();

    private double eval(String source) {
        return Molang.compile(source, "test", problems::add).eval(ctx);
    }

    private void is(double expected, String source) {
        assertEquals(expected, eval(source), 1e-9, source);
    }

    @Test
    void precedenceAndOperators() {
        is(7, "1 + 2 * 3");
        is(9, "(1 + 2) * 3");
        is(-3, "-3");
        is(1, "!0");
        is(0, "!5");
        is(1, "1 < 2 && 2 <= 2 && 3 > 2 && 3 >= 3 && 1 == 1 && 1 != 2");
        is(1, "0 || 1");
        is(10, "1 ? 10 : 20");
        is(20, "0 ? 10 : 20");
        is(0.5, "1 / 2");
        is(0, "1 / 0");
        is(3, "1 - -2");
        is(2, "true + true");
        assertTrue(problems.isEmpty(), problems.toString());
    }

    @Test
    void trigUsesDegrees() {
        is(1, "math.sin(90)");
        is(-1, "math.cos(180)");
        is(90, "math.asin(1)");
        is(0, "math.acos(1)");
        is(45, "math.atan(1)");
        is(90, "math.atan2(1, 0)");
        ctx.animTime = 0.5;
        is(5, "math.sin(q.anim_time * 180) * 5");
    }

    @Test
    void functions() {
        is(2, "math.abs(-2)");
        is(5, "math.clamp(9, 0, 5)");
        is(15, "math.lerp(10, 20, 0.5)");
        is(190, "math.lerprotate(170, 190, 1)");
        is(190, "math.lerprotate(170, -170, 1)");
        is(8, "math.pow(2, 3)");
        is(3, "math.sqrt(9)");
        is(1, "math.floor(1.9)");
        is(2, "math.ceil(1.1)");
        is(2, "math.round(1.5)");
        is(-1, "math.trunc(-1.9)");
        is(1, "math.mod(7, 3)");
        is(2, "math.min(2, 3)");
        is(3, "math.max(2, 3)");
        is(1, "math.exp(0)");
        is(1, "math.ln(math.exp(1))");
        is(-1, "math.sign(-9)");
        is(Math.PI, "math.pi");
        is(0.5, "math.hermite_blend(0.5)");
        for (int i = 0; i < 50; i++) {
            double r = eval("math.random(2, 4)");
            assertTrue(r >= 2 && r <= 4);
            double n = eval("math.random_integer(1, 3)");
            assertTrue(n == 1 || n == 2 || n == 3);
            double d = eval("math.die_roll(3, 1, 2)");
            assertTrue(d >= 3 && d <= 6);
        }
        assertTrue(problems.isEmpty(), problems.toString());
    }

    @Test
    void queriesAndVariables() {
        ctx.animTime = 2;
        ctx.lifeTime = 30;
        ctx.groundSpeed = 4;
        is(2, "Query.Anim_Time");
        is(30, "q.life_time");
        is(4, "q.ground_speed");
        is(0, "v.nothing");
        ctx.variable("variable.Mood", 3);
        is(3, "variable.mood");
        is(3, "v.mood");
        is(3, "v.mood ?? 9");
        is(9, "v.unset ?? 9");
    }

    @Test
    void statements() {
        is(6, "v.a = 2; v.b = v.a * 3; v.b;");
        assertEquals(6, ctx.variables.get("b"), 1e-9);
        is(8, "t.x = 4; return t.x * 2; 99;");
        is(5, "t.x = 5; t.x");
        is(0, "t.x");
    }

    @Test
    void errorsReadZeroAndAreReported() {
        is(0, "math.nope(1)");
        is(0, "q.mystery");
        is(0, "1 +");
        is(0, "math.sin(1, 2)");
        is(0, "(1");
        is(0, "");
        assertEquals(6, problems.size(), problems.toString());
        assertTrue(problems.get(0).startsWith("test: Molang math.nope()"), problems.toString());
        // Evaluating never throws and never yields NaN.
        is(0, "math.sqrt(-1)");
    }

    @Test
    void negated() {
        assertEquals(-4, Molang.compile("2 * 2", "t", problems::add).negated().eval(ctx), 1e-9);
    }
}
