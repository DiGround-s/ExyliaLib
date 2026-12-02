package net.exylia.lib.hook.skill.internal;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * EcoSkills' stats (health, defense, strength, crit chance, speed...), held
 * through EcoSkills' own stat modifiers: one multiplying each stat by zero.
 * They live in EcoSkills' memory only, so nothing it saves is touched.
 */
@ApiStatus.Internal
final class EcoSkillsStats implements StatHolds.Hold {

    private final Object stats;
    private final Method values;
    private final Method statId;
    private final Method add;
    private final Method remove;
    private final Method find;
    private final Constructor<?> modifier;
    private final Object multiply;

    /** Player to the ids of the modifiers added to them. */
    private final Map<UUID, Set<UUID>> held = new ConcurrentHashMap<>();

    private EcoSkillsStats(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> registry = Class.forName("com.willfp.ecoskills.stats.Stats", true, loader);
        Class<?> stat = Class.forName("com.willfp.ecoskills.stats.Stat", true, loader);
        Class<?> api = Class.forName("com.willfp.ecoskills.api.EcoSkillsAPI", true, loader);
        Class<?> statModifier = Class.forName("com.willfp.ecoskills.api.modifiers.StatModifier", true, loader);
        Class<?> operation = Class.forName("com.willfp.ecoskills.api.modifiers.ModifierOperation", true, loader);
        stats = registry.getField("INSTANCE").get(null);
        values = registry.getMethod("values");
        statId = stat.getMethod("getId");
        add = api.getMethod("addStatModifier", Player.class, statModifier);
        remove = api.getMethod("removeStatModifier", Player.class, UUID.class);
        find = api.getMethod("getStatModifier", Player.class, UUID.class);
        modifier = statModifier.getConstructor(UUID.class, stat, double.class, operation);
        multiply = operation.getMethod("valueOf", String.class).invoke(null, "MULTIPLY");
    }

    static EcoSkillsStats compile(ClassLoader loader) throws ReflectiveOperationException {
        return new EcoSkillsStats(loader);
    }

    @Override
    public void apply(Player player) throws Throwable {
        Set<UUID> mine = held.computeIfAbsent(player.getUniqueId(), ignored -> ConcurrentHashMap.newKeySet());
        // Every pass: a reload of EcoSkills can bring stats that did not exist before.
        for (Object stat : (Collection<?>) values.invoke(stats)) {
            UUID id = UUID.nameUUIDFromBytes(("exylialib:skill-hold:" + statId.invoke(stat))
                    .getBytes(StandardCharsets.UTF_8));
            if (find.invoke(null, player, id) != null) continue;
            add.invoke(null, player, modifier.newInstance(id, stat, 0.0d, multiply));
            mine.add(id);
        }
    }

    @Override
    public void undo(Player player) throws Throwable {
        Set<UUID> mine = held.remove(player.getUniqueId());
        if (mine == null) return;
        for (UUID id : mine) remove.invoke(null, player, id);
    }

    @Override
    public void forget(UUID player) {
        held.remove(player);
    }
}
