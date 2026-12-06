package net.exylia.lib.hook.skill.internal;

import net.exylia.lib.task.TaskHandle;
import net.exylia.lib.task.TaskScheduler;
import net.exylia.lib.task.Tasks;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Level;

/**
 * The part of a suspension that is a state, not an event: the stats a skill
 * plugin gives (and the health, damage and defense they add) put to nothing
 * for as long as the player is suspended, and handed back after.
 *
 * <p>Each skill plugin is held through its own model, so its own bookkeeping
 * keeps working: a modifier is swapped for a twin worth nothing under the
 * same id, never removed. A plugin that drops or replaces one while the player
 * is held finds it where it left it; only the twins still standing are put
 * back. A skill plugin re-applies its stats whenever it likes, so a held
 * player is checked again every half second, on their own thread.
 */
@ApiStatus.Internal
final class StatHolds {

    /** One skill plugin's stats, held for a player and handed back. Called on the player's thread. */
    interface Hold {
        /** Puts whatever is not held yet to nothing; run again every half second. */
        void apply(Player player) throws Throwable;

        /** Hands back what {@link #apply} held; a no-op for a player it never held. */
        void undo(Player player) throws Throwable;

        /** Drops what is kept for a player without touching them: they are gone. */
        void forget(UUID player);
    }

    private record Hooked(String plugin, Hold hold, boolean[] failed) {
    }

    private static final long PERIOD_TICKS = 10L;

    private static final List<Hooked> HOLDS = new CopyOnWriteArrayList<>();
    private static final Map<UUID, TaskHandle> TIMERS = new ConcurrentHashMap<>();
    private static volatile @Nullable Plugin library;

    private StatHolds() {
    }

    static void start(Plugin owner) {
        library = owner;
        // Not a skill plugin: what a suspension asking for vanilla attributes holds, on any server.
        if (HOLDS.stream().noneMatch(hooked -> hooked.hold instanceof VanillaAttributes)) {
            HOLDS.add(new Hooked("Vanilla attributes", new VanillaAttributes(), new boolean[1]));
        }
    }

    /** Hooks the plugin's stats when it is one this knows; its name for the hooked list, or null. */
    static @Nullable String hook(Plugin plugin) {
        Plugin owner = library;
        if (owner == null) return null;
        String name = plugin.getName();
        if (HOLDS.stream().anyMatch(hooked -> hooked.plugin.equals(name))) return name;
        try {
            Hold hold = switch (name) {
                case "MythicLib" -> MythicStats.compile(plugin.getClass().getClassLoader());
                case "EcoSkills" -> EcoSkillsStats.compile(plugin.getClass().getClassLoader());
                case "AuraSkills" -> new AttributeStats(Map.of("auraskills", "AuraSkills"));
                case "Fabled" -> FabledHealth.compile(plugin.getClass().getClassLoader());
                default -> null;
            };
            if (hold == null) return null;
            HOLDS.add(new Hooked(name, hold, new boolean[1]));
            return name;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException changed) {
            owner.getLogger().log(Level.INFO, "Skill hooks: " + name + " stats are not held back during"
                    + " minigames, its API is not the one expected (" + changed + ").");
            return null;
        }
    }

    /** The player's first suspension: hold now, and keep holding until {@link #end}. */
    static void begin(UUID id) {
        Plugin owner = library;
        if (owner == null || !needsHolding(id)) return;
        Player player = Bukkit.getPlayer(id);
        if (player == null) return;
        TaskScheduler tasks = Tasks.of(owner);
        TaskHandle timer = tasks.runAtEntityTimer(player, 1L, PERIOD_TICKS, () -> applyAll(player));
        TaskHandle previous = TIMERS.put(id, timer);
        if (previous != null) previous.cancel();
        // A player entering on their own thread is held before the minigame heals them to full.
        if (tasks.isOwnedBy(player)) applyAll(player);
    }

    /** A skill plugin with stats on this server, or a suspension that asked for vanilla attributes. */
    private static boolean needsHolding(UUID id) {
        return SkillHookRuntime.isVanilla(id) || HOLDS.stream().anyMatch(hooked -> !(hooked.hold instanceof VanillaAttributes));
    }

    static void end(UUID id) {
        if (library == null || HOLDS.isEmpty()) return;
        Player player = Bukkit.getPlayer(id);
        if (player != null) {
            end(player);
        } else {
            forget(id);
        }
    }

    /** Hands everything back: inline on the player's thread, else as soon as it runs. */
    static void end(Player player) {
        TaskHandle timer = TIMERS.remove(player.getUniqueId());
        if (timer != null) timer.cancel();
        Plugin owner = library;
        if (owner == null) return;
        TaskScheduler tasks = Tasks.of(owner);
        if (tasks.isOwnedBy(player) || !owner.isEnabled()) {
            undoAll(player);
        } else {
            tasks.runAtEntity(player, () -> undoAll(player));
        }
    }

    static void forget(UUID id) {
        TaskHandle timer = TIMERS.remove(id);
        if (timer != null) timer.cancel();
        for (Hooked hooked : HOLDS) hooked.hold.forget(id);
    }

    private static void applyAll(Player player) {
        if (!player.isOnline() || !SkillHookRuntime.isSuspended(player.getUniqueId())) return;
        for (Hooked hooked : HOLDS) {
            if (hooked.failed[0]) continue;
            try {
                hooked.hold.apply(player);
            } catch (Throwable broken) {
                hooked.failed[0] = true;
                report(hooked, broken);
            }
        }
    }

    private static void undoAll(Player player) {
        for (Hooked hooked : HOLDS) {
            try {
                hooked.hold.undo(player);
            } catch (Throwable broken) {
                report(hooked, broken);
            } finally {
                hooked.hold.forget(player.getUniqueId());
            }
        }
    }

    private static void report(Hooked hooked, Throwable broken) {
        Plugin owner = library;
        if (owner == null) return;
        owner.getLogger().log(Level.WARNING, "Skill hooks: " + hooked.plugin + " stats could not be"
                + " held back or handed back; they are left to " + hooked.plugin + " from now on.", broken);
    }
}
