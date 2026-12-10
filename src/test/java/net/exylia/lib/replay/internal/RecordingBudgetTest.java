package net.exylia.lib.replay.internal;

import net.exylia.lib.task.TaskScheduler;
import org.bukkit.Location;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Every running recording shares one memory budget. */
class RecordingBudgetTest {

    private static Entity arrow() {
        UUID id = UUID.randomUUID();
        return (Entity) Proxy.newProxyInstance(Arrow.class.getClassLoader(), new Class<?>[]{Arrow.class},
                (p, m, a) -> switch (m.getName()) {
                    case "getUniqueId" -> id;
                    case "getType" -> EntityType.ARROW;
                    case "isValid" -> true;
                    default -> m.getReturnType() == boolean.class ? false : null;
                });
    }

    @Test
    void nobodyNewIsFollowedPastTheBudget() throws Exception {
        TaskScheduler scheduler = (TaskScheduler) Proxy.newProxyInstance(TaskScheduler.class.getClassLoader(),
                new Class<?>[]{TaskScheduler.class}, (p, m, a) -> null);
        Field field = Recording.class.getDeclaredField("HELD");
        field.setAccessible(true);
        AtomicLong held = (AtomicLong) field.get(null);
        long before = held.get();
        Recording recording = new Recording("test", new Location(null, 0, 64, 0), scheduler);
        try {
            Entity first = arrow();
            recording.follow(first);
            assertTrue(recording.follows(first.getUniqueId()));
            assertEquals(before + 64, Recording.held(), "its first arrays count");

            held.addAndGet(Recording.FRAME_BUDGET);
            Entity second = arrow();
            recording.follow(second);
            assertFalse(recording.follows(second.getUniqueId()), "refused past the budget");
            held.addAndGet(-Recording.FRAME_BUDGET);
        } finally {
            recording.cancel();
        }
        assertEquals(before, Recording.held(), "an ended recording gives its frames back");
    }

    @Test
    void tracksGrowByHalf() {
        MotionTrack.Builder track = new MotionTrack.Builder();
        track.put(0, 0, 0, 0, 0f, 0f, 0f, 20, 0);
        track.put(64, 0, 0, 0, 0f, 0f, 0f, 20, 0);
        assertEquals(96, track.capacity());
    }
}
