package net.exylia.lib.api.capture;

import org.jetbrains.annotations.NotNull;

/**
 * One of a conquest's capture boxes.
 *
 * @param name          what players read, unique within the conquest ("Red")
 * @param color         its colour as {@code #rrggbb}, for the marker and the board
 * @param box           where it is
 * @param captureMillis how long a clan holds it alone to score
 * @param points        what one capture is worth
 * @since 3.16.0
 */
public record ConquestPoint(@NotNull String name,
                            @NotNull String color,
                            @NotNull CaptureBox box,
                            long captureMillis,
                            int points) {
}
