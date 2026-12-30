package net.exylia.lib.screen.internal;

import org.bukkit.Location;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BoardSeatTest {

    @Test
    void sitsAheadOfTheEyesFacingBack() {
        // Yaw 0 looks south (+z): the board stands 2 blocks south, facing north, upright whatever the pitch.
        Location seat = BoardSeat.ahead(new Location(null, 0, 65, 0, 0, 70), 2);
        assertEquals(0, seat.getX(), 1e-9);
        assertEquals(2, seat.getZ(), 1e-9);
        assertEquals(65, seat.getY(), 1e-9);
        assertEquals(180, Math.abs(seat.getYaw()), 1e-4);
        assertEquals(0, seat.getPitch(), 1e-9);
        // Yaw 90 looks west (-x).
        Location west = BoardSeat.ahead(new Location(null, 0, 65, 0, 90, 0), 2);
        assertEquals(-2, west.getX(), 1e-9);
        assertEquals(0, west.getZ(), 1e-9);
    }

    @Test
    void followsOnlyPastAWalkOrATurn() {
        assertFalse(BoardSeat.strayed(0.8 * 0.8, 20));
        assertTrue(BoardSeat.strayed(1.6 * 1.6, 0));
        assertTrue(BoardSeat.strayed(0, 60));
        assertTrue(BoardSeat.strayed(0, -60));
        // 350 degrees of difference is 10 degrees the other way round.
        assertFalse(BoardSeat.strayed(0, 350));
    }

    @Test
    void theCrosshairMeetsThePanelWhereItLooks() {
        // Eyes at the origin looking south at a panel 2.6 away: right of them is west, up is up.
        BoardSeat seat = BoardSeat.of(new Location(null, 0, 65, 0, 0, 0), 2.6, 1);
        double[] middle = seat.aim(0, 65, 0, 0, 0, 0);
        assertEquals(0, middle[0], 1e-6);
        assertEquals(0, middle[1], 1e-6);
        double[] right = seat.aim(0, 65, 0, 45, 0, 0);
        assertEquals(2.6, right[0], 1e-3, "turned right, the pointer goes right");
        double[] up = seat.aim(0, 65, 0, 0, -45, 0);
        assertEquals(2.6, up[1], 1e-3, "looking up, the pointer goes up");
        // A point drawn there is met there, whichever way the board faces.
        for (float yaw : new float[]{0, 37, 90, -140}) {
            BoardSeat turned = BoardSeat.of(new Location(null, 3, 65, -7, yaw, 0), 2.6, 1);
            var at = turned.point(1, 0.5);
            double dx = at.getX() - 3, dy = at.getY() - 65, dz = at.getZ() + 7;
            double[] met = turned.aim(3, 65, -7, (float) Math.toDegrees(Math.atan2(-dx, dz)),
                    (float) -Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz))), 0);
            assertEquals(1, met[0], 1e-3);
            assertEquals(0.5, met[1], 1e-3);
        }
    }

    @Test
    void nothingIsMetLookingAwayOrFromBehind() {
        BoardSeat seat = BoardSeat.of(new Location(null, 0, 65, 0, 0, 0), 2.6, 1);
        org.junit.jupiter.api.Assertions.assertNull(seat.aim(0, 65, 0, 180, 0, 0));
        org.junit.jupiter.api.Assertions.assertNull(seat.aim(0, 65, 0, 90, 0, 0));
        org.junit.jupiter.api.Assertions.assertNull(seat.aim(0, 65, 5, 180, 0, 0), "from behind it");
    }

    @Test
    void theTurnIsOneASpawnCanCarry() {
        BoardSeat seat = BoardSeat.of(new Location(null, 0, 65, 0, 40.3f, 0), 2.6, 1);
        assertEquals(0, seat.yaw() * 256 / 360 % 1, 1e-4);
    }
}
