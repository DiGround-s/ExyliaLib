package net.exylia.lib.text;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/** A screen's whole context handed to one line substitutes what the line names, and only that. */
class WithAllTest {

    private static Map<String, String> context() {
        Map<String, String> values = new LinkedHashMap<>();
        for (int index = 0; index < 20; index++) values.put("key" + index, "v" + index);
        values.put("name", "Steve");
        values.put("coins", "12");
        return values;
    }

    @Test
    void substitutesTheNamedValuesAmongMany() {
        Text line = Text.of("%name% has %coins% coins, %name%!%coins%%name%")
                .withAll(context(), Set.of(), Set.of());
        assertEquals("Steve has 12 coins, Steve!12Steve", line.plain());
    }

    @Test
    void aLineNamingNoneOfThemIsTheSameText() {
        Text plain = Text.of("Nothing here: 100% sure, %unknown_thing%");
        assertSame(plain, plain.withAll(context(), Set.of(), Set.of()));
    }

    @Test
    void aValueBringingInANameStillGetsItSubstituted() {
        Map<String, String> values = new LinkedHashMap<>(context());
        values.put("outer", "%tint%");
        values.put("tint", "#ff0000");
        String template = "<color:%outer%>%coins%</color>";
        Text every = Text.of(template);
        for (Map.Entry<String, String> entry : values.entrySet()) {
            every = every.with('%' + entry.getKey() + '%', entry.getValue());
        }
        Text line = Text.of(template).withAll(values, Set.of(), Set.of());
        assertEquals(every.build(), line.build());
    }

    @Test
    void aNameInsideAnotherWordIsNotOneOfThem() {
        Text line = Text.of("%names% %name").withAll(context(), Set.of(), Set.of());
        assertEquals("%names% %name", line.plain());
    }
}
