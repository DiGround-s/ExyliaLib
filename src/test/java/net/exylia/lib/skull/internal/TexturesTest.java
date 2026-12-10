package net.exylia.lib.skull.internal;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;

import static org.junit.jupiter.api.Assertions.*;

class TexturesTest {

    @Test
    void onlyMojangTextureHashesAreDownloaded() {
        assertTrue(Textures.downloadable("http://textures.minecraft.net/texture/9e8f1d2c"));
        assertTrue(Textures.downloadable("https://textures.minecraft.net/texture/ABCdef0123"));
        assertFalse(Textures.downloadable(null));
        assertFalse(Textures.downloadable("https://evil.example/texture/abc"));
        assertFalse(Textures.downloadable("https://textures.minecraft.net.evil.example/texture/abc"));
        assertFalse(Textures.downloadable("https://textures.minecraft.net/texture/abc/../../x"));
        assertFalse(Textures.downloadable("https://textures.minecraft.net@evil.example/texture/abc"));
        assertFalse(Textures.downloadable("http://localhost:8080/texture/abc"));
    }

    @Test
    void oversizedSkinBodiesAreRefused() throws Exception {
        byte[] huge = new byte[Textures.MAX_SKIN_BYTES + 1];
        assertNull(Textures.readSkin(new ByteArrayInputStream(huge)));
    }
}
