package net.exylia.lib.pack;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.jetbrains.annotations.NotNull;

/**
 * A picture the pack draws as one character.
 *
 * @param font   the font it is in, {@code exylia:ui}
 * @param text   the character
 * @param width  the picture's width, in its own pixels
 * @param height the picture's height, in its own pixels
 * @since 1.764.0
 */
public record PackGlyph(@NotNull Key font, @NotNull String text, int width, int height) {

    /** The character in its font, white, so the picture keeps its own colours. */
    public @NotNull Component component() {
        return Component.text(text).font(font).color(NamedTextColor.WHITE);
    }
}
