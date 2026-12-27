package net.exylia.lib.ui.internal;

import net.exylia.lib.FakeServer;
import net.exylia.lib.item.Item;
import net.exylia.lib.item.Items;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Two keys are alternatives when the item reader, given both, answers as if only one were there. The pairs are found by
 * asking it, so a spelling it learns later is checked here without anybody listing it.
 */
class ComponentSpellingsTest {

    /** Something each key can be read from; the first that changes the item is the one used. */
    private static final List<Object> VALUES = List.of("%x%", 7, true, false, List.of("a:b"), List.of("HIDE_ENCHANTS"),
            List.of("GENERIC_ARMOR|1"), List.of(Map.of("type", "SPEED")),
            Map.of("pattern", "SILENCE", "material", "GOLD"), Map.of("base_type", "HEALING"), Map.of("base_color", "RED"),
            Map.of("SHARPNESS", 2));

    /** What has to be there for other keys to be read at all, and the block the keys are in. */
    private record Place(Map<String, Object> given, String block) { }

    private static final List<Place> PLACES = List.of(new Place(Map.of(), ""),
            new Place(Map.of("force-consumable", true), ""), new Place(Map.of("potion.color", "RED"), "potion."),
            new Place(Map.of("potion.base_type", "HEALING"), "potion."));

    @BeforeEach
    void setUp() {
        FakeServer.install();
        FakeServer.reset();
    }

    @Test
    @DisplayName("what is written wins over a component in every pair of keys the reader takes for one")
    void everyPair() {
        Set<String> pairs = new TreeSet<>();
        Set<String> dead = new TreeSet<>();
        Set<String> reached = new TreeSet<>();
        for (Place place : PLACES) {
            Item bare = read(place.given());
            Map<String, List<Object>> keys = new LinkedHashMap<>();
            for (String key : asked(place)) {
                if (place.given().containsKey(key)) continue;
                List<Object> values = VALUES.stream().filter(one -> !read(with(place, key, one)).equals(bare)).toList();
                if (values.isEmpty()) dead.add(key);
                else keys.put(key, values);
            }
            reached.addAll(keys.keySet());
            for (String one : keys.keySet()) {
                for (String other : keys.keySet()) {
                    if (one.equals(other) || !hides(place, one, keys.get(one), other, keys.get(other))) continue;
                    pairs.add(one + " > " + other);
                    check(place, one, keys.get(one).getFirst(), other, keys.get(other).getFirst());
                    check(place, other, keys.get(other).getFirst(), one, keys.get(one).getFirst());
                }
            }
        }
        dead.removeAll(reached);
        assertEquals(Set.of(), dead, "the reader asks for a key no value here reaches: add one to VALUES or a PLACE");
        System.out.println(pairs.size() + " pairs: " + pairs);
        for (String known : List.of("hide-tooltip > hide_tooltip", "glow > glowing", "color > leather_color", "potion > potion_color",
                "potion.base_type > potion.base", "banner_design > banner_patterns", "consumable-time > consumable_time")) {
            assertTrue(pairs.contains(known), known + " in " + pairs);
        }
    }

    /** Whether the reader ignores {@code other} once {@code one} is there, whatever the two are worth. */
    private static boolean hides(Place place, String one, List<Object> values, String other, List<Object> others) {
        for (Object value : values) {
            Map<String, Object> first = with(place, one, value);
            for (Object under : others) {
                Map<String, Object> both = new LinkedHashMap<>(first);
                both.put(other, under);
                if (!read(both).equals(read(first))) return false;
            }
        }
        return true;
    }

    private static void check(Place place, String below, Object component, String above, Object written) {
        MemoryConfiguration catalogue = section(prefixed(with(place, below, component), "one."));
        Map<String, Object> menu = new LinkedHashMap<>(prefixed(with(place, above, written), "items.a."));
        menu.put("items.a.use", "one");
        menu.put("items.a.slot", 0);
        ConfigurationSection out = MenuComponents.of((where, problem) -> { }, catalogue).expand(section(menu), (where, problem) -> { });
        assertTrue(!keysOf(out.getConfigurationSection("items.a"), place).contains(below.substring(place.block().length())),
                above + " in the menu leaves the component's " + below);
        assertEquals(read(with(place, above, written)), Items.parse(out.getConfigurationSection("items.a"), (where, problem) -> { }));
    }

    private static Set<String> keysOf(ConfigurationSection item, Place place) {
        return (place.block().isEmpty() ? item : item.getConfigurationSection("potion")).getKeys(false);
    }

    private static Map<String, Object> with(Place place, String key, Object value) {
        Map<String, Object> out = new LinkedHashMap<>(place.given());
        out.put(key, value);
        return out;
    }

    private static Map<String, Object> prefixed(Map<String, Object> keys, String prefix) {
        Map<String, Object> out = new LinkedHashMap<>();
        keys.forEach((key, value) -> out.put(prefix + key, value));
        return out;
    }

    private static Item read(Map<String, Object> keys) {
        return Items.parse(section(keys), (where, problem) -> { });
    }

    private static MemoryConfiguration section(Map<String, Object> keys) {
        MemoryConfiguration out = new MemoryConfiguration();
        keys.forEach((key, value) -> {
            if (value instanceof Map<?, ?> nested) out.createSection(key, nested);
            else out.set(key, value);
        });
        return out;
    }

    /** Every key the reader looks for in that block. */
    private static List<String> asked(Place place) {
        List<String> keys = new ArrayList<>();
        Items.parse(recording(section(place.given()), "", keys), (where, problem) -> { });
        return keys.stream().distinct().filter(key -> place.block().isEmpty() ? key.indexOf('.') < 0 : key.startsWith(place.block())).toList();
    }

    private static ConfigurationSection recording(ConfigurationSection real, String path, List<String> keys) {
        InvocationHandler handler = (proxy, method, args) -> {
            try {
                Object answer = method.invoke(real, args);
                if (args != null && args[0] instanceof String key) {
                    keys.add(path + key);
                    if (answer instanceof ConfigurationSection child) return recording(child, path + key + ".", keys);
                }
                return answer;
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            }
        };
        return (ConfigurationSection) Proxy.newProxyInstance(ComponentSpellingsTest.class.getClassLoader(),
                new Class<?>[]{ConfigurationSection.class}, handler);
    }
}
