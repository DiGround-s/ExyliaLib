package net.exylia.lib.config.internal;

import net.exylia.lib.config.internal.DefaultsMerge.Change;
import net.exylia.lib.config.internal.DefaultsMerge.Kind;
import net.exylia.lib.config.internal.DefaultsMerge.Result;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DefaultsMergeTest {

    private static YamlConfiguration yaml(String text) throws Exception {
        YamlConfiguration yaml = DefaultsMerge.yaml();
        yaml.loadFromString(text);
        return yaml;
    }

    private static Object at(YamlConfiguration yaml, String... path) {
        return yaml.get(String.join(String.valueOf(DefaultsMerge.SEPARATOR), path));
    }

    @Test
    void aServerWithNothingReviewedIsOfferedWhatItLacksAndKeepsTheRest() throws Exception {
        YamlConfiguration disk = yaml("cooldown: 45\nitems:\n  close:\n    slot: 49\n");
        YamlConfiguration shipped = yaml("cooldown: 30\nitems:\n  close:\n    slot: 53\n  info:\n    slot: 4\n");

        Result result = DefaultsMerge.merge(disk, null, shipped);

        assertEquals(45, at(disk, "cooldown"));
        assertEquals(49, at(disk, "items", "close", "slot"));
        assertNull(at(disk, "items", "info"));
        assertTrue(result.added().isEmpty());
        assertEquals(List.of("items.info"), result.pending().stream().map(Change::dotted).toList());
        assertEquals(Kind.ADDED, result.pending().getFirst().kind());
    }

    @Test
    void anOfferedAdditionStaysOfferedUntilDecided() throws Exception {
        YamlConfiguration disk = yaml("cooldown: 30\n");
        YamlConfiguration shipped = yaml("cooldown: 30\nrange: 12\n");
        Result first = DefaultsMerge.merge(disk, null, shipped);

        Result again = DefaultsMerge.merge(disk, first.reviewed(), shipped);
        assertEquals(List.of("range"), again.pending().stream().map(Change::dotted).toList());
        assertNull(at(disk, "range"));

        YamlConfiguration reviewed = again.reviewed();
        DefaultsMerge.keep(reviewed, again.pending().getFirst());
        Result decided = DefaultsMerge.merge(disk, reviewed, shipped);

        assertTrue(decided.pending().isEmpty());
        assertTrue(decided.added().isEmpty());
        assertNull(at(disk, "range"));
    }

    @Test
    void aChangedDefaultOnAnUntouchedValueWaitsForTheOwner() throws Exception {
        YamlConfiguration disk = yaml("cooldown: 30\n");
        YamlConfiguration reviewed = yaml("cooldown: 30\n");
        YamlConfiguration shipped = yaml("cooldown: 35\n");

        Result result = DefaultsMerge.merge(disk, reviewed, shipped);

        assertEquals(30, at(disk, "cooldown"));
        assertEquals(1, result.pending().size());
        Change change = result.pending().getFirst();
        assertEquals(Kind.CHANGED, change.kind());
        assertEquals(30, change.current());
        assertEquals(35, change.shipped());
        assertEquals(30, at(result.reviewed(), "cooldown"));
    }

    @Test
    void anUntouchedTextThatNowShowsMoreDataFollowsWhenAsked() throws Exception {
        YamlConfiguration reviewed = yaml("buy: Comprar\ntitle: Mejoras\nmine: Mio\n");
        YamlConfiguration shipped = yaml("buy: 'Comprar %u_cost%'\ntitle: MEJORAS\nmine: 'Tuyo %x%'\n");

        YamlConfiguration plain = yaml("buy: Comprar\ntitle: Mejoras\nmine: Propio\n");
        Result waits = DefaultsMerge.merge(plain, reviewed, shipped);
        assertEquals("Comprar", at(plain, "buy"));
        assertEquals(List.of("buy", "title"), waits.pending().stream().map(Change::dotted).toList());

        YamlConfiguration disk = yaml("buy: Comprar\ntitle: Mejoras\nmine: Propio\n");
        Result follows = DefaultsMerge.merge(disk, reviewed, shipped, true);
        assertEquals("Comprar %u_cost%", at(disk, "buy"));
        assertEquals("Mejoras", at(disk, "title"));
        assertEquals("Propio", at(disk, "mine"));
        assertEquals(List.of("buy"), follows.added().stream().map(Change::dotted).toList());
        assertEquals(List.of("title"), follows.pending().stream().map(Change::dotted).toList());
        assertEquals("Comprar %u_cost%", at(follows.reviewed(), "buy"));
    }

    @Test
    void applyingWritesTheNewDefaultAndKeepingLeavesTheOwnersValue() throws Exception {
        YamlConfiguration shipped = yaml("cooldown: 35\nrange: 12\n");
        YamlConfiguration disk = yaml("cooldown: 30\nrange: 10\n");
        Result first = DefaultsMerge.merge(disk, yaml("cooldown: 30\nrange: 10\n"), shipped);
        YamlConfiguration reviewed = first.reviewed();

        DefaultsMerge.apply(disk, reviewed, first.pending().get(0));
        DefaultsMerge.keep(reviewed, first.pending().get(1));

        assertEquals(35, at(disk, "cooldown"));
        assertEquals(10, at(disk, "range"));
        assertTrue(DefaultsMerge.merge(disk, reviewed, shipped).pending().isEmpty());
    }

    @Test
    void anEditedValueIsNeverPending() throws Exception {
        YamlConfiguration disk = yaml("cooldown: 45\n");

        Result result = DefaultsMerge.merge(disk, yaml("cooldown: 30\n"), yaml("cooldown: 35\n"));

        assertEquals(45, at(disk, "cooldown"));
        assertTrue(result.pending().isEmpty());
        assertEquals(35, at(result.reviewed(), "cooldown"));
    }

    @Test
    void aDefaultThePluginDroppedIsPendingRemoval() throws Exception {
        YamlConfiguration disk = yaml("items:\n  old:\n    slot: 1\n");

        Result result = DefaultsMerge.merge(disk, yaml("items:\n  old:\n    slot: 1\n"), yaml("items: {}\n"));

        assertEquals(1, at(disk, "items", "old", "slot"));
        assertEquals(Kind.REMOVED, result.pending().getFirst().kind());
        assertEquals("items.old", result.pending().getFirst().dotted());
    }

    @Test
    void aDefaultTheOwnerDeletedIsNotAddedBack() throws Exception {
        YamlConfiguration disk = yaml("items: {}\n");
        YamlConfiguration reviewed = yaml("items:\n  close:\n    slot: 49\n");

        Result result = DefaultsMerge.merge(disk, reviewed, yaml("items:\n  close:\n    slot: 53\n"));

        assertNull(at(disk, "items", "close"));
        assertTrue(result.added().isEmpty());
        assertTrue(result.pending().isEmpty());
    }

    @Test
    void aNewKeyInAReviewedFileIsAddedWithItsComments() throws Exception {
        YamlConfiguration disk = yaml("cooldown: 30\n");
        YamlConfiguration shipped = yaml("cooldown: 30\n# Blocks a player may travel.\nrange: 12\n");

        Result result = DefaultsMerge.merge(disk, yaml("cooldown: 30\n"), shipped);

        assertEquals(12, at(disk, "range"));
        assertEquals(1, result.added().size());
        assertTrue(disk.saveToString().contains("# Blocks a player may travel."), disk.saveToString());
    }

    @Test
    void aKeyWithADotStaysOneKey() throws Exception {
        YamlConfiguration disk = yaml("rates:\n  '1.5': 3\n");

        Result result = DefaultsMerge.merge(disk, yaml("rates:\n  '1.5': 3\n"), yaml("rates:\n  '1.5': 4\n"));

        assertEquals(List.of("rates", "1.5"), result.pending().getFirst().path());
    }

    @Test
    void listsAreOneValue() throws Exception {
        YamlConfiguration disk = yaml("lore:\n- a\n- mine\n");

        Result result = DefaultsMerge.merge(disk, yaml("lore:\n- a\n- b\n"), yaml("lore:\n- a\n- c\n"));

        assertTrue(result.pending().isEmpty());
        assertEquals(List.of("a", "mine"), at(disk, "lore"));
    }

    @Test
    void writingKeepsCommentsAndEmojiAsTheyWere() throws Exception {
        String text = "# Header\ntitle: '{primary}&lDUEL ⏱️'\n";
        YamlConfiguration disk = yaml(text);

        DefaultsMerge.merge(disk, yaml(text), yaml(text + "extra: 1\n"));

        String written = disk.saveToString();
        assertTrue(written.contains("# Header"), written);
        assertTrue(written.contains("⏱️"), written);
        assertFalse(written.contains("\\u"), written);
    }

    private static final String WRITTEN = """
            title: Mines
            items:
              back:
                slot: 49
                material: ARROW
                lore: [Click to go back]
                actions: [back]
              info:
                slot: 4
            """;
    private static final String TAKEN = """
            title: Mines
            items:
              back:
                use: back
                slot: 49
              info:
                slot: 4
            """;

    /** The component would fill in the lore and the action the owner deleted. */
    @Test
    void aBlockTheOwnerEditedIsNotTurnedIntoAComponentHalfway() throws Exception {
        for (String deleted : List.of("    lore: [Click to go back]\n", "    actions: [back]\n")) {
            YamlConfiguration disk = yaml(WRITTEN.replace(deleted, ""));
            String before = disk.saveToString();

            Result result = DefaultsMerge.merge(disk, yaml(WRITTEN), yaml(TAKEN));

            assertEquals(before, disk.saveToString());
            assertEquals(List.of(), result.added());
            assertEquals(List.of(), result.pending());
            assertEquals(List.of(), DefaultsMerge.merge(disk, result.reviewed(), yaml(TAKEN)).added(), "nor on the next start");
        }
    }

    @Test
    void anUntouchedBlockWaitsAsOneChangeAndCanBeKeptOrApplied() throws Exception {
        YamlConfiguration disk = yaml(WRITTEN);
        Result result = DefaultsMerge.merge(disk, yaml(WRITTEN), yaml(TAKEN));

        assertEquals(List.of("items.back"), result.pending().stream().map(Change::dotted).toList());
        assertEquals(yaml(WRITTEN).saveToString(), disk.saveToString());

        YamlConfiguration reviewed = result.reviewed();
        DefaultsMerge.keep(reviewed, result.pending().getFirst());
        Result kept = DefaultsMerge.merge(disk, reviewed, yaml(TAKEN));
        assertEquals(List.of(), kept.pending());
        assertEquals(yaml(WRITTEN).saveToString(), disk.saveToString());

        DefaultsMerge.apply(disk, result.reviewed(), result.pending().getFirst());
        assertTrue(DefaultsMerge.same(disk, yaml(TAKEN)));
    }

    @Test
    void aBlockTheOwnerDeletedDoesNotComeBackAsAComponent() throws Exception {
        YamlConfiguration disk = yaml("title: Mines\nitems:\n  info:\n    slot: 4\n");
        DefaultsMerge.merge(disk, yaml(WRITTEN), yaml(TAKEN));
        assertNull(at(disk, "items", "back"));
    }

    private static void untouchedThrough(YamlConfiguration disk, String... versions) throws Exception {
        String before = disk.saveToString();
        YamlConfiguration reviewed = yaml(versions[0]);
        for (int i = 1; i < versions.length; i++) {
            Result result = DefaultsMerge.merge(disk, reviewed, yaml(versions[i]), true);
            assertEquals(before, disk.saveToString(), "version " + (i + 1));
            assertEquals(List.of(), result.pending());
            reviewed = yaml(result.reviewed().saveToString());
        }
    }

    private static final String TAKEN_WITH_MORE = TAKEN.replace("    use: back\n", "    use: back\n    lore: [other]\n    slots: 48-49\n");

    /** The lore they deleted came back, and {@code slot} beside {@code slots} is a menu that does not open. */
    @Test
    void anEditedBlockIsLeftAloneOnEveryUpdateAfterTheFirst() throws Exception {
        untouchedThrough(yaml(WRITTEN.replace("    lore: [Click to go back]\n", "")), WRITTEN, TAKEN, TAKEN_WITH_MORE);
    }

    @Test
    void aBlockTheOwnerWroteOutByHandIsLeftAlone() throws Exception {
        untouchedThrough(yaml(WRITTEN.replace("    lore: [Click to go back]\n", "")), TAKEN, TAKEN_WITH_MORE);
    }

    @Test
    void aBlockWrittenOutAgainDoesNotBringBackWhatWasDeleted() throws Exception {
        untouchedThrough(yaml(WRITTEN.replace("    lore: [Click to go back]\n", "")), WRITTEN, TAKEN, WRITTEN, WRITTEN);
    }

    /** The gap that stays, for any key of any file: nothing remembers a default from two versions ago. */
    @Test
    void aDefaultRemovedAndShippedAgainLaterIsANewKey() throws Exception {
        String without = WRITTEN.replace("    lore: [Click to go back]\n", "");
        YamlConfiguration disk = yaml(without);
        Result gone = DefaultsMerge.merge(disk, yaml(WRITTEN), yaml(without));
        assertEquals(List.of("items.back.lore"), DefaultsMerge.merge(disk, gone.reviewed(), yaml(WRITTEN)).added().stream()
                .map(Change::dotted).toList());
    }

    @Test
    void useIsAnOrdinaryKeyWhereAMenuTakesNoComponent() throws Exception {
        String menu = "title: Hub\nitems:\n  axe:\n    slot: 1\ntexts:\n  buy: Buy\n";
        YamlConfiguration disk = yaml(menu.replace("Buy", "Mine"));
        Result result = DefaultsMerge.merge(disk, yaml(menu), yaml(menu + "  use: Use\n  sell: Sell\n"));
        assertEquals(List.of("texts.use", "texts.sell"), result.added().stream().map(Change::dotted).toList());
        assertEquals(List.of(), result.pending());
    }

    @Test
    void useIsAnOrdinaryKeyInAFileThatIsNotAMenu() throws Exception {
        YamlConfiguration disk = yaml("lines:\n  ban:\n    text: mine\n");
        Result result = DefaultsMerge.merge(disk, yaml("lines:\n  ban:\n    text: no\n"), yaml("lines:\n  ban:\n    text: no\n    use: stop\n"));
        assertEquals(List.of("lines.ban.use"), result.added().stream().map(Change::dotted).toList());
    }
}
