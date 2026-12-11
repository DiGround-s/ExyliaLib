package net.exylia.lib.region;

/**
 * Standard policies matching the deployed Exylia Commons region keys and defaults.
 *
 * <p>The {@code exylia} namespace is a stable ownership namespace for shared Exylia policies. Key
 * values remain exactly compatible with Commons.
 *
 * @since 1.23.0
 */
public final class CommonRegionPolicies {
    public static final PolicyKey<Boolean> PVP = bool("pvp", true);
    public static final PolicyKey<Boolean> BUILD = bool("build", true);
    public static final PolicyKey<Boolean> BREAK = bool("break", true);
    public static final PolicyKey<Boolean> INTERACT = bool("interact", true);
    public static final PolicyKey<Boolean> PLAYER_BUILD_ONLY = bool("player_build_only", false);
    /**
     * Explosions break only the blocks a player placed, and leave the map's alone.
     *
     * <p>The explosion itself still happens: players and entities still take its damage
     * and knockback, and blocks players built still go. Only the map's own blocks are
     * taken out of its block list. Enforced by {@link PluginRegions#enforce()} over every
     * region of the owner at the block, whatever its audience says: an explosion has no
     * player to ask about, and the map is the map whoever lit the fuse.
     *
     * @since 1.536.0
     */
    public static final PolicyKey<Boolean> EXPLOSION_PLAYER_BLOCKS_ONLY =
            bool("explosion_player_blocks_only", false);
    /**
     * A player's projectile launched inside the region is removed once it leaves the
     * region's footprint, or a minute after launch.
     *
     * <p>Thrown out of an arena, an arrow, pearl or wind charge flies on until it reaches
     * chunks that load but no longer tick, and hangs there: saved with the chunk and
     * loaded again whenever someone comes near. Enforced by {@link PluginRegions#enforce()}
     * for the players its audience accepts. Off by default, so a survival spawn still
     * lets a pearl out; arenas turn it on. Tridents are exempt, since removing one
     * deletes the player's item.
     *
     * @since 1.792.0
     */
    public static final PolicyKey<Boolean> PROJECTILES_STAY_INSIDE = bool("projectiles_stay_inside", false);
    public static final PolicyKey<Boolean> ALLOWED_BLOCKS_ONLY = bool("allowed_blocks_only", false);
    public static final PolicyKey<Boolean> BREAKABLE_BLOCKS_ONLY = bool("breakable_blocks_only", false);
    public static final PolicyKey<Boolean> TEMPORARY_BLOCKS = bool("temporary_blocks", false);
    /**
     * How long a temporary block lasts, in seconds; zero disables the removal.
     *
     * <p>Commons carried this as a field on the region object rather than as a flag,
     * which meant every consumer had to read it from somewhere else and enforce the
     * lifetime itself. Declaring it as a policy is what lets the library own the
     * whole behaviour: a region states how long its blocks last, and they last that
     * long without any consumer code.
     */
    public static final PolicyKey<Integer> TEMPORARY_BLOCKS_SECONDS =
            PolicyKey.of(new RegionId("exylia", "temporary_blocks_seconds"), Integer.class, 0);
    /**
     * The highest block Y a player may place a block or pour a bucket at; zero means
     * no limit. Absolute, so it survives an arena copy pasted at another X or Z.
     *
     * @since 1.429.0
     */
    public static final PolicyKey<Integer> BUILD_MAX_Y =
            PolicyKey.of(new RegionId("exylia", "build_max_y"), Integer.class, 0);
    public static final PolicyKey<Boolean> RE_GIVE_BLOCKS = bool("re_give_blocks", false);
    public static final PolicyKey<Boolean> REGION_MEMBERS_ONLY = bool("region_members_only", false);
    public static final PolicyKey<Boolean> ENTRY = bool("entry", true);
    public static final PolicyKey<Boolean> EXIT = bool("exit", true);
    public static final PolicyKey<Boolean> ITEM_DROP = bool("item_drop", true);
    public static final PolicyKey<Boolean> ITEM_PICKUP = bool("item_pickup", true);
    public static final PolicyKey<Boolean> FALL_DAMAGE = bool("fall_damage", true);
    /**
     * The materials a player may place while {@link #ALLOWED_BLOCKS_ONLY} holds.
     *
     * <p>Commons kept the list on the region object and every consumer copied it into
     * a private field; as a policy it is persisted with the region and read by
     * {@link PluginRegions#enforce()}.
     *
     * @since 1.201.0
     */
    public static final PolicyKey<MaterialSet> ALLOWED_BLOCKS = materials("allowed_blocks");
    /**
     * The materials a player may break while {@link #BREAKABLE_BLOCKS_ONLY} holds.
     *
     * @since 1.201.0
     */
    public static final PolicyKey<MaterialSet> BREAKABLE_BLOCKS = materials("breakable_blocks");

    private CommonRegionPolicies() { }

    /**
     * Every boolean policy here under the name ExyliaCommons' {@code RegionFlag} enum gave it
     * ({@code PVP}, {@code ITEM_DROP}), in declaration order.
     *
     * <p>The id of each key is that name in lower case, so this is a lookup, not a conversion.
     * Rows written by Commons keep the spelling they were written with; see {@link StoredRegion}.
     *
     * @return an immutable, ordered map from upper-case name to key
     * @since 1.785.0
     */
    public static @org.jetbrains.annotations.NotNull java.util.Map<String, PolicyKey<Boolean>> commonsNames() {
        return CommonsNames.BY_NAME;
    }

    /**
     * The boolean policy an ExyliaCommons flag name refers to.
     *
     * @param name the stored name, any casing
     * @return the key, or {@code null} for a name no shared policy answers to
     * @since 1.785.0
     */
    public static @org.jetbrains.annotations.Nullable PolicyKey<Boolean> byCommonsName(
            @org.jetbrains.annotations.Nullable String name) {
        return name == null ? null : CommonsNames.BY_NAME.get(name.toUpperCase(java.util.Locale.ROOT));
    }

    /** Built on first use, after every key above exists. */
    private static final class CommonsNames {
        private static final java.util.Map<String, PolicyKey<Boolean>> BY_NAME = build(
                PVP, BUILD, BREAK, INTERACT, PLAYER_BUILD_ONLY, EXPLOSION_PLAYER_BLOCKS_ONLY,
                ALLOWED_BLOCKS_ONLY, BREAKABLE_BLOCKS_ONLY, TEMPORARY_BLOCKS, RE_GIVE_BLOCKS,
                REGION_MEMBERS_ONLY, ENTRY, EXIT, ITEM_DROP, ITEM_PICKUP, FALL_DAMAGE);

        @SafeVarargs
        private static java.util.Map<String, PolicyKey<Boolean>> build(PolicyKey<Boolean>... keys) {
            java.util.Map<String, PolicyKey<Boolean>> byName = new java.util.LinkedHashMap<>();
            for (PolicyKey<Boolean> key : keys) {
                byName.put(key.id().value().toUpperCase(java.util.Locale.ROOT), key);
            }
            return java.util.Collections.unmodifiableMap(byName);
        }

        private CommonsNames() { }
    }

    private static PolicyKey<Boolean> bool(String value, boolean defaultValue) {
        return PolicyKey.of(new RegionId("exylia", value), Boolean.class, defaultValue);
    }

    private static PolicyKey<MaterialSet> materials(String value) {
        return PolicyKey.of(new RegionId("exylia", value), MaterialSet.class, MaterialSet.empty());
    }
}
