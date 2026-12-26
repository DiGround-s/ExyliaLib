package net.exylia.lib.util.sequence.internal;

import net.exylia.lib.display.DisplayMotion.Easing;
import net.exylia.lib.util.internal.Ease;

import java.util.ArrayList;
import java.util.List;

/** One channel of a scene's bone over time. Each key says how it is arrived at. */
record SceneTrack(List<Key> keys) {

    record Key(double at, double[] value, Easing ease) {
    }

    /** Written {@code 0 0,0,0 | 0.4 0,2,0 back_out}: the second, the value and the curve. One number means all three axes. */
    static SceneTrack read(String text) {
        List<Key> keys = new ArrayList<>();
        for (String part : text.split("\\|")) {
            String[] words = part.trim().split("\\s+");
            if (words.length < 2 || words.length > 3) {
                throw new IllegalArgumentException("\"" + part.trim() + "\" is not a second, a value and a curve");
            }
            double at = number(words[0]);
            if (at < 0 || !keys.isEmpty() && at <= keys.getLast().at()) {
                throw new IllegalArgumentException("second " + words[0] + " is not after the one before");
            }
            keys.add(new Key(at, vector(words[1]), words.length > 2 ? ease(words[2]) : Easing.SINE_IN_OUT));
        }
        return new SceneTrack(List.copyOf(keys));
    }

    /** {@link Easing#of} answers LINEAR for a name it does not know, which would hide a misspelled curve. */
    private static Easing ease(String name) {
        if (Ease.of(name) == null) {
            throw new IllegalArgumentException("there is no curve called \"" + name + "\"");
        }
        return Easing.of(name);
    }

    static double number(String text) {
        double read;
        try {
            read = Double.parseDouble(text.trim());
        } catch (NumberFormatException malformed) {
            read = Double.NaN;
        }
        if (!Double.isFinite(read)) {
            throw new IllegalArgumentException("\"" + text.trim() + "\" is not a number");
        }
        return read;
    }

    static double[] vector(String text) {
        String[] parts = text.split(",");
        if (parts.length == 1) {
            double all = number(parts[0]);
            return new double[]{all, all, all};
        }
        if (parts.length != 3) {
            throw new IllegalArgumentException("\"" + text + "\" needs one number or three");
        }
        return new double[]{number(parts[0]), number(parts[1]), number(parts[2])};
    }

    double end() {
        return keys.getLast().at();
    }

    double[] at(double second) {
        if (second <= keys.getFirst().at()) {
            return keys.getFirst().value();
        }
        for (int next = 1; next < keys.size(); next++) {
            Key to = keys.get(next);
            if (second >= to.at()) {
                continue;
            }
            Key from = keys.get(next - 1);
            double done = (second - from.at()) / (to.at() - from.at());
            double share = to.ease().apply(done);
            double[] value = new double[3];
            for (int axis = 0; axis < 3; axis++) {
                value[axis] = to.ease() == Easing.SMOOTH
                        ? through(keys.get(Math.max(0, next - 2)), from, to, keys.get(Math.min(keys.size() - 1, next + 1)), axis, done)
                        : from.value()[axis] + (to.value()[axis] - from.value()[axis]) * share;
            }
            return value;
        }
        return keys.getLast().value();
    }

    /** A curve through its neighbours that allows for keys unevenly apart, so a short gap does not overshoot. */
    private static double through(Key before, Key from, Key to, Key after, int axis, double done) {
        double span = to.at() - from.at();
        double leaving = slope(before, to, axis) * span;
        double arriving = slope(from, after, axis) * span;
        double two = done * done;
        double three = two * done;
        return (2 * three - 3 * two + 1) * from.value()[axis] + (three - 2 * two + done) * leaving
                + (3 * two - 2 * three) * to.value()[axis] + (three - two) * arriving;
    }

    private static double slope(Key a, Key b, int axis) {
        return (b.value()[axis] - a.value()[axis]) / (b.at() - a.at());
    }
}
