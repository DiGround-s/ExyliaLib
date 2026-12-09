package net.exylia.lib.util.internal;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Reads one channel of a Bedrock or GeckoLib animation, the format Blockbench
 * exports: a fixed vector, or keyframes by time in seconds, each a vector or
 * {@code pre} and {@code post} vectors with a {@code lerp_mode} and an
 * {@code easing}.
 *
 * <p>Shared by the ragdoll importer, whose bones are a player's, and the model
 * module, whose bones are whatever the model has: the keys are read once, the
 * same way, and each decides what a bone is. Molang only Bedrock can play is
 * reported and its keyframe left out.
 */
@ApiStatus.Internal
public final class BedrockKeys {

    private BedrockKeys() {
    }

    /** Where each key of a channel goes: its moment, its three numbers, its curve and that curve's argument. */
    @FunctionalInterface
    public interface Keyed {

        void key(long millis, double[] vector, Ease ease, double arg);

        /**
         * A key whose axes may be Molang: {@code exprs[axis]} is the expression, or {@code null} for the number
         * in {@code vector}. Called only when expressions are asked for.
         */
        default void key(long millis, double[] vector, Molang[] exprs, Ease ease, double arg) {
            key(millis, vector, ease, arg);
        }
    }

    /** Three axes, each a number or an expression. */
    private record Vec(double[] numbers, Molang @Nullable [] exprs) {
    }

    /**
     * Walks one channel of a bone: a fixed vector, or keyframes by time.
     *
     * <p>A keyframe is a vector, or {@code pre} and {@code post} vectors with a
     * {@code lerp_mode} and an {@code easing}. The two sides of a keyframe that
     * jumps are two keys at one moment: the first arrived at, the second left
     * from.
     */
    public static void timeline(JsonElement channel, String where, Consumer<String> problems, Keyed keyed) {
        timeline(channel, where, problems, keyed, false);
    }

    /**
     * As {@link #timeline(JsonElement, String, Consumer, Keyed)}; with {@code molang} an axis written as Molang is
     * compiled and handed to {@link Keyed#key(long, double[], Molang[], Ease, double)} instead of being reported
     * and left out.
     */
    public static void timeline(JsonElement channel, String where, Consumer<String> problems, Keyed keyed,
                                boolean molang) {
        if (channel == null || channel.isJsonNull()) {
            return;
        }
        if (channel.isJsonArray() || channel.isJsonPrimitive()) {
            emit(vector(channel, where, problems, molang), 0, Ease.LINEAR, Double.NaN, keyed);
            return;
        }
        if (!channel.isJsonObject()) {
            return;
        }
        List<Map.Entry<Double, JsonElement>> frames = new ArrayList<>();
        for (Map.Entry<String, JsonElement> entry : channel.getAsJsonObject().entrySet()) {
            if (entry.getKey().equals("vector")) {
                emit(vector(entry.getValue(), where, problems, molang), 0, Ease.LINEAR, Double.NaN, keyed);
                continue;
            }
            if (entry.getKey().equals("easing") || entry.getKey().equals("easingArgs")) {
                continue;
            }
            try {
                frames.add(Map.entry(Double.parseDouble(entry.getKey()), entry.getValue()));
            } catch (NumberFormatException notATime) {
                problems.accept(where + ": \"" + entry.getKey() + "\" is not a time in seconds");
            }
        }
        frames.sort(Map.Entry.comparingByKey());
        for (Map.Entry<Double, JsonElement> frame : frames) {
            long millis = Math.round(frame.getKey() * 1000);
            JsonElement value = frame.getValue();
            if (!value.isJsonObject()) {
                emit(vector(value, where, problems, molang), millis, Ease.LINEAR, Double.NaN, keyed);
                continue;
            }
            JsonObject key = value.getAsJsonObject();
            Ease ease = Ease.LINEAR;
            if (key.has("lerp_mode")) {
                String mode = key.get("lerp_mode").getAsString().trim().toLowerCase(Locale.ROOT);
                ease = switch (mode) {
                    case "catmullrom" -> Ease.SMOOTH;
                    case "step" -> Ease.HOLD;
                    default -> Ease.LINEAR;
                };
            }
            if (key.has("easing")) {
                Ease named = Ease.of(key.get("easing").getAsString());
                if (named == null) {
                    problems.accept(where + ": there is no curve called \"" + key.get("easing").getAsString()
                            + "\"; it is played straight");
                } else {
                    ease = named;
                }
            }
            double arg = Double.NaN;
            if (key.has("easingArgs") && key.get("easingArgs").isJsonArray()
                    && !key.getAsJsonArray("easingArgs").isEmpty()) {
                arg = number(key.getAsJsonArray("easingArgs").get(0), Double.NaN);
            }
            Vec pre = key.has("pre") ? vector(unwrap(key.get("pre")), where, problems, molang) : null;
            Vec vector = key.has("vector") ? vector(key.get("vector"), where, problems, molang) : null;
            Vec post = key.has("post") ? vector(unwrap(key.get("post")), where, problems, molang) : null;
            emit(pre, millis, ease, arg, keyed);
            emit(vector, millis, pre != null ? Ease.LINEAR : ease, arg, keyed);
            if (post != null && (pre == null && vector == null || !same(post, vector != null ? vector : pre))) {
                // Left from rather than arrived at: the moment is already reached.
                emit(post, millis, pre == null && vector == null ? ease : Ease.LINEAR, arg, keyed);
            }
        }
    }

    private static JsonElement unwrap(JsonElement side) {
        return side.isJsonObject() && side.getAsJsonObject().has("vector") ? side.getAsJsonObject().get("vector") : side;
    }

    private static void emit(@Nullable Vec vec, long millis, Ease ease, double arg, Keyed keyed) {
        if (vec == null) {
            return;
        }
        if (vec.exprs() == null) {
            keyed.key(millis, vec.numbers(), ease, arg);
        } else {
            keyed.key(millis, vec.numbers(), vec.exprs(), ease, arg);
        }
    }

    private static boolean same(Vec one, Vec other) {
        return one.exprs() == null && other.exprs() == null && one.numbers()[0] == other.numbers()[0]
                && one.numbers()[1] == other.numbers()[1] && one.numbers()[2] == other.numbers()[2];
    }

    /** Three axes, or one standing for all three; {@code null} when they cannot be read. */
    private static @Nullable Vec vector(JsonElement element, String where, Consumer<String> problems, boolean molang) {
        if (element.isJsonPrimitive()) {
            double one = number(element, Double.NaN);
            if (Double.isNaN(one)) {
                if (!molang) {
                    molang(element, where, problems);
                    return null;
                }
                Molang expression = Molang.compile(element.getAsString(), where, problems);
                return new Vec(new double[3], new Molang[]{expression, expression, expression});
            }
            return new Vec(new double[]{one, one, one}, null);
        }
        if (!element.isJsonArray()) {
            return null;
        }
        JsonArray array = element.getAsJsonArray();
        double[] vector = new double[3];
        Molang[] exprs = null;
        for (int index = 0; index < 3; index++) {
            if (index >= array.size()) {
                return null;
            }
            vector[index] = number(array.get(index), Double.NaN);
            if (Double.isNaN(vector[index])) {
                if (!molang) {
                    molang(array.get(index), where, problems);
                    return null;
                }
                if (exprs == null) {
                    exprs = new Molang[3];
                }
                exprs[index] = Molang.compile(array.get(index).getAsString(), where, problems);
                vector[index] = 0;
            }
        }
        return new Vec(vector, exprs);
    }

    private static void molang(JsonElement element, String where, Consumer<String> problems) {
        problems.accept(where + ": \"" + element.getAsString() + "\" is Molang, which only Bedrock can play;"
                + " that keyframe is left out");
    }

    public static double number(JsonElement element, double otherwise) {
        try {
            return element.getAsDouble();
        } catch (RuntimeException notANumber) {
            return otherwise;
        }
    }
}
