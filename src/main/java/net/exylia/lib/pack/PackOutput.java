package net.exylia.lib.pack;

import org.jetbrains.annotations.NotNull;

/**
 * What a {@link PackContributor} writes into the pack while it is built.
 *
 * @since 1.764.0
 */
public interface PackOutput {

    /**
     * A file at its path in the pack, such as {@code assets/exylia/items/x.json}. Write under the {@code exylia}
     * namespace so nothing replaces another pack's files.
     */
    void put(@NotNull String path, byte @NotNull [] bytes);

    /**
     * Declares that the pack holds this asset at this version, for {@link ResourcePacks#holds}. A system that draws
     * something from the pack compares the fingerprint of what it would draw with the one the pack was built with,
     * so a changed asset is drawn the vanilla way until the new pack reaches the player, never as a missing texture.
     */
    void asset(@NotNull String key, @NotNull String fingerprint);

    /**
     * A picture as one character of the {@code exylia:ui} font, read back with {@link ResourcePacks#glyph}.
     *
     * @param key    what the renderer asks for later; also its file name, so keep it short and stable
     * @param png    the picture, a PNG
     * @param height how tall it is drawn, in font pixels (a line of text is 8)
     * @param ascent how far above the baseline its top sits, at most {@code height}
     */
    void glyph(@NotNull String key, byte @NotNull [] png, int height, int ascent);

    /** A line for {@code /exylialib pack}: something the pack could not hold the way it was asked. */
    void report(@NotNull String line);
}
