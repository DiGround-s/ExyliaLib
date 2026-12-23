package net.exylia.lib.model.internal;

import net.exylia.lib.model.Model;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A reload reads the files that changed and keeps the rest as they were. */
class ModelFolderTest {

    private static final String CUBE = """
            {"meta":{"format_version":"4.5","model_format":"free"},"resolution":{"width":16,"height":16},
             "elements":[{"name":"%s","type":"cube","uuid":"a","from":[0,0,0],"to":[4,4,4],"faces":{}}],
             "outliner":["a"],"textures":[]}""";

    @Test
    void readsOnlyWhatChanged(@TempDir Path folder) throws IOException {
        Files.writeString(folder.resolve("fox.bbmodel"), CUBE.formatted("one"));
        Files.writeString(folder.resolve("owl.bbmodel"), CUBE.formatted("one"));
        List<String> said = new ArrayList<>();
        ModelFolder models = new ModelFolder(folder.toFile(), said::add);
        assertEquals(2, models.refresh(true));
        Model fox = models.model("fox");
        Model owl = models.model("owl");

        Files.writeString(folder.resolve("owl.bbmodel"), CUBE.formatted("longer"));
        assertEquals(2, models.refresh(true));
        assertSame(fox, models.model("fox"));
        assertNotSame(owl, models.model("owl"));

        Files.writeString(folder.resolve("fox.animation.json"), "{\"animations\":{}}");
        models.refresh(true);
        assertNotSame(fox, models.model("fox"), "its animation file is part of it");

        Files.delete(folder.resolve("owl.bbmodel"));
        assertEquals(1, models.refresh(true));
        assertNull(models.model("owl"));
    }

    @Test
    void aBrokenFileIsSaidEveryTimeAndReadAgain(@TempDir Path folder) throws IOException {
        Files.writeString(folder.resolve("fox.bbmodel"), "{ half");
        List<String> said = new ArrayList<>();
        ModelFolder models = new ModelFolder(folder.toFile(), said::add);
        assertEquals(0, models.refresh(true));
        int first = said.size();
        models.refresh(true);
        assertTrue(first > 0);
        assertEquals(2 * first, said.size());
    }
}
