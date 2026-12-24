package net.exylia.lib.model;

import net.exylia.lib.model.internal.Rig;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Every model the library ships reads whole, is credited, and plays what the engine and an NPC ask of it. */
class ModelLibraryTest {

    private static final Path FOLDER = Path.of("src/main/resources/model-library");

    @Test
    void theIndexAndTheFilesAreTheSame() throws IOException {
        try (Stream<Path> files = Files.list(FOLDER)) {
            Set<String> projects = files.map(file -> file.getFileName().toString()).filter(name -> name.endsWith(".bbmodel"))
                    .map(name -> name.substring(0, name.length() - ".bbmodel".length())).collect(Collectors.toSet());
            assertEquals(projects, ModelLibrary.entries().stream().map(ModelLibrary.Entry::name).collect(Collectors.toSet()));
        }
        String credits = Files.readString(FOLDER.resolve("CREDITS.md"));
        for (ModelLibrary.Entry entry : ModelLibrary.entries()) {
            assertTrue(credits.contains(entry.name()) && credits.contains(entry.source()), entry.name());
            assertTrue(Set.of("Apache-2.0", "MIT", "CC0-1.0", "CC-BY-4.0").contains(entry.license()), entry.name());
        }
    }

    @Test
    void everyModelReadsWholeAndPlaysItsStates() {
        List<String> wrong = new ArrayList<>();
        for (ModelLibrary.Entry entry : ModelLibrary.entries()) {
            Model model = ModelLibrary.model(entry.name());
            assertNotNull(model, entry.name());
            model.problems().forEach(problem -> wrong.add(entry.name() + ": " + problem));
            if (model.parts() != entry.cubes()) wrong.add(entry.name() + ": " + model.parts() + " cubes, not " + entry.cubes());
            for (String state : needed(entry)) {
                if (model.animationFor(state, ModelOptions.DEFAULT) == null) wrong.add(entry.name() + ": no " + state);
            }
            int clear = 0;
            int pictures = 0;
            for (Rig.Part part : model.rig().parts()) {
                if (part.look().hd() != null) pictures += part.look().hd().size();
                if (part.look().material() == null && part.look().head() == null) clear++;
            }
            System.out.printf("%-24s %3d cubes %3d pictures %d clear  %.1f x %.1f%n", entry.name(), model.parts(),
                    pictures, clear, model.width(), model.height());
            // Each picture is four text displays for whoever stands near.
            if (pictures > 48) wrong.add(entry.name() + ": " + pictures + " pictures");
            if (model.height() < 0.3 || model.height() > 8) wrong.add(entry.name() + ": " + model.height() + " blocks tall");
        }
        assertTrue(wrong.isEmpty(), String.join("\n", wrong));
    }

    private static List<String> needed(ModelLibrary.Entry entry) {
        List<String> states = new ArrayList<>(List.of("notice", "click"));
        if (entry.kind() != ModelLibrary.Kind.PROP) states.add("idle");
        if (entry.kind() == ModelLibrary.Kind.BOSS || entry.kind() == ModelLibrary.Kind.MONSTER) {
            states.addAll(List.of("attack", "death"));
        }
        return states;
    }

    @Test
    void anUnknownNameIsNoModel() {
        assertNull(ModelLibrary.model("no_such_thing"));
        assertNotNull(ModelLibrary.entry(" Soulbound_Knight "));
    }

    /** GeckoLib and modded projects write a UV size per texture that Blockbench itself ignores. */
    @Test
    void aUvSizeTheFormatIgnoresIsIgnored() throws IOException {
        String project = Files.readString(FOLDER.resolve("clerk.bbmodel"));
        String gecko = project.replace("\"model_format\":\"free\"", "\"model_format\":\"geckolib_model\"")
                .replaceAll("\"uv_width\":\\d+,\"uv_height\":\\d+", "\"uv_width\":16,\"uv_height\":16");
        List<Rig.Part> meant = Models.read(project, "clerk", problem -> { }).rig().parts();
        List<Rig.Part> read = Models.read(gecko, "clerk", problem -> { }).rig().parts();
        for (int i = 0; i < meant.size(); i++) {
            assertEquals(meant.get(i).look().material(), read.get(i).look().material(), meant.get(i).name());
        }
    }
}
