package net.exylia.lib.clientmob.internal;

import org.bukkit.entity.EntityType;
import org.bukkit.entity.Mob;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The variants a client mob can be drawn as, by type: their names and the numbers the client knows them by. The
 * lists are in the client's own order (wool colour ids, axolotl, llama, parrot, fox and rabbit types, frog variants
 * temperate / warm / cold), so a name's index is what goes in the entity's metadata.
 */
final class MobVariants {

    private static final List<String> DYES = List.of("white", "orange", "magenta", "light_blue", "yellow", "lime", "pink",
            "gray", "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black");
    private static final Map<EntityType, List<String>> NAMES = Map.of(
            EntityType.SHEEP, DYES,
            EntityType.AXOLOTL, List.of("lucy", "wild", "gold", "cyan", "blue"),
            EntityType.LLAMA, List.of("creamy", "white", "brown", "gray"),
            EntityType.TRADER_LLAMA, List.of("creamy", "white", "brown", "gray"),
            EntityType.PARROT, List.of("red", "blue", "green", "cyan", "gray"),
            EntityType.FOX, List.of("red", "snow"),
            EntityType.RABBIT, List.of("brown", "white", "black", "black_and_white", "gold", "salt_and_pepper"),
            EntityType.FROG, List.of("temperate", "warm", "cold"));
    /** The killer bunny is rabbit type 99, past the others. */
    private static final int KILLER_BUNNY = 99;

    private MobVariants() {
    }

    /** Whether the type has variants this module draws. */
    static boolean has(EntityType type) {
        return NAMES.containsKey(type);
    }

    /**
     * The client's number for a variant of a type, or null when the type has no variant of that name. Names are
     * Minecraft's own, any case ({@code pink}, {@code blue}, {@code warm}, {@code salt_and_pepper}).
     */
    static @Nullable Integer id(EntityType type, String name) {
        List<String> names = NAMES.get(type);
        if (names == null) return null;
        String key = name.trim().toLowerCase(Locale.ROOT).replace(' ', '_').replace("minecraft:", "");
        if (type == EntityType.RABBIT && (key.equals("the_killer_bunny") || key.equals("killer"))) return KILLER_BUNNY;
        int at = names.indexOf(key);
        return at < 0 ? null : at;
    }

    /** The plain look, sent when a variant is taken off again. */
    static int plain() {
        return 0;
    }

    /** Puts a variant on a real entity through the server's own API. On the entity's thread. */
    static void apply(Mob mob, EntityType type, int id) {
        try {
            switch (type) {
                case SHEEP -> ((org.bukkit.entity.Sheep) mob).setColor(org.bukkit.DyeColor.values()[id]);
                case AXOLOTL -> ((org.bukkit.entity.Axolotl) mob).setVariant(org.bukkit.entity.Axolotl.Variant.values()[id]);
                case LLAMA, TRADER_LLAMA -> ((org.bukkit.entity.Llama) mob).setColor(org.bukkit.entity.Llama.Color.values()[id]);
                case PARROT -> ((org.bukkit.entity.Parrot) mob).setVariant(org.bukkit.entity.Parrot.Variant.values()[id]);
                case FOX -> ((org.bukkit.entity.Fox) mob).setFoxType(org.bukkit.entity.Fox.Type.values()[id]);
                case RABBIT -> ((org.bukkit.entity.Rabbit) mob).setRabbitType(id == KILLER_BUNNY
                        ? org.bukkit.entity.Rabbit.Type.THE_KILLER_BUNNY : org.bukkit.entity.Rabbit.Type.values()[id]);
                case FROG -> ((org.bukkit.entity.Frog) mob).setVariant(switch (id) {
                    case 1 -> org.bukkit.entity.Frog.Variant.WARM;
                    case 2 -> org.bukkit.entity.Frog.Variant.COLD;
                    default -> org.bukkit.entity.Frog.Variant.TEMPERATE;
                });
                default -> {
                }
            }
        } catch (RuntimeException | LinkageError unknown) {
            // A server whose API no longer has this variant: the mob keeps its plain look.
        }
    }
}
