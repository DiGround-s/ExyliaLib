package net.exylia.lib.text;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class LinesOmitTest {

    @Test
    void dropsOnlyTheLinesThatMentionOmit() {
        assertEquals("a\nc", Lines.dropOmitted("a\nb " + Lines.OMIT + "\nc"));
        assertEquals("", Lines.dropOmitted(Lines.OMIT));
        assertEquals("plain", Lines.dropOmitted("plain"));
        assertNull(Lines.dropOmitted(null));
    }
}
