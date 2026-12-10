package net.exylia.lib.pack.internal;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.exylia.lib.pack.PackContributor;
import net.exylia.lib.pack.PackGlyph;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The pack is the same bytes for the same contributors, and pictures get characters by key. */
class PackServerTest {

    private static byte[] png(int w, int h, int argb) throws IOException {
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int x = 0; x < w; x++) for (int y = 0; y < h; y++) image.setRGB(x, y, argb);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    private static Map<String, PackContributor> contributors(byte[] badge, byte[] logo) {
        Map<String, PackContributor> all = new TreeMap<>();
        all.put("b:pictures", out -> {
            out.glyph("logo", logo, 32, 24);
            out.glyph("badge", badge, 16, 12);
        });
        all.put("a:items", out -> {
            out.put("assets/exylia/items/x.json", "{}".getBytes(StandardCharsets.UTF_8));
            out.asset("item/x", "f1");
        });
        return all;
    }

    @Test
    void sameContributorsSameBytes() throws IOException {
        byte[] badge = png(16, 16, 0xff8a51c4), logo = png(32, 32, 0x80ffffff);
        PackServer.Built one = PackServer.assemble(contributors(badge, logo));
        PackServer.Built two = PackServer.assemble(contributors(badge, logo));
        assertArrayEquals(one.zip(), two.zip());
        assertEquals(one.hash(), two.hash());
        assertEquals("f1", one.assets().get("item/x"));
        assertTrue(one.files().containsKey("pack.mcmeta"));
    }

    @Test
    void picturesTakeCharactersInKeyOrder() throws IOException {
        PackServer.Built built = PackServer.assemble(contributors(png(16, 16, 0xff000000), png(32, 32, 0xff000000)));
        PackGlyph badge = built.glyphs().get("badge"), logo = built.glyphs().get("logo");
        assertEquals("", badge.text());
        assertEquals("", logo.text());
        assertEquals(32, logo.width());
        assertEquals("exylia:ui", badge.font().asString());
        JsonObject font = JsonParser.parseString(new String(built.files().get("assets/exylia/font/ui.json"),
                StandardCharsets.UTF_8)).getAsJsonObject();
        JsonArray providers = font.getAsJsonArray("providers");
        assertEquals(3, providers.size());
        JsonObject first = providers.get(0).getAsJsonObject();
        assertEquals("bitmap", first.get("type").getAsString());
        assertEquals("exylia:font/ui/e000.png", first.get("file").getAsString());
        assertEquals(16, first.get("height").getAsInt());
        assertEquals(12, first.get("ascent").getAsInt());
        assertTrue(built.files().containsKey("assets/exylia/textures/font/ui/e001.png"));
    }

    @Test
    void aChangedPictureChangesTheHash() throws IOException {
        PackServer.Built one = PackServer.assemble(contributors(png(16, 16, 0xff000000), png(32, 32, 0xff000000)));
        PackServer.Built two = PackServer.assemble(contributors(png(16, 16, 0xff000001), png(32, 32, 0xff000000)));
        assertNotEquals(one.hash(), two.hash());
    }

    @Test
    void aBrokenContributorOrPictureIsReportedNotFatal() {
        Map<String, PackContributor> all = new TreeMap<>();
        all.put("broken", out -> {
            throw new IllegalStateException("boom");
        });
        all.put("pictures", out -> out.glyph("bad", new byte[]{1, 2, 3}, 8, 8));
        PackServer.Built built = PackServer.assemble(all);
        assertNull(built.glyphs().get("bad"));
        assertEquals(2, built.report().size());
        assertTrue(built.report().get(0).startsWith("broken: failed"));
    }

    @Test
    void shiftsAreBuiltFromPowersOfTwo() throws IOException {
        PackServer.Built built = PackServer.assemble(contributors(png(16, 16, 0xff000000), png(32, 32, 0xff000000)));
        assertEquals(20, built.spaces().size());
        String back = PackServer.shift(built.spaces(), -169);
        // 128 + 32 + 8 + 1
        assertEquals(4, back.length());
        assertEquals(built.spaces().get(-128) + built.spaces().get(-32) + built.spaces().get(-8)
                + built.spaces().get(-1), back);
        assertEquals("", PackServer.shift(built.spaces(), 0));
        assertEquals(5, PackServer.shift(built.spaces(), 1100).length());
        JsonObject font = JsonParser.parseString(new String(built.files().get("assets/exylia/font/ui.json"),
                StandardCharsets.UTF_8)).getAsJsonObject();
        JsonObject space = font.getAsJsonArray("providers").get(2).getAsJsonObject();
        assertEquals("space", space.get("type").getAsString());
        assertEquals(-512, space.getAsJsonObject("advances").get(built.spaces().get(-512)).getAsInt());
    }
}
