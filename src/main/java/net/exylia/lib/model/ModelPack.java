package net.exylia.lib.model;

import net.exylia.lib.model.internal.PackRuntime;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.util.List;

/**
 * The optional resource pack that draws every bone of a model as one item display.
 *
 * <pre>{@code
 * ModelPack pack = Models.pack();
 * if (pack.mode() != ModelPack.Mode.OFF) {
 *     sender.sendMessage(pack.models() + " models, " + pack.pieces() + " pieces, hash " + pack.hash());
 * }
 * }</pre>
 *
 * <p>Since 1.764.0 the models are one part of the library's resource pack ({@link net.exylia.lib.pack.ResourcePacks}),
 * set in {@code plugins/ExyliaLib/pack.yml}; the model-pack keys of {@code models.yml} ({@link ModelPackSettings})
 * still apply while {@code pack.yml} is off. Off by default. The pack holds every
 * model in every plugin's {@code models} folder, and is built again by itself, a couple of seconds after a model
 * changes. A player is drawn the pack's models only once their client has it; everybody else keeps the cubes. See
 * {@code docs/models.md}, "Resource-pack mode".
 *
 * @since 1.728.0
 */
public final class ModelPack {

    static final ModelPack INSTANCE = new ModelPack();

    /** How the pack reaches players. */
    public enum Mode {
        /** No pack: every model is cubes. */
        OFF,
        /** The library serves it and offers it to players as they join. */
        SEND,
        /** The server's own pack carries it; every Java 1.21.4+ client is assumed to have it. */
        EXTERNAL
    }

    private ModelPack() {
    }

    /** How it reaches players now; {@link Mode#OFF} on a server older than 1.21.4. */
    public @NotNull Mode mode() {
        return PackRuntime.mode();
    }

    /** Whether a pack has been built. */
    public boolean isReady() {
        return PackRuntime.hash() != null;
    }

    /** The pack's SHA-1 in hex, or {@code null} before it is built. */
    public @Nullable String hash() {
        return PackRuntime.hash();
    }

    /** How many models it holds. */
    public int models() {
        return PackRuntime.modelCount();
    }

    /** How many item models (one per bone, plus one per cube turned off the 22.5° steps) it holds. */
    public int pieces() {
        return PackRuntime.pieceCount();
    }

    /** What the last build could not draw as the files say, one line per model. */
    public @NotNull List<String> report() {
        return PackRuntime.report();
    }

    /** Whether this player is drawn the pack's models: their client has the current pack. */
    public boolean has(@NotNull Player player) {
        return PackRuntime.has(player);
    }

    /** Builds it again a moment from now, sending it again to whoever had the old one when it changed. */
    public void rebuild() {
        PackRuntime.rebuildSoon();
    }

    /** Where {@link Mode#EXTERNAL} writes it: {@code plugins/ExyliaLib/pack.zip} (and {@code model-pack.zip} where that file already exists). */
    public @NotNull File file() {
        return PackRuntime.file();
    }
}
