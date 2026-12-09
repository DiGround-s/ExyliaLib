package net.exylia.lib.model.internal;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class PackBuilderTest {

    private static final File PETS = new File("/root/Java/Exylia/ExyliaPets/src/main/resources/models");

    /** A 32x32 texture in a 32-unit project: UVs halve into the pack's 0-16. */
    private static String texture() throws IOException {
        BufferedImage image = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
        for (int x = 0; x < 32; x++) {
            for (int y = 0; y < 32; y++) {
                image.setRGB(x, y, 0xFF000000 | (x * 8) << 16 | (y * 8) << 8);
            }
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(image, "png", bytes);
        return "{\"name\":\"t.png\",\"id\":\"0\",\"source\":\"data:image/png;base64,"
                + Base64.getEncoder().encodeToString(bytes.toByteArray()) + "\"}";
    }

    private static String cube(String name, String from, String to, String origin, String rotation) {
        String face = "{\"uv\":[0,0,8,4],\"texture\":0}";
        return "{\"name\":\"" + name + "\",\"type\":\"cube\",\"uuid\":\"" + name + "\",\"from\":" + from + ",\"to\":"
                + to + ",\"origin\":" + origin + ",\"rotation\":" + rotation + ",\"faces\":{\"north\":"
                + "{\"uv\":[2,4,10,12],\"texture\":0,\"rotation\":90},\"south\":" + face + ",\"east\":" + face
                + ",\"west\":" + face + ",\"up\":{\"uv\":[12,12,4,4],\"texture\":0},\"down\":{\"uv\":[0,0,8,8],"
                + "\"texture\":null}}}";
    }

    /** body (pivot 0,4,0): torso and a gem@diamond; head (pivot 0,6,-3): a snout at 22.5° and an ear at 30°. */
    private static Rig rig() throws IOException {
        String json = "{\"meta\":{\"format_version\":\"4.10\",\"model_format\":\"free\",\"box_uv\":false},"
                + "\"resolution\":{\"width\":32,\"height\":32},"
                + "\"elements\":["
                + cube("torso", "[-2,2,-3]", "[2,6,3]", "[0,4,0]", "[0,0,0]") + ","
                + cube("gem@diamond", "[-1,6,-1]", "[1,7,1]", "[0,6,0]", "[0,0,0]") + ","
                + cube("snout", "[-1,5,-6]", "[1,7,-3]", "[0,6,-3]", "[0,0,22.5]") + ","
                + cube("ear", "[-2,8,-4]", "[-1,10,-3]", "[-1.5,8,-3.5]", "[0,30,0]")
                + "],\"outliner\":["
                + "{\"name\":\"body\",\"uuid\":\"b\",\"origin\":[0,4,0],\"children\":[\"torso\",\"gem@diamond\","
                + "{\"name\":\"head\",\"uuid\":\"h\",\"origin\":[0,6,-3],\"children\":[\"snout\",\"ear\"]}]}],"
                + "\"textures\":[" + texture() + "],\"animations\":[]}";
        BbModelReader.Read read = BbModelReader.read(json, "fox.bbmodel", true, problem -> { });
        assertNotNull(read);
        return read.rig();
    }

    @Test
    @DisplayName("a bone's straight cubes are one piece; a cube no element can turn is a piece of its own")
    void plan() throws IOException {
        Rig rig = rig();
        PackBuilder.Plan plan = PackBuilder.plan(rig);
        assertEquals(List.of("body", "head", "head_3"), plan.pieces().stream().map(PackBuilder.Piece::name).toList());
        assertArrayEquals(new boolean[]{true, false, true, true}, plan.packed(), "the gem is a diamond, not texture");
        assertEquals(1, plan.separated());
        PackBuilder.Piece ear = plan.pieces().get(2);
        assertEquals(3, ear.cube());
        assertArrayEquals(new double[]{-1.5, 8, -3.5}, ear.pivot());
        assertArrayEquals(new double[]{0, 30, 0}, ear.rotation());
    }

    @Test
    @DisplayName("an element turns about one axis in 22.5° steps up to 45°")
    void axes() {
        assertEquals(-1, PackBuilder.axis(new double[]{0, 0, 0}));
        assertEquals(2, PackBuilder.axis(new double[]{0, 0, -22.5}));
        assertEquals(0, PackBuilder.axis(new double[]{45, 0, 0}));
        assertEquals(-2, PackBuilder.axis(new double[]{0, 30, 0}));
        assertEquals(-2, PackBuilder.axis(new double[]{0, 67.5, 0}));
        assertEquals(-2, PackBuilder.axis(new double[]{22.5, 22.5, 0}));
    }

    @Test
    @DisplayName("UVs run 0-16 across the texture, faces keep their turn, a face with no texture is left out")
    void uvs() throws IOException {
        Look.Skin skin = rig().parts().get(0).look().skin();
        assertNotNull(skin);
        // up, down, west, south, east, north
        assertArrayEquals(new double[]{6, 6, 2, 2}, skin.uv()[0], "reversed UVs stay reversed: a flipped face");
        assertEquals(-1, skin.texture()[1]);
        assertArrayEquals(new double[]{1, 2, 5, 6}, skin.uv()[5]);
        assertEquals(90, skin.turn()[5]);
    }

    @Test
    @DisplayName("the head piece's item model, golden")
    void golden() throws IOException {
        Rig rig = rig();
        PackBuilder.Plan plan = PackBuilder.plan(rig);
        Map<String, byte[]> files = PackBuilder.files("pets/fox", rig, plan, line -> { });
        String head = new String(files.get("assets/exylia/models/model/pets/fox/head.json"), StandardCharsets.UTF_8);
        String expected = """
                {
                  "textures": {
                    "0": "exylia:item/model/pets/fox/0",
                    "particle": "#0"
                  },
                  "elements": [
                    {
                      "from": [
                        7,
                        7,
                        5
                      ],
                      "to": [
                        9,
                        9,
                        8
                      ],
                      "rotation": {
                        "angle": 22.5,
                        "axis": "z",
                        "origin": [
                          8,
                          8,
                          8
                        ]
                      },
                      "faces": {
                        "north": {
                          "uv": [
                            1,
                            2,
                            5,
                            6
                          ],
                          "texture": "#0",
                          "rotation": 90
                        },
                        "east": {
                          "uv": [
                            0,
                            0,
                            4,
                            2
                          ],
                          "texture": "#0"
                        },
                        "south": {
                          "uv": [
                            0,
                            0,
                            4,
                            2
                          ],
                          "texture": "#0"
                        },
                        "west": {
                          "uv": [
                            0,
                            0,
                            4,
                            2
                          ],
                          "texture": "#0"
                        },
                        "up": {
                          "uv": [
                            6,
                            6,
                            2,
                            2
                          ],
                          "texture": "#0"
                        }
                      }
                    }
                  ]
                }""";
        assertEquals(expected, head);
        String item = new String(files.get("assets/exylia/items/pets/fox/head.json"), StandardCharsets.UTF_8);
        JsonObject definition = JsonParser.parseString(item).getAsJsonObject().getAsJsonObject("model");
        assertEquals("minecraft:model", definition.get("type").getAsString());
        assertEquals("exylia:model/pets/fox/head", definition.get("model").getAsString());
        assertTrue(files.containsKey("assets/exylia/textures/item/model/pets/fox/0.png"));
        assertEquals("exylia:pets/fox/head", PackBuilder.itemModel("pets/fox", plan.pieces().get(1)));
    }

    @Test
    @DisplayName("a bone reaching past 24 pixels is written smaller and stays within -16..32")
    void limits() throws IOException {
        String json = "{\"meta\":{\"model_format\":\"free\"},\"resolution\":{\"width\":32,\"height\":32},"
                + "\"elements\":[" + cube("tail", "[0,0,0]", "[40,2,2]", "[0,0,0]", "[0,0,0]") + "],"
                + "\"outliner\":[{\"name\":\"tail\",\"uuid\":\"t\",\"origin\":[0,0,0],\"children\":[\"tail\"]}],"
                + "\"textures\":[" + texture() + "]}";
        Rig rig = BbModelReader.read(json, "tail.bbmodel", true, problem -> { }).rig();
        PackBuilder.Plan plan = PackBuilder.plan(rig);
        assertEquals(24.0 / 40, plan.pieces().get(0).shrink(), 1e-9);
        Map<String, byte[]> files = PackBuilder.files("p/tail", rig, plan, line -> { });
        assertInside(files);
    }

    @Test
    @DisplayName("a piece's display puts every cube exactly where the cube's own display goes")
    void posesAgree() throws IOException {
        Rig rig = rig();
        PackBuilder.Plan plan = PackBuilder.plan(rig);
        Poser poser = new Poser(rig);
        double[][] offsets = new double[rig.bones().size()][Clip.CHANNELS];
        for (double[] bone : offsets) {
            bone[Clip.SCALE_X] = 1;
            bone[Clip.SCALE_Y] = 1;
            bone[Clip.SCALE_Z] = 1;
        }
        // The head turned by an animation and the model at an angle, so nothing lines up by luck.
        offsets[1][Clip.ROT_X] = 17;
        offsets[1][Clip.ROT_Y] = -40;
        double scale = 1.7;
        double yaw = 33;
        double[] offset = {0.1, 0.2, -0.3};
        double[][] out = new double[rig.parts().size() + plan.pieces().size()][Poser.FIELDS];
        poser.bones(offsets, -1, 0, 0, 0, 0, 0);
        poser.parts(scale, yaw, 0, offset, out);
        poser.pieces(scale, yaw, 0, offset, plan.pieces(), out, rig.parts().size());
        for (int index = 0; index < plan.pieces().size(); index++) {
            PackBuilder.Piece piece = plan.pieces().get(index);
            double[] display = out[rig.parts().size() + index];
            for (int cube : piece.cubes()) {
                Rig.Part part = rig.parts().get(cube);
                double[] mid = new double[3];
                for (int axis = 0; axis < 3; axis++) {
                    mid[axis] = (part.from()[axis] + part.to()[axis]) / 2;
                }
                // Where the element's middle lands: the file's point, turned about its own pivot as the element
                // turns it, then through the display as the client draws an item at NONE.
                double[] local = new double[3];
                for (int axis = 0; axis < 3; axis++) {
                    local[axis] = mid[axis] - part.origin()[axis];
                }
                int turn = piece.cube() >= 0 ? -1 : PackBuilder.axis(part.rotation());
                if (turn >= 0) {
                    double[] q = new double[Poser.FIELDS];
                    double[] angles = new double[3];
                    angles[turn] = Math.toRadians(part.rotation()[turn]);
                    Poser.euler(angles[0], angles[1], angles[2], q);
                    local = Poser.rotate(q[Poser.QX], q[Poser.QY], q[Poser.QZ], q[Poser.QW], local[0], local[1],
                            local[2]);
                }
                double[] file = new double[3];
                for (int axis = 0; axis < 3; axis++) {
                    double point = local[axis] + part.origin()[axis];
                    file[axis] = ((point - piece.pivot()[axis]) * piece.shrink() + 8) / 16 - 0.5;
                }
                double[] drawn = Poser.rotate(display[Poser.QX], display[Poser.QY], display[Poser.QZ],
                        display[Poser.QW], file[0] * display[Poser.SX], file[1] * display[Poser.SY],
                        file[2] * display[Poser.SZ]);
                double[] own = out[cube];
                for (int axis = 0; axis < 3; axis++) {
                    assertEquals(own[Poser.TX + axis], display[Poser.TX + axis] + drawn[axis], 1e-9,
                            piece.name() + " cube " + cube + " axis " + axis);
                }
            }
        }
    }

    @Test
    @DisplayName("the same models make the same zip, with a pack.mcmeta for 1.21.4 and newer")
    void zip() throws IOException {
        Rig rig = rig();
        PackBuilder.Plan plan = PackBuilder.plan(rig);
        byte[] one = PackBuilder.zip(PackBuilder.files("p/fox", rig, plan, line -> { }));
        byte[] two = PackBuilder.zip(PackBuilder.files("p/fox", rig, plan, line -> { }));
        assertArrayEquals(one, two);
        JsonObject pack = JsonParser.parseString(new String(PackBuilder.mcmeta("x"), StandardCharsets.UTF_8))
                .getAsJsonObject().getAsJsonObject("pack");
        assertEquals(46, pack.get("pack_format").getAsInt());
        assertEquals(46, pack.get("min_format").getAsInt());
        assertEquals(46, pack.getAsJsonObject("supported_formats").get("min_inclusive").getAsInt());
        assertEquals(PackBuilder.fingerprint("p/fox", rig, plan), PackBuilder.fingerprint("p/fox", rig(), plan));
        assertNotEquals(PackBuilder.fingerprint("p/fox", rig, plan), PackBuilder.fingerprint("q/fox", rig, plan));
    }

    @Test
    @DisplayName("ExyliaPets' models: every element fits, and the pack is written for a client to try")
    void pets() throws IOException {
        File fox = new File(PETS, "ember_fox.bbmodel");
        assumeTrue(fox.isFile(), "ExyliaPets is not checked out here");
        Map<String, byte[]> all = new LinkedHashMap<>();
        List<String> summary = new ArrayList<>();
        File[] models = PETS.listFiles((dir, name) -> name.endsWith(".bbmodel"));
        assertNotNull(models);
        Arrays.sort(models);
        for (File file : models) {
            String name = file.getName().replace(".bbmodel", "");
            BbModelReader.Read read = BbModelReader.read(Files.readString(file.toPath()), file.getName(), true,
                    problem -> { });
            assertNotNull(read, name);
            PackBuilder.Plan plan = PackBuilder.plan(read.rig());
            Map<String, byte[]> files = PackBuilder.files(PackBuilder.prefix("ExyliaPets", name), read.rig(), plan,
                    line -> { });
            assertInside(files);
            all.putAll(files);
            int loose = 0;
            for (int index = 0; index < plan.packed().length; index++) {
                if (!plan.packed()[index] && read.rig().parts().get(index).look().kind() != Look.Kind.HIDDEN) loose++;
            }
            summary.add(name + " cubes=" + read.rig().parts().size() + " pieces=" + plan.pieces().size()
                    + " separated=" + plan.separated() + " loose=" + loose);
            if (name.equals("ember_fox")) {
                assertFalse(plan.pieces().isEmpty());
            }
        }
        byte[] zip = PackBuilder.zip(all);
        File out = new File("build/model-pack/pets-pack.zip");
        Files.createDirectories(out.getParentFile().toPath());
        Files.write(out.toPath(), zip);
        Files.write(new File("build/model-pack/pets-pack.txt").toPath(), summary);
    }

    /** Every element's corners within -16..32 and every turn one Minecraft takes. */
    private static void assertInside(Map<String, byte[]> files) {
        for (Map.Entry<String, byte[]> file : files.entrySet()) {
            if (!file.getKey().contains("/models/")) {
                continue;
            }
            JsonObject model = JsonParser.parseString(new String(file.getValue(), StandardCharsets.UTF_8))
                    .getAsJsonObject();
            for (JsonElement element : model.getAsJsonArray("elements")) {
                JsonObject cube = element.getAsJsonObject();
                for (String corner : new String[]{"from", "to"}) {
                    JsonArray point = cube.getAsJsonArray(corner);
                    for (JsonElement value : point) {
                        double at = value.getAsDouble();
                        assertTrue(at >= -16 && at <= 32, file.getKey() + " " + corner + " " + point);
                    }
                }
                if (cube.has("rotation")) {
                    double angle = cube.getAsJsonObject("rotation").get("angle").getAsDouble();
                    assertTrue(Math.abs(angle) <= 45 && angle % 22.5 == 0, file.getKey() + " angle " + angle);
                }
            }
        }
    }
}
