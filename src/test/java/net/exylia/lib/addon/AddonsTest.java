package net.exylia.lib.addon;

import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import net.exylia.lib.FakeServer;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

class AddonsTest {

    private static final String KEY = "AAAAA-BBBBB";

    @TempDir
    File folder;
    private HttpServer server;
    private String base;
    private byte[] zip = "first".getBytes(StandardCharsets.UTF_8);
    private String announced;
    private String slug = "test-maps";
    private int downloads;
    private String secondCredential;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            byte[] body;
            int status = 200;
            String sha = announced == null ? sha(zip) : announced;
            if (path.equals("/file")) {
                downloads++;
                secondCredential = exchange.getRequestHeaders().getFirst("Authorization");
                body = zip;
            } else if (!JsonParser.parseString(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8))
                    .getAsJsonObject().get("licenseKey").getAsString().equals(KEY)) {
                status = 404;
                body = "{\"error\":{\"message\":\"License not found.\"}}".getBytes(StandardCharsets.UTF_8);
            } else if (path.equals("/api/addons")) {
                body = ("{\"data\":{\"addons\":[{\"slug\":\"" + slug + "\",\"name\":\"Maps\",\"version\":\"1.0.0\",\"sha256\":\"" + sha
                        + "\"}]}}").getBytes(StandardCharsets.UTF_8);
            } else {
                body = ("{\"data\":{\"version\":\"1.0.0\",\"sha256\":\"" + sha + "\",\"url\":\"" + base + "/file\"}}")
                        .getBytes(StandardCharsets.UTF_8);
            }
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private Plugin plugin() {
        return (Plugin) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Plugin.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getName" -> "Test";
                    case "getLogger" -> Logger.getLogger("Test");
                    case "getDataFolder" -> folder;
                    default -> FakeServer.defaultValue(method.getReturnType());
                });
    }

    private static String sha(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (Exception impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    @Test
    @DisplayName("downloads what the license owns once, and again when its content changes")
    void downloads() throws IOException {
        List<Addons.Addon> fresh = Addons.sync(plugin(), KEY, base);
        assertEquals(1, fresh.size());
        assertArrayEquals(zip, Files.readAllBytes(fresh.get(0).file().toPath()));
        assertNull(secondCredential);

        assertEquals(List.of(), Addons.sync(plugin(), KEY, base));
        assertEquals(1, downloads);

        zip = "second".getBytes(StandardCharsets.UTF_8);
        assertEquals(1, Addons.sync(plugin(), KEY, base).size());
        assertArrayEquals(zip, Files.readAllBytes(new File(folder, "addons/test-maps.zip").toPath()));
    }

    @Test
    @DisplayName("keeps nothing of a damaged file, and what was there stays")
    void damaged() throws IOException {
        Addons.sync(plugin(), KEY, base);
        announced = sha(new byte[0]);
        assertEquals(List.of(), Addons.sync(plugin(), KEY, base));
        assertArrayEquals(zip, Files.readAllBytes(new File(folder, "addons/test-maps.zip").toPath()));
        assertEquals(1, new File(folder, "addons").list().length);
    }

    @Test
    @DisplayName("a refused key, an odd name or a dead server never fails")
    void quiet() {
        assertEquals(List.of(), Addons.sync(plugin(), "WRONG", base));
        slug = "../evil";
        assertEquals(List.of(), Addons.sync(plugin(), KEY, base));
        assertFalse(new File(folder, "addons").exists());
        server.stop(0);
        assertEquals(List.of(), Addons.sync(plugin(), KEY, base));
        assertEquals(List.of(), Addons.download(plugin(), " ").join());
    }
}
