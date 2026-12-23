package net.exylia.lib.model.internal;

import net.exylia.lib.display.DisplayKeyframe;
import net.exylia.lib.display.DisplayModel;
import net.exylia.lib.display.Rotation;
import net.exylia.lib.display.internal.DisplayRuntime;
import net.exylia.lib.display.internal.DisplaySink;
import net.exylia.lib.model.ModelOptions;
import net.exylia.lib.screen.internal.Pictures;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;

/**
 * HD faces (since 1.728.0): a cube face with more detail than a head's eight
 * texels is drawn as a pixel picture on text displays laid flat on the face,
 * the same full-block glyphs Screens draws {@code Node.image} with
 * ({@link Pictures#build}). The cube under it is its dominant block.
 *
 * <p>The static half is pure and decided once as the file is read: which faces
 * are HD and their baked pictures. An instance is one live model's overlays:
 * their entity ids, spawned and posed with their cube, near viewers only.
 */
@ApiStatus.Internal
public final class HdFaces {

    /** Side indices, in the reader's head order. */
    static final int UP = 0;
    static final int DOWN = 1;
    /** Texels a head has to a face side: more than this is what HD is for. */
    static final int HEAD_TEXELS = 8;
    /** The most texels a picture has to a side; larger faces are box-filtered down. */
    static final int MAX_TEXELS = 96;
    /** How far a texel's colour (RGB distance) must stray from its cell's mean to count as detail. */
    static final double SHARP = 48;
    /** How many such texels make a face detailed: one stray texel is noise, two are a pupil. */
    static final int SHARP_TEXELS = 2;
    /** Minecraft's directional shade for each side's normal, baked into the picture: text is lit flat. */
    static final double[] SHADE = {1.0, 0.5, 0.6, 0.8, 0.6, 0.8};
    /** Copies of a picture: a glyph is 8 font pixels in a 9 by 10 cell, the nudged copies close the gaps. */
    static final int COPIES = 4;
    /** Blocks per font pixel of a text display at scale 1. */
    private static final double FONT = 0.025;

    /**
     * Each side's frame in the unit cube centred on 0, as Minecraft lays a face's UV: the corner where
     * the texture's top left lands, the way its rows run across (left to right seen from outside), the
     * way its columns run down, and the outward normal.
     */
    private static final double[][] FRAMES = {
            {-.5, .5, -.5, 1, 0, 0, 0, 0, 1, 0, 1, 0},     // up
            {-.5, -.5, .5, 1, 0, 0, 0, 0, -1, 0, -1, 0},   // down
            {-.5, .5, -.5, 0, 0, 1, 0, -1, 0, -1, 0, 0},   // west
            {-.5, .5, .5, 1, 0, 0, 0, -1, 0, 0, 0, 1},     // south
            {.5, .5, .5, 0, 0, -1, 0, -1, 0, 1, 0, 0},     // east
            {.5, .5, -.5, -1, 0, 0, 0, -1, 0, 0, 0, -1},   // north
    };
    /** Per side, the turn taking a text display's own axes (right, up, front) onto across, -down and normal. */
    private static final double[][] TURNS = new double[6][];

    static {
        for (int side = 0; side < 6; side++) {
            double[] f = FRAMES[side];
            TURNS[side] = quaternion(f[3], f[4], f[5], -f[6], -f[7], -f[8], f[9], f[10], f[11]);
        }
    }

    /** One face drawn as a picture. */
    public static final class Picture {

        private final int side;
        private final int width;
        private final int height;
        private final int[] argb;
        private volatile @Nullable Component text;

        /**
         * @param side   which, in the reader's head order (up, down, west, south, east, north)
         * @param width  texels across, as seen from outside
         * @param height texels down
         * @param argb   the texels, shade baked in, each fully opaque or fully clear
         */
        Picture(int side, int width, int height, int[] argb) {
            this.side = side;
            this.width = width;
            this.height = height;
            this.argb = argb;
        }

        public int side() {
            return side;
        }

        public int width() {
            return width;
        }

        public int height() {
            return height;
        }

        public int[] argb() {
            return argb;
        }

        /** The picture as glyph lines, built the first time it is drawn and shared by every wearer. */
        public Component text() {
            Component built = text;
            if (built == null) {
                text = built = Pictures.build(argb, width, height, 0);
            }
            return built;
        }
    }

    /** A face's colour at a point, each axis 0 to 1 as the face is seen from outside. */
    @FunctionalInterface
    interface Texels {
        int at(double across, double down);
    }

    // ------------------------------------------------------------------ which faces, read once

    /**
     * A cube's HD pictures, or {@code null} when it has no HD face and is drawn as it always was.
     *
     * @param sides  per side, its texels, {@code null} for a face without texture
     * @param across per side, its texels across
     * @param down   per side, its texels down
     * @param forced {@code @hd}: every textured face is a picture
     */
    static @Nullable List<Picture> choose(Texels[] sides, int[] across, int[] down, boolean forced) {
        int[][] grids = new int[6][];
        boolean any = false;
        for (int side = 0; side < 6; side++) {
            if (sides[side] == null || across[side] < 1 || down[side] < 1) {
                continue;
            }
            grids[side] = grid(sides[side], across[side], down[side]);
            any |= forced || hd(side, grids[side], across[side], down[side]);
        }
        if (!any) {
            return null;
        }
        List<Picture> pictures = new ArrayList<>();
        for (int side = 0; side < 6; side++) {
            int[] grid = grids[side];
            if (grid == null) {
                continue;
            }
            // On an HD cube every face with a design is drawn, small ones too; a plain face is the block.
            boolean wanted = forced || side != DOWN && (hd(side, grid, across[side], down[side])
                    || sharp(grid, across[side], down[side], 1));
            if (wanted) {
                Picture picture = bake(side, grid, across[side], down[side]);
                if (picture != null) {
                    pictures.add(picture);
                }
            }
        }
        return pictures.isEmpty() ? null : List.copyOf(pictures);
    }

    /** Wider or taller than a head's face, and not what an eight by eight average of it would show. */
    static boolean hd(int side, int[] grid, int w, int h) {
        return side != DOWN && (w > HEAD_TEXELS || h > HEAD_TEXELS) && sharp(grid, w, h, HEAD_TEXELS);
    }

    static int[] grid(Texels texels, int w, int h) {
        int[] grid = new int[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                grid[y * w + x] = texels.at((x + 0.5) / w, (y + 0.5) / h);
            }
        }
        return grid;
    }

    /**
     * Whether at least {@link #SHARP_TEXELS} opaque texels stray more than {@link #SHARP} from the mean of
     * their cell, the face cut into {@code cells} by {@code cells} (fewer where it has fewer texels).
     */
    static boolean sharp(int[] grid, int w, int h, int cells) {
        int cw = Math.min(cells, w);
        int ch = Math.min(cells, h);
        long[] sums = new long[cw * ch * 4];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int argb = grid[y * w + x];
                if (argb >>> 24 < 128) continue;
                int cell = (y * ch / h * cw + x * cw / w) * 4;
                sums[cell] += argb >> 16 & 0xFF;
                sums[cell + 1] += argb >> 8 & 0xFF;
                sums[cell + 2] += argb & 0xFF;
                sums[cell + 3]++;
            }
        }
        int stray = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int argb = grid[y * w + x];
                if (argb >>> 24 < 128) continue;
                int cell = (y * ch / h * cw + x * cw / w) * 4;
                double n = sums[cell + 3];
                double dr = (argb >> 16 & 0xFF) - sums[cell] / n;
                double dg = (argb >> 8 & 0xFF) - sums[cell + 1] / n;
                double db = (argb & 0xFF) - sums[cell + 2] / n;
                if (dr * dr + dg * dg + db * db > SHARP * SHARP && ++stray >= SHARP_TEXELS) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * The picture a face is drawn as: box-filtered down to {@link #MAX_TEXELS} a side, each texel fully
     * opaque or fully clear, darkened by the side's shade. {@code null} when nothing of it is opaque.
     */
    static @Nullable Picture bake(int side, int[] grid, int w, int h) {
        int k = (Math.max(w, h) + MAX_TEXELS - 1) / MAX_TEXELS;
        int nw = (w + k - 1) / k;
        int nh = (h + k - 1) / k;
        int[] out = new int[nw * nh];
        double shade = SHADE[side];
        boolean any = false;
        for (int y = 0; y < nh; y++) {
            for (int x = 0; x < nw; x++) {
                long r = 0, g = 0, b = 0, opaque = 0, all = 0;
                for (int sy = y * k; sy < Math.min(h, y * k + k); sy++) {
                    for (int sx = x * k; sx < Math.min(w, x * k + k); sx++) {
                        int argb = grid[sy * w + sx];
                        all++;
                        if (argb >>> 24 < 128) continue;
                        opaque++;
                        r += argb >> 16 & 0xFF;
                        g += argb >> 8 & 0xFF;
                        b += argb & 0xFF;
                    }
                }
                if (opaque * 2 < all || opaque == 0) continue;
                any = true;
                out[y * nw + x] = 0xFF000000 | shaded(r / opaque, shade) << 16 | shaded(g / opaque, shade) << 8
                        | shaded(b / opaque, shade);
            }
        }
        if (!any) {
            return null;
        }
        // Noise a player cannot see costs a glyph run each: a texel this close to its run's colour joins it.
        for (int y = 0; y < nh; y++) {
            int run = out[y * nw];
            for (int x = 1; x < nw; x++) {
                int argb = out[y * nw + x];
                if (argb != 0 && run != 0 && distance(argb, run) <= BLEND) {
                    out[y * nw + x] = run;
                } else {
                    run = argb;
                }
            }
        }
        return new Picture(side, nw, nh, out);
    }

    /** How close (RGB distance) a texel must be to the run it follows to be drawn in its colour. */
    static final double BLEND = 12;

    private static double distance(int a, int b) {
        int dr = (a >> 16 & 0xFF) - (b >> 16 & 0xFF);
        int dg = (a >> 8 & 0xFF) - (b >> 8 & 0xFF);
        int db = (a & 0xFF) - (b & 0xFF);
        return Math.sqrt(dr * dr + dg * dg + db * db);
    }

    private static int shaded(long channel, double shade) {
        return (int) Math.clamp(Math.round(channel * shade), 0, 255);
    }

    // ------------------------------------------------------------------ where a face is drawn

    /**
     * One copy of a face's picture, posed on its cube: on the face plane, {@code push} blocks out along its
     * normal, turned to face out, and scaled so the copies' glyph grid covers the face edge to edge.
     *
     * @param cube the cube's own pose: centre, turn and size in blocks, as its block display is sent it
     */
    static DisplayKeyframe place(DisplayKeyframe cube, Picture face, int copy, double push) {
        double[] f = FRAMES[face.side()];
        double sx = cube.scaleX();
        double sy = cube.scaleY();
        double sz = cube.scaleZ();
        double wide = Math.abs(f[3] * sx + f[4] * sy + f[5] * sz);
        double tall = Math.abs(f[6] * sx + f[7] * sy + f[8] * sz);
        // The copies together span 9 font pixels a texel across and 10 down, starting one font pixel right of
        // the display's own left edge (a text display centres its lines and hangs them up from its origin).
        double scaleX = Math.max(wide, 1e-4) / (FONT * 9 * face.width());
        double scaleY = Math.max(tall, 1e-4) / (FONT * 10 * face.height());
        double scaleZ = Math.min(scaleX, scaleY);
        int dx = copy & 1;
        int dy = (copy >> 1) * 2;
        double cornerX = FONT * (1 - 4.5 * face.width() - dx) * scaleX;
        double cornerY = FONT * (10 * face.height() + dy) * scaleY;

        Rotation q = cube.rotation();
        double[] turn = new double[Poser.FIELDS];
        double[] t = TURNS[face.side()];
        Poser.multiply(q.x(), q.y(), q.z(), q.w(), t[0], t[1], t[2], t[3], turn);
        double[] corner = Poser.rotate(q.x(), q.y(), q.z(), q.w(), f[0] * sx + push * f[9], f[1] * sy + push * f[10],
                f[2] * sz + push * f[11]);
        double[] back = Poser.rotate(turn[Poser.QX], turn[Poser.QY], turn[Poser.QZ], turn[Poser.QW], cornerX, cornerY, 0);
        return new DisplayKeyframe(0, (float) (cube.x() + corner[0] - back[0]), (float) (cube.y() + corner[1] - back[1]),
                (float) (cube.z() + corner[2] - back[2]),
                new Rotation((float) turn[Poser.QX], (float) turn[Poser.QY], (float) turn[Poser.QZ], (float) turn[Poser.QW]),
                (float) scaleX, (float) scaleY, (float) scaleZ);
    }

    /** The rotation whose columns are the three given axes, as x, y, z, w. */
    private static double[] quaternion(double m00, double m10, double m20, double m01, double m11, double m21,
                                       double m02, double m12, double m22) {
        double trace = m00 + m11 + m22;
        double x, y, z, w;
        if (trace > 0) {
            double s = Math.sqrt(trace + 1) * 2;
            w = s / 4;
            x = (m21 - m12) / s;
            y = (m02 - m20) / s;
            z = (m10 - m01) / s;
        } else if (m00 > m11 && m00 > m22) {
            double s = Math.sqrt(1 + m00 - m11 - m22) * 2;
            w = (m21 - m12) / s;
            x = s / 4;
            y = (m01 + m10) / s;
            z = (m02 + m20) / s;
        } else if (m11 > m22) {
            double s = Math.sqrt(1 + m11 - m00 - m22) * 2;
            w = (m02 - m20) / s;
            x = (m01 + m10) / s;
            y = s / 4;
            z = (m12 + m21) / s;
        } else {
            double s = Math.sqrt(1 + m22 - m00 - m11) * 2;
            w = (m10 - m01) / s;
            x = (m02 + m20) / s;
            y = (m12 + m21) / s;
            z = s / 4;
        }
        return new double[]{x, y, z, w};
    }

    // ------------------------------------------------------------------ one live model's overlays

    /** What a cube is drawn as: its dominant block when it has HD faces and they are on. */
    static Look look(Look look, ModelOptions options) {
        return options.hdFaces() && look.hd() != null ? Look.block(look.material()) : look;
    }

    private final int[] partOf;
    private final Picture[] faces;
    private final int[][] ids;
    private final DisplayModel[] drawn;
    /** Per cube, its first face here and one past its last. */
    private final int[] from;
    private final int[] to;

    private HdFaces(List<Integer> partOf, List<Picture> faces, int parts) {
        this.partOf = partOf.stream().mapToInt(Integer::intValue).toArray();
        this.faces = faces.toArray(new Picture[0]);
        this.ids = new int[this.faces.length][COPIES];
        this.drawn = new DisplayModel[this.faces.length];
        this.from = new int[parts];
        this.to = new int[parts];
        for (int face = 0; face < this.faces.length; face++) {
            for (int copy = 0; copy < COPIES; copy++) {
                ids[face][copy] = DisplayRuntime.nextEntityId();
            }
            drawn[face] = model(this.faces[face]);
        }
        for (int face = this.faces.length - 1; face >= 0; face--) {
            from[this.partOf[face]] = face;
        }
        for (int face = 0; face < this.faces.length; face++) {
            to[this.partOf[face]] = face + 1;
        }
    }

    /**
     * The overlays of one live model: every drawn cube with HD faces, unless they are off, the cube is
     * hidden ({@code ids} 0) or a tweak draws its bone in another material.
     */
    static HdFaces of(Rig rig, ModelOptions options, int[] ids, DisplayModel[] tweaked) {
        List<Integer> partOf = new ArrayList<>();
        List<Picture> faces = new ArrayList<>();
        if (options.hdFaces()) {
            for (int part = 0; part < ids.length; part++) {
                List<Picture> hd = rig.parts().get(part).look().hd();
                if (hd == null || ids[part] == 0 || tweaked[part] != null) continue;
                for (Picture face : hd) {
                    partOf.add(part);
                    faces.add(face);
                }
            }
        }
        return new HdFaces(partOf, faces, ids.length);
    }

    static DisplayModel model(Picture face) {
        return DisplayModel.text(face.text()).billboard("fixed").background(0).textShadow(false)
                .seeThrough(false).lineWidth(4000);
    }

    /** Entities it puts on a near viewer's client. */
    int count() {
        return faces.length * COPIES;
    }

    void ids(List<Integer> into) {
        for (int[] copies : ids) {
            for (int id : copies) into.add(id);
        }
    }

    int[] ids() {
        List<Integer> all = new ArrayList<>(count());
        ids(all);
        return all.stream().mapToInt(Integer::intValue).toArray();
    }

    /** Spawns every overlay on its cube's pose; the text travels once, here. */
    void spawn(DisplaySink sink, List<Player> viewers, Location seat, IntFunction<DisplayKeyframe> cube, double push) {
        for (int face = 0; face < faces.length; face++) {
            DisplayKeyframe pose = cube.apply(partOf[face]);
            for (int copy = 0; copy < COPIES; copy++) {
                sink.spawn(viewers, ids[face][copy], drawn[face], seat, place(pose, faces[face], copy, push));
            }
        }
    }

    /** Poses one cube's overlays with it: transform only. */
    void pose(DisplaySink sink, List<Player> viewers, int part, DisplayKeyframe cube, int ticks, double push) {
        for (int face = from[part]; face < to[part]; face++) {
            for (int copy = 0; copy < COPIES; copy++) {
                sink.pose(viewers, ids[face][copy], drawn[face], place(cube, faces[face], copy, push), ticks);
            }
        }
    }

    /** Outlines every overlay in {@code rgb}, or takes the outline off with {@code -1}. */
    void restyle(DisplaySink sink, List<Player> viewers, int rgb) {
        for (int face = 0; face < faces.length; face++) {
            drawn[face] = drawn[face].glow(rgb);
            if (viewers.isEmpty()) continue;
            for (int copy = 0; copy < COPIES; copy++) {
                sink.restyle(viewers, ids[face][copy], drawn[face]);
            }
        }
    }
}
