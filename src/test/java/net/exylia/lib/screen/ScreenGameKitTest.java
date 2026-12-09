package net.exylia.lib.screen;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static net.exylia.lib.screen.ScreenMarkupTest.find;
import static net.exylia.lib.screen.ScreenMarkupTest.texts;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The game-UI kit (docs/screens-design.md): it compiles clean, and a plugin's own names keep winning. */
class ScreenGameKitTest {

    private static final String SCREEN = """
            <screen>
              <c-rail id="r" name="farm" icon="wheat" action="close" label="Farm" on="1 == 1" tone="success" badge="3"/>
              <c-tab id="t" name="home" action="close" label="tab.home" on="false">Home</c-tab>
              <c-hero id="h" icon="diamond" name="Pick" kicker="TOOL" size="l"/>
              <c-bar id="b" value="3" max="10" label="XP" text="3/10" tone="ok"/>
              <c-badge id="g" state="ready">Ready</c-badge>
              <c-act-main id="a" action="close" can="false" why="Needs 3 rebirths">Buy</c-act-main>
              <c-token id="k" icon="emerald" amount="12"/>
              <c-hint label="hints"/>
              <column id="card" class="c-card wide"><small>x</small></column>
            </screen>""";

    @Test
    void theKitCompilesWithoutProblems() {
        ScreenMarkup parsed = ScreenMarkup.parse("kit", SCREEN);
        assertTrue(parsed.problems().isEmpty(), parsed.problems().toString());
        Node root = new ScreenMarkupTest.Fake(parsed.screen()).render();
        assertTrue(texts(root).contains("Needs 3 rebirths"), texts(root).toString());
        assertTrue(texts(root).contains("Pick"));
        assertEquals(22, find(root, "card").height(), "the kit's wide card");
    }

    @Test
    void aPluginsOwnTemplateAndSheetWin(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve("components"));
        Files.writeString(dir.resolve("s.html"),
                "<screen><c-token id=\"k\" icon=\"emerald\" amount=\"12\"/><column id=\"card\" class=\"c-card wide\"/></screen>");
        Files.writeString(dir.resolve("components/own.html"),
                "<template name=\"c-token\" props=\"icon amount\"><column id=\"own\"><small>mine ${amount}</small></column></template>");
        Files.writeString(dir.resolve("s.css"), ".c-card.wide { height: 40px; }");
        ScreenMarkup parsed = ScreenMarkup.load(dir.resolve("s.html"), dir.resolve("s.css"));
        assertTrue(parsed.problems().isEmpty(), parsed.problems().toString());
        Node root = new ScreenMarkupTest.Fake(parsed.screen()).render();
        assertTrue(texts(root).contains("mine 12"), texts(root).toString());
        assertEquals(40, find(root, "card").height());
        assertFalse(texts(root).isEmpty());
    }
}
