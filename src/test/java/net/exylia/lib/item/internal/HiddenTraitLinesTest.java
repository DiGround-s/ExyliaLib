package net.exylia.lib.item.internal;

import net.exylia.lib.FakeServer;
import net.exylia.lib.item.Appearance;
import net.exylia.lib.item.Item;
import org.bukkit.Color;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** "Upgrade: ..." and "Dyed" on armour: hidden on icons, and on what a player keeps only when the file says so. */
class HiddenTraitLinesTest {

    private static final Set<ItemFlag> BOTH = EnumSet.of(ItemFlag.HIDE_ARMOR_TRIM, ItemFlag.HIDE_DYE);

    private static Item read(String yaml) throws Exception {
        YamlConfiguration file = new YamlConfiguration();
        file.loadFromString(yaml);
        return ItemReader.read(file, (where, problem) -> { });
    }

    private static Set<ItemFlag> hidden(String yaml, boolean icon) throws Exception {
        return ItemRenderer.hiddenTraitLines(read(yaml).appearance(), icon);
    }

    @Test
    @DisplayName("an icon hides both unless its file shows them")
    void icons() throws Exception {
        String chestplate = "material: LEATHER_CHESTPLATE\ncolor: '#ff0000'\narmor_trim:\n  pattern: dune\n  material: gold\n";
        assertEquals(BOTH, hidden(chestplate, true));
        assertEquals(BOTH, hidden(chestplate + "hide-attributes: true\n", true));
        assertTrue(hidden(chestplate + "hide-attributes: false\n", true).isEmpty());
        assertEquals(Set.of(ItemFlag.HIDE_DYE),
                hidden(chestplate + "hide-attributes: false\nflags: [HIDE_DYE, HIDE_ENCHANTS]\n", true));
    }

    @Test
    @DisplayName("an item a player keeps hides them only when its file says so")
    void givenItems() throws Exception {
        String boots = "material: LEATHER_BOOTS\ncolor: '#ff0000'\n";
        assertTrue(hidden(boots, false).isEmpty(), "the default says nothing about it");
        assertEquals(BOTH, hidden(boots + "hide_attributes: true\n", false));
        assertEquals(Set.of(ItemFlag.HIDE_DYE), hidden(boots + "flags: [HIDE_DYE]\n", false));
        assertEquals(List.of(), read("material: STONE\nhide-attributes: true\n").appearance().flags(),
                "an item with neither keeps the flags it wrote");
    }

    @Test
    @DisplayName("an icon that hides more than the given item is not shared with it")
    void theCacheIsNotShared() throws Exception {
        assertTrue(ItemRenderer.hidesMoreAsIcon(read("material: LEATHER_BOOTS\ncolor: '#ff0000'\n")));
        assertFalse(ItemRenderer.hidesMoreAsIcon(read("material: LEATHER_BOOTS\ncolor: '#ff0000'\nhide-attributes: true\n")));
        assertFalse(ItemRenderer.hidesMoreAsIcon(read("material: STONE\n")));
        assertFalse(ItemRenderer.hidesMoreAsIcon(Item.of("STONE").appearance(Appearance.PLAIN).build()));
    }

    /** Up to 1.21.4: a dye flag is a field of the dye, dropped when the meta is set without one. */
    private static final class Leather extends ItemStack {
        private Color colour;
        private boolean hidden;

        @Override
        public ItemMeta getItemMeta() {
            Color[] now = {colour};
            boolean[] flag = {hidden};
            return (ItemMeta) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {LeatherArmorMeta.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "setColor" -> {
                            now[0] = (Color) args[0];
                            yield null;
                        }
                        case "getColor" -> now[0];
                        case "addItemFlags" -> {
                            flag[0] |= List.of((ItemFlag[]) args[0]).contains(ItemFlag.HIDE_DYE);
                            yield null;
                        }
                        case "hasItemFlag" -> flag[0];
                        default -> FakeServer.defaultValue(method.getReturnType());
                    });
        }

        @Override
        public boolean setItemMeta(ItemMeta meta) {
            colour = ((LeatherArmorMeta) meta).getColor();
            hidden = colour != null && meta.hasItemFlag(ItemFlag.HIDE_DYE);
            return true;
        }
    }

    @Test
    @DisplayName("the flag is written together with the dye it hides")
    void theFlagSurvives() throws Exception {
        Item boots = read("material: LEATHER_BOOTS\ncolor: '#ff0000'\n");
        for (boolean icon : new boolean[] {true, false}) {
            Leather item = new Leather();
            ItemMeta early = item.getItemMeta();
            early.addItemFlags(ItemFlag.HIDE_DYE);
            item.setItemMeta(early);
            assertFalse(item.hidden, "set before the dye exists it is lost");
            TraitApplier.apply(item, boots.traits(), null, value -> value,
                    ItemRenderer.hiddenTraitLines(boots.appearance(), icon), (where, problem) -> { });
            assertEquals(Color.RED, item.colour);
            assertEquals(icon, item.hidden);
        }
    }
}
