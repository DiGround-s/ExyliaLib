package net.exylia.lib.mappack;

import com.google.gson.JsonParser;
import net.exylia.lib.FakeServer;
import net.exylia.lib.region.Cuboid;
import net.kyori.adventure.key.Key;
import org.bukkit.Location;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MapPacksTest {

    @TempDir
    File folder;

    @BeforeEach
    void server() {
        FakeServer.install();
    }

    @AfterEach
    void reset() {
        FakeServer.reset();
    }

    /** A plugin whose jar holds the given resources. */
    private static Plugin plugin(String name, File dataFolder, Map<String, String> resources) {
        Logger logger = Logger.getLogger(name);
        return (Plugin) Proxy.newProxyInstance(MapPacksTest.class.getClassLoader(), new Class<?>[]{Plugin.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getName" -> name;
                    case "getLogger" -> logger;
                    case "isEnabled" -> true;
                    case "getDataFolder" -> dataFolder;
                    case "getResource" -> resources.containsKey((String) args[0])
                            ? new ByteArrayInputStream(resources.get(args[0]).getBytes(StandardCharsets.UTF_8)) : null;
                    case "hashCode" -> name.hashCode();
                    case "equals" -> proxy == args[0];
                    case "toString" -> name;
                    default -> FakeServer.defaultValue(method.getReturnType());
                });
    }

    private MapPacks.Builder builder(Plugin plugin) {
        return MapPacks.of(plugin).root("test-pack").world("maps", Key.key("test", "maps"))
                .installer(map -> CompletableFuture.completedFuture(true));
    }

    @Test
    @DisplayName("packs come from every enabled plugin, or from the own jar only")
    void discovery() {
        Plugin own = plugin("Own", folder, Map.of("test-pack/pack.yml", "maps: [a]"));
        Plugin addon = plugin("Addon", folder, Map.of("test-pack/pack.yml", "id: extra\nmaps: [b, c]"));
        Plugin unrelated = plugin("Other", folder, Map.of());
        FakeServer.plugins(own, addon, unrelated);

        assertEquals(List.of("a", "b", "c"), builder(own).build().ids());
        assertEquals(List.of("a"), builder(own).ownJarOnly().build().ids());
        assertEquals("extra", builder(own).build().packs().get(1).id());
        assertEquals("Own", builder(own).build().packs().get(0).id());
    }

    @Test
    @DisplayName("pending skips what is installed or already exists, unless replacing; variants come from ids")
    void pending() {
        Plugin own = plugin("Own", folder, Map.of("test-pack/pack.yml", "maps: [a, b]"));
        FakeServer.plugins(own);
        MapPacks packs = builder(own).ownJarOnly()
                .ids((pack, map) -> map.equals("a") ? List.of("a", "a_teams") : List.of(map))
                .exists("b"::equals)
                .build();

        assertEquals(List.of("a", "a_teams"), packs.pending(null, false));
        assertEquals(List.of("a", "a_teams", "b"), packs.pending(null, true));
        assertEquals(List.of("a_teams"), packs.pending("A_TEAMS", false));
        assertEquals(List.of(), packs.pending("missing", true));
    }

    @Test
    @DisplayName("a slot is given once and kept across restarts")
    void slots() {
        Plugin own = plugin("Own", folder, Map.of("test-pack/pack.yml", "maps: [a, b]"));
        FakeServer.plugins(own);
        MapPacks first = builder(own).ownJarOnly().stateFile("state.yml").build();
        assertEquals(0, first.slot("a"));
        assertEquals(1, first.slot("b"));
        assertEquals(0, first.slot("a"));

        MapPacks restarted = builder(own).ownJarOnly().stateFile("state.yml").build();
        assertEquals(1, restarted.slot("b"));
        assertEquals(2, restarted.slot("c"));
        assertEquals(3, YamlConfiguration.loadConfiguration(new File(folder, "state.yml")).getInt("next-slot"));
    }

    @Test
    @DisplayName("a packed map turns its relative points and boxes into places in the world")
    void packedMap() {
        Plugin own = plugin("Own", folder, Map.of());
        MapPack pack = new MapPack(own, "test-pack/", new YamlConfiguration());
        PackedMap map = new PackedMap(pack, "m", "m", "pack_m", new Location(null, 1024, 64, 0),
                JsonParser.parseString("""
                        {"size": [10, 20, 30],
                         "points": {"lobby": [1.5, 2, 3.5, 90, 10]},
                         "spawns": [[0.5, 1, 0.5], [9.5, 1, 29.5, 180]]}
                        """).getAsJsonObject());

        Location lobby = map.point("lobby");
        assertEquals(1025.5, lobby.getX());
        assertEquals(66, lobby.getY());
        assertEquals(3.5, lobby.getZ());
        assertEquals(90f, lobby.getYaw());
        assertEquals(10f, lobby.getPitch());
        assertNull(map.point("spectator"));
        assertEquals(2, map.spawns().size());
        assertEquals(180f, map.spawns().get(1).getYaw());
        assertEquals(Cuboid.blocks(1024, 64, 0, 1033, 83, 29), map.bounds());
        assertEquals(Cuboid.blocks(1026, 65, 1, 1027, 66, 5),
                map.box(JsonParser.parseString("[2, 1, 1, 3, 2, 5]").getAsJsonArray()));
        assertTrue(map.json().has("size"));
    }

    private void zip(String name, Map<String, String> entries) throws IOException {
        File file = new File(folder, "addons/" + name);
        file.getParentFile().mkdirs();
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(file))) {
            for (Map.Entry<String, String> entry : entries.entrySet()) {
                out.putNextEntry(new ZipEntry(entry.getKey()));
                out.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
            }
        }
    }

    @Test
    @DisplayName("an add-on zip is a pack, after the jars, without repeating their maps")
    void archives() throws IOException {
        Plugin own = plugin("Own", folder, Map.of("test-pack/pack.yml", "maps: [a]"));
        FakeServer.plugins(own);
        zip("extra.zip", Map.of("addon.yml", "plugin: own", "pack.yml", "id: extra\nmaps: [a, b]", "maps/b.json", "{\"type\": \"x\"}"));
        zip("other.zip", Map.of("addon.yml", "plugin: Another", "pack.yml", "maps: [c]"));
        zip("empty.zip", Map.of("readme.txt", "nothing"));
        MapPacks packs = builder(own).archives("addons").build();

        assertEquals(List.of("a", "b"), packs.ids());
        assertEquals(List.of("a", "b"), packs.pending(null, false));
        MapPack extra = packs.packs().get(1);
        assertEquals("extra", extra.id());
        assertEquals("x", extra.meta("b").get("type").getAsString());
        org.junit.jupiter.api.Assertions.assertThrows(IOException.class, () -> extra.schematic("b"));
        assertEquals(List.of("a"), builder(own).build().ids());
    }

    @Test
    @DisplayName("maps an add-on gains later wait for an admin; its first ones do not")
    void added() throws IOException {
        Plugin own = plugin("Own", folder, Map.of());
        FakeServer.plugins(own);
        zip("extra.zip", Map.of("addon.yml", "plugin: Own", "pack.yml", "id: extra\nmaps: [a]"));
        MapPacks packs = builder(own).archives("addons").build();
        assertEquals(List.of(), packs.added());

        packs.installNew();
        zip("extra.zip", Map.of("addon.yml", "plugin: Own", "pack.yml", "id: extra\nmaps: [a, b]"));
        assertEquals(List.of("b"), packs.added());
        assertEquals(List.of("b"), builder(own).archives("addons").build().added());
        assertEquals(List.of("a", "b"), packs.pending(null, false));
    }

    @Test
    @DisplayName("who had the maps from a jar is asked about the new ones too")
    void addedAfterJar() throws IOException {
        Files.writeString(new File(folder, "map-packs.yml").toPath(), "installed:\n  a: {slot: 0, pack: extra, map: a}\n");
        Plugin own = plugin("Own", folder, Map.of());
        FakeServer.plugins(own);
        zip("extra.zip", Map.of("addon.yml", "plugin: Own", "pack.yml", "id: extra\nmaps: [a, b]"));
        assertEquals(List.of("b"), builder(own).archives("addons").build().added());
    }
}
