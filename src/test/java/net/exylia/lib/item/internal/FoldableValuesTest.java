package net.exylia.lib.item.internal;

import net.exylia.lib.text.Lines;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A value the renderer skips folding is exactly what folding would have given back. */
class FoldableValuesTest {

    private static final List<String> VALUES = Arrays.asList(
            "", "plain", "a<nl>b", "<nl>", "a<nl><nl>b<nl>", "100%", "{accent}Name", "back\\slash",
            "a\nb", "a\r\nb", "a\rb", "a\\nb", "\\n", "\n", "x\\", "\\", "n\\", null);

    @Test
    void whatIsNotFoldableFoldsToItself() {
        for (String value : VALUES) {
            String folded = Lines.join(Lines.split(value));
            if (!ItemRenderer.foldable(value)) {
                assertEquals(value, folded, "skipped but folding changes: " + value);
            } else {
                assertTrue(value == null || !folded.equals(value), "folds to itself yet marked foldable: " + value);
            }
        }
    }
}
