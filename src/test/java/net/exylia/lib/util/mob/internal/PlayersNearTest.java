package net.exylia.lib.util.mob.internal;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** A hunting mob reads the world's players, never an entity scan. */
class PlayersNearTest {

    private static Player player(Location[] at, GameMode mode) {
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
                (p, m, a) -> switch (m.getName()) {
                    case "getLocation" -> at[0].clone();
                    case "getGameMode" -> mode;
                    case "isDead" -> false;
                    case "hashCode" -> System.identityHashCode(p);
                    case "equals" -> p == a[0];
                    default -> null;
                });
    }

    @Test
    void onlyHuntablePlayersInsideTheSphere() {
        List<Player> players = new ArrayList<>();
        World world = (World) Proxy.newProxyInstance(World.class.getClassLoader(), new Class<?>[]{World.class},
                (p, m, a) -> m.getName().equals("getPlayers") ? players : null);
        Location centre = new Location(world, 0, 64, 0);
        Player near = player(new Location[]{new Location(world, 5, 64, 0)}, GameMode.SURVIVAL);
        Player corner = player(new Location[]{new Location(world, 9, 64, 9)}, GameMode.SURVIVAL);
        Player creative = player(new Location[]{new Location(world, 1, 64, 0)}, GameMode.CREATIVE);
        players.addAll(List.of(near, corner, creative));
        LivingEntity mob = (LivingEntity) Proxy.newProxyInstance(LivingEntity.class.getClassLoader(),
                new Class<?>[]{LivingEntity.class}, (p, m, a) -> switch (m.getName()) {
                    case "getLocation" -> centre.clone();
                    case "getWorld" -> world;
                    case "getNearbyEntities" -> throw new AssertionError("no entity scan");
                    default -> null;
                });
        assertEquals(List.of(near), MobEngine.playersNear(mob, 10));
    }
}
