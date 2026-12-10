package net.exylia.lib.pack;

import net.exylia.lib.pack.internal.PackServer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.util.List;

/**
 * The library's optional resource pack, one for every system that can draw with it: model bones, screen pictures,
 * chest menu backgrounds.
 *
 * <pre>{@code
 * ResourcePacks.contribute("myplugin:badges", out -> out.glyph("myplugin/badge", png, 16, 12));
 *
 * PackGlyph badge = ResourcePacks.glyph(viewer, "myplugin/badge");
 * Component shown = badge != null ? badge.component() : pixelBadge;   // the vanilla way otherwise
 * }</pre>
 *
 * <p>Set in {@code plugins/ExyliaLib/pack.yml} ({@link PackSettings}); off by default. Whether to draw from the pack is
 * decided per viewer: Bedrock players, clients older than 1.21.4 and players who declined the pack are drawn the
 * vanilla way. Every read is a memory lookup, safe from any thread. See {@code docs/pack.md}.
 *
 * @since 1.764.0
 */
public final class ResourcePacks {

    /** How the pack reaches players. */
    public enum Mode {
        /** No pack: everything is drawn the vanilla way. */
        OFF,
        /** The library serves it and offers it to players as they join. */
        SEND,
        /** The server's own pack carries it; Java 1.21.4+ clients that did not decline a pack are assumed to. */
        EXTERNAL
    }

    private ResourcePacks() {
    }

    /**
     * Adds or replaces what a system puts in the pack, under an id that sorts it among the others
     * ({@code "<plugin>:<what>"}). The pack is built again a couple of seconds after the last change.
     */
    public static void contribute(@NotNull String id, @NotNull PackContributor contributor) {
        PackServer.contribute(id, contributor);
    }

    /** Takes a contributor out of the pack. */
    public static void withdraw(@NotNull String id) {
        PackServer.withdraw(id);
    }

    /** Builds the pack again soon: a contributor's content changed. Safe from any thread. */
    public static void rebuildSoon() {
        PackServer.rebuildSoon();
    }

    /** How the pack reaches players now; {@link Mode#OFF} on a server older than 1.21.4. */
    public static @NotNull Mode mode() {
        return PackServer.mode();
    }

    /** Whether a pack is built and in use. */
    public static boolean isReady() {
        return PackServer.hash() != null;
    }

    /** The built pack's SHA-1 in hex, or {@code null} before it is built. */
    public static @Nullable String hash() {
        return PackServer.hash();
    }

    /** Whether this player's client has the current pack. */
    public static boolean has(@NotNull Player player) {
        return PackServer.has(player);
    }

    /**
     * Whether this player has the current pack and it holds this asset at this fingerprint (see
     * {@link PackOutput#asset}): the test before drawing something from the pack.
     */
    public static boolean holds(@NotNull Player player, @NotNull String key, @NotNull String fingerprint) {
        return PackServer.holds(player, key, fingerprint);
    }

    /** The picture written under this key, when this player has the pack that holds it; {@code null} otherwise. */
    public static @Nullable PackGlyph glyph(@NotNull Player player, @NotNull String key) {
        return PackServer.glyph(player, key);
    }

    /** The picture written under this key in the current pack, whoever has it. */
    public static @Nullable PackGlyph glyph(@NotNull String key) {
        return PackServer.glyph(key);
    }

    /**
     * Characters of the {@code exylia:ui} font that move what follows {@code pixels} font pixels, left when negative:
     * how a picture is placed in a line (a background behind a chest title). Empty when the pack is not built.
     */
    public static @NotNull String shift(int pixels) {
        return PackServer.shift(pixels);
    }

    /** The contributors' ids, sorted. */
    public static @NotNull List<String> contributors() {
        return PackServer.contributors();
    }

    /** What the last build could not hold the way it was asked, one line each. */
    public static @NotNull List<String> report() {
        return PackServer.report();
    }

    /** The zip written in {@link Mode#EXTERNAL}: {@code plugins/ExyliaLib/pack.zip}. */
    public static @NotNull File file() {
        return PackServer.file();
    }
}
