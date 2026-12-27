package net.exylia.lib.ui;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ShelvesTest {

    private static final UiSection SECTION = new UiSection("shelves",
            Stream.of(IntStream.rangeClosed(10, 16), IntStream.rangeClosed(19, 25)).flatMap(IntStream::boxed).toList(),
            Map.of(), null, null, null);

    private static UiEntry row(String id, String template) {
        return UiEntry.of(id).template(template).build();
    }

    @Test
    void everyLineOpensWithItsSignAndIsFilledToTheEnd() {
        List<UiEntry> rows = new ArrayList<>();
        for (int i = 0; i < 7; i++) rows.add(row("mine" + i, i == 5 ? "selected" : null));
        rows.add(row("sold", "purchasable"));
        List<UiEntry> placed = Shelves.of(SECTION, rows, List.of("owned", "sale", "locked"),
                row -> "purchasable".equals(row.template()) ? "sale" : "owned");

        assertEquals(7, Shelves.width(SECTION));
        assertEquals(21, placed.size());
        assertEquals("shelf_owned", placed.get(0).template());
        assertEquals("mine5", placed.get(1).value(), "what is worn comes first");
        assertEquals("shelf_owned", placed.get(7).template(), "a shelf that goes on keeps its sign");
        assertEquals("shelf_gap", placed.get(9).template());
        assertEquals("shelf_sale", placed.get(14).template());
        List<UiEntry> goods = Shelves.goods(placed, row -> null);
        assertEquals(8, goods.size());
        assertEquals("selected", goods.get(0).values().get("row_template"), "the screen reads each state from its row");
        assertEquals("", goods.get(1).values().get("row_template"));
        assertEquals("purchasable", goods.get(7).values().get("row_template"));
    }

    @Test
    void anEmptyShelfIsNotDrawn() {
        assertEquals(List.of(), Shelves.of(SECTION, List.of(), List.of("owned"), row -> "owned"));
    }

    @Test
    void aRowNamingAnUnlistedShelfComesAfterTheListedOnes() {
        List<UiEntry> placed = Shelves.of(SECTION, List.of(row("odd", null), row("mine", "owned")), List.of("owned"),
                row -> "owned".equals(row.template()) ? "owned" : "other");

        assertEquals("shelf_owned", placed.get(0).template());
        assertEquals("shelf_other", placed.get(7).template());
    }
}
