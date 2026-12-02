package net.exylia.lib.hook.skill.internal;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * MythicLib's stats, which MMOCore classes and attributes, MMOItems gear and
 * every other MythicLib plugin feed: max health, damage, defense, critical
 * strikes, dodge, speed...
 *
 * <p>Every stat modifier is swapped for a twin worth nothing (same id, key,
 * type, slot and source), so each stat reads its base value and MythicLib's
 * own handlers bring the vanilla attributes (max health first) down with it.
 * A plugin removing its modifiers by key or id while the player is held
 * removes the twins, and those stay gone.
 */
@ApiStatus.Internal
final class MythicStats implements StatHolds.Hold {

    /** One modifier held: the stat instance it sits on, and the twin standing in for it. */
    private record Held(Object instance, UUID id, Object original, Object twin) {
    }

    private final Method has;
    private final Method get;
    private final Method statMap;
    private final Method instances;
    private final Method modifiers;
    private final Method modifier;
    private final Method register;
    private final Method buffer;
    private final Method id;
    private final Method key;
    private final Method stat;
    private final Method value;
    private final Method type;
    private final Method slot;
    private final Method source;
    private final Constructor<?> twin;

    /** Player to the instance and id of each modifier held, with the twin that replaced it. */
    private final Map<UUID, Map<List<Object>, Held>> held = new ConcurrentHashMap<>();

    private MythicStats(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> data = Class.forName("io.lumine.mythic.lib.api.player.MMOPlayerData", true, loader);
        Class<?> map = Class.forName("io.lumine.mythic.lib.api.stat.StatMap", true, loader);
        Class<?> instance = Class.forName("io.lumine.mythic.lib.api.stat.StatInstance", true, loader);
        Class<?> statModifier = Class.forName("io.lumine.mythic.lib.api.stat.modifier.StatModifier", true, loader);
        Class<?> playerModifier = Class.forName("io.lumine.mythic.lib.player.modifier.PlayerModifier", true, loader);
        Class<?> modifierType = Class.forName("io.lumine.mythic.lib.player.modifier.ModifierType", true, loader);
        Class<?> equipmentSlot = Class.forName("io.lumine.mythic.lib.api.player.EquipmentSlot", true, loader);
        Class<?> modifierSource = Class.forName("io.lumine.mythic.lib.player.modifier.ModifierSource", true, loader);
        has = data.getMethod("has", UUID.class);
        get = data.getMethod("get", UUID.class);
        statMap = data.getMethod("getStatMap");
        instances = map.getMethod("getInstances");
        buffer = map.getMethod("bufferUpdates", Runnable.class);
        modifiers = instance.getMethod("getModifiers");
        modifier = instance.getMethod("getModifier", UUID.class);
        register = instance.getMethod("registerModifier", statModifier);
        id = playerModifier.getMethod("getUniqueId");
        key = playerModifier.getMethod("getKey");
        slot = playerModifier.getMethod("getSlot");
        source = playerModifier.getMethod("getSource");
        stat = statModifier.getMethod("getStat");
        value = statModifier.getMethod("getValue");
        type = statModifier.getMethod("getType");
        twin = statModifier.getConstructor(UUID.class, String.class, String.class, double.class, modifierType,
                equipmentSlot, modifierSource);
    }

    static MythicStats compile(ClassLoader loader) throws ReflectiveOperationException {
        return new MythicStats(loader);
    }

    @Override
    public void apply(Player player) throws Throwable {
        UUID uuid = player.getUniqueId();
        if (!(boolean) has.invoke(null, uuid)) return;
        Object map = statMap.invoke(get.invoke(null, uuid));
        Map<List<Object>, Held> mine = held.computeIfAbsent(uuid, ignored -> new ConcurrentHashMap<>());
        List<Runnable> swaps = new ArrayList<>();
        for (Object instance : (Collection<?>) instances.invoke(map)) {
            for (Object current : List.copyOf((Collection<?>) modifiers.invoke(instance))) {
                if ((double) value.invoke(current) == 0.0d) continue;
                UUID modifierId = (UUID) id.invoke(current);
                Held previous = mine.get(List.of(instance, modifierId));
                if (previous != null && previous.twin == current) continue;
                Object stand = twin.newInstance(modifierId, key.invoke(current), stat.invoke(current), 0.0d,
                        type.invoke(current), slot.invoke(current), source.invoke(current));
                mine.put(List.of(instance, modifierId), new Held(instance, modifierId, current, stand));
                swaps.add(() -> invoke(register, instance, stand));
            }
        }
        if (!swaps.isEmpty()) {
            // One stat update per instance instead of one per modifier.
            buffer.invoke(map, (Runnable) () -> swaps.forEach(Runnable::run));
        }
    }

    @Override
    public void undo(Player player) throws Throwable {
        Map<List<Object>, Held> mine = held.remove(player.getUniqueId());
        UUID uuid = player.getUniqueId();
        if (mine == null || mine.isEmpty() || !(boolean) has.invoke(null, uuid)) return;
        List<Runnable> restores = new ArrayList<>();
        for (Held one : mine.values()) {
            // A twin replaced or removed by its plugin means the modifier changed while held.
            if (modifier.invoke(one.instance, one.id) == one.twin) {
                restores.add(() -> invoke(register, one.instance, one.original));
            }
        }
        Object map = statMap.invoke(get.invoke(null, uuid));
        buffer.invoke(map, (Runnable) () -> restores.forEach(Runnable::run));
    }

    @Override
    public void forget(UUID player) {
        held.remove(player);
    }

    private static void invoke(Method method, Object target, Object argument) {
        try {
            method.invoke(target, argument);
        } catch (ReflectiveOperationException failed) {
            throw new IllegalStateException(failed);
        }
    }
}
