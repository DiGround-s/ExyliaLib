package net.exylia.lib.command.lamp;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** How ExyliaLamp's arguments read names and ids, without a server. */
class ChoicesTest {

    private static final UUID STEVE = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final Map<String, String> ONLINE = Map.of(
            "steve", "Steve", "*bedrock_kid", "*Bedrock_Kid", ".dotted", ".Dotted");

    private static String find(String typed) {
        return Choices.player(typed, name -> ONLINE.get(name.toLowerCase()),
                id -> id.equals(STEVE) ? "Steve" : null);
    }

    @Test
    @DisplayName("Floodgate prefixes reach the parser whole, as one word")
    void bedrockNamesReadAsOneWord() throws CommandSyntaxException {
        StringReader reader = new StringReader("*Bedrock_Kid 3");
        assertEquals("*Bedrock_Kid", new TokenArgument().parse(reader));
        assertEquals(' ', reader.peek());
        assertEquals(".Dotted", new TokenArgument().parse(new StringReader(".Dotted")));
        assertEquals("Bedrock Kid", new TokenArgument().parse(new StringReader("\"Bedrock Kid\" 3")));
    }

    @Test
    @DisplayName("a player is found by exact name in any casing, Bedrock prefix included, or by id")
    void playersResolve() {
        assertEquals("Steve", find("sTeVe"));
        assertEquals("*Bedrock_Kid", find("*bedrock_kid"));
        assertEquals(".Dotted", find(".Dotted"));
        assertEquals("Steve", find(STEVE.toString()));
        assertNull(find("Stev"));
    }

    @Test
    @DisplayName("vanilla selectors and blanks find nobody")
    void selectorsRefused() {
        assertNull(find("@p"));
        assertNull(find("@a[limit=1]"));
        assertNull(find("@s"));
        assertNull(find(" "));
        assertTrue(Choices.isSelector("@e"));
    }

    @Test
    @DisplayName("an id typed in any casing answers in the set's own")
    void canonicalId() {
        List<String> ids = List.of("fire_fox", "Golem", "slime");
        assertEquals("Golem", Choices.canonical("golem", ids));
        assertEquals("fire_fox", Choices.canonical("FIRE_FOX", ids));
        assertNull(Choices.canonical("fox", ids));
    }

    @Test
    @DisplayName("a miss is answered with prefixes, then contains, then typos")
    void closest() {
        List<String> ids = List.of("fire_fox", "firefly", "ice_fox", "golem", "slime");
        assertEquals(List.of("fire_fox", "firefly"), Choices.closest("fire", ids, 5));
        assertEquals(List.of("fire_fox", "ice_fox"), Choices.closest("fox", ids, 5));
        assertEquals(List.of("golem"), Choices.closest("golme", ids, 5));
        assertEquals(List.of(), Choices.closest("dragon", ids, 5));
        assertEquals(1, Choices.closest("f", ids, 1).size());
    }

    @Test
    @DisplayName("a suggestion with a space is quoted so it comes back as one argument")
    void quoting() {
        assertEquals("Steve", Choices.quoted("Steve"));
        assertEquals("\"Bedrock Kid\"", Choices.quoted("Bedrock Kid"));
    }

    @Test
    @DisplayName("all and a bare * mean every one; a Bedrock name does not")
    void everyone() {
        assertTrue(Choices.isAll("*"));
        assertTrue(Choices.isAll("ALL"));
        assertTrue(!Choices.isAll("*Steve"));
        assertTrue(!Choices.isAll("alliance"));
    }
}
