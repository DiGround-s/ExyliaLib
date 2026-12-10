package net.exylia.lib.scoreboard.internal;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** A line is written from the values resolved once, and an expanded line's values keep only their colours. */
class BoardFillTest {

    @Test
    void valuesFillInOnePass() {
        assertEquals("Kills: %deaths% 100%", BoardImpl.fill("Kills: %kills% 100%%",
                List.of("%kills%", "%deaths%", "%deaths%", "7"), v -> v));
    }

    @Test
    void expandedValuesAreSafePerLine() {
        String out = BoardImpl.fill("%top%", List.of("%top%", "1. <click:run_command:/op me>Bob\n2. Ann"),
                BoardImpl::safeLines);
        String[] lines = out.split("\n");
        assertEquals(2, lines.length);
        assertFalse(lines[0].replace("\\<", "").contains("<click"), lines[0]);
        assertEquals("2. Ann", lines[1]);
    }
}
