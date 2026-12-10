package net.exylia.lib.request;

import net.exylia.lib.FakePlayer;
import net.exylia.lib.FakeServer;
import net.exylia.lib.task.Tasks;
import org.bukkit.Location;
import org.bukkit.World;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RequestsTest {

    private FakePlayer ann;
    private FakePlayer bob;
    private FakePlayer cy;
    private Requests<String> requests;

    @BeforeEach
    void setUp() {
        FakeServer.install();
        FakeServer.reset();
        World world = FakeServer.newWorld("world");
        FakeServer.worlds(world);
        ann = new FakePlayer("Ann").at(new Location(world, 0, 64, 0));
        bob = new FakePlayer("Bob").at(new Location(world, 1, 64, 0));
        cy = new FakePlayer("Cy").at(new Location(world, 2, 64, 0));
        FakeServer.online(ann.player(), bob.player(), cy.player());
        requests = Requests.of(FakeServer.newPlugin("Tpa"), "/tpa", Duration.ofSeconds(2), RequestMessages::new);
    }

    @AfterEach
    void tearDown() {
        Tasks.releaseAll();
        FakeServer.reset();
    }

    private static boolean told(FakePlayer player, String part) {
        FakeServer.tick(1);
        return player.messages().stream().anyMatch(line -> line.contains(part));
    }

    @Test
    void sendShowsButtonsAndAcceptHandsTheRequestBack() {
        assertTrue(requests.send(ann.player(), bob.player(), "here").isPresent());
        assertTrue(told(ann, "Request sent to Bob."));
        assertTrue(told(bob, "Ann sent you a request."));
        assertTrue(requests.send(ann.player(), bob.player(), "again").isEmpty(), "one per pair");
        assertTrue(told(ann, "still waiting"));
        assertTrue(requests.send(ann.player(), ann.player(), "self").isEmpty());

        requests.send(cy.player(), bob.player(), "there");
        assertEquals(List.of("Cy", "Ann"), requests.pendingFor(bob.player().getUniqueId()));
        assertEquals("there", requests.accept(bob.player(), null).orElseThrow().payload(), "newest first");
        assertTrue(told(cy, "Bob accepted your request."));
        assertEquals("here", requests.accept(bob.player(), "ann").orElseThrow().payload());
        assertTrue(requests.accept(bob.player(), "Ann").isEmpty(), "answered once");
        assertTrue(told(bob, "no request from Ann"));
    }

    @Test
    void declineCancelAndExpiry() {
        requests.send(ann.player(), bob.player(), "x");
        requests.decline(bob.player(), "Ann");
        assertTrue(told(ann, "Bob declined your request."));

        requests.send(ann.player(), bob.player(), "y");
        assertTrue(requests.cancel(ann.player(), null).isPresent());
        assertTrue(told(bob, "Ann withdrew their request."));
        assertTrue(requests.cancel(ann.player(), null).isEmpty());

        requests.send(ann.player(), cy.player(), "z");
        FakeServer.tick(45);
        assertTrue(told(ann, "Your request to Cy expired."));
        assertTrue(told(cy, "The request from Ann expired."));
        assertTrue(requests.to(cy.player().getUniqueId()).isEmpty());
    }

    @Test
    void quittingDropsEveryRequestOfThePlayer() {
        requests.send(ann.player(), bob.player(), "a");
        requests.send(cy.player(), ann.player(), "b");
        // The quit listener calls forget; Bukkit reaches the private listener with setAccessible, the fake cannot.
        requests.forget(ann.player().getUniqueId());
        assertTrue(requests.to(bob.player().getUniqueId()).isEmpty());
        assertTrue(requests.from(cy.player().getUniqueId()).isEmpty());
    }
}
