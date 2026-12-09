package net.exylia.lib.model.internal;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import org.jetbrains.annotations.ApiStatus;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Turns a model into resource-pack files: one item model per bone holding every cube of that bone with its own
 * texture, so a client with the pack draws a bone as one item display.
 *
 * <h2>What Minecraft allows</h2>
 * An element's corners must lie within -16 and 32 on every axis, and an element turns about one axis only, in steps
 * of 22.5° up to 45° either way. So:
 * <ul>
 *   <li>A bone's cubes are laid out about the bone's pivot, which sits at the model's middle (8, 8, 8). A bone that
 *       reaches further than 24 pixels from its pivot is drawn smaller in the file, and its display grows it back
 *       ({@link Piece#shrink}).</li>
 *   <li>A cube turned any other way (another angle, or about two axes) gets an item model of its own, laid out about
 *       its own pivot, and its display carries the turn.</li>
 *   <li>Cubes whose look does not come from their texture ({@code @stone}, {@code @mainhand}, {@code @hide}, untextured)
 *       are not in the pack: they stay the displays they always were.</li>
 * </ul>
 *
 * <p>The files: {@code assets/exylia/items/<plugin>/<model>/<piece>.json} (the 1.21.4 item definition that the
 * {@code item_model} component {@code exylia:<plugin>/<model>/<piece>} names),
 * {@code assets/exylia/models/model/<plugin>/<model>/<piece>.json} and the model's embedded textures at
 * {@code assets/exylia/textures/item/model/<plugin>/<model>/<index>.png}. Textures sit under {@code item/} because
 * the blocks atlas already takes every namespace's {@code textures/item} folder; anywhere else needs an atlas file
 * that a server's own pack would have to merge.
 *
 * <p>Pure: rig in, bytes out.
 */
@ApiStatus.Internal
public final class PackBuilder {

    public static final String NAMESPACE = "exylia";
    /** 1.21.4's resource pack format, the oldest a pack with item definitions can say. */
    public static final int PACK_FORMAT = 46;
    /** The newest format the pack claims to suit: nothing it uses has changed since 1.21.4. */
    static final int MAX_FORMAT = 99;
    /** How far from the model's middle (8) an element may reach: -16 to 32. */
    static final double REACH = 24;
    /** Every file in the zip carries this time, so the same models always make the same bytes and the same hash. */
    private static final FileTime EPOCH = FileTime.fromMillis(315_532_800_000L);

    /** Side names in {@link Look.Skin} order. */
    private static final String[] SIDES = {"up", "down", "west", "south", "east", "north"};
    /** The order a face list is written in. */
    private static final int[] WRITE_ORDER = {5, 4, 3, 2, 0, 1};

    private PackBuilder() {
    }

    /**
     * One display of a model with the pack: a bone's straight cubes, or one cube turned the way no element can.
     *
     * @param name     its file name, unique in its model
     * @param bone     the bone it rides
     * @param cube     the cube it is, or {@code -1} for a bone's straight cubes
     * @param pivot    the point at the file's middle, model pixels: the bone's pivot, or the cube's
     * @param rotation the cube's own turn, degrees, for a single cube; zeros for a bone
     * @param shrink   how much smaller than life it is in the file, {@code 0-1}; its display grows it back
     * @param cubes    the cubes it holds
     */
    public record Piece(String name, int bone, int cube, double[] pivot, double[] rotation, double shrink,
                        int[] cubes) {
    }

    /**
     * How a model is drawn to a viewer with the pack.
     *
     * @param pieces    its displays
     * @param packed    per cube, whether a piece draws it; the rest stay displays of their own
     * @param separated how many cubes got a piece of their own for their turn
     */
    public record Plan(List<Piece> pieces, boolean[] packed, int separated) {
    }

    /** Lower case, and nothing a resource location refuses. */
    static String safe(String name) {
        String lower = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_.-]", "_");
        return lower.isEmpty() ? "_" : lower;
    }

    /** {@code <plugin>/<model>}, the folder a model's files go in. */
    public static String prefix(String plugin, String model) {
        return safe(plugin) + "/" + safe(model);
    }

    /** The {@code item_model} a piece is drawn with. */
    public static String itemModel(String prefix, Piece piece) {
        return NAMESPACE + ":" + prefix + "/" + piece.name();
    }

    /**
     * The axis an element can turn a cube about: {@code 0-2}, {@code -1} when it is not turned, {@code -2} when no
     * element can turn it so.
     */
    static int axis(double[] rotation) {
        int axis = -1;
        for (int index = 0; index < 3; index++) {
            if (Math.abs(rotation[index]) < 1e-6) {
                continue;
            }
            if (axis >= 0) {
                return -2;
            }
            axis = index;
        }
        if (axis < 0) {
            return -1;
        }
        double angle = rotation[axis];
        double steps = angle / 22.5;
        return Math.abs(angle) <= 45 + 1e-6 && Math.abs(steps - Math.round(steps)) < 1e-6 ? axis : -2;
    }

    /** Which displays a model with the pack is made of. */
    public static Plan plan(Rig rig) {
        List<Rig.Part> parts = rig.parts();
        boolean[] packed = new boolean[parts.size()];
        List<List<Integer>> straight = new ArrayList<>();
        for (int bone = 0; bone < rig.bones().size(); bone++) {
            straight.add(new ArrayList<>());
        }
        List<Integer> turned = new ArrayList<>();
        for (int index = 0; index < parts.size(); index++) {
            Rig.Part part = parts.get(index);
            if (part.look().skin() == null || part.look().kind() == Look.Kind.HIDDEN) {
                continue;
            }
            packed[index] = true;
            if (axis(part.rotation()) == -2) {
                turned.add(index);
            } else {
                straight.get(part.bone()).add(index);
            }
        }
        List<Piece> pieces = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (int bone = 0; bone < rig.bones().size(); bone++) {
            List<Integer> cubes = straight.get(bone);
            if (cubes.isEmpty()) {
                continue;
            }
            double[] pivot = rig.bones().get(bone).origin().clone();
            int[] held = cubes.stream().mapToInt(Integer::intValue).toArray();
            pieces.add(new Piece(unique(names, safe(rig.bones().get(bone).name())), bone, -1, pivot, new double[3],
                    shrink(parts, held, pivot), held));
        }
        for (int index : turned) {
            Rig.Part part = parts.get(index);
            double[] pivot = part.origin().clone();
            int[] held = {index};
            pieces.add(new Piece(unique(names, safe(rig.bones().get(part.bone()).name()) + "_" + index), part.bone(),
                    index, pivot, part.rotation().clone(), shrink(parts, held, pivot), held));
        }
        return new Plan(List.copyOf(pieces), packed, turned.size());
    }

    private static String unique(Set<String> names, String wanted) {
        String name = wanted;
        for (int again = 2; !names.add(name); again++) {
            name = wanted + "_" + again;
        }
        return name;
    }

    /** How much smaller a piece must be written for every corner to stay within {@link #REACH} of its pivot. */
    private static double shrink(List<Rig.Part> parts, int[] cubes, double[] pivot) {
        double far = 0;
        for (int index : cubes) {
            Rig.Part part = parts.get(index);
            for (int axis = 0; axis < 3; axis++) {
                far = Math.max(far, Math.abs(part.from()[axis] - pivot[axis]));
                far = Math.max(far, Math.abs(part.to()[axis] - pivot[axis]));
                far = Math.max(far, Math.abs(part.origin()[axis] - pivot[axis]));
            }
        }
        return far > REACH ? REACH / far : 1;
    }

    /**
     * A model's files, by their path in the pack.
     *
     * @param prefix  {@link #prefix}
     * @param rig     the model
     * @param plan    {@link #plan} of it
     * @param report  where what the pack cannot draw as the file says is told
     */
    public static Map<String, byte[]> files(String prefix, Rig rig, Plan plan, Consumer<String> report) {
        Map<String, byte[]> files = models(prefix, rig, plan);
        for (int texture : used(rig, plan)) {
            files.put("assets/" + NAMESPACE + "/textures/item/model/" + prefix + "/" + texture + ".png",
                    png(rig.textures().get(texture)));
        }
        if (plan.separated() > 0) {
            report.accept(plan.separated() + " cube(s) turned off the 22.5° steps or about two axes are a display"
                    + " each");
        }
        return files;
    }

    /**
     * What a model's files are, in a few characters, without encoding its textures: the same model under the same
     * prefix always reads the same, and any change to a cube, a UV or a texel reads differently.
     */
    public static String fingerprint(String prefix, Rig rig, Plan plan) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            for (Map.Entry<String, byte[]> file : new TreeMap<>(models(prefix, rig, plan)).entrySet()) {
                digest.update(file.getKey().getBytes(StandardCharsets.UTF_8));
                digest.update(file.getValue());
            }
            for (int texture : used(rig, plan)) {
                BufferedImage image = rig.textures().get(texture);
                int[] texels = image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
                java.nio.ByteBuffer buffer = java.nio.ByteBuffer.allocate(8 + texels.length * 4);
                buffer.putInt(image.getWidth()).putInt(image.getHeight());
                for (int texel : texels) {
                    buffer.putInt(texel);
                }
                digest.update(buffer.array());
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** The textures a plan's cubes are painted with, by index. */
    private static Set<Integer> used(Rig rig, Plan plan) {
        Set<Integer> used = new java.util.TreeSet<>();
        for (Piece piece : plan.pieces()) {
            for (int cube : piece.cubes()) {
                for (int texture : rig.parts().get(cube).look().skin().texture()) {
                    if (texture >= 0) used.add(texture);
                }
            }
        }
        return used;
    }

    /** Every piece's item model and item definition. */
    private static Map<String, byte[]> models(String prefix, Rig rig, Plan plan) {
        Map<String, byte[]> files = new LinkedHashMap<>();
        Set<Integer> used = used(rig, plan);
        for (Piece piece : plan.pieces()) {
            files.put("assets/" + NAMESPACE + "/models/model/" + prefix + "/" + piece.name() + ".json",
                    json(model(prefix, rig, piece, used)));
            JsonObject inner = new JsonObject();
            inner.addProperty("type", "minecraft:model");
            inner.addProperty("model", NAMESPACE + ":model/" + prefix + "/" + piece.name());
            JsonObject definition = new JsonObject();
            definition.add("model", inner);
            files.put("assets/" + NAMESPACE + "/items/" + prefix + "/" + piece.name() + ".json", json(definition));
        }
        return files;
    }

    /** One piece's item model. */
    static JsonObject model(String prefix, Rig rig, Piece piece, Set<Integer> used) {
        JsonObject textures = new JsonObject();
        for (int texture : used) {
            textures.addProperty(String.valueOf(texture), NAMESPACE + ":item/model/" + prefix + "/" + texture);
        }
        if (!used.isEmpty()) {
            textures.addProperty("particle", "#" + used.iterator().next());
        }
        JsonArray elements = new JsonArray();
        double k = piece.shrink();
        double[] p = piece.pivot();
        for (int index : piece.cubes()) {
            Rig.Part part = rig.parts().get(index);
            JsonObject element = new JsonObject();
            element.add("from", vector(part.from(), p, k));
            element.add("to", vector(part.to(), p, k));
            int axis = piece.cube() >= 0 ? -1 : axis(part.rotation());
            if (axis >= 0) {
                JsonObject rotation = new JsonObject();
                rotation.add("angle", number(part.rotation()[axis]));
                rotation.addProperty("axis", String.valueOf("xyz".charAt(axis)));
                rotation.add("origin", vector(part.origin(), p, k));
                element.add("rotation", rotation);
            }
            JsonObject faces = new JsonObject();
            Look.Skin skin = part.look().skin();
            for (int side : WRITE_ORDER) {
                if (skin.texture()[side] < 0) {
                    continue;
                }
                JsonObject face = new JsonObject();
                JsonArray uv = new JsonArray();
                for (double value : skin.uv()[side]) {
                    uv.add(number(value));
                }
                face.add("uv", uv);
                face.addProperty("texture", "#" + skin.texture()[side]);
                if (skin.turn()[side] != 0) {
                    face.addProperty("rotation", skin.turn()[side]);
                }
                faces.add(SIDES[side], face);
            }
            element.add("faces", faces);
            elements.add(element);
        }
        JsonObject model = new JsonObject();
        model.add("textures", textures);
        model.add("elements", elements);
        return model;
    }

    /** A point of the model in the file's space: about the pivot, shrunk, with the pivot at the middle. */
    private static JsonArray vector(double[] point, double[] pivot, double shrink) {
        JsonArray array = new JsonArray();
        for (int axis = 0; axis < 3; axis++) {
            array.add(number((point[axis] - pivot[axis]) * shrink + 8));
        }
        return array;
    }

    private static JsonPrimitive number(double value) {
        double rounded = Math.round(value * 10_000) / 10_000.0;
        if (rounded == Math.rint(rounded) && Math.abs(rounded) < 1e9) {
            return new JsonPrimitive((long) rounded);
        }
        return new JsonPrimitive(rounded);
    }

    private static byte[] json(JsonObject object) {
        return new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(object)
                .getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] png(BufferedImage image) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
    }

    /** The {@code pack.mcmeta} of a pack for 1.21.4 and newer clients. */
    static byte[] mcmeta(String description) {
        JsonObject range = new JsonObject();
        range.addProperty("min_inclusive", PACK_FORMAT);
        range.addProperty("max_inclusive", MAX_FORMAT);
        JsonObject pack = new JsonObject();
        pack.addProperty("pack_format", PACK_FORMAT);
        pack.add("supported_formats", range);
        // 1.21.9 and newer read these two instead.
        pack.addProperty("min_format", PACK_FORMAT);
        pack.addProperty("max_format", MAX_FORMAT);
        pack.addProperty("description", description);
        JsonObject root = new JsonObject();
        root.add("pack", pack);
        return json(root);
    }

    /**
     * The pack itself: {@code pack.mcmeta} and every file, sorted, every entry stamped with one time, so the same
     * models always make the same bytes.
     */
    public static byte[] zip(Map<String, byte[]> files) {
        TreeMap<String, byte[]> sorted = new TreeMap<>(files);
        sorted.put("pack.mcmeta", mcmeta("Exylia models"));
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
                for (Map.Entry<String, byte[]> file : sorted.entrySet()) {
                    ZipEntry entry = new ZipEntry(file.getKey());
                    entry.setLastModifiedTime(EPOCH);
                    entry.setCreationTime(EPOCH);
                    entry.setLastAccessTime(EPOCH);
                    zip.putNextEntry(entry);
                    zip.write(file.getValue());
                    zip.closeEntry();
                }
            }
            return bytes.toByteArray();
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
    }

    /** A SHA-1, as a resource pack is checked by. */
    public static byte[] sha1(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-1").digest(bytes);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
