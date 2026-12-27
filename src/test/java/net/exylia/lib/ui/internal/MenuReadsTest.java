package net.exylia.lib.ui.internal;

import net.exylia.lib.FakeServer;
import net.exylia.lib.action.Actions;
import net.exylia.lib.ui.Menus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** What is wrong with a menu file, as its owner reads it. */
class MenuReadsTest {

    @BeforeEach
    void setUp() {
        FakeServer.install();
        FakeServer.reset();
    }

    @AfterEach
    void tearDown() {
        Menus.releaseAll();
        Actions.releaseAll();
        FakeServer.reset();
    }

    private static List<String> check(String yaml) {
        return Menus.of(FakeServer.newPlugin("Reads", null), "reads").check(yaml);
    }

    @Test
    void aCleanMenuHasNothingToSay() {
        assertEquals(List.of(), check("""
                menu-version: 3
                title: Shop
                size: 27
                lock: a key the plugin reads itself
                browse: another, two letters away from "rows"
                tone: another, near "type"
                items:
                  back:
                    slot: 22
                    material: ARROW
                    glowing: true
                    lore: []
                    actions: back
                pagination:
                  slots: 10-16
                  item_template:
                    material: '%icon%'
                  navigation:
                    next:
                      slot: 23
                      material: basehead-abc
                """));
    }

    @Test
    void everyMistakeNamesItsLineAndKey() {
        assertEquals(List.of(
                "line 9, items.back.actions: action \"player: spawn\": Action id must be namespace:value, got: player:",
                "line 15, items.far.slot: item \"far\" slot 60: outside a menu of 27 slots; skipped",
                "line 17, items.info: written twice, first on line 4; only this one is used",
                "line 11, items.back.matrial: nothing reads this key; did you mean \"material\"?",
                "line 12, items.back.unbreakable: \"maybe\" is not true or false, so it is ignored",
                "line 18, items.info.material: there is no material called \"DIAMNOD\"; did you mean \"DIAMOND\"?",
                "line 21, items.lost: \"STONE\" is not a block of keys, so it is ignored",
                "line 22, sise: nothing reads this key; did you mean \"size\"?"), check("""
                title: Shop
                rows: 3
                items:
                  info:
                    slot: 1
                  back:
                    slot: 22
                    actions:
                      - 'player: spawn'
                    #
                    matrial: ARROW
                    unbreakable: maybe
                  far:
                    material: STONE
                    slot: 60
                  # pasted twice
                  info:
                    material: DIAMNOD
                    slot: 4
                    name: Info
                  lost: STONE
                sise: 27
                """));
    }

    @Test
    void anArrowWithNoSlotIsSaidToBeLeftOut() {
        assertEquals(List.of("line 6, pagination.navigation.next: is left out of the menu: it has no usable slot"), check("""
                title: Shop
                size: 27
                pagination:
                  slots: 10-16
                  navigation:
                    next:
                      material: ARROW
                """));
    }

    @Test
    void theSameLineTwiceIsFoundInItsOwnBlock() {
        assertEquals(List.of("line 11, items.b.actions: action \"reads:nope\": Unknown action: reads:nope"), check("""
                title: Shop
                size: 27
                items:
                  a:
                    slot: 1
                    name: reads:nope
                  b:
                    slot: 2
                    actions:
                      - close
                      - reads:nope
                """).stream().map(line -> line.replaceAll("(reads:nope\": ).*", "$1Unknown action: reads:nope")).toList());
    }

    @Test
    void aSyntaxErrorSaysWhereItOpened() {
        assertEquals(List.of("line 4: not valid YAML, found unexpected end of stream"
                + " (while scanning a quoted scalar that starts on line 1)"), check("title: 'Shop\nsize: 27\nitems: {}\n"));
        assertEquals(List.of("line 3: not valid YAML, could not find expected ':'"
                        + " (while scanning a simple key that starts on line 2)"),
                check("title: Shop\nsize 27\nitems: {}\n"));
        assertEquals(List.of("the file is empty"), check("# only a comment\n"));
    }

    @Test
    void aStructuralMistakeIsTheOnlyAnswer() {
        assertEquals(List.of("line 2, size: Menu size must be a multiple of 9 between 9 and 54, got 7"),
                check("title: Shop\nsize: 7\nsise: 27\n"));
        assertEquals(List.of("line 3, items.back: Item \"back\" has no slot"),
                check("title: Shop\nitems:\n  back:\n    material: ARROW\n"));
    }

    @Test
    void mergeKeysAndManyAliasesAreNotMistakes() {
        StringBuilder menu = new StringBuilder("title: Shop\nsize: 27\nlook: &look\n  material: STONE\nname: &name\n  name: Mine\nitems:\n");
        for (int i = 0; i < 60; i++) {
            menu.append("  i").append(i).append(":\n    <<: *look\n    <<: *name\n    slot: ").append(i % 27).append('\n');
        }
        assertEquals(List.of("line 249, items.last.matrial: nothing reads this key; did you mean \"material\"?"),
                check(menu + "  last:\n    matrial: STONE\n    slot: 5\n"));
    }

    @Test
    void aBlockInsideItselfIsSaid() {
        String said = "a block holds itself, through an anchor (&) used inside it (*)";
        assertEquals(List.of("line 2: " + said), check("title: Shop\nitems: &a\n  back: *a\n"));
        assertEquals(List.of("line 2: " + said), check("title: Shop\nlist: &a\n  - *a\n"));
        assertEquals(List.of("line 2: " + said), check("title: Shop\nitems: &a\n  back:\n    lore: [x, {y: *a}]\n"));
        StringBuilder deep = new StringBuilder("title: Shop\nitems: &a\n");
        for (int depth = 1; depth <= 60; depth++) deep.append("  ".repeat(depth)).append("k:\n");
        assertEquals(List.of("line 2: " + said), check(deep.append("  ".repeat(61)).append("k: *a\n").toString()));
    }

    @Test
    void oneAnchorUsedTwiceIsNotALoop() {
        assertEquals(List.of(), check("title: Shop\nsize: 27\nitems:\n  a: &a\n    material: STONE\n    slot: 1\n"
                + "  b: *a\n  c:\n    <<: *a\n    slot: 2\n"));
        assertEquals(List.of(), check("title: Shop\nsize: 27\nitems:\n  a: &a\n    <<: *a\n    material: STONE\n    slot: 1\n"));
    }

    /** Fifteen plugins shipped the key, and {@code pagination} is a live one: the advice broke a menu that worked. */
    @Test
    void theAnimationOldFilesCarryIsNotTakenForPagination() {
        assertEquals(List.of(), check("title: Shop\nsize: 27\nanimation: spiral\nitems: {}\n"));
    }
}
