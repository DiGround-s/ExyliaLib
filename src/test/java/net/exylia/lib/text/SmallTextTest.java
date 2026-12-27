package net.exylia.lib.text;

import net.exylia.lib.internal.LibrarySettings;
import net.exylia.lib.text.internal.TextEngine;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the small capitals switch: it changes the letters a player reads and
 * nothing else.
 *
 * <p>The cases that matter are the ones that fail silently. A rewritten
 * MiniMessage tag stops being a tag; a rewritten placeholder name stops
 * matching when its value is substituted, and the raw {@code %name%} reaches
 * chat. Both look like the feature working right up until someone reads the
 * screen.
 */
class SmallTextTest {

    private static final PlainTextComponentSerializer PLAIN =
            PlainTextComponentSerializer.plainText();

    @BeforeEach
    void setUp() {
        Colors.apply(new Palette());
        TextEngine.invalidate();
        TextEngine.smallText(true);
    }

    @AfterEach
    void tearDown() {
        TextEngine.smallText(false);
        TextEngine.invalidate();
    }

    private static String plain(String text) {
        return PLAIN.serialize(TextEngine.parse(text));
    }

    // ------------------------------------------------------------------
    // What it does
    // ------------------------------------------------------------------

    @Test
    @DisplayName("letters are drawn as small capitals")
    void lettersBecomeSmallCapitals() {
        assertEquals("ᴡᴇʟᴄᴏᴍᴇ", plain("WELCOME"));
    }

    @Test
    @DisplayName("accented letters keep their accent, as the lowercase letter")
    void accentedLettersKeepTheirAccent() {
        assertEquals("ᴇsᴛás ʙᴀɴᴇᴀᴅᴏ ñᴏ áéíóú", plain("ESTÁS BANEADO ÑO áéíóú"));
        assertEquals(plain("GÜNAYDIN ÇÖP ŁĄKA ŚĆŻŹ"), plain("günaydin çöp łąka śćżź"));
        assertEquals("łąᴋᴀ üçã ß", plain("ŁĄKA ÜÇÃ ß"));
        // Turkish: both dotted letters are the small I, the dotless one is itself.
        assertEquals("ɪı", plain("İı"));
        // Already small: unchanged, the glyph drawn for Q included.
        assertEquals("ǫᴜé", plain(plain("QUÉ")));
    }

    @Test
    @DisplayName("an accented letter is measured as the vanilla font draws it")
    void accentedWidths() {
        assertEquals(6, Centering.pixelWidth("ñ"));
        assertEquals(3, Centering.pixelWidth("Í"), "drawn í, two pixels and the gap");
        assertEquals(Centering.pixelWidth(TextEngine.parse("{primary}ÍÑŁæ")), Centering.pixelWidth("{primary}ÍÑŁæ"));
    }

    // ------------------------------------------------------------------
    // Per part: <normal> and <small>
    // ------------------------------------------------------------------

    @Test
    @DisplayName("<normal> leaves its letters, and only its letters, as written")
    void normalPart() {
        assertEquals("ᴀʙ Read Me ᴄᴅ", plain("ab <normal>Read Me</normal> cd"));
        assertEquals("ᴀ Bc", plain("a <normal>Bc"), "unclosed: to the end");
        assertEquals("ᴀ Bcᴅ", plain("a <NORMAL>Bc</NORMAL>d"), "names have no case, as in MiniMessage");
        assertEquals("ʜᴇʟʟᴏ World", plain("{primary}Hello {info}<normal>&lWorld"));
    }

    @Test
    @DisplayName("<small> draws small capitals with the switch off")
    void smallPart() {
        TextEngine.smallText(false);
        assertEquals("Read ᴍᴇ Now", plain("Read <small>Me</small> Now"));
        assertEquals("Read ᴍᴇ", PLAIN.serialize(Text.verbatim("Read <small>Me")));
        TextEngine.smallText(true);
        assertEquals("Read ᴍᴇ Now", PLAIN.serialize(Text.verbatim("Read <small>Me</small> Now")));
    }

    @Test
    @DisplayName("they nest and end as every other tag does")
    void partsNest() {
        assertEquals("ᴀ B ᴄ D ᴇ", plain("a <normal>B <small>c</small> D</normal> e"));
        assertEquals("Aʙ", plain("<b><normal>A</b>b"), "closing the tag around it closes it");
        assertEquals("Aʙ", plain("<normal>A<reset>b"));
        assertEquals("Aʙ", plain("<normal>A&rb"));
        assertEquals("ᴀ</normal>", plain("a</normal>"), "closing nothing is text");
        assertEquals("<normal>ᴀʙ", plain("\\<normal>ab"), "escaped is text");
    }

    @Test
    @DisplayName("colour, gradient, hover and click hold around and inside them")
    void partsKeepFormatting() {
        Component gradient = TextEngine.parse("<gradient:#8a51c4:#ff6b9d>Ab<normal>Cd</normal></gradient>");
        assertEquals("ᴀʙCd", PLAIN.serialize(gradient));
        assertEquals(TextColor.fromHexString("#8a51c4"), firstColor(gradient));
        assertTrue(gradient.toString().toLowerCase(java.util.Locale.ROOT).contains("#ff6b9d"), "it still reaches its last colour");

        Component click = TextEngine.parse("<click:run_command:'/kit Pvp'><normal>Go</normal> now</click>");
        assertEquals("Go ɴᴏᴡ", PLAIN.serialize(click));
        assertEquals("/kit Pvp", Text.clickValue(click.clickEvent()));

        Component hover = TextEngine.parse("<hover:show_text:'<red>One <normal>Two'>Name</hover>");
        assertEquals("ɴᴀᴍᴇ", PLAIN.serialize(hover), "what a hover's text opens ends with it");
        assertEquals("ᴏɴᴇ Two", PLAIN.serialize((Component) hover.hoverEvent().value()));
    }

    @Test
    @DisplayName("a value is drawn as the part it stands in")
    void valuesInParts() {
        assertEquals("ᴋɪᴛ Diamond ᴅɪᴀᴍᴏɴᴅ", Text.of("Kit <normal>%kit%</normal> %kit%")
                .withFormatted("%kit%", "<red>Diamond").plain());
        assertEquals("Cᴏʟᴏᴜʀᴇᴅ".substring(1), Text.of("%tag%").withColored("%tag%", "<red>Coloured").plain().substring(1));
        assertEquals("Coloured", Text.of("<normal>%tag%").withColored("%tag%", "<red>Coloured").plain());
        assertEquals("Diamond ᴋɪᴛ", Text.of("<gradient:#8a51c4:#ff6b9d><normal>%kit%</normal> kit</gradient>")
                .withFormatted("%kit%", "Diamond").plain());
        assertEquals("Alex ᴀʟᴇx", PLAIN.serialize(
                Text.component("<normal>%n%</normal> %n%", java.util.List.of("%n%", "Alex"))));
        TextEngine.smallText(false);
        assertEquals("ᴋɪᴛ ᴅɪᴀᴍᴏɴᴅ Steve Bob Diamond", Text.of("<small>Kit %kit% %name% %said%</small> %kit%")
                .withFormatted("%kit%", "<red>Diamond").with("%name%", "Steve").withVerbatim("%said%", "Bob").plain(),
                "a literal value and somebody's own words are never redrawn");
        assertEquals("ᴀʟᴇx", PLAIN.serialize(Text.component("<small>%n%", java.util.List.of("%n%", "Alex"))));
    }

    @Test
    @DisplayName("a value keeps the tags it was written with")
    void partsInsideAValue() {
        assertEquals("ᴋɪᴛ Read ᴍᴇ", Text.of("Kit %kit%").withFormatted("%kit%", "<normal>Read</normal> Me").plain());
    }

    @Test
    @DisplayName("the caches keep both looks of a tagged line apart")
    void partsAndCaches() {
        String line = "{primary}One <normal>Two</normal> <small>Three</small>";
        for (int pass = 0; pass < 2; pass++) {
            assertEquals("ᴏɴᴇ Two ᴛʜʀᴇᴇ", plain(line));
            assertEquals("One Two ᴛʜʀᴇᴇ", PLAIN.serialize(Text.verbatim(line)));
        }
        TextEngine.smallText(false);
        assertEquals("One Two ᴛʜʀᴇᴇ", plain(line));
    }

    @Test
    @DisplayName("what a player types cannot open either")
    void partsAreNotInjected() {
        String typed = "<small>Steve</small> <normal>x";
        assertEquals(typed, Text.of("%t%").with("%t%", typed).plain());
        assertEquals(typed, PLAIN.serialize(Text.colored(typed)), "a coloured value honours colours only");
        assertEquals(typed, PLAIN.serialize(Text.verbatim(Text.escape(typed))));
        assertEquals(typed, PLAIN.serialize(Text.verbatim(Text.safe(typed))));
        assertEquals("Steve x", Text.strip(typed), "stripped to the letters typed, not redrawn");
        TextEngine.smallText(false);
        assertEquals("Steve x", Text.strip(typed));
    }

    @Test
    @DisplayName("a command takes a value's words, not its small capitals")
    void commandsTakeTheWords() {
        Component line = Text.of("<click:run_command:'/clan join %c%'>Join</click>")
                .withFormatted("%c%", "<small>Wolves</small>").build();
        assertEquals("/clan join Wolves", Text.clickValue(line.clickEvent()));
    }

    @Test
    @DisplayName("tags take no width, and a centred line is measured as drawn")
    void partsAreMeasured() {
        for (String line : new String[] {"<normal>fill it</normal> fill", "fill <small>fill</small> &lfill", "<hover:show_text:'<normal>x'>fill</hover>"}) {
            assertEquals(Centering.pixelWidth(TextEngine.parse(line)), Centering.pixelWidth(line), line);
        }
        assertEquals(4, Lines.visibleLength("<normal>fill</normal>"));
        String centred = Text.of("[center]<normal>fill %a% till</normal>").withFormatted("%a%", "kill\nlittle").plain();
        for (String line : centred.split("\n")) {
            assertEquals(Centering.center("<normal>" + line.strip()).indexOf('<'),
                    line.length() - line.stripLeading().length(), line);
        }
    }

    @Test
    @DisplayName("verbatim text keeps its own letters, and its colours")
    void verbatimIsLeftAlone() {
        assertEquals("WELCOME", PLAIN.serialize(Text.verbatim("WELCOME")));
        assertEquals("hello there", PLAIN.serialize(Text.verbatim("{primary}hello there")));
        assertEquals("RED", PLAIN.serialize(Text.verbatim("&cRED")));
        // Colour survives; only the letters are left as written.
        assertEquals(TextColor.fromHexString("#8a51c4"), Text.verbatim("{primary}X").color());
    }

    @Test
    @DisplayName("one value keeps its letters while the line around it does not")
    void aVerbatimValueInASmallCapitalsLine() {
        assertEquals("ʟᴏᴏᴋs ʟɪᴋᴇ: Hello there!", PLAIN.serialize(
                Text.of("Looks like: %sample%").withVerbatim("%sample%", "<red>Hello there!").build()));
        // The ordinary kind still speaks in the server's accent.
        assertEquals("ʟᴏᴏᴋs ʟɪᴋᴇ: ʜᴇʟʟᴏ ᴛʜᴇʀᴇ!", PLAIN.serialize(
                Text.of("Looks like: %sample%").withFormatted("%sample%", "<red>Hello there!").build()));
        // And a literal value was never transformed to begin with.
        assertEquals("ʟᴏᴏᴋs ʟɪᴋᴇ: Hello there!", PLAIN.serialize(
                Text.of("Looks like: %sample%").with("%sample%", "Hello there!").build()));
    }

    @Test
    @DisplayName("verbatim and small capitals do not share a cached answer")
    void verbatimDoesNotPoisonTheCache() {
        assertEquals("ᴡᴇʟᴄᴏᴍᴇ", plain("{primary}WELCOME"));
        assertEquals("WELCOME", PLAIN.serialize(Text.verbatim("{primary}WELCOME")));
        assertEquals("ᴡᴇʟᴄᴏᴍᴇ", plain("{primary}WELCOME"));
    }

    @Test
    @DisplayName("case makes no difference, since both map to one glyph")
    void caseIsIrrelevant() {
        assertEquals(plain("welcome"), plain("WELCOME"));
        assertEquals(plain("WeLcOmE"), plain("welcome"));
    }

    @Test
    @DisplayName("an uppercased small capitals line is drawn small again")
    void uppercasedSmallCapitals() {
        String small = plain("TRUCO QUFR");
        assertEquals("ᴛʀᴜᴄᴏ ǫᴜғʀ", plain(small.toUpperCase(java.util.Locale.ROOT)));
    }

    @Test
    @DisplayName("s and x stay lowercase, as ExyliaCommons drew them")
    void lettersWithoutASmallCapital() {
        // Unicode has no small capital for these two. Commons drew lowercase
        // and the message files were written against that look.
        assertEquals("sᴛᴀx", plain("STAX"));
    }

    @Test
    @DisplayName("digits, punctuation and symbols are untouched")
    void nonLettersSurvive() {
        assertEquals("ʟᴠʟ 42 ➥ [1/3] ⏱", plain("LVL 42 ➥ [1/3] ⏱"));
    }

    @Test
    @DisplayName("turning it off restores ordinary capitals")
    void switchingItOff() {
        TextEngine.smallText(false);
        assertEquals("WELCOME", plain("WELCOME"));
        assertFalse(TextEngine.smallText());
    }

    @Test
    @DisplayName("on by default, since this is the Exylia look")
    void onByDefault() {
        // The default lives in the record, so a server with no config file
        // and a server that never touched the key both get the same screen.
        assertTrue(new LibrarySettings().smallText());
    }

    // ------------------------------------------------------------------
    // What it must not touch
    // ------------------------------------------------------------------

    @Test
    @DisplayName("a MiniMessage tag still works after the rewrite")
    void miniMessageTagsSurvive() {
        Component component = TextEngine.parse("<bold>WELCOME</bold>");
        assertEquals("ᴡᴇʟᴄᴏᴍᴇ", PLAIN.serialize(component));
        // Rewriting the tag itself would leave "<ʙᴏʟᴅ>" as literal text and
        // the line would not be bold.
        assertEquals(TextDecoration.State.TRUE,
                component.decoration(TextDecoration.BOLD));
    }

    @Test
    @DisplayName("a gradient tag with hex arguments still parses")
    void gradientSurvives() {
        Component component = TextEngine.parse("<gradient:#8a51c4:#ff6b9d>EXYLIA</gradient>");
        assertEquals("ᴇxʏʟɪᴀ", PLAIN.serialize(component));
        // A gradient colours each character separately, so a surviving tag
        // leaves several differently coloured parts. A broken one would leave
        // a single uncoloured run with the tag printed as text.
        assertNotEquals(null, firstColor(component));
        assertTrue(PLAIN.serialize(component).indexOf('<') < 0,
                "a broken gradient tag would reach the screen as text");
    }

    @Test
    @DisplayName("a palette token still resolves to its colour")
    void paletteTokensSurvive() {
        Component component = TextEngine.parse("{primary}WELCOME");
        assertEquals("ᴡᴇʟᴄᴏᴍᴇ", PLAIN.serialize(component));
        assertEquals(TextColor.fromHexString("#8a51c4"), firstColor(component));
    }

    @Test
    @DisplayName("a legacy code is still a code, not a letter")
    void legacyCodesSurvive() {
        // "&l" would otherwise become "&ʟ", which is no longer bold.
        Component component = TextEngine.parse("&lWELCOME");
        assertEquals("ᴡᴇʟᴄᴏᴍᴇ", PLAIN.serialize(component));
        assertEquals(TextDecoration.State.TRUE,
                component.decoration(TextDecoration.BOLD));
    }

    @Test
    @DisplayName("a legacy hex code keeps its digits")
    void legacyHexSurvives() {
        Component component = TextEngine.parse("&#8a51c4WELCOME");
        assertEquals("ᴡᴇʟᴄᴏᴍᴇ", PLAIN.serialize(component));
        assertEquals(TextColor.fromHexString("#8a51c4"), firstColor(component));
    }

    @Test
    @DisplayName("a placeholder name is left alone, so its value still matches")
    void placeholderNamesSurvive() {
        // This is the one that fails in silence. The value is substituted by
        // matching "%coins%" literally against the parsed component, so a
        // rewritten name never matches and the placeholder reaches the player.
        assertEquals("ᴄᴏɪɴs: %coins%", plain("COINS: %coins%"));
    }

    @Test
    @DisplayName("a lone percent is text, not the start of a placeholder")
    void loosePercentIsText() {
        // Swallowing to the end of the line here would leave a whole sentence
        // untransformed for the sake of one percent sign.
        assertEquals("100% ᴄʜᴀɴᴄᴇ", plain("100% CHANCE"));
    }

    @Test
    @DisplayName("substituted values are never transformed")
    void valuesAreNotTransformed() {
        // A player's name is data. Drawing "Steve" as "sᴛᴇᴠᴇ" makes the name
        // on screen differ from the one they type to be messaged.
        String result = Text.of("{letters}KILLED BY %player%")
                .with("%player%", "Steve")
                .plain();
        assertEquals("ᴋɪʟʟᴇᴅ ʙʏ Steve", result);
    }

    @Test
    @DisplayName("numbers substituted into a line stay readable")
    void numbersAreNotTransformed() {
        String result = Text.of("BALANCE: %coins%")
                .with("%coins%", 1500)
                .plain();
        assertEquals("ʙᴀʟᴀɴᴄᴇ: 1500", result);
    }

    // ------------------------------------------------------------------
    // Lifecycle
    // ------------------------------------------------------------------

    @Test
    @DisplayName("switching the style drops components cached in the other one")
    void togglingInvalidatesTheCache() {
        assertEquals("ᴡᴇʟᴄᴏᴍᴇ", plain("{primary}WELCOME"));
        TextEngine.smallText(false);
        // Without dropping the cache this still reads "ᴡᴇʟᴄᴏᴍᴇ": the entry was
        // built in the other style and is keyed only by the raw text.
        assertEquals("WELCOME", plain("{primary}WELCOME"));
    }

    @Test
    @DisplayName("the uncached path transforms the same as the cached one")
    void uncachedPathAgrees() {
        assertEquals(PLAIN.serialize(TextEngine.parse("{primary}WELCOME")),
                PLAIN.serialize(TextEngine.parseUncached("{primary}WELCOME")));
    }

    @Test
    @DisplayName("plain text with no formatting is transformed too")
    void plainFastPathIsTransformed() {
        // The scanner sends text with no '&', '{' or '<' straight to a plain
        // component, skipping the parser. Forgetting that path would leave
        // every unformatted lore line in normal capitals.
        assertEquals("ᴘʟᴀɪɴ ʟɪɴᴇ", plain("PLAIN LINE"));
    }

    // ------------------------------------------------------------------
    // Centring
    // ------------------------------------------------------------------

    @Test
    @DisplayName("a centred line is measured by the glyph that is drawn")
    void centringMeasuresTheDrawnGlyph() {
        // The vanilla font draws a small capital as wide as the capital, except
        // the small I (three pixels, as the capital I). Measured on a 1.21.4
        // client: the drawn glyph's width is what centring must use.
        int small = Centering.pixelWidth("welcome");
        TextEngine.smallText(false);
        int normal = Centering.pixelWidth("WELCOME");
        assertEquals(normal, small, "a small capital measures as its capital");
    }

    private static TextColor firstColor(Component component) {
        if (component.color() != null) {
            return component.color();
        }
        for (Component child : component.children()) {
            TextColor found = firstColor(child);
            if (found != null) {
                return found;
            }
        }
        return null;
    }
}
