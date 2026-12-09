package net.exylia.lib.model.internal;

import net.exylia.lib.display.DisplayKeyframe;
import net.exylia.lib.display.Rotation;
import net.exylia.lib.model.ModelOptions;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** HD faces: which faces become pictures, the baked shade, and where a picture is laid. */
class HdFacesTest {

    private static final int FUR = 0xFFD07030;
    private static final int FUR_DARK = 0xFFC86A2C;
    private static final int EYE = 0xFF101010;
    private static final double EPSILON = 1e-4;

    private static final int NORTH = 5;
    private static final int SOUTH = 3;
    private static final int EAST = 4;

    /** A face of {@code w} by {@code h} texels: fur with a little noise, and eyes when asked. */
    private static HdFaces.Texels face(int w, int h, boolean eyes) {
        return (across, down) -> {
            int x = (int) (across * w);
            int y = (int) (down * h);
            if (eyes && y == h / 3 && (x == w / 4 || x == w - 1 - w / 4)) return EYE;
            return (x + y) % 3 == 0 ? FUR_DARK : FUR;
        };
    }

    private static List<HdFaces.Picture> choose(HdFaces.Texels north, int nw, int nh, HdFaces.Texels south,
                                                int sw, int sh, boolean forced) {
        HdFaces.Texels[] sides = new HdFaces.Texels[6];
        int[] across = new int[6];
        int[] down = new int[6];
        sides[NORTH] = north;
        across[NORTH] = nw;
        down[NORTH] = nh;
        sides[SOUTH] = south;
        across[SOUTH] = sw;
        down[SOUTH] = sh;
        return HdFaces.choose(sides, across, down, forced);
    }

    @Test
    void aFlatFaceIsNotHd() {
        assertNull(choose(face(16, 16, false), 16, 16, face(16, 16, false), 16, 16, false));
    }

    @Test
    void aFaceWithEyesIsHdAndItsDetailedSmallFacesComeAlong() {
        int dot = 0xFF2040FF;
        HdFaces.Texels small = (across, down) -> across < 0.5 && down < 0.5 ? dot : across > 0.5 && down > 0.5 ? dot : FUR;
        List<HdFaces.Picture> pictures = choose(face(16, 16, true), 16, 16, small, 4, 4, false);
        assertNotNull(pictures);
        assertEquals(2, pictures.size());
        assertEquals(NORTH, pictures.get(1).side());
        assertEquals(16, pictures.get(1).width());
        // The 4x4 south face has a design: it is drawn too, on the HD cube.
        assertEquals(SOUTH, pictures.get(0).side());
        // A plain face on an HD cube just shows the block.
        assertEquals(1, choose(face(16, 16, true), 16, 16, face(4, 4, false), 4, 4, false).size());
        // Detail no bigger than a head's face does not make a cube HD on its own.
        assertNull(choose(small, 4, 4, face(8, 8, false), 8, 8, false));
    }

    @Test
    void forcedFacesAreAllDrawnAndLargeOnesShrinkToFit() {
        List<HdFaces.Picture> pictures = choose(face(200, 100, false), 200, 100, face(2, 2, false), 2, 2, true);
        assertNotNull(pictures);
        assertEquals(2, pictures.size());
        HdFaces.Picture big = pictures.get(1);
        assertEquals(67, big.width());
        assertEquals(34, big.height());
    }

    @Test
    void shadeIsBakedAndClearTexelsStayClear() {
        int[] grid = {0xFFC86432, 0x00FFFFFF};
        HdFaces.Picture east = HdFaces.bake(EAST, grid, 2, 1);
        assertNotNull(east);
        assertEquals(0xFF783C1E, east.argb()[0]);
        assertEquals(0, east.argb()[1]);
        HdFaces.Picture up = HdFaces.bake(HdFaces.UP, grid, 2, 1);
        assertEquals(0xFFC86432, up.argb()[0]);
        assertEquals(0xFF643219, HdFaces.bake(HdFaces.DOWN, grid, 2, 1).argb()[0]);
        assertEquals(0xFFA05028, HdFaces.bake(NORTH, grid, 2, 1).argb()[0]);
        assertNull(HdFaces.bake(NORTH, new int[]{0x10FFFFFF}, 1, 1));
    }

    /** Where a point of a display's own space lands: translation + rotation(scale * point). */
    private static double[] world(DisplayKeyframe pose, double x, double y, double z) {
        Rotation q = pose.rotation();
        double[] turned = Poser.rotate(q.x(), q.y(), q.z(), q.w(), x * pose.scaleX(), y * pose.scaleY(),
                z * pose.scaleZ());
        return new double[]{pose.x() + turned[0], pose.y() + turned[1], pose.z() + turned[2]};
    }

    private static void near(double[] expected, double[] actual) {
        for (int axis = 0; axis < 3; axis++) {
            assertEquals(expected[axis], actual[axis], EPSILON, "axis " + axis);
        }
    }

    private static HdFaces.Picture picture(int side, int w, int h) {
        return new HdFaces.Picture(side, w, h, new int[w * h], net.kyori.adventure.text.Component.empty());
    }

    @Test
    void aNorthFaceIsLaidOnItsCube() {
        DisplayKeyframe cube = new DisplayKeyframe(0, 0f, 0f, 0f, Rotation.NONE, 1f, 1f, 1f);
        HdFaces.Picture north = picture(NORTH, 16, 16);
        DisplayKeyframe pose = HdFaces.place(cube, north, 0, 0.01);
        // Worked by hand: half a turn about Y, 1 / (0.225 * 16) across and 1 / (0.25 * 16) down.
        assertEquals(0, pose.rotation().x(), EPSILON);
        assertEquals(1, Math.abs(pose.rotation().y()), EPSILON);
        assertEquals(0.277778, pose.scaleX(), EPSILON);
        assertEquals(0.25, pose.scaleY(), EPSILON);
        near(new double[]{0.006944, -0.5, -0.51}, new double[]{pose.x(), pose.y(), pose.z()});
        // The copies' glyph grid spans the face: its top left is the face's north-east top corner seen from
        // outside, its bottom right the north-west bottom one.
        near(new double[]{0.5, 0.5, -0.51}, world(pose, 0.025 * (1 - 4.5 * 16), 0.25 * 16, 0));
        near(new double[]{-0.5, -0.5, -0.51}, world(pose, 0.025 * (1 + 4.5 * 16), 0, 0));
        // The copy nudged one font pixel right starts a ninth of a texel further across.
        DisplayKeyframe nudged = HdFaces.place(cube, north, 1, 0.01);
        assertEquals(pose.x() - 1.0 / (9 * 16), nudged.x(), EPSILON);
        DisplayKeyframe lowered = HdFaces.place(cube, north, 2, 0.01);
        assertEquals(pose.y() - 2.0 / (10 * 16), lowered.y(), EPSILON);
    }

    @Test
    void aFaceTurnsWithItsCube() {
        // A cube 0.5 x 0.25 x 0.75 at (1, 2, 3), turned 90 degrees about Y.
        float half = (float) Math.sin(Math.PI / 4);
        DisplayKeyframe cube = new DisplayKeyframe(0, 1f, 2f, 3f, new Rotation(0f, half, 0f, half), 0.5f, 0.25f, 0.75f);
        DisplayKeyframe pose = HdFaces.place(cube, picture(NORTH, 8, 4), 0, 0.01);
        // Its north face looks west once turned: centre at x = 1 - 0.375 - 0.01.
        near(new double[]{0.615, 2, 3}, world(pose, 0.025, 0.25 * 4 / 2, 0));
        // Across the face (local -X) runs +Z in the world, down runs -Y.
        near(new double[]{0.615, 2.125, 2.75}, world(pose, 0.025 * (1 - 4.5 * 8), 0.25 * 4, 0));
        near(new double[]{0.615, 1.875, 3.25}, world(pose, 0.025 * (1 + 4.5 * 8), 0, 0));
    }

    private static String texture(BufferedImage image) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(image, "png", bytes);
        return "{\"name\":\"t.png\",\"id\":\"0\",\"uv_width\":16,\"uv_height\":16,\"source\":\"data:image/png;base64,"
                + Base64.getEncoder().encodeToString(bytes.toByteArray()) + "\"}";
    }

    /** A 16 texel face with eyes on its north side, in a 32 texel texture mapped onto 16 UV units. */
    private static String cube(String name) throws IOException {
        BufferedImage image = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
        for (int x = 0; x < 32; x++) {
            for (int y = 0; y < 32; y++) {
                image.setRGB(x, y, x < 16 && y == 5 && (x == 4 || x == 11) ? EYE : FUR);
            }
        }
        String faces = "\"north\":{\"uv\":[0,0,8,8],\"texture\":0},\"south\":{\"uv\":[8,8,16,16],\"texture\":0}";
        return """
                {"meta":{"format_version":"4.10","model_format":"free","box_uv":false},
                 "resolution":{"width":16,"height":16},
                 "elements":[{"name":"%s","from":[-4,0,-4],"to":[4,8,4],"origin":[0,0,0],"uuid":"c","faces":{%s}}],
                 "outliner":[{"name":"head","origin":[0,0,0],"uuid":"g","children":["c"]}],
                 "textures":[%s]}
                """.formatted(name, faces, texture(image));
    }

    private static Look look(String name) throws IOException {
        BbModelReader.Read read = BbModelReader.read(cube(name), "hd.bbmodel", true, problem -> { });
        assertNotNull(read);
        return read.rig().parts().get(0).look();
    }

    @Test
    void markersForceOrForbidHd() throws IOException {
        Look plain = look("skull");
        assertNotNull(plain.hd());
        assertEquals(1, plain.hd().size());
        assertEquals(NORTH, plain.hd().get(0).side());
        assertNull(look("skull@flat").hd());
        Look forced = look("skull@hd");
        assertEquals(2, forced.hd().size());
        // Worn: its dominant block with HD faces on, today's look with them off.
        assertEquals(Look.Kind.BLOCK, HdFaces.look(plain, ModelOptions.DEFAULT).kind());
        assertSame(plain, HdFaces.look(plain, ModelOptions.DEFAULT.withHdFaces(false)));
    }

    @Test
    void theEmberFoxHasHdEyes() throws IOException {
        Path file = Path.of("/root/Java/Exylia/ExyliaPets/models/ember_fox.bbmodel");
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.exists(file), "ExyliaPets is not checked out here");
        BbModelReader.Read read = BbModelReader.read(Files.readString(file), "ember_fox.bbmodel", true, p -> { });
        assertNotNull(read);
        int hdCubes = 0;
        int faces = 0;
        for (Rig.Part part : read.rig().parts()) {
            List<HdFaces.Picture> hd = part.look().hd();
            if (part.name().equals("skull")) {
                assertNotNull(hd, "the skull's face has eyes");
                assertTrue(hd.stream().anyMatch(face -> face.side() == NORTH && face.width() == 14));
            }
            if (hd != null) {
                hdCubes++;
                faces += hd.size();
            }
        }
        // Fur is flat: only the skull is HD, its sides coming along for their two-tone cheeks.
        assertEquals(1, hdCubes);
        assertTrue(faces <= 5, "HD faces: " + faces);
    }
}
