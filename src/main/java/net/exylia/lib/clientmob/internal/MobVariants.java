package net.exylia.lib.clientmob.internal;

import org.bukkit.entity.EntityType;
import org.bukkit.entity.Mob;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The variants a client mob can be drawn as, by type: their names and the numbers the client knows them by. The
 * fixed lists are in the client's own order (wool colour ids, axolotl, llama, parrot, fox and rabbit types, frog
 * variants temperate / warm / cold, mooshroom red / brown, horse colours and markings, tropical fish patterns), so a
 * name's index is what goes in the entity's metadata. Cats, wolves and villagers are registry entries: their numbers
 * are read from the server's own registries, so data-driven ones and later versions are followed.
 *
 * <p>Compound variants pack into one int: a horse is {@code colour | markings << 8} (the client's own packing), a
 * tropical fish {@code size | pattern << 8 | body << 16 | pattern colour << 24} (likewise), a villager
 * {@code type | profession << 8 | level << 16}.
 */
final class MobVariants {

    private static final List<String> DYES = List.of("white", "orange", "magenta", "light_blue", "yellow", "lime", "pink",
            "gray", "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black");
    private static final List<String> HORSE_COLOURS = List.of("white", "creamy", "chestnut", "brown", "black", "gray",
            "dark_brown");
    private static final List<String> HORSE_MARKINGS = List.of("none", "white", "white_field", "white_dots", "black_dots");
    /** Small patterns, then large, in the client's order: index % 6 is the pattern, index / 6 the size. */
    static final List<String> FISH_PATTERNS = List.of("kob", "sunstreak", "snooper", "dasher", "brinely", "spotty",
            "flopper", "stripey", "glitter", "blockfish", "betty", "clayfish");
    private static final Map<EntityType, List<String>> NAMES = Map.ofEntries(
            Map.entry(EntityType.SHEEP, DYES),
            Map.entry(EntityType.AXOLOTL, List.of("lucy", "wild", "gold", "cyan", "blue")),
            Map.entry(EntityType.LLAMA, List.of("creamy", "white", "brown", "gray")),
            Map.entry(EntityType.TRADER_LLAMA, List.of("creamy", "white", "brown", "gray")),
            Map.entry(EntityType.PARROT, List.of("red", "blue", "green", "cyan", "gray")),
            Map.entry(EntityType.FOX, List.of("red", "snow")),
            Map.entry(EntityType.RABBIT, List.of("brown", "white", "black", "black_and_white", "gold", "salt_and_pepper")),
            Map.entry(EntityType.FROG, List.of("temperate", "warm", "cold")),
            Map.entry(EntityType.MOOSHROOM, List.of("red", "brown")));
    /** The killer bunny is rabbit type 99, past the others. */
    private static final int KILLER_BUNNY = 99;

    /** Registry entry names by network id, per {@code Registries} field; tests put their own. Failures are not kept. */
    static final Map<String, List<String>> REGISTRIES = new ConcurrentHashMap<>();
    static final String CAT = "CAT_VARIANT";
    static final String WOLF = "WOLF_VARIANT";
    static final String VILLAGER_TYPE = "VILLAGER_TYPE";
    static final String PROFESSION = "VILLAGER_PROFESSION";

    private MobVariants() {
    }

    /** Whether the type has variants this module draws. */
    static boolean has(EntityType type) {
        return NAMES.containsKey(type) || switch (type) {
            case HORSE, TROPICAL_FISH, CAT, WOLF, VILLAGER, ZOMBIE_VILLAGER -> true;
            default -> false;
        };
    }

    /**
     * The client's number for a variant of a type, or null when the type has no variant of that name (or its
     * registry cannot be read). Names are Minecraft's own, any case ({@code pink}, {@code warm}, {@code
     * salt_and_pepper}); compound ones are parts split by {@code /}: {@code chestnut/white_dots},
     * {@code clayfish/red/white}, {@code desert/librarian/3}.
     */
    static @Nullable Integer id(EntityType type, String name) {
        String key = key(name);
        List<String> names = NAMES.get(type);
        if (names != null) {
            if (type == EntityType.RABBIT && (key.equals("the_killer_bunny") || key.equals("killer"))) return KILLER_BUNNY;
            int at = names.indexOf(key);
            return at < 0 ? null : at;
        }
        String[] parts = key.split("/");
        return switch (type) {
            case HORSE -> horse(parts);
            case TROPICAL_FISH -> fish(parts);
            case CAT -> registryId(CAT, key);
            case WOLF -> registryId(WOLF, key);
            case VILLAGER, ZOMBIE_VILLAGER -> villager(parts);
            default -> null;
        };
    }

    /** The plain look, sent when a variant is taken off again: the type's vanilla default. */
    static int plain(EntityType type) {
        Integer id = switch (type) {
            case CAT -> registryId(CAT, "black");
            case WOLF -> registryId(WOLF, "pale");
            case VILLAGER, ZOMBIE_VILLAGER -> villager(new String[]{"plains"});
            default -> 0;
        };
        return id == null ? 0 : id;
    }

    private static String key(String name) {
        return name.trim().toLowerCase(Locale.ROOT).replace("minecraft:", "").replaceAll("\\s*/\\s*", "/")
                .replace(' ', '_');
    }

    private static @Nullable Integer horse(String[] parts) {
        if (parts.length > 2) return null;
        int colour = HORSE_COLOURS.indexOf(parts[0]);
        int markings = parts.length > 1 ? HORSE_MARKINGS.indexOf(parts[1]) : 0;
        return colour < 0 || markings < 0 ? null : colour | markings << 8;
    }

    /** {@code pattern[/body[/pattern colour]]}; colours default to white and gray. */
    private static @Nullable Integer fish(String[] parts) {
        if (parts.length > 3) return null;
        int pattern = FISH_PATTERNS.indexOf(parts[0]);
        int body = parts.length > 1 ? DYES.indexOf(parts[1]) : 0;
        int colour = parts.length > 2 ? DYES.indexOf(parts[2]) : DYES.indexOf("gray");
        if (pattern < 0 || body < 0 || colour < 0) return null;
        return pattern / 6 | pattern % 6 << 8 | body << 16 | colour << 24;
    }

    /** Type, profession and level 1-5 in any order, each optional: plains, no profession, level 1 by default. */
    private static @Nullable Integer villager(String[] parts) {
        List<String> types = registry(VILLAGER_TYPE);
        List<String> professions = registry(PROFESSION);
        if (types == null || professions == null) return null;
        int type = types.indexOf("plains");
        int profession = professions.indexOf("none");
        int level = 1;
        for (String part : parts) {
            if (types.contains(part)) type = types.indexOf(part);
            else if (professions.contains(part)) profession = professions.indexOf(part);
            else if (part.matches("[1-5]")) level = part.charAt(0) - '0';
            else return null;
        }
        if (type < 0 || profession < 0 || type > 0xFF || profession > 0xFF) return null;
        return type | profession << 8 | level << 16;
    }

    static int villagerType(int id) { return id & 0xFF; }

    static int villagerProfession(int id) { return id >> 8 & 0xFF; }

    static int villagerLevel(int id) { return Math.max(1, id >> 16 & 0xFF); }

    /** The name of a registry entry by its network id, or null. */
    static @Nullable String registryName(String registry, int id) {
        List<String> names = registry(registry);
        return names == null || id < 0 || id >= names.size() ? null : names.get(id);
    }

    private static @Nullable Integer registryId(String registry, String key) {
        List<String> names = registry(registry);
        int at = names == null ? -1 : names.indexOf(key);
        return at < 0 ? null : at;
    }

    /** A registry's entry names in network-id order, from the running server; null when it cannot be read. */
    static @Nullable List<String> registry(String field) {
        return REGISTRIES.computeIfAbsent(field, MobVariants::readRegistry);
    }

    private static @Nullable List<String> readRegistry(String field) {
        try {
            Object registry = registryObject(field);
            if (registry == null) return null;
            Class<?> registryClass = registry(registry);
            int count = (int) registryClass.getMethod("size").invoke(registry);
            java.lang.reflect.Method byId = registryClass.getMethod("byId", int.class);
            java.lang.reflect.Method getKey = registryClass.getMethod("getKey", Object.class);
            List<String> names = new ArrayList<>(count);
            for (int id = 0; id < count; id++) {
                Object entry = byId.invoke(registry, id);
                Object location = entry == null ? null : getKey.invoke(registry, entry);
                names.add(location == null ? "" : location.toString().replace("minecraft:", ""));
            }
            return List.copyOf(names);
        } catch (Throwable unreadable) {
            return null; // no server (tests) or a layout this cannot read: the type has no variants
        }
    }

    /** The running server's registry access, or null without a server. */
    static @Nullable Object registryAccess() {
        try {
            Object craft = org.bukkit.Bukkit.getServer();
            Object server = craft.getClass().getMethod("getServer").invoke(craft);
            return server.getClass().getMethod("registryAccess").invoke(server);
        } catch (Throwable noServer) {
            return null;
        }
    }

    /** The server's registry named by a {@code Registries} field, or null. */
    static @Nullable Object registryObject(String field) {
        try {
            Object access = registryAccess();
            if (access == null) return null;
            ClassLoader loader = access.getClass().getClassLoader();
            Class<?> registryClass = Class.forName("net.minecraft.core.Registry", false, loader);
            Object key = Class.forName("net.minecraft.core.registries.Registries", true, loader).getField(field).get(null);
            for (java.lang.reflect.Method m : access.getClass().getMethods()) {
                // lookupOrThrow since 1.21.2, registryOrThrow before; the overload that returns the registry itself.
                if ((m.getName().equals("lookupOrThrow") || m.getName().equals("registryOrThrow"))
                        && m.getParameterCount() == 1 && registryClass.isAssignableFrom(m.getReturnType())) {
                    return m.invoke(access, key);
                }
            }
            return null;
        } catch (Throwable unreadable) {
            return null;
        }
    }

    /** The {@code net.minecraft.core.Registry} interface, for calls on a registry object. */
    static Class<?> registry(Object registry) throws ClassNotFoundException {
        return Class.forName("net.minecraft.core.Registry", false, registry.getClass().getClassLoader());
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
                case MOOSHROOM -> ((org.bukkit.entity.MushroomCow) mob).setVariant(id == 1
                        ? org.bukkit.entity.MushroomCow.Variant.BROWN : org.bukkit.entity.MushroomCow.Variant.RED);
                case HORSE -> {
                    org.bukkit.entity.Horse horse = (org.bukkit.entity.Horse) mob;
                    horse.setColor(org.bukkit.entity.Horse.Color.values()[id & 0xFF]);
                    horse.setStyle(org.bukkit.entity.Horse.Style.values()[id >> 8 & 0xFF]);
                }
                case TROPICAL_FISH -> {
                    org.bukkit.entity.TropicalFish fish = (org.bukkit.entity.TropicalFish) mob;
                    fish.setPattern(org.bukkit.entity.TropicalFish.Pattern.values()[(id & 0xFF) * 6 + (id >> 8 & 0xFF)]);
                    fish.setBodyColor(org.bukkit.DyeColor.values()[id >> 16 & 0xFF]);
                    fish.setPatternColor(org.bukkit.DyeColor.values()[id >>> 24]);
                }
                case CAT -> ((org.bukkit.entity.Cat) mob).setCatType(entry(org.bukkit.Registry.CAT_VARIANT, CAT, id));
                case WOLF -> ((org.bukkit.entity.Wolf) mob).setVariant(entry(org.bukkit.Registry.WOLF_VARIANT, WOLF, id));
                case VILLAGER, ZOMBIE_VILLAGER -> {
                    org.bukkit.entity.Villager.Type kind = entry(org.bukkit.Registry.VILLAGER_TYPE, VILLAGER_TYPE, villagerType(id));
                    org.bukkit.entity.Villager.Profession job = entry(org.bukkit.Registry.VILLAGER_PROFESSION, PROFESSION,
                            villagerProfession(id));
                    if (mob instanceof org.bukkit.entity.Villager villager) {
                        villager.setVillagerType(kind);
                        villager.setProfession(job);
                        villager.setVillagerLevel(villagerLevel(id));
                        // Experience keeps a profession that has no job site.
                        if (villager.getVillagerExperience() < 1) villager.setVillagerExperience(1);
                    } else if (mob instanceof org.bukkit.entity.ZombieVillager zombie) {
                        zombie.setVillagerType(kind);
                        zombie.setVillagerProfession(job);
                    }
                }
                default -> {
                }
            }
        } catch (RuntimeException | LinkageError unknown) {
            // A server whose API no longer has this variant: the mob keeps its plain look.
        }
    }

    /** The API's entry for a network id; throws (caught by apply) when the name is unknown there. */
    private static <T extends org.bukkit.Keyed> T entry(org.bukkit.Registry<T> registry, String field, int id) {
        String name = registryName(field, id);
        T value = name == null ? null : registry.get(java.util.Objects.requireNonNull(org.bukkit.NamespacedKey.fromString(name)));
        if (value == null) throw new IllegalStateException("unknown " + field + " " + id);
        return value;
    }
}
