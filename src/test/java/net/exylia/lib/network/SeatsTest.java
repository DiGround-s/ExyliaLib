package net.exylia.lib.network;

import net.exylia.lib.FakePlayer;
import net.exylia.lib.FakeServer;
import net.exylia.lib.database.Databases;
import net.exylia.lib.database.internal.DatabaseRuntime;
import net.exylia.lib.database.internal.SqlSettings;
import net.exylia.lib.redis.Channels;
import net.exylia.lib.task.Tasks;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SeatsTest {

    private static Instance server(String name, int total, int queued, int max) {
        return new Instance(name, true, 20, new Instance.Load(total, 0),
                Map.of(Seats.queue("solo"), new Instance.Load(queued, max)), 0);
    }

    @Test
    void picksTheFullestFormingQueueThatStillFits() {
        List<Instance> all = List.of(server("a", 10, 3, 8), server("b", 2, 6, 8), server("c", 0, 0, 8));
        assertEquals("b", Seats.pick(all, "solo", 2).orElseThrow().server());
        assertEquals("a", Seats.pick(all, "solo", 3).orElseThrow().server(), "b has no room for three");
        assertEquals("c", Seats.pick(all, "solo", 6).orElseThrow().server(), "no queue fits: the emptiest idle one");
        assertTrue(Seats.pick(all, "solo", 9).isEmpty());
        assertTrue(Seats.pick(all, "duo", 1).isEmpty(), "nobody publishes that mode");
    }

    @Test
    void reservationsSurviveTheWire() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        Reservation sent = new Reservation("r1", "", "solo", "hunter", List.of(a, b));
        Reservation read = Reservation.parse("lobby-1", sent.encode());
        assertEquals(new Reservation("r1", "lobby-1", "solo", "hunter", List.of(a, b)), read);
        assertNull(Reservation.parse("lobby-1", new Reservation("r2", "", "solo", null, List.of(a)).encode()).note());
        assertNull(Reservation.parse("x", "r|solo||not-a-uuid"));
        assertNull(Reservation.parse("x", "r|solo|"));
    }

    @AfterEach
    void close() {
        Channels.releaseAll();
        Databases.releaseAll();
        Tasks.releaseAll();
        FakeServer.reset();
    }

    @Test
    void aGameServerHoldsSeatsAndHandsOverWhoArrived() {
        FakeServer.install();
        FakeServer.reset();
        Plugin plugin = FakeServer.newPlugin("SkyWars");
        DatabaseRuntime.installForTests(plugin, Map.of("*", SqlSettings.memory("h2", "seats" + UUID.randomUUID())));
        World world = FakeServer.newWorld("world");
        FakeServer.worlds(world);
        FakePlayer ann = new FakePlayer("Ann").at(new Location(world, 0, 64, 0));
        FakeServer.online(ann.player());
        UUID away = UUID.randomUUID();

        List<Reservation> asked = new ArrayList<>();
        List<List<Player>> handed = new ArrayList<>();
        Seats seats = Seats.of(plugin, Instances.of(plugin, "skywars"),
                () -> new SeatSettings(false, true, true, Duration.ofMillis(100)), SeatMessages::new)
                .onReserve(reservation -> {
                    asked.add(reservation);
                    return handed::add;
                });

        seats.reserve("lobby-1", new Reservation("r1", "", "solo", null, List.of(ann.player().getUniqueId(), away)).encode());
        assertEquals("lobby-1", asked.getFirst().lobby());
        assertTrue(seats.expecting(away));
        for (int i = 0; i < 40 && handed.isEmpty(); i++) {
            FakeServer.tick(5);
            try {
                Thread.sleep(10);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        assertEquals(List.of(List.of(ann.player())), handed);
        assertFalse(seats.expecting(away));

        Seats refusing = Seats.of(plugin, Instances.of(plugin, "skywars"),
                () -> new SeatSettings(false, false, true, Duration.ofMillis(100)), SeatMessages::new)
                .onReserve(reservation -> {
                    throw new AssertionError("not a game server: never asked");
                });
        refusing.reserve("lobby-1", new Reservation("r2", "", "solo", null, List.of(away)).encode());
        assertFalse(refusing.expecting(away));
    }
}
