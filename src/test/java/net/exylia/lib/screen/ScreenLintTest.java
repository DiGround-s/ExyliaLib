package net.exylia.lib.screen;

import net.exylia.lib.screen.internal.Layout;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScreenLintTest {

    private static List<String> lint(Node root) {
        return ScreenLint.problems("t", Layout.lay(root, 480, 270), ScreenLint.Options.defaults());
    }

    private static void fires(List<String> problems, String rule) {
        assertTrue(problems.stream().anyMatch(p -> p.contains(rule)), rule + " in " + problems);
    }

    private static Node button(String id, double w, double h) {
        return Node.box().id(id).size(w, h).background("#223344").onClick(e -> { });
    }

    @Test
    void aCleanScreenHasNoProblems() {
        Node root = Node.column(
                Node.row(Node.text("Title").id("title"), Node.text("Hint").id("hint")).gap(8),
                Node.row(button("a", 60, 20), button("b", 60, 20), Node.column(button("c", 40, 40)).id("cell")).gap(6)
        ).padding(10).gap(6).align(Node.Align.START);
        assertEquals(List.of(), lint(root));
    }

    @Test
    void nestedClickablesAreFine() {
        Node inner = button("inner", 20, 20);
        Node outer = Node.column(inner).id("outer").padding(10).onClick(e -> { });
        assertEquals(List.of(), lint(Node.row(outer).padding(20).align(Node.Align.START)));
    }

    @Test
    void aClickableOutsideTheStageFires() {
        Node root = Node.row(button("edge", 100, 20)).padding(0).align(Node.Align.START);
        fires(lint(root), "clickable outside the stage");
    }

    @Test
    void aCollapsedClickableFires() {
        Node root = Node.row(Node.box().id("thin").size(2, 20).background("#fff").onClick(e -> { })).padding(10);
        fires(lint(root), "collapsed clickable");
    }

    @Test
    void aGridInARowWithNoGrowCollapses() {
        ScreenMarkup markup = ScreenMarkup.parse("g", """
                <screen><row><grid source="kits" columns="2" rows="1"><button id="k" action="x">%n%</button></grid></row></screen>""")
                .source("kits", s -> List.of(Map.of("n", "One"), Map.of("n", "Two")))
                .action("x", (e, a) -> { });
        List<String> problems = ScreenLint.check("g", markup, Map.of());
        assertTrue(problems.stream().anyMatch(p -> p.contains("collapsed")), problems.toString());
    }

    @Test
    void overlappingClickablesFire() {
        Node root = Node.row(Node.box().id("a").size(60, 20).onClick(e -> { }),
                Node.box().id("b").size(60, 20).onClick(e -> { })).gap(-30).padding(10).align(Node.Align.START);
        fires(lint(root), "clickable overlap");
    }

    @Test
    void aTextCutVerticallyFires() {
        Node root = Node.column(Node.text("Cut").id("t").height(3).background("#000")).padding(10).align(Node.Align.START);
        fires(lint(root), "cut text");
    }

    @Test
    void aTextPastTheRightEdgeFires() {
        Node root = Node.row(Node.box().width(440),
                Node.text("A very long hint that does not fit anywhere near the edge").id("hint")).align(Node.Align.START);
        fires(lint(root), "text past the right edge");
    }

    @Test
    void twoTextsOnTopOfEachOtherFire() {
        Node root = Node.row(Node.text("Label").id("a"), Node.text("Value").id("b")).gap(-20).padding(10).align(Node.Align.START);
        fires(lint(root), "text overlap");
    }

    @Test
    void theBudgetFires() {
        Node root = Node.row(Node.text("a"), Node.text("b"), Node.text("c")).padding(10).align(Node.Align.START);
        fires(ScreenLint.problems("t", Layout.lay(root, 480, 270), ScreenLint.Options.defaults().budget(2)), "over the budget");
    }

    @Test
    void languagesListsTheWordsFilesByCode(@TempDir Path dir) throws Exception {
        for (String code : List.of("es", "en")) {
            Files.createDirectories(dir.resolve("lang/" + code + "/screens"));
            Files.writeString(dir.resolve("lang/" + code + "/screens/hub.yml"), "a: b\n");
        }
        Files.createDirectories(dir.resolve("lang/de/screens"));
        assertEquals(List.of("en", "es"), ScreenLint.languages(dir, "hub").stream().map(ScreenLint.Lang::code).toList());
    }
}
