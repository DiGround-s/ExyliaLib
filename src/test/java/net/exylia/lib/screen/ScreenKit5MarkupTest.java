package net.exylia.lib.screen;

import net.exylia.lib.screen.internal.Layout;
import net.exylia.lib.ui.UiEntry;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static net.exylia.lib.screen.ScreenMarkupTest.find;
import static net.exylia.lib.screen.ScreenMarkupTest.texts;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The 1.811.0 kit: pagers and their grids, single pages, row_template of bound rows, unknown keys, the boutique. */
class ScreenKit5MarkupTest {

    private static final String BIG = "<grid source=\"kits\" columns=\"2\" rows=\"3\"><small>%playing%</small></grid>";
    private static final String SMALL = "<grid id=\"short\" source=\"kits\" columns=\"1\" rows=\"2\"><small>%playing%</small></grid>";

    private static List<String> pages(String body, Map<String, Object> state) {
        ScreenMarkup markup = ScreenMarkup.parse("p", "<screen>" + body + "</screen>");
        markup.source("kits", s -> ScreenMarkupTest.kits(10));
        assertEquals(List.of(), markup.problems());
        ScreenMarkupTest.Fake session = new ScreenMarkupTest.Fake(markup.screen());
        session.state.putAll(state);
        return texts(session.render()).stream().filter(text -> text.contains(" / ")).toList();
    }

    private static List<String> pages(String body) {
        return pages(body, Map.of());
    }

    @Test
    void aPagerBeforeItsGridCountsWithThatGrid() {
        assertEquals(List.of("1 / 2"), pages("<column><pager for=\"kits\"/>" + BIG + "</column><column if=\"other\">" + SMALL + "</column>"));
        assertEquals(List.of("1 / 2"), pages("<column><pager for=\"kits\"/>" + BIG + "</column><column>" + SMALL + "</column>"));
        assertEquals(List.of("1 / 5"), pages("<column>" + BIG + "</column><column><pager for=\"kits\"/>" + SMALL + "</column>"));
    }

    @Test
    void aPagerSkipsAGridThatIsNotDrawn() {
        String body = "<pager for=\"kits\"/><box if=\"big\">" + BIG + "</box><box else>" + SMALL + "</box>";
        assertEquals(List.of("1 / 5"), pages(body));
        assertEquals(List.of("1 / 2"), pages(body, Map.of("big", true)));
    }

    @Test
    void aPagerAfterItsGridKeepsTheOneBeforeIt() {
        assertEquals(List.of("1 / 2"), pages(BIG + "<pager for=\"kits\"/>" + SMALL));
        assertEquals(List.of("1 / 5"), pages(BIG + SMALL + "<pager for=\"kits\"/>"));
        assertEquals(List.of("1 / 5"), pages(BIG + "<column>" + SMALL + "</column><row><pager for=\"kits\"/></row>"));
    }

    @Test
    void anIdPicksItsGridWhereverThePagerIs() {
        assertEquals(List.of("1 / 5"), pages("<pager for=\"short\"/>" + BIG + SMALL));
        assertEquals(List.of("1 / 5"), pages(SMALL + BIG + "<pager for=\"short\"/>"));
    }

    private static Node single(String attributes, int kits) {
        ScreenMarkup markup = ScreenMarkup.parse("p", "<screen><grid source=\"kits\" columns=\"2\" rows=\"2\"><b>%playing%</b></grid>"
                + "<pager id=\"pager\" for=\"kits\" keys=\"a d\" " + attributes + "/></screen>");
        markup.source("kits", s -> ScreenMarkupTest.kits(kits));
        assertEquals(List.of(), markup.problems());
        return new ScreenMarkupTest.Fake(markup.screen()).render();
    }

    @Test
    void aPagerOfOnePageIsNotDrawnUnlessAsked() {
        assertEquals(List.of(), find(single("", 3), "pager").children());
        assertEquals(List.of(), find(single("single-page=\"hide\"", 3), "pager").children());
        Node shown = single("single-page=\"show\"", 3);
        assertEquals(List.of("‹", "1 / 1", "›"), texts(find(shown, "pager")));
        assertNull(find(shown, "kits.next").onClick(), "an arrow that turns nothing");
        assertNull(find(shown, "kits.next").key());
        assertNotNull(find(single("single-page=\"show\"", 5), "kits.next").onClick());
    }

    @Test
    void aSinglePageOfTheWrongWordIsReported() {
        assertEquals(2, ScreenMarkup.parse("p", "<screen><grid source=\"kits\" rows=\"2\" single-page=\"show\"/>"
                + "<pager for=\"kits\" single-page=\"yes\"/></screen>").problems().stream().filter(one -> one.contains("single-page")).count());
    }

    @Test
    void boundRowsCarryTheirTemplate() {
        ScreenMarkup markup = ScreenMarkup.parse("p",
                "<screen><for each=\"r in rows\"><b>%name%=%row_template%.</b></for></screen>");
        UiEntry plain = UiEntry.of("a").with("name", "a").build();
        UiEntry own = UiEntry.of("c").with("name", "c").with("row_template", "mine").template("locked").build();
        markup.rows("rows", s -> List.of(plain, UiEntry.of("b").with("name", "b").template("locked").build(), own));
        assertEquals(List.of("a=.", "b=locked.", "c=mine."), texts(new ScreenMarkupTest.Fake(markup.screen()).render()));
    }

    @Test
    void lintNamesAKeyThatNeverArrives() {
        ScreenMarkup markup = ScreenMarkup.parse("p", "<screen><column><button id=\"open\" key=\"x\" action=\"close\">Open it</button>"
                + "<button id=\"next\" key=\"D\" action=\"close\">Next one</button></column></screen>");
        List<String> problems = ScreenLint.check("p", markup, Map.of());
        assertEquals(1, problems.size(), problems.toString());
        assertTrue(problems.get(0).contains("unknown key 'x'") && problems.get(0).contains("#open"), problems.toString());
    }

    private static final String SHOP = "<screen><column class=\"bq-room\"><button id=\"go\" class=\"bq-act\" action=\"close\">Use it</button></column></screen>";

    @Test
    void theBoutiqueIsTheLibrarysAndAPluginsRuleWins() {
        Layout.Placed go = placed(SHOP, "");
        assertEquals(List.of(136.0, 34.0), List.of(go.w(), go.h()));
        assertEquals("#ffc44d", go.node().background());
        assertEquals("#112233", placed(SHOP, ".bq-act { background: #112233; }").node().background());
        assertEquals("#445566", placed(SHOP, ":root { --act: #445566; }").node().background());
    }

    private static Layout.Placed placed(String markup, String css) {
        ScreenMarkup screen = ScreenMarkup.parse("p", markup, css);
        assertEquals(List.of(), screen.problems());
        return Layout.lay(new ScreenMarkupTest.Fake(screen.screen()).render(), 480, 270).stream()
                .filter(box -> "go".equals(box.node().id())).findFirst().orElseThrow();
    }
}
