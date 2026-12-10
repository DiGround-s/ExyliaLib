package net.exylia.lib.internal;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class UpdateDownloadsTest {

    private static final String LATEST = "https://github.com/DiGround-s/ExyliaLib/releases/latest/download/ExyliaLib.jar";

    @Test
    @DisplayName("redirects are followed only over https to GitHub's release hosts")
    void redirectsStayOnGitHub() throws IOException {
        assertEquals("https://github.com/DiGround-s/ExyliaLib/releases/download/v1.2.3/ExyliaLib.jar",
                UpdateDownloads.follow(LATEST, "/DiGround-s/ExyliaLib/releases/download/v1.2.3/ExyliaLib.jar"));
        assertDoesNotThrow(() -> UpdateDownloads.follow(LATEST,
                "https://release-assets.githubusercontent.com/github-production-release-asset/1/abc"));
        assertThrows(IOException.class, () -> UpdateDownloads.follow(LATEST, "https://evil.example/ExyliaLib.jar"));
        assertThrows(IOException.class, () -> UpdateDownloads.follow(LATEST,
                "http://github.com/DiGround-s/ExyliaLib/releases/download/v1.2.3/ExyliaLib.jar"));
        assertThrows(IOException.class, () -> UpdateDownloads.follow(LATEST,
                "https://github.com.evil.example/x.jar"));
    }

    @Test
    @DisplayName("a download that does not match the published SHA-256 is refused")
    void checksumIsVerified(@TempDir Path folder) throws IOException {
        Path jar = folder.resolve("a.jar");
        Files.write(jar, "abc".getBytes(StandardCharsets.UTF_8));
        String abc = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

        assertDoesNotThrow(() -> UpdateDownloads.verify(jar, abc));
        assertDoesNotThrow(() -> UpdateDownloads.verify(jar, abc.toUpperCase()));
        assertThrows(IOException.class, () -> UpdateDownloads.verify(jar, abc.replace('b', 'c')));
    }
}
