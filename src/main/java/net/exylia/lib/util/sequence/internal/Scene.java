package net.exylia.lib.util.sequence.internal;

import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * An animated figure as its file describes it, built like a Blockbench project: bones with a pivot, cubes hanging
 * from them and keys that move them. Measured in blocks, looking towards +z.
 */
record Scene(double length, boolean loop, List<Bone> bones) {

    static final int MOST_PIECES = 90;

    /** Every tick of every piece is solved when the file is read, so an hour typed by mistake would hang the server. */
    static final double LONGEST = 30;

    /**
     * @param copies  how many times it is drawn, spread {@code sweep} degrees round its parent at {@code radius},
     *                the first at {@code angle}
     * @param stagger seconds each copy runs behind the one before
     */
    record Bone(@Nullable Bone parent, double[] pivot, double[] rest, List<Cube> cubes, @Nullable SceneTrack move,
                @Nullable SceneTrack turn, @Nullable SceneTrack size, int copies, double radius, double angle,
                double sweep, double stagger) {
    }

    /**
     * @param what a block with its states, or {@code item:} and an item
     * @param glow an outline as {@code 0xRRGGBB}, or {@code -1}
     */
    record Cube(String what, double[] size, double[] at, double[] turned, int glow, int light) {

        boolean item() {
            return what.startsWith("item:");
        }

        String material() {
            return item() ? what.substring(5) : what;
        }
    }

    /** @throws IllegalArgumentException saying what is wrong with it */
    static Scene read(ConfigurationSection file) {
        ConfigurationSection written = file.getConfigurationSection("bones");
        if (written == null) {
            throw new IllegalArgumentException("it has no bones");
        }
        Map<String, Bone> done = new HashMap<>();
        List<Bone> order = new ArrayList<>();
        for (String name : written.getKeys(false)) {
            bone(name, written, done, order, new HashSet<>());
        }
        double length = number(file, "length", order.stream().mapToDouble(Scene::end).max().orElse(0));
        if (length <= 0 || length > LONGEST) {
            throw new IllegalArgumentException("its length must be above 0 and at most " + (int) LONGEST + " seconds");
        }
        double pieces = order.stream().mapToDouble(bone -> bone.cubes().size() * times(bone)).sum();
        if (pieces == 0) {
            throw new IllegalArgumentException("it has no cubes");
        }
        if (pieces > MOST_PIECES) {
            throw new IllegalArgumentException("it has " + (long) pieces + " pieces and the most is " + MOST_PIECES);
        }
        return new Scene(length, file.getBoolean("loop"), List.copyOf(order));
    }

    private static double end(Bone bone) {
        double last = 0;
        for (SceneTrack track : new SceneTrack[]{bone.move(), bone.turn(), bone.size()}) {
            if (track != null) {
                last = Math.max(last, track.end());
            }
        }
        return last + Math.max(0, bone.stagger()) * (bone.copies() - 1);
    }

    /** A double, so that copies of copies cannot wrap round to a number that looks small. */
    private static double times(Bone bone) {
        return bone.copies() * (bone.parent() == null ? 1.0 : times(bone.parent()));
    }

    private static Bone bone(String name, ConfigurationSection written, Map<String, Bone> done, List<Bone> order,
                             Set<String> path) {
        Bone known = done.get(name);
        if (known != null) {
            return known;
        }
        ConfigurationSection from = written.getConfigurationSection(name);
        if (from == null) {
            throw new IllegalArgumentException("there is no bone \"" + name + "\"");
        }
        if (!path.add(name)) {
            throw new IllegalArgumentException("bone \"" + name + "\" hangs from itself");
        }
        String above = from.getString("parent");
        Bone parent = above == null ? null : bone(above, written, done, order, path);
        try {
            double copies = number(from, "copies", 1);
            if (copies < 1 || copies > MOST_PIECES || copies != Math.rint(copies)) {
                throw new IllegalArgumentException("copies must be a whole number from 1 to " + MOST_PIECES);
            }
            List<Cube> cubes = new ArrayList<>();
            for (String line : from.getStringList("cubes")) {
                cubes.add(cube(line));
            }
            Bone bone = new Bone(parent, SceneTrack.vector(from.getString("pivot", "0")),
                    SceneTrack.vector(from.getString("rest", "0")), List.copyOf(cubes),
                    track(from, "move"), track(from, "turn"), track(from, "size"), (int) copies,
                    number(from, "radius", 0), number(from, "angle", 0), number(from, "sweep", 360),
                    number(from, "stagger", 0));
            done.put(name, bone);
            order.add(bone);
            return bone;
        } catch (IllegalArgumentException wrong) {
            throw new IllegalArgumentException("bone \"" + name + "\": " + wrong.getMessage());
        }
    }

    /** Bukkit answers the fallback for text that is not a number, which would hide the mistake. */
    private static double number(ConfigurationSection from, String key, double fallback) {
        String text = from.getString(key);
        if (text == null) {
            return fallback;
        }
        try {
            return SceneTrack.number(text);
        } catch (IllegalArgumentException wrong) {
            throw new IllegalArgumentException(key + ": " + wrong.getMessage());
        }
    }

    private static @Nullable SceneTrack track(ConfigurationSection from, String channel) {
        String text = from.getString(channel);
        try {
            return text == null ? null : SceneTrack.read(text);
        } catch (IllegalArgumentException wrong) {
            throw new IllegalArgumentException(channel + ": " + wrong.getMessage());
        }
    }

    /** Written {@code stone 1x0.2x1 at 0,1,0 rot 0,45,0 glow #55ff55 light 15}. */
    private static Cube cube(String line) {
        String[] words = line.trim().split("\\s+");
        if (words.length < 2) {
            throw new IllegalArgumentException("\"" + line + "\" needs a block and a size");
        }
        if (words.length % 2 != 0) {
            throw new IllegalArgumentException("\"" + line + "\" has a word without its value");
        }
        double[] size = SceneTrack.vector(words[1].replace('x', ','));
        double[] at = new double[3];
        double[] turned = new double[3];
        int glow = -1;
        int light = 15;
        for (int word = 2; word < words.length; word += 2) {
            String value = words[word + 1];
            switch (words[word]) {
                case "at" -> at = SceneTrack.vector(value);
                case "rot" -> turned = SceneTrack.vector(value);
                case "glow" -> {
                    if (!value.matches("#?[0-9a-fA-F]{6}")) {
                        throw new IllegalArgumentException("glow \"" + value + "\" is not a #rrggbb colour");
                    }
                    glow = Integer.parseInt(value.replace("#", ""), 16);
                }
                case "light" -> light = (int) SceneTrack.number(value);
                default -> throw new IllegalArgumentException("unknown word \"" + words[word] + "\" in \"" + line + "\"");
            }
        }
        return new Cube(words[0], size, at, turned, glow, light);
    }
}
