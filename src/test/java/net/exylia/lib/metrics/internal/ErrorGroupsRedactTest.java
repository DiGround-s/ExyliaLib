package net.exylia.lib.metrics.internal;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class ErrorGroupsRedactTest {

    @Test
    void stripsHostsUrlsIpsAndUsers() {
        String out = ErrorGroups.redact("Cannot connect jdbc:mysql://db.example.com:3306/mc for user 'admin'@'10.0.0.5' "
                + "at 192.168.1.20:3306 via play.example.net:25565");
        for (String leak : new String[]{"example.com", "admin", "10.0.0.5", "192.168.1.20", "example.net", "jdbc"}) {
            assertFalse(out.contains(leak), out);
        }
    }

    @Test
    void keepsPlainMessages() {
        assertEquals("Index 3 out of bounds for length 2", ErrorGroups.redact("Index 3 out of bounds for length 2"));
    }
}
