package net.exylia.lib.config;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CatalogueCheckTest {

    private static final Pattern TEXT = Pattern.compile("(^|\\.)(name|description)$");

    @Test
    void aFaithfulTranslationHasNoProblems() {
        assertEquals(List.of(), CatalogueCheck.problems(CatalogueCheckTest.class, "catalogue-check/good.yml", List.of("es"), TEXT, 34));
    }

    @Test
    void everyKindOfDriftIsNamed() {
        List<String> problems = CatalogueCheck.problems(CatalogueCheckTest.class, "catalogue-check/bad.yml", List.of("es"), TEXT, 34);
        assertTrue(problems.stream().anyMatch(p -> p.contains("a.name lost %count%")), problems.toString());
        assertTrue(problems.stream().anyMatch(p -> p.contains("a.name added {error}")), problems.toString());
        assertTrue(problems.stream().anyMatch(p -> p.contains("b.name is not translated")), problems.toString());
        assertTrue(problems.stream().anyMatch(p -> p.contains("c is not in the base")), problems.toString());
        assertTrue(problems.stream().anyMatch(p -> p.contains("a.description is too wide")), problems.toString());
    }

    @Test
    void aMissingLanguageIsAProblem() {
        assertEquals(List.of("fr/catalogue-check/good.yml is not packaged"),
                CatalogueCheck.problems(CatalogueCheckTest.class, "catalogue-check/good.yml", List.of("fr"), TEXT, 34));
    }

    @Test
    void aLanguageFileOfWordsIsTextOnly() {
        assertEquals(List.of(), CatalogueCheck.textOnly(CatalogueCheckTest.class, "catalogue-text", List.of("es"), "labels"));
        assertEquals(List.of(), CatalogueCheck.textOnly(CatalogueCheckTest.class, "catalogue-text/hub.yml", List.of("es"), "labels"));
    }

    @Test
    void anUndeclaredKeyIsStructure() {
        assertEquals(List.of("es/catalogue-text/hub.yml items.info.labels.shown is not text, it belongs in lang/en only"),
                CatalogueCheck.textOnly(CatalogueCheckTest.class, "catalogue-text", List.of("es")));
    }

    @Test
    void structureBrokenFilesAndMissingLanguagesAreNamed() {
        List<String> problems = CatalogueCheck.textOnly(CatalogueCheckTest.class, "catalogue-text", List.of("fr", "de"));
        assertEquals(5, problems.size(), problems.toString());
        assertTrue(problems.get(0).startsWith("fr/catalogue-text/broken.yml cannot be read: "), problems.toString());
        assertEquals(List.of("fr/catalogue-text/sub/hub.yml menu-version is not text, it belongs in lang/en only",
                "fr/catalogue-text/sub/hub.yml items.info.slot is not text, it belongs in lang/en only",
                "fr/catalogue-text/sub/hub.yml items.info.actions is not text, it belongs in lang/en only",
                "de/catalogue-text is not packaged"), problems.subList(1, 5));
    }

    @Test
    void onlyThePluginsOwnJarIsRead(@TempDir Path folder) throws Exception {
        URL plugin = jar(folder.resolve("plugin.jar"), "hub.yml", "title: 'Menu'\nsize: 27\n");
        URL library = jar(folder.resolve("library.jar"), "config.yml", "slot: 1\n");
        try (URLClassLoader loader = new URLClassLoader(new URL[]{plugin, library}, null) {
            @Override
            protected Class<?> findClass(String name) throws ClassNotFoundException {
                return name.equals(CatalogueCheckTest.class.getName()) ? super.findClass(name)
                        : CatalogueCheckTest.class.getClassLoader().loadClass(name);
            }
        }) {
            assertEquals(List.of("pl/menus/hub.yml size is not text, it belongs in lang/en only"),
                    CatalogueCheck.textOnly(loader.loadClass(CatalogueCheckTest.class.getName()), "menus", List.of("pl")));
        }
    }

    /** A jar with this class and one Polish menu. */
    private static URL jar(Path jar, String menu, String yaml) throws Exception {
        String anchor = CatalogueCheckTest.class.getName().replace('.', '/') + ".class";
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar));
             var code = CatalogueCheckTest.class.getClassLoader().getResourceAsStream(anchor)) {
            for (String directory : List.of("lang/", "lang/pl/", "lang/pl/menus/")) out.putNextEntry(new ZipEntry(directory));
            out.putNextEntry(new ZipEntry("lang/pl/menus/" + menu));
            out.write(yaml.getBytes(StandardCharsets.UTF_8));
            out.putNextEntry(new ZipEntry(anchor));
            out.write(code.readAllBytes());
        }
        return jar.toUri().toURL();
    }

    @Test
    void installedIsWhatTheServerReads() {
        YamlConfiguration spanish = CatalogueCheck.installed(CatalogueCheckTest.class, "catalogue-text/hub.yml", "es");
        assertEquals("Centro", spanish.getString("title"));
        assertEquals(27, spanish.getInt("size"));
        assertEquals(22, spanish.getInt("items.back.slot"));
        assertEquals("Minas", spanish.getString("items.back.to"));
        assertEquals(List.of("Primera"), spanish.getStringList("items.info.lore"));
        assertEquals("Hub", CatalogueCheck.installed(CatalogueCheckTest.class, "catalogue-text/hub.yml", "pl").getString("title"));
    }
}
