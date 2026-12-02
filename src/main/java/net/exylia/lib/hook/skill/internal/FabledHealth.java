package net.exylia.lib.hook.skill.internal;

import net.exylia.lib.platform.Attributes;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;

import java.lang.reflect.Method;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Fabled's class health. Fabled writes it as the base value of the player's
 * max health rather than as a modifier, so it is put back to the vanilla
 * default while the player is held, and Fabled recomputes it on the way out.
 *
 * <p>A base value Fabled did not write (a minigame's kit, another plugin) is
 * left alone: only the exact value Fabled would set is taken as Fabled's.
 */
@ApiStatus.Internal
final class FabledHealth implements StatHolds.Hold {

    private final Method data;
    private final Method maxHealth;
    private final Method update;
    private final Method settings;
    private final Method modifiesHealth;

    private final Set<UUID> held = ConcurrentHashMap.newKeySet();

    private FabledHealth(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> fabled = Class.forName("studio.magemonkey.fabled.Fabled", true, loader);
        Class<?> playerData = Class.forName("studio.magemonkey.fabled.api.player.PlayerData", true, loader);
        data = fabled.getMethod("getData", org.bukkit.OfflinePlayer.class);
        settings = fabled.getMethod("getSettings");
        modifiesHealth = settings.getReturnType().getMethod("isModifyHealth");
        maxHealth = playerData.getMethod("getMaxHealth");
        update = playerData.getMethod("updateHealth", Player.class);
    }

    static FabledHealth compile(ClassLoader loader) throws ReflectiveOperationException {
        return new FabledHealth(loader);
    }

    @Override
    public void apply(Player player) throws Throwable {
        if (!(boolean) modifiesHealth.invoke(settings.invoke(null))) return;
        AttributeInstance health = player.getAttribute(Attributes.MAX_HEALTH);
        Object playerData = data.invoke(null, player);
        if (health == null || playerData == null) return;
        double fabled = (double) maxHealth.invoke(playerData);
        double base = health.getBaseValue();
        if (base == health.getDefaultValue() || Math.abs(base - fabled) > 1.0e-6) return;
        health.setBaseValue(health.getDefaultValue());
        held.add(player.getUniqueId());
    }

    @Override
    public void undo(Player player) throws Throwable {
        if (!held.remove(player.getUniqueId())) return;
        Object playerData = data.invoke(null, player);
        if (playerData != null) update.invoke(playerData, player);
    }

    @Override
    public void forget(UUID player) {
        held.remove(player);
    }
}
