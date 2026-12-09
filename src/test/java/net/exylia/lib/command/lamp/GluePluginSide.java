package net.exylia.lib.command.lamp;

import org.bukkit.plugin.java.JavaPlugin;
import revxrsal.commands.Lamp;
import revxrsal.commands.annotation.Command;
import revxrsal.commands.bukkit.actor.BukkitCommandActor;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Plugin code as a plugin writes it. {@link ExyliaLampGlueTest} defines this class in a loader with its own copy of
 * Lamp, the way a Lukittu loader that still lists Lamp in {@code libraries:} does.
 */
public final class GluePluginSide {

    private GluePluginSide() {
    }

    public static Object build(JavaPlugin plugin, AtomicReference<Object> seen) {
        Lamp<BukkitCommandActor> lamp = ExyliaLamp.of(plugin)
                .ids("kind", () -> List.of("alpha", "beta"))
                .configure(seen::set)
                .build();
        return lamp;
    }

    public static Object register(JavaPlugin plugin, Object handler) {
        return ExyliaLamp.of(plugin).ids("kind", () -> List.of("alpha")).register(handler);
    }

    public static final class Unknown {
        @Command("gluetest2")
        public void run(BukkitCommandActor actor, @Ids("nothing") String kind) {
        }
    }
}
