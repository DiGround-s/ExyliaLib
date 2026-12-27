package net.exylia.lib.ui.internal;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * That the catalogue shipped before a visual direction is chosen changes nothing: a menu of each of six plugins as it
 * is in their repositories ({@code before.yml}), and as the converter leaves it ({@code after.yml}).
 *
 * <p>Tied to today's values on purpose. The change that gives the components their new look deletes this test and its
 * files; {@link MenuComponentsTest} is the one about the mechanism.
 */
class ComponentsTodayTest {

    @Test
    @DisplayName("a converted menu says what the original said, in its own language")
    void unchanged() throws Exception {
        Path root = Path.of(ComponentsTodayTest.class.getResource("/components").toURI());
        List<Path> converted;
        try (Stream<Path> walk = Files.walk(root)) {
            converted = walk.filter(file -> file.endsWith("after.yml")).sorted().toList();
        }
        assertEquals(19, converted.size());
        for (Path file : converted) {
            String language = file.getParent().getFileName().toString();
            YamlConfiguration after = YamlConfiguration.loadConfiguration(file.toFile());
            YamlConfiguration before = YamlConfiguration.loadConfiguration(file.resolveSibling("before.yml").toFile());
            MenuComponents components = MenuComponents.of((where, problem) -> fail(file + " " + where + ": " + problem),
                    packaged("menu-components.yml"), packaged("lang/en/menu-components.yml"), packaged("lang/" + language + "/menu-components.yml"));
            Map<String, Object> now = MenuComponents.plain(components.expand(after, (where, problem) -> fail(file + " " + where + ": " + problem)));
            Map<String, Object> was = MenuComponents.plain(before);
            assertEquals(comparable(was), comparable(now), file.toString());
        }
    }

    /** Without what the converter means to change: the file's version, the back button's role, and the arrow action the loader binds on its own. */
    private static Map<String, Object> comparable(Map<String, Object> menu) {
        menu.remove("menu-version");
        if (menu.get("items") instanceof Map<?, ?> items) {
            items.values().forEach(item -> { if (item instanceof Map<?, ?> block) block.remove("role"); });
        }
        if (menu.get("pagination") instanceof Map<?, ?> list && list.get("navigation") instanceof Map<?, ?> navigation) {
            for (String way : List.of("previous", "next")) {
                if (navigation.get(way) instanceof Map<?, ?> arrow && List.of(way + "_page").equals(arrow.get("actions"))) arrow.remove("actions");
            }
        }
        return menu;
    }

    private static YamlConfiguration packaged(String name) throws Exception {
        try (InputStream in = MenuComponents.class.getClassLoader().getResourceAsStream(name)) {
            return YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
    }
}
