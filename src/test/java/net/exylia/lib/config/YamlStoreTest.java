package net.exylia.lib.config;

import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.List;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Defaults are written once and an owner's edits are never overwritten. */
class YamlStoreTest {

    @TempDir
    Path folder;

    private YamlStore store() {
        Plugin plugin = (Plugin) Proxy.newProxyInstance(Plugin.class.getClassLoader(),
                new Class<?>[]{Plugin.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getDataFolder" -> folder.toFile();
                    case "getLogger" -> Logger.getLogger("YamlStoreTest");
                    default -> null;
                });
        return YamlStore.of(plugin);
    }

    @Test
    void defaultsAreWrittenOnceAndEditsSurvive() {
        YamlStore store = store();
        assertNull(store.sections("shop/worth", "prices"));
        store.writeDefaults("shop/worth", List.of("Prices."), yaml -> yaml.set("prices.DIAMOND", 100));
        assertEquals(100, store.read("shop/worth").getInt("prices.DIAMOND"));

        store.update("shop/worth", yaml -> {
            yaml.set("prices.DIAMOND", 250);
            return true;
        });
        store.writeDefaults("shop/worth", List.of(), yaml -> yaml.set("prices.DIAMOND", 100));
        assertEquals(250, store.sections("shop/worth", "prices").getInt("DIAMOND"));
    }

    @Test
    void updateLeavesAMissingFileMissing() {
        YamlStore store = store();
        store.update("absent", yaml -> true);
        assertEquals(false, store.file("absent").exists());
    }

    @Test
    void updateLeavesAFileWithATypoAsItIs() throws Exception {
        String broken = "items:\n  dirt: 1\n bad: [unclosed\n";
        Path file = folder.resolve("prices.yml");
        java.nio.file.Files.writeString(file, broken);
        store().update("prices", yaml -> {
            yaml.set("version", 2);
            return true;
        });
        assertEquals(broken, java.nio.file.Files.readString(file));
    }
}
