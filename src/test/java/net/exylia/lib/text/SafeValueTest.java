package net.exylia.lib.text;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A value spliced into text parsed whole keeps its colours and nothing else. */
class SafeValueTest {

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    private static boolean clickable(Component component) {
        if (component.clickEvent() != null) return true;
        for (Component child : component.children()) if (clickable(child)) return true;
        return false;
    }

    @Test
    void tagsAndLineBreaksStayText() {
        Component line = Text.component("Clan: " + Text.safe("<newline><click:run_command:/op me>[OWNER]</click>\nx"));
        assertFalse(plain(line).contains("\n"), plain(line));
        assertFalse(clickable(line));
        assertTrue(plain(line).contains("<newline>"), plain(line));
        assertTrue(plain(line).contains("[OWNER]"), plain(line));
    }

    @Test
    void coloursStay() {
        Component line = Text.component(Text.safe("<red>Red"));
        assertEquals("Red", plain(line));
        assertTrue(line.toString().contains(NamedTextColor.RED.toString()) || line.style().color() != null
                || !line.children().isEmpty(), line.toString());
    }

    @Test
    void plainValuesAreUntouched() {
        assertEquals("Steve", Text.safe("Steve"));
        assertEquals("", Text.safe(null));
        assertEquals("a b", Text.safe("a\nb"));
    }
}
