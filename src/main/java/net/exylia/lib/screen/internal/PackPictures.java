package net.exylia.lib.screen.internal;

import net.exylia.lib.pack.PackGlyph;
import net.exylia.lib.pack.PackOutput;
import net.exylia.lib.pack.ResourcePacks;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/**
 * Screen and HUD pictures in the library's resource pack: every PNG in a markup's picture folder becomes one
 * character of the {@code exylia:ui} font, so a viewer with the pack is drawn a picture as one text display instead
 * of four displays of full-block runs.
 *
 * <p>Folders are only noted when markup is read; they are read when the pack is built, so a server with the pack off
 * reads nothing more. A picture is found again by its pixels, whatever node carries it: a tinted copy, a cut of a
 * background or a skin is another picture, and stays drawn the vanilla way.
 */
@ApiStatus.Internal
public final class PackPictures {

    /** The contributor's id in the library's pack. */
    public static final String CONTRIBUTOR = "exylialib:pictures";
    /** How far below a folder pictures are looked for. */
    private static final int DEPTH = 4;
    /** Glyphs at most this tall sit with their top at a text line's top; taller ones hang below it. */
    static final int ASCENT = 7;

    private static final Set<Path> FOLDERS = ConcurrentHashMap.newKeySet();
    /** Pictures in the last build, by key: what a lookup compares pixels with. */
    private static volatile Map<String, int[]> built = Map.of();
    private static volatile boolean registered;

    private PackPictures() {
    }

    /** Notes a folder pictures are read from. Cheap; the pack is built again only for a new folder. */
    public static void folder(@Nullable Path dir) {
        if (dir == null) return;
        if (!registered) {
            registered = true;
            ResourcePacks.contribute(CONTRIBUTOR, PackPictures::write);
        }
        if (FOLDERS.add(dir.toAbsolutePath().normalize())) ResourcePacks.rebuildSoon();
    }

    /** Font pixels a picture glyph is moved across to sit centred, as the pixel pictures are (measured in a client). */
    static final double NUDGE_X = -0.5;
    /** Font pixels a text display's one line rises above its origin (measured in a 1.21.4 client). */
    static final int LINE = 9;

    /**
     * Where a text display holding one picture glyph stands so the picture is centred on x, y: the display hangs its
     * one line up from its origin, the glyph's top sits {@code 7 - ascent} font pixels below the line's top, and the
     * line is centred across. Checked against the pixel pictures in a 1.21.4 client: the two land on the same pixels.
     *
     * @param fx   blocks per picture pixel across, {@code fy} down
     * @param high the picture's height in pixels
     */
    public static double[] origin(double x, double y, double fx, double fy, int high) {
        int top = ASCENT - Math.min(ASCENT, high);
        return new double[]{x + NUDGE_X * fx, y + high * fy / 2 + top * fy - LINE * fy};
    }

    /** A picture's key in the pack: its size and a hash of its pixels. */
    static String key(int[] argb, int w, int h) {
        return "pic/" + w + "x" + h + "-" + Integer.toHexString(Arrays.hashCode(argb));
    }

    /**
     * The pack character that draws these pixels for this viewer, or {@code null} when they would not see it (no
     * pack, or a picture the pack does not hold): then draw the pixels.
     */
    public static @Nullable PackGlyph glyph(@Nullable Player viewer, int[] argb, int w, int h) {
        if (viewer == null || ResourcePacks.mode() == ResourcePacks.Mode.OFF || argb.length != w * h
                || !net.exylia.lib.pack.internal.PackServer.pictures()) return null;
        String key = key(argb, w, h);
        int[] known = built.get(key);
        if (known == null || !Arrays.equals(known, argb)) return null;
        return ResourcePacks.glyph(viewer, key);
    }

    private static void write(PackOutput out) {
        Map<String, int[]> found = new java.util.TreeMap<>();
        if (!net.exylia.lib.pack.internal.PackServer.pictures()) {
            built = Map.of();
            return;
        }
        for (Path folder : List.copyOf(FOLDERS)) {
            if (!Files.isDirectory(folder)) continue;
            List<Path> files;
            try (Stream<Path> walk = Files.walk(folder, DEPTH)) {
                files = walk.filter(p -> p.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".png"))
                        .sorted().toList();
            } catch (IOException unreadable) {
                out.report(folder + ": " + unreadable.getMessage());
                continue;
            }
            for (Path file : files) {
                Pictures.Picture picture;
                try {
                    picture = Pictures.file(folder, folder.relativize(file).toString());
                } catch (IOException | RuntimeException skipped) {
                    // Too big or not a picture: <img> refuses it the same way, so nothing is lost.
                    continue;
                }
                String key = key(picture.argb(), picture.width(), picture.height());
                int[] same = found.get(key);
                if (same != null) {
                    if (!Arrays.equals(same, picture.argb())) out.report(file + ": same key as another picture, drawn without the pack");
                    continue;
                }
                found.put(key, picture.argb());
                out.glyph(key, png(picture), picture.height(), Math.min(ASCENT, picture.height()));
            }
        }
        built = Map.copyOf(found);
    }

    private static byte[] png(Pictures.Picture picture) {
        BufferedImage image = new BufferedImage(picture.width(), picture.height(), BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, picture.width(), picture.height(), picture.argb(), 0, picture.width());
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            ImageIO.write(image, "png", bytes);
            return bytes.toByteArray();
        } catch (IOException impossible) {
            throw new java.io.UncheckedIOException(impossible);
        }
    }
}
