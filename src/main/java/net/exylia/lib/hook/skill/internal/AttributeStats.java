package net.exylia.lib.hook.skill.internal;

import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Vanilla attribute modifiers a skill plugin puts on the player (AuraSkills:
 * max health, luck, movement speed...), recognised by the namespace of their
 * key. Each is swapped for a twin worth nothing under the same key, so the
 * plugin removing or replacing it by key keeps working; only twins still in
 * place are handed back.
 */
@ApiStatus.Internal
final class AttributeStats implements StatHolds.Hold {

    private record Held(Attribute attribute, AttributeModifier original) {
    }

    /** Key namespace to the plugin that writes it. */
    private final Map<String, String> namespaces;
    private final Map<UUID, Map<List<Object>, Held>> held = new ConcurrentHashMap<>();

    AttributeStats(Map<String, String> namespaces) {
        this.namespaces = Map.copyOf(namespaces);
    }

    @Override
    public void apply(Player player) {
        Map<List<Object>, Held> mine = held.computeIfAbsent(player.getUniqueId(), ignored -> new ConcurrentHashMap<>());
        for (Attribute attribute : Registry.ATTRIBUTE) {
            AttributeInstance instance = player.getAttribute(attribute);
            if (instance == null) continue;
            for (AttributeModifier modifier : List.copyOf(instance.getModifiers())) {
                NamespacedKey key = modifier.getKey();
                if (modifier.getAmount() == 0.0d || !namespaces.containsKey(key.getNamespace())) continue;
                instance.removeModifier(modifier);
                instance.addModifier(new AttributeModifier(key, 0.0d, modifier.getOperation(),
                        modifier.getSlotGroup()));
                mine.put(List.of(attribute, key), new Held(attribute, modifier));
            }
        }
    }

    @Override
    public void undo(Player player) {
        Map<List<Object>, Held> mine = held.remove(player.getUniqueId());
        if (mine == null) return;
        for (Held one : mine.values()) {
            AttributeInstance instance = player.getAttribute(one.attribute);
            if (instance == null) continue;
            for (AttributeModifier current : List.copyOf(instance.getModifiers())) {
                // Still the twin: put the real one back. Anything else is the plugin's newer word.
                if (current.getKey().equals(one.original.getKey()) && current.getAmount() == 0.0d) {
                    instance.removeModifier(current);
                    instance.addModifier(one.original);
                }
            }
        }
    }

    @Override
    public void forget(UUID player) {
        held.remove(player);
    }
}
