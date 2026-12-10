package net.exylia.lib.schematic.internal;

import net.exylia.lib.schematic.PasteOptions;
import org.bukkit.block.structure.Mirror;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SchematicTransformsTest {

    private static final Mirror[] MIRRORS = {Mirror.NONE, Mirror.LEFT_RIGHT, Mirror.FRONT_BACK};

    /** A 3 x 2 x 4 box whose every block has its own state, a chest at (2, 1, 3), origin offset {@code o}. */
    private static SpongeSchematic sample(int ox, int oy, int oz) {
        int w = 3, h = 2, l = 4;
        String[] palette = new String[w * h * l];
        SpongeSchematic.Indices blocks = SpongeSchematic.Indices.of(palette.length, palette.length);
        for (int i = 0; i < palette.length; i++) {
            palette[i] = "minecraft:test_" + i;
            blocks.set(i, i);
        }
        Map<Integer, SpongeSchematic.BlockEntity> entities = new HashMap<>();
        int chest = (1 * l + 3) * w + 2;
        entities.put(chest, new SpongeSchematic.BlockEntity("minecraft:chest", Map.of("Lock", "x")));
        return new SpongeSchematic(w, h, l, ox, oy, oz, new int[]{100, 64, 100}, 3953, palette, blocks,
                entities, List.of());
    }

    /** Where each state sits, relative to the paste location. */
    private static Map<String, String> placed(SpongeSchematic s) {
        Map<String, String> where = new HashMap<>();
        for (int y = 0; y < s.height(); y++) {
            for (int z = 0; z < s.length(); z++) {
                for (int x = 0; x < s.width(); x++) {
                    where.put(s.palette()[s.stateAt(s.index(x, y, z))],
                            (x + s.offsetX()) + "," + (y + s.offsetY()) + "," + (z + s.offsetZ()));
                }
            }
        }
        return where;
    }

    @Test
    @DisplayName("every block lands where PasteOptions.block says, for every turn and flip")
    void blocksLandWhereTheOptionsSay() {
        for (int[] offset : new int[][]{{0, 0, 0}, {-1, -1, -2}, {5, 0, -7}}) {
            SpongeSchematic in = sample(offset[0], offset[1], offset[2]);
            Map<String, String> before = placed(in);
            for (Mirror mirror : MIRRORS) {
                for (int turns = 0; turns < 4; turns++) {
                    PasteOptions options = PasteOptions.none().mirror(mirror).rotate(turns);
                    SpongeSchematic out = SchematicTransforms.transform(in, options, UnaryOperator.identity());
                    Map<String, String> after = placed(out);
                    assertEquals(before.size(), after.size());
                    before.forEach((state, at) -> {
                        String[] p = at.split(",");
                        int[] moved = options.block(Integer.parseInt(p[0]), Integer.parseInt(p[1]),
                                Integer.parseInt(p[2]));
                        assertEquals(moved[0] + "," + moved[1] + "," + moved[2], after.get(state),
                                options + " " + state);
                    });
                    boolean sideways = (turns & 1) == 1;
                    assertEquals(sideways ? in.length() : in.width(), out.width());
                    assertEquals(sideways ? in.width() : in.length(), out.length());
                    assertTrue(out.entities().isEmpty());
                }
            }
        }
    }

    @Test
    @DisplayName("a block entity moves with its block and keeps its data")
    void blockEntitiesMove() {
        SpongeSchematic in = sample(0, 0, 0);
        String chestState = in.palette()[in.stateAt(in.index(2, 1, 3))];
        SpongeSchematic out = SchematicTransforms.transform(in, PasteOptions.none().rotate(1),
                UnaryOperator.identity());
        assertEquals(1, out.blockEntities().size());
        Map.Entry<Integer, SpongeSchematic.BlockEntity> entry = out.blockEntities().entrySet().iterator().next();
        assertEquals(chestState, out.palette()[out.stateAt(entry.getKey())]);
        assertEquals("x", entry.getValue().data().get("Lock"));
    }

    @Test
    @DisplayName("states go through the mapper, and states that become the same share one palette id")
    void statesAreMappedAndMerged() {
        SpongeSchematic in = sample(0, 0, 0);
        SpongeSchematic out = SchematicTransforms.transform(in, PasteOptions.none().rotate(2),
                state -> state.endsWith("_1") || state.endsWith("_2") ? "minecraft:stone" : state);
        assertEquals(in.palette().length - 1, out.palette().length);
        int stones = 0;
        for (int i = 0; i < out.width() * out.height() * out.length(); i++) {
            if (out.palette()[out.stateAt(i)].equals("minecraft:stone")) {
                stones++;
            }
        }
        assertEquals(2, stones);
    }

    @Test
    @DisplayName("a transformed schematic survives being written and read back")
    void roundTrip() throws IOException {
        SpongeSchematic out = SchematicTransforms.transform(sample(-1, 0, -2),
                PasteOptions.none().mirror(Mirror.LEFT_RIGHT).rotate(3), UnaryOperator.identity());
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        out.write(bytes);
        SpongeSchematic back = SpongeSchematic.read(new ByteArrayInputStream(bytes.toByteArray()));
        assertEquals(placed(out), placed(back));
        assertEquals(out.blockEntities().keySet(), back.blockEntities().keySet());
    }
}
