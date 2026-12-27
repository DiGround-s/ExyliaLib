package net.exylia.lib.config;

import net.exylia.lib.FakeServer;
import net.exylia.lib.config.internal.DefaultUpdates;
import net.exylia.lib.debug.DebugCapture;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Packaged files are written into this class's build output directory, which
 * persists across runs, so every test packages under a name of its own.
 */
class LanguagesTest {

    @TempDir
    Path folder;

    private Plugin plugin;
    private Path packagedRoot;

    record Settings(String language, int size) {
        Settings() {
            this(Languages.DEFAULT, 3);
        }
    }

    record Messages(String greeting, String farewell) {
        Messages() {
            this("Hello", "Bye");
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        FakeServer.install();
        FakeServer.reset();
        Configs.releaseAll();
        DefaultUpdates.releaseAll();
        plugin = FakeServer.newPlugin("Languages", folder.toFile());
        packagedRoot = Path.of(LanguagesTest.class.getProtectionDomain().getCodeSource().getLocation().toURI());
    }

    @AfterEach
    void tearDown() {
        DebugCapture.stop();
        Configs.releaseAll();
        DefaultUpdates.releaseAll();
        FakeServer.reset();
    }

    private void pack(String path, String text) throws Exception {
        Path file = packagedRoot.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    private void onDisk(String path, String text) throws Exception {
        Path file = folder.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
        // Languages caches config.yml by size and time; "language: es" and "language: en" share a size, and two
        // writes in one tick of a coarse clock (CI) would read as the same file.
        file.toFile().setLastModified(writes += 1000);
    }

    private static long writes = System.currentTimeMillis();

    private String read(String path) throws Exception {
        return Files.readString(folder.resolve(path));
    }

    private ConfigFile<Settings> config() {
        return Configs.define(plugin, "config", Settings.class)
                .version(2).migration(1, Languages.ADOPT_EXISTING).load();
    }

    @Test
    void aFreshInstallIsEnglish() {
        assertEquals(Languages.DEFAULT, config().get().language());
        assertEquals(Languages.ENGLISH, Languages.code(plugin), "no library language set means English");
        assertEquals("lang/en/menus/main.yml", Languages.path(plugin, "menus/main.yml"));
    }

    @Test
    void aServerThatRanThePluginBeforeKeepsItsFiles() throws Exception {
        onDisk("config.yml", "size: 5\n");
        onDisk("lang-adopt/main.yml", "title: mine");
        onDisk(".defaults/files/lang-adopt/main.yml", "title: shipped");

        assertEquals(Languages.CUSTOM, config().get().language());
        assertEquals(5, config().get().size());
        assertTrue(Languages.file(plugin, "lang-adopt/main.yml").isFile());

        assertEquals("title: mine", read("lang/custom/lang-adopt/main.yml"));
        assertEquals("title: shipped", read(".defaults/files/lang/custom/lang-adopt/main.yml"));
        assertFalse(Files.exists(folder.resolve("lang-adopt")), "the emptied folder is removed");
    }

    @Test
    void anAdoptedFileNeverOverwritesACustomTranslation() throws Exception {
        onDisk("lang-kept/main.yml", "title: old place");
        onDisk("lang/custom/lang-kept/main.yml", "title: custom");

        Languages.path(plugin, "lang-kept/main.yml");

        assertEquals("title: custom", read("lang/custom/lang-kept/main.yml"));
        assertEquals("title: old place", read("lang-kept/main.yml"));
    }

    @Test
    void aDirectoryAdoptedPieceByPieceStillArrivesWhole() throws Exception {
        onDisk("lang-parts/admin/main.yml", "title: admin");
        onDisk("lang-parts/shop.yml", "title: mine");

        Languages.path(plugin, "lang-parts/admin");
        Languages.path(plugin, "lang-parts");

        assertEquals("title: admin", read("lang/custom/lang-parts/admin/main.yml"));
        assertEquals("title: mine", read("lang/custom/lang-parts/shop.yml"));
        assertFalse(Files.exists(folder.resolve("lang-parts")));
    }

    @Test
    void aTranslationIsLaidOverEnglish() throws Exception {
        pack("lang/en/lang-layers/main.yml", "title: Main\nfooter: Close\n");
        pack("lang/en/lang-layers/other.yml", "title: Other\n");
        pack("lang/es/lang-layers/main.yml", "title: Principal\n");
        onDisk("config.yml", "language: es\n");
        List<String> messages = DebugCapture.start();

        assertTrue(Languages.refresh(plugin, LanguagesTest.class, "lang-layers"), messages::toString);

        YamlConfiguration main = YamlConfiguration.loadConfiguration(
                folder.resolve("lang/es/lang-layers/main.yml").toFile());
        assertEquals("Principal", main.getString("title"));
        assertEquals("Close", main.getString("footer"), "an untranslated key arrives in English");
        assertEquals("title: Other\n", read("lang/es/lang-layers/other.yml"), "an untranslated file too");
    }

    @Test
    void aPartialTranslationKeepsTheEnglishOrderAndComments() throws Exception {
        pack("lang-order/main.yml", "# The item\nitem:\n  material: STONE\n  name: Stone\n"
                + "  lore:\n  - Plain\n# How it works\nfeatures:\n- type: ability\n");
        pack("lang/es/lang-order/main.yml", "item:\n  name: Piedra\n  lore:\n  - Simple\n");
        onDisk("config.yml", "language: es\n");

        assertTrue(Languages.refresh(plugin, LanguagesTest.class, "lang-order"));

        String text = read("lang/es/lang-order/main.yml");
        assertTrue(text.contains("# The item") && text.contains("# How it works"), text);
        assertTrue(text.indexOf("material") < text.indexOf("Piedra")
                && text.indexOf("Simple") < text.indexOf("features"), text);
        assertFalse(text.contains("Stone") || text.contains("Plain"), text);
    }

    @Test
    void englishFilesMayStillSitAtTheRootOfTheJar() throws Exception {
        pack("lang-root/main.yml", "title: Root\n");
        pack("lang/es/lang-root/main.yml", "title: Raiz\n");
        onDisk("config.yml", "language: custom\n");

        assertTrue(Languages.refresh(plugin, LanguagesTest.class, "lang-root"));

        assertEquals("title: Root\n", read("lang/custom/lang-root/main.yml"), "custom starts from English");
    }

    @Test
    void replacingDropsEditsInTheCurrentLanguage() throws Exception {
        pack("lang/en/lang-admin/main.yml", "title: Admin\n");
        pack("lang/es/lang-admin/main.yml", "title: Administrar\n");
        onDisk("config.yml", "language: es\n");
        onDisk("lang/es/lang-admin/main.yml", "title: edited\n");
        onDisk("lang/es/lang-admin/stale.yml", "title: gone\n");

        assertTrue(Languages.replace(plugin, LanguagesTest.class, "lang-admin"));

        assertEquals("title: Administrar\n", read("lang/es/lang-admin/main.yml"));
        assertFalse(Files.exists(folder.resolve("lang/es/lang-admin/stale.yml")));
    }

    @Test
    void translatedConfigsUsePackagedDefaultsAndFollowTheLanguage() throws Exception {
        pack("lang/es/lang-messages.yml", "greeting: Hola\n");
        onDisk("config.yml", "language: es\n");

        ConfigFile<Messages> messages = Configs.define(plugin, "lang-messages", Messages.class).translated().load();

        assertEquals("Hola", messages.get().greeting());
        assertEquals("Bye", messages.get().farewell(), "an untranslated key keeps the English default");
        assertTrue(Files.isRegularFile(folder.resolve("lang/es/lang-messages.yml")));

        onDisk("config.yml", "language: en\n");
        messages.reload();

        assertEquals("Hello", messages.get().greeting());
        assertTrue(Files.isRegularFile(folder.resolve("lang/en/lang-messages.yml")));
    }

    @Test
    void anOverlayLaysItsKeysOverTheBaseAndNeverWritesThemIntoIt() throws Exception {
        pack("lang/en/overlays/lang-towns/lang-ovl-messages.yml", "greeting: Hello, mayor\n");
        pack("lang/es/overlays/lang-towns/lang-ovl-messages.yml", "greeting: Hola, alcalde\n");
        pack("lang/en/overlays/lang-towns/menus/main.yml", "title: Your town\nlore:\n- Town line\n");
        onDisk("config.yml", "language: es\n");
        onDisk("lang/es/menus/main.yml", "title: Tu clan\nfooter: Cerrar\nlore:\n- Clan\n- Otra\n");
        try {
            assertTrue(Languages.overlay(plugin, LanguagesTest.class, "lang-towns", true));
            assertFalse(Languages.overlay(plugin, LanguagesTest.class, "lang-towns", true), "already on");
            assertEquals(List.of("lang-towns"), Languages.overlays(plugin));
            assertTrue(Files.isRegularFile(folder.resolve("lang/es/overlays/lang-towns/menus/main.yml")),
                    "an overlay only English packages still arrives, in English");

            ConfigFile<Messages> messages = Configs.define(plugin, "lang-ovl-messages", Messages.class)
                    .translated().load();
            assertEquals("Hola, alcalde", messages.get().greeting());
            assertEquals("Bye", messages.get().farewell(), "a key the overlay leaves out comes from the base");
            assertFalse(read("lang/es/lang-ovl-messages.yml").contains("alcalde"), "the base file stays the base");

            // The owner edits the base: what the overlay does not rewrite follows.
            onDisk("lang/es/lang-ovl-messages.yml", "greeting: Hola\nfarewell: Chao\n");
            messages.reload();
            assertEquals("Hola, alcalde", messages.get().greeting());
            assertEquals("Chao", messages.get().farewell());

            messages.update(values -> new Messages(values.greeting(), "Adios"));
            String written = read("lang/es/lang-ovl-messages.yml");
            assertTrue(written.contains("Adios") && !written.contains("alcalde"), written);

            YamlConfiguration menu = Languages.yaml(plugin, "menus/main.yml");
            assertEquals("Your town", menu.getString("title"));
            assertEquals("Cerrar", menu.getString("footer"));
            assertEquals(List.of("Town line"), menu.getStringList("lore"), "a list is one value");

            assertTrue(Languages.overlay(plugin, LanguagesTest.class, "lang-towns", false));
            messages.reload();
            assertEquals("Hola", messages.get().greeting());
            assertEquals("Tu clan", Languages.yaml(plugin, "menus/main.yml").getString("title"));
        } finally {
            Languages.overlay(plugin, LanguagesTest.class, "lang-towns", false);
        }
    }

    @Test
    void anOverlayIsInstalledAgainWhenTheLanguageChanges() throws Exception {
        pack("lang/en/overlays/lang-relang/words.yml", "a: town\n");
        pack("lang/fr/overlays/lang-relang/words.yml", "a: ville\n");
        onDisk("config.yml", "language: es\n");
        try {
            assertTrue(Languages.overlay(plugin, LanguagesTest.class, "lang-relang", true));
            onDisk("config.yml", "language: fr\n");
            assertTrue(Languages.overlay(plugin, LanguagesTest.class, "lang-relang", true), "new language");
            assertEquals("ville", Languages.yaml(plugin, "words.yml").getString("a"));
        } finally {
            Languages.overlay(plugin, LanguagesTest.class, "lang-relang", false);
        }
    }

    @Test
    void aPluginWithNoOverlayReadsItsFileAsItIs() throws Exception {
        onDisk("lang/en/menus/plain.yml", "title: Plain\n");
        assertTrue(Languages.overlays(plugin).isEmpty());
        assertTrue(Languages.overlayFiles(plugin, "menus/plain.yml").isEmpty());
        assertEquals("Plain", Languages.yaml(plugin, "menus/plain.yml").getString("title"));
    }

    @Test
    void anOldMessagesFileMovesWithItsEdits() throws Exception {
        onDisk("config.yml", "language: custom\n");
        onDisk("lang-old.yml", "greeting: Howdy\n");

        ConfigFile<Messages> messages = Configs.define(plugin, "lang-old", Messages.class).translated().load();

        assertEquals("Howdy", messages.get().greeting());
        assertFalse(Files.exists(folder.resolve("lang-old.yml")));
        assertTrue(read("lang/custom/lang-old.yml").contains("Howdy"));
    }

    record Source(int size) {
        Source() {
            this(3);
        }
    }

    private ConfigFile<Source> source() {
        return Configs.define(plugin, "lang-source", Source.class)
                .version(2)
                .migration(1, Configs.moveTo(plugin, "lang-target", java.util.Map.of("bar", "farewell")))
                .load();
    }

    @Test
    void movedTextReachesATargetReadBefore() throws Exception {
        onDisk("lang-source.yml", "size: 5\nbar: Later\n");
        ConfigFile<Messages> target = Configs.define(plugin, "lang-target", Messages.class).load();

        source();

        assertEquals("Later", target.get().farewell());
        assertFalse(read("lang-source.yml").contains("bar:"));
        assertTrue(read("lang-target.yml").contains("Later"));
    }

    @Test
    void movedTextReachesATargetReadAfter() throws Exception {
        onDisk("lang-source.yml", "size: 5\nbar: Later\n");
        onDisk("lang-target.yml", "greeting: Hi\n");

        source();
        ConfigFile<Messages> target = Configs.define(plugin, "lang-target", Messages.class).load();

        assertEquals("Later", target.get().farewell());
        assertEquals("Hi", target.get().greeting());
    }

    @Test
    void anUntouchedEnglishDefaultNeverCoversATranslation() throws Exception {
        pack("lang/es/lang-moved.yml", "farewell: Adios\n");
        onDisk("config.yml", "language: es\n");
        onDisk("lang-source.yml", "size: 5\nbar: Bye\n");

        Configs.define(plugin, "lang-source", Source.class)
                .version(2)
                .migration(1, Configs.moveTo(plugin, "lang-moved", java.util.Map.of("bar", "farewell")))
                .load();
        ConfigFile<Messages> target = Configs.define(plugin, "lang-moved", Messages.class).translated().load();

        assertEquals("Adios", target.get().farewell());
    }

    @Test
    void aPluginOnDefaultFollowsTheLibrary() throws Exception {
        Path library = folder.getParent().resolve("ExyliaLib");
        Files.createDirectories(library);
        Files.writeString(library.resolve("config.yml"), "language: pt\n");
        try {
            onDisk("config.yml", "language: default\n");
            assertEquals("pt", Languages.code(plugin));

            onDisk("config.yml", "language: es\n");
            assertEquals("es", Languages.code(plugin), "a plugin's own language wins");
        } finally {
            Files.delete(library.resolve("config.yml"));
            Files.delete(library);
        }
    }

    @Test
    void aCodeThatIsNotOneFallsBackToEnglish() throws Exception {
        onDisk("config.yml", "language: '../../etc'\n");

        assertEquals(Languages.ENGLISH, Languages.code(plugin));
    }

    @Test
    void aCatalogueAdoptedIntoALanguageKeepsItsEditsAndTakesTheRestTranslated() throws Exception {
        onDisk("config.yml", "language: es\n");
        pack("lang-adopted/edited.yml", "name: Miner\nmoney: 1\nicon: STONE\n");
        pack("lang-adopted/fresh.yml", "name: Hunter\nmoney: 2\n");
        pack("lang/es/lang-adopted/edited.yml", "name: Minero\n");
        pack("lang/es/lang-adopted/fresh.yml", "name: Cazador\n");
        onDisk("lang-adopted/edited.yml", "name: Miner\nmoney: 9\n");
        onDisk("lang-adopted/fresh.yml", "name: Hunter\nmoney: 2\n");
        onDisk("lang-adopted/own.yml", "name: Baker\n");

        Languages.adoptCatalogue(plugin, LanguagesTest.class, "lang-adopted");
        Languages.refresh(plugin, LanguagesTest.class, "lang-adopted");

        assertFalse(Files.exists(folder.resolve("lang-adopted")), "the old folder is gone");
        assertFalse(Files.exists(folder.resolve("lang/custom")), "nothing is parked in a language the server is not on");
        assertEquals("Baker", yaml("lang/es/lang-adopted/own.yml").getString("name"), "a job the plugin never shipped");
        assertEquals("Cazador", yaml("lang/es/lang-adopted/fresh.yml").getString("name"), "untouched, so translated");
        assertEquals(2, yaml("lang/es/lang-adopted/fresh.yml").getInt("money"));

        YamlConfiguration edited = yaml("lang/es/lang-adopted/edited.yml");
        assertEquals(9, edited.getInt("money"), "the owner's value stays");
        assertEquals("Miner", edited.getString("name"), "a changed default waits for the owner");
        assertFalse(edited.contains("icon"), "the jar's copy is what was reviewed, so a key it has counts as deleted");
        assertEquals(List.of("name"), DefaultUpdates.pending().stream().map(pending -> pending.change().dotted()).toList());
    }

    @Test
    void aSingleFileCatalogueIsAdoptedLikeAFolder() throws Exception {
        onDisk("config.yml", "language: es\n");
        pack("lang-single.yml", "effects:\n  a:\n    name: Ember\n    power: 1\n");
        pack("lang/es/lang-single.yml", "effects:\n  a:\n    name: Ascua\n");
        onDisk("lang-single.yml", "effects:\n  a:\n    name: Ember\n    power: 7\n");

        Languages.adoptCatalogue(plugin, LanguagesTest.class, "lang-single.yml");
        Languages.refresh(plugin, LanguagesTest.class, "lang-single.yml");

        assertFalse(Files.exists(folder.resolve("lang-single.yml")), "the old file is gone");
        assertEquals(7, yaml("lang/es/lang-single.yml").getInt("effects.a.power"), "the owner's value stays");
        assertEquals("Ember", yaml("lang/es/lang-single.yml").getString("effects.a.name"), "a changed default waits");
        assertEquals(List.of("effects.a.name"), DefaultUpdates.pending().stream().map(pending -> pending.change().dotted()).toList());
    }

    @Test
    void aSingleFileCatalogueNobodyEditedIsInstalledTranslated() throws Exception {
        onDisk("config.yml", "language: es\n");
        pack("lang-plain.yml", "name: Ember\n");
        pack("lang/es/lang-plain.yml", "name: Ascua\n");
        onDisk("lang-plain.yml", "name: Ember\n");

        Languages.adoptCatalogue(plugin, LanguagesTest.class, "lang-plain.yml");
        Languages.refresh(plugin, LanguagesTest.class, "lang-plain.yml");

        assertEquals("Ascua", yaml("lang/es/lang-plain.yml").getString("name"));
    }

    @Test
    void aCatalogueAdoptedTwiceNeverOverwritesTheLanguageFile() throws Exception {
        onDisk("config.yml", "language: es\n");
        pack("lang-twice/job.yml", "name: Miner\n");
        onDisk("lang/es/lang-twice/job.yml", "name: Mine\n");
        onDisk("lang-twice/job.yml", "name: Old\n");

        Languages.adoptCatalogue(plugin, LanguagesTest.class, "lang-twice");
        Languages.file(plugin, "lang-twice");

        assertEquals("name: Mine\n", read("lang/es/lang-twice/job.yml"));
        assertEquals("name: Old\n", read("lang/custom/lang-twice/job.yml"), "left over, kept where nothing is lost");
    }

    private YamlConfiguration yaml(String path) {
        return YamlConfiguration.loadConfiguration(folder.resolve(path).toFile());
    }

    record Button(String name, List<String> lore, int slot) {
        Button() {
            this("Item", List.of(), 0);
        }
    }

    record Hotbar(String title, boolean enabled, java.util.Map<String, Button> buttons) {
        Hotbar() {
            this("Hotbar", true, hotbarButtons());
        }

        static java.util.Map<String, Button> hotbarButtons() {
            java.util.Map<String, Button> buttons = new java.util.LinkedHashMap<>();
            buttons.put("selector", new Button("Selector", List.of("Pick a server"), 0));
            buttons.put("hider", new Button("Hide players", List.of(), 8));
            return buttons;
        }
    }

    private static final String HOTBAR_ES = "title: Barra\nbuttons:\n  selector:\n    name: Selector ES\n    lore:\n    - Elige un servidor\n";

    @Test
    void localizedDefaultsWriteANewFileInTheServersLanguageWhereItIs() throws Exception {
        pack("lang/es/lang-hotbar-fresh/config.yml", HOTBAR_ES);
        onDisk("config.yml", "language: es\n");

        ConfigFile<Hotbar> hotbar = Configs.define(plugin, "lang-hotbar-fresh/config", Hotbar.class)
                .localizedDefaults().load();

        assertTrue(Files.isRegularFile(folder.resolve("lang-hotbar-fresh/config.yml")), "the file stays in place");
        assertFalse(Files.exists(folder.resolve("lang/es/lang-hotbar-fresh/config.yml")));
        Button selector = hotbar.get().buttons().get("selector");
        assertEquals("Selector ES", selector.name());
        assertEquals(List.of("Elige un servidor"), selector.lore());
        assertEquals(0, selector.slot(), "a key the language leaves out keeps the record default");
        assertEquals(new Button("Hide players", List.of(), 8), hotbar.get().buttons().get("hider"),
                "a map entry the language leaves out is kept");
        assertEquals("Selector ES", yaml("lang-hotbar-fresh/config.yml").getString("buttons.selector.name"));
        assertTrue(net.exylia.lib.web.internal.ConfigMenu.displayDefault(hotbar, "title").endsWith("Barra"),
                "the config screens reset to the localized default");
    }

    @Test
    void localizedDefaultsNeverRewriteAnExistingFileAndWaitForReview() throws Exception {
        pack("lang/es/lang-hotbar-switch/config.yml", HOTBAR_ES);
        ConfigFile<Hotbar> hotbar = Configs.define(plugin, "lang-hotbar-switch/config", Hotbar.class)
                .localizedDefaults().load();
        assertEquals("Selector", hotbar.get().buttons().get("selector").name());
        hotbar.set("title", "My bar");

        onDisk("config.yml", "language: es\n");
        hotbar.reload();

        assertEquals("Selector", hotbar.get().buttons().get("selector").name(), "nothing changes on its own");
        assertEquals("My bar", hotbar.get().title());
        assertEquals(List.of("buttons.selector.name", "buttons.selector.lore"),
                DefaultUpdates.pending().stream().map(pending -> pending.change().dotted()).toList(),
                "the owner's title is theirs; the texts at their old default wait");

        DefaultUpdates.decide(pending -> true, true);

        assertEquals("Selector ES", hotbar.get().buttons().get("selector").name());
        assertEquals(List.of("Elige un servidor"), hotbar.get().buttons().get("selector").lore());
        assertEquals("Hide players", hotbar.get().buttons().get("hider").name());
        assertEquals("My bar", hotbar.get().title());
    }

    @Test
    void aBaseThatHoldsItselfIsReadAsEmptyAndSaid() throws Exception {
        onDisk("config.yml", "language: en\n");
        onDisk("lang/en/menus/own-loop.yml", "title: Shop\nitems: &a\n  back: *a\n");
        var said = DebugCapture.start();
        assertTrue(Languages.yaml(plugin, "menus/own-loop.yml").getKeys(false).isEmpty());
        assertTrue(said.toString().contains("a block holds itself"), said.toString());
    }

    @Test
    void anOverlayThatHoldsItselfLeavesTheBase() throws Exception {
        pack("lang/en/overlays/lang-loop/menus/looped.yml", "title: Town\n");
        onDisk("config.yml", "language: en\n");
        onDisk("lang/en/menus/looped.yml", "title: Shop\n");
        try {
            assertTrue(Languages.overlay(plugin, LanguagesTest.class, "lang-loop", true));
            onDisk("lang/en/overlays/lang-loop/menus/looped.yml", "title: Town\nitems: &a\n  - *a\n");
            assertEquals("Shop", Languages.yaml(plugin, "menus/looped.yml").getString("title"));
        } finally {
            Languages.overlay(plugin, LanguagesTest.class, "lang-loop", false);
        }
    }

}
