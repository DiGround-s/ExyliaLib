package net.exylia.lib.ui;

import net.exylia.lib.FakeServer;
import net.exylia.lib.action.Actions;
import net.exylia.lib.config.Languages;
import net.exylia.lib.debug.DebugCapture;
import net.exylia.lib.reload.Reloads;
import net.exylia.lib.ui.LoadReport.State;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** One broken menu file costs only itself, at start and on reload. */
class MenuSetTest {

    private static final String MENU = """
            title: %s
            size: 27
            items:
              info:
                slot: 4
                material: BOOK
              back:
                slot: 22
                material: ARROW
                actions:
                  - back
            """;

    @TempDir
    Path folder;

    private final Map<String, String> shipped = new LinkedHashMap<>();
    private final List<URLClassLoader> open = new ArrayList<>();
    private List<String> console;
    private Plugin plugin;
    private PluginMenus menus;
    private int jars;
    private java.nio.charset.Charset encoding = java.nio.charset.StandardCharsets.UTF_8;

    static final class Anchor {
    }

    @BeforeEach
    void setUp() throws IOException {
        FakeServer.install();
        FakeServer.reset();
        Files.createDirectories(data());
        Files.writeString(data().resolve("config.yml"), "language: en\n");
        plugin = FakeServer.newPlugin("Sets", data().toFile());
        Languages.use(plugin, "en");
        menus = Menus.of(plugin, "sets");
        for (String id : List.of("admin/hub", "user/a", "user/b", "user/c")) {
            shipped.put("lang/en/menus/" + id + ".yml", MENU.formatted(id));
        }
        shipped.put("lang/es/menus/user/b.yml", "title: b en español\n");
        console = DebugCapture.start();
    }

    @AfterEach
    void tearDown() throws IOException {
        DebugCapture.stop();
        Reloads.releaseAll();
        Menus.releaseAll();
        Actions.releaseAll();
        FakeServer.reset();
        for (URLClassLoader loader : open) loader.close();
    }

    private Path data() {
        return folder.resolve("data");
    }

    private Path file(String id) {
        return data().resolve("lang/en/menus/" + id + ".yml");
    }

    private Class<?> jar() throws Exception {
        Path jar = folder.resolve("plugin" + jars++ + ".jar");
        String entry = Anchor.class.getName().replace('.', '/') + ".class";
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new JarEntry(entry));
            try (var in = Anchor.class.getResourceAsStream("/" + entry)) {
                in.transferTo(out);
            }
            for (Map.Entry<String, String> file : shipped.entrySet()) {
                out.putNextEntry(new JarEntry(file.getKey()));
                out.write(file.getValue().getBytes(encoding));
            }
        }
        URLClassLoader loader = new URLClassLoader(new URL[]{jar.toUri().toURL()}, null);
        open.add(loader);
        return loader.loadClass(Anchor.class.getName());
    }

    private MenuSet set() throws Exception {
        return menus.files(jar()).root("menus").owned("menus/admin").editable("menus/user");
    }

    private String title(String id) {
        return menus.definition(id).map(UiDefinition::title).orElse(null);
    }

    @Test
    void everyShippedMenuIsListedAndEqualToWhatLoadCompiles() throws Exception {
        MenuSet files = set();
        LoadReport report = files.load();

        assertTrue(report.ok(), report::toString);
        assertEquals(List.of("admin/hub", "user/a", "user/b", "user/c"), files.ids());
        assertEquals(List.of(), console);
        UiDefinition fromSet = menus.definition("user/a").orElseThrow();
        UiDefinition byHand = menus.load("user/a", YamlConfiguration.loadConfiguration(file("user/a").toFile()));
        String identity = "@[0-9a-f]+";
        assertEquals(byHand.toString().replaceAll(identity, ""), fromSet.toString().replaceAll(identity, ""));
    }

    /** What a loader without the set does with the same file, so the difference is on record. */
    @Test
    void aLoopThatForgetsFirstLosesEveryMenuAfterTheBrokenOne() throws Exception {
        set().load();
        Files.writeString(file("user/a"), MENU.formatted("a").replace("size: 27", "size: 7"));
        menus.unload();
        assertThrows(IllegalArgumentException.class, () -> {
            for (String id : List.of("user/a", "user/b", "user/c")) {
                menus.load(id, YamlConfiguration.loadConfiguration(file(id).toFile()));
            }
        });
        assertEquals(Map.of(), menus.definitions());
    }

    @Test
    void aFileBrokenInAnyWayKeepsItsVersionAndTheRestReload() throws Exception {
        MenuSet files = set();
        files.load();
        UiDefinition before = menus.definition("user/a").orElseThrow();
        String good = Files.readString(file("user/a"));
        Map<String, LoadReport.Problem> broken = new LinkedHashMap<>();
        broken.put(good.replace("title: user/a", "title: 'user/a"), new LoadReport.Problem(12, "", ""));
        broken.put(good.replace("size: 27", "size: 7"), new LoadReport.Problem(2, "size", ""));
        broken.put(good.replace("size: 27", "rows: 9"), new LoadReport.Problem(2, "rows", ""));
        broken.put(good.replace("    slot: 22\n", ""), new LoadReport.Problem(7, "items.back", ""));
        broken.put(good.replace("slot: 22", "slot: middle"), new LoadReport.Problem(8, "items.back.slot", ""));
        broken.put("", new LoadReport.Problem(0, "", ""));
        broken.put("- just\n- a list\n", new LoadReport.Problem(0, "", ""));
        int round = 0;
        for (Map.Entry<String, LoadReport.Problem> file : broken.entrySet()) {
            Files.writeString(file("user/a"), file.getKey());
            Files.writeString(file("user/c"), MENU.formatted("edit " + ++round));
            console.clear();

            LoadReport report = files.load();

            LoadReport.Entry entry = report.broken().getFirst();
            assertEquals(1, report.broken().size());
            assertEquals(State.KEPT, entry.state());
            assertEquals(file.getValue().line(), entry.error().line(), entry::toString);
            assertEquals(file.getValue().key(), entry.error().key(), entry::toString);
            assertSame(before, menus.definition("user/a").orElseThrow());
            assertEquals("edit " + round, title("user/c"));
            assertEquals(file.getKey(), Files.readString(file("user/a")), "the owner's file is never changed");
            String line = console.stream().filter(text -> text.contains("The version in use stays")).findFirst().orElseThrow();
            for (String told : List.of("\"user/a\"", "Sets", "(en)", "lang/en/menus/user/a.yml")) {
                assertTrue(line.contains(told), line);
            }
        }
        Files.writeString(file("user/a"), good.replace("title: user/a", "title: fixed"));
        assertTrue(files.load().ok());
        assertEquals("fixed", title("user/a"));
    }

    @Test
    void aFirstStartWithABrokenFileOpensTheJarsVersion() throws Exception {
        set().load();
        Files.writeString(file("user/a"), "title: 'x\nitems: [");
        Menus.release("Sets");
        menus = Menus.of(plugin, "sets");

        MenuSet files = set();
        LoadReport report = files.load();

        assertEquals(State.BUNDLED, report.broken().getFirst().state());
        assertEquals("user/a", title("user/a"));
        assertEquals("title: 'x\nitems: [", Files.readString(file("user/a")));
        assertEquals(4, menus.definitions().size());
        assertEquals(State.KEPT, files.load().broken().getFirst().state());
    }

    @Test
    void aFileOnlyTheJarHasBrokenIsMissingAndSaysSo() throws Exception {
        shipped.put("lang/en/menus/user/bad.yml", "title: x\nsize: 8\n");
        MenuSet files = set();
        LoadReport report = files.load();
        assertEquals(State.MISSING, report.broken().getFirst().state());
        assertEquals("Loaded 4/5 menus in " + report.millis() + "ms, broken: user/bad (missing)", report.describe());
        assertEquals(List.of("lang/en/menus/user/bad.yml:2"), report.problems());
        assertTrue(menus.definition("user/bad").isEmpty());
        assertEquals(4, menus.definitions().size());
    }

    @Test
    void aBrokenFileInANewLanguageOpensTheJarsWordsInIt() throws Exception {
        MenuSet files = set();
        files.load();
        Files.createDirectories(data().resolve("lang/es/menus/user"));
        Files.writeString(data().resolve("lang/es/menus/user/b.yml"), "a: [");
        Languages.use(plugin, "es");
        LoadReport report = files.load();
        assertEquals(State.BUNDLED, report.broken().getFirst().state());
        assertEquals("es", report.language());
        assertEquals("b en español", title("user/b"));
    }

    @Test
    void aMenuNoLongerListedGoesAndOneRegisteredElsewhereStays() throws Exception {
        List<String> folders = new ArrayList<>(List.of("menus/user"));
        List<String> off = new ArrayList<>(List.of("user/c"));
        MenuSet files = menus.files(jar()).root("menus").editable(() -> folders).except(() -> off);
        YamlConfiguration generated = new YamlConfiguration();
        generated.loadFromString(MENU.formatted("generated"));
        menus.load("generated", generated);
        files.load();
        assertNull(title("user/c"));
        assertTrue(Files.exists(file("user/c")), "installed all the same");

        off.clear();
        folders.clear();
        folders.add("menus/user/c.yml");
        files.load();
        assertEquals(List.of("user/c"), files.ids());
        assertNull(title("user/a"));
        assertEquals("generated", title("generated"));
    }

    @Test
    void theOwnersEditsAreReadAndTheJarsFolderIsRewritten() throws Exception {
        MenuSet files = set();
        files.load();
        Files.writeString(file("user/a"), MENU.formatted("mine"));
        Files.writeString(file("admin/hub"), MENU.formatted("mine"));
        files.load();
        assertEquals("mine", title("user/a"));
        assertEquals("admin/hub", title("admin/hub"));
    }

    @Test
    void preparedContentsCompileAndAFailureInsideCostsOnlyThatMenu() throws Exception {
        MenuSet files = set().prepare("user/a", menu -> menu.set("title", "prepared"))
                .prepare("user/b", menu -> {
                    throw new IllegalStateException("boom");
                });
        LoadReport report = files.load();
        assertEquals("prepared", title("user/a"));
        assertEquals("user/b", report.broken().getFirst().id());
        assertEquals("boom", report.broken().getFirst().error().message());
        assertEquals("user/c", title("user/c"));
    }

    @Test
    void anEditedFileIsToldItsMistakesAndTheMenuStillOpens() throws Exception {
        MenuSet files = set();
        files.load();
        Files.writeString(file("user/a"), MENU.formatted("mine").replace("material: BOOK", "matrial: BOOK"));
        LoadReport report = files.load();
        assertTrue(report.ok());
        assertEquals(List.of("line 6, items.info.matrial: nothing reads this key; did you mean \"material\"?"),
                report.entries().get(1).warnings().stream().map(Object::toString).toList());
        assertEquals(1, console.stream().filter(line -> line.contains("did you mean")).count());
    }

    @Test
    void aFileInAnotherEncodingStillOpens() throws Exception {
        MenuSet files = set();
        files.load();
        Files.write(file("user/a"), MENU.formatted("canción").getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
        assertTrue(files.load().ok());
        assertTrue(title("user/a").startsWith("canci"));
    }

    @Test
    void aReloadStepNamesTheFileAndCountsAsFailed() throws Exception {
        MenuSet files = set();
        files.load();
        Files.writeString(file("user/a"), MENU.formatted("a").replace("size: 27", "size: 7"));
        Reloads.Report report = Reloads.of(plugin).step("configs", () -> { })
                .checkedStep("menus", true, () -> files.load().problems()).run();
        assertFalse(report.ok());
        assertEquals(List.of("menus (lang/en/menus/user/a.yml:2)"), report.failed());
    }

    /** The jar was replaced under a running server, or a path is not in it. */
    @Test
    void aJarThatCannotBeListedIsSaidAndTheFilesOnDiskAreStillRead() throws Exception {
        MenuSet files = set();
        files.load();
        Files.writeString(file("user/a"), MENU.formatted("mine"));
        loseJar();

        LoadReport report = files.load();

        assertFalse(report.ok());
        assertEquals(List.of("menus/admin", "menus/user"), report.broken().stream().map(LoadReport.Entry::id).toList());
        assertTrue(report.broken().getFirst().error().message().startsWith("could not be listed from the jar: "), report::toString);
        assertEquals("mine", title("user/a"));
        assertEquals(List.of("admin/hub", "user/a", "user/b", "user/c"), files.ids());

        Files.writeString(file("user/b"), "a: [");
        assertEquals(State.KEPT, entry(files.load(), "user/b").state());
        assertEquals("user/b", title("user/b"));
    }

    @Test
    void withoutTheJarAFolderAskedForLaterIsReadWhole() throws Exception {
        set().load();
        Menus.release("Sets");
        menus = Menus.of(plugin, "sets");
        MenuSet files = menus.files(jar()).root("menus").editable("menus/user/a.yml");
        files.load();
        loseJar();
        files.editable("menus/user").load();
        assertEquals(List.of("user/a", "user/b", "user/c"), files.ids());
    }

    @Test
    void aFirstLoadWithoutTheJarRegistersWhatIsOnDisk() throws Exception {
        set().load();
        Files.writeString(file("user/a"), MENU.formatted("mine"));
        Menus.release("Sets");
        menus = Menus.of(plugin, "sets");
        MenuSet files = set();
        loseJar();

        assertFalse(files.load().ok());
        assertEquals("mine", title("user/a"));
        assertEquals(4, menus.definitions().size());
    }

    @Test
    void aWrongPathCostsOnlyItself() throws Exception {
        LoadReport report = menus.files(jar()).root("menus").editable("menus/nope", "menus/user").load();
        assertEquals(List.of("menus/nope"), report.broken().stream().map(LoadReport.Entry::id).toList());
        assertEquals(3, menus.definitions().size());
    }

    @Test
    void aFileOfTheJarInAnotherEncodingDoesNotEndTheList() throws Exception {
        encoding = java.nio.charset.StandardCharsets.ISO_8859_1;
        shipped.put("lang/en/menus/user/b.yml", MENU.formatted("canción"));
        shipped.put("lang/es/menus/user/b.yml", "title: canción\n");
        for (String language : List.of("en", "es")) {
            Languages.use(plugin, language);
            LoadReport report = set().load();
            assertTrue(report.ok(), report::toString);
            assertEquals(4, report.entries().size());
            assertTrue(title("user/b").startsWith("canci"), title("user/b"));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"title: x\nsize: 27\nitems: &i\n  a:\n    slot: 1\n    self: *i\n", "title: x\nlist: &i\n  - *i\n"})
    void aBlockInsideItselfCostsOnlyItsFile(String loop) throws Exception {
        MenuSet files = set();
        files.load();
        Files.writeString(file("user/a"), loop);
        Files.writeString(file("user/c"), MENU.formatted("mine"));

        LoadReport report = files.load();

        assertEquals(List.of("user/a"), report.broken().stream().map(LoadReport.Entry::id).toList());
        assertTrue(report.broken().getFirst().error().message().startsWith("a block holds itself"), report::toString);
        assertEquals("mine", title("user/c"));

        Menus.release("Sets");
        menus = Menus.of(plugin, "sets");
        assertEquals(State.BUNDLED, entry(set().load(), "user/a").state());
        assertEquals(4, menus.definitions().size());
    }

    @Test
    void aMissingClassInsideAChangeCostsOnlyThatMenu() throws Exception {
        LoadReport report = set().prepare("user/b", menu -> {
            throw new NoClassDefFoundError("absent/Plugin");
        }).load();
        assertEquals("java.lang.NoClassDefFoundError: absent/Plugin", entry(report, "user/b").error().message());
        assertEquals(3, menus.definitions().size());
    }

    @Test
    void twoFilesWithOneIdAreSaid() throws Exception {
        shipped.put("lang/en/user/a.yml", MENU.formatted("outside the root"));
        LoadReport report = menus.files(jar()).root("menus").editable("menus/user", "user").load();
        assertEquals("outside the root", title("user/a"));
        assertEquals(List.of("has the id of menus/user/a.yml too, which is not used"),
                entry(report, "user/a").warnings().stream().map(Object::toString).toList());
        assertTrue(menus.files(jar()).root("menus").editable("menus/user", "menus/user/a.yml").load().entries().stream()
                .allMatch(entry -> entry.warnings().isEmpty()), "one file listed twice is one file");
    }

    @Test
    void aFolderInTheFilesPlaceIsNotCalledMissing() throws Exception {
        MenuSet files = set();
        files.load();
        Files.delete(file("user/a"));
        Files.createDirectory(file("user/a"));
        assertEquals("is a folder, not a file", entry(files.load(), "user/a").error().message());
    }

    private void loseJar() throws IOException {
        for (URLClassLoader loader : open) loader.close();
        for (int i = 0; i < jars; i++) Files.deleteIfExists(folder.resolve("plugin" + i + ".jar"));
    }

    private static LoadReport.Entry entry(LoadReport report, String id) {
        return report.entries().stream().filter(entry -> entry.id().equals(id)).findFirst().orElseThrow();
    }

    /** A region opening a menu during a reload finds it at every moment, and never old and new ones mixed. */
    @Test
    void aReloadLeavesNoMomentWithoutAMenuNorWithHalfOfThem() throws Exception {
        MenuSet files = set();
        files.load();
        AtomicBoolean done = new AtomicBoolean();
        AtomicInteger gaps = new AtomicInteger(), mixed = new AtomicInteger(), reads = new AtomicInteger();
        Thread region = new Thread(() -> {
            while (!done.get()) {
                Map<String, UiDefinition> now = menus.definitions();
                UiDefinition a = now.get("sets:user/a"), c = now.get("sets:user/c");
                if (a == null || c == null || menus.definition("user/b").isEmpty()) gaps.incrementAndGet();
                else if (!a.title().equals(c.title()) && !a.title().equals("user/a")) mixed.incrementAndGet();
                reads.incrementAndGet();
            }
        });
        region.start();
        for (int i = 0; i < 40; i++) {
            Files.writeString(file("user/a"), MENU.formatted("round " + i));
            Files.writeString(file("user/c"), MENU.formatted("round " + i));
            files.load();
        }
        done.set(true);
        region.join();
        assertTrue(reads.get() > 0);
        assertEquals(0, gaps.get());
        assertEquals(0, mixed.get());
    }
}
