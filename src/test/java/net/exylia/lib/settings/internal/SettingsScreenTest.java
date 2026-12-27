package net.exylia.lib.settings.internal;

import net.exylia.lib.FakePlayer;
import net.exylia.lib.FakeServer;
import net.exylia.lib.screen.ScreenMarkup;
import net.exylia.lib.screen.internal.Layout;
import net.exylia.lib.ui.UiEntry;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The /settings screen as shipped: it reads, and speaks every language. */
class SettingsScreenTest {

    private static final Path DIR = Path.of("src/main/resources/settings");

    @Test
    void readsWithoutProblems() throws IOException {
        // the actions are the library's, which only a server registers
        List<String> problems = ScreenMarkup.load(DIR.resolve("settings.html"), DIR.resolve("theme.css")).problems().stream()
                .filter(problem -> !problem.contains("no action \"exylialib:"))
                .toList();
        assertEquals(List.of(), problems);
    }

    @Test
    void everyLanguageHasEveryWord() throws IOException {
        String markup = Files.readString(DIR.resolve("settings.html")).replaceAll("(?s)<!--.*?-->", "");
        List<String> keys = Pattern.compile("\\bt(?:-[a-z]+)?=\"([a-z_.]+)\"").matcher(markup).results()
                .map(match -> match.group(1)).distinct().toList();
        assertTrue(keys.size() > 15, "found " + keys.size());
        for (String code : List.of("en", "es", "fr", "pt", "ru", "tr", "pl", "it", "nb")) {
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(
                    Path.of("src/main/resources/lang", code, "settings", "settings.yml").toFile());
            for (String key : keys) assertTrue(yaml.isString(key), code + " misses " + key);
        }
    }

    @Test
    void aNumberCardHoldsItsButton() throws IOException {
        FakeServer.install();
        Player steve = new FakePlayer("Steve").player();
        for (String code : List.of("en", "es", "fr", "pt", "ru", "tr", "pl", "it", "de", "nb")) {
            ScreenMarkup markup = ScreenMarkup.loadWithWords(DIR.resolve("settings.html"),
                    Path.of("src/main/resources/lang", code, "settings", "settings.yml"), DIR.resolve("theme.css"));
            markup.rows("main", session -> List.of(UiEntry.of("row").with("icon", "SUGAR").with("entry_name", "FOV effects")
                    .withFormatted("entry_about", "Your game's FOV Effects, so the<nl>HUD holds still while you sprint.")
                    .with("entry_kind", "number").with("entry_state", "set").with("entry_value", "100")
                    .with("entry_step", "1").with("entry_server", 0).build()));
            List<Layout.Placed> laid = Layout.lay(markup.node(steve), 400, 225);
            Layout.Placed button = laid.stream().filter(box -> words(box).contains("✎")).findFirst().orElseThrow();
            Layout.Placed hint = laid.stream().filter(box -> words(box).contains("+1")).findFirst().orElseThrow();
            Layout.Placed card = laid.stream().filter(box -> box.node().onClick() != null && box != button
                    && box.x() <= button.x() && box.y() <= button.y() && box.x() + box.w() >= button.x()
                    && box.y() + box.h() >= button.y()).findFirst().orElseThrow();
            assertTrue(button.node().onClick() != null, code + ": the value is a button");
            assertTrue(hint.y() + hint.h() <= card.y() + card.h(), code + " runs out of the card: " + hint + " in " + card);
            assertTrue(hint.w() <= card.w(), code + " hint is wider than the card: " + hint.w() + " > " + card.w());
        }
    }

    private static String words(Layout.Placed box) {
        return box.node().text() == null ? "" : PlainTextComponentSerializer.plainText().serialize(box.node().text());
    }
}
