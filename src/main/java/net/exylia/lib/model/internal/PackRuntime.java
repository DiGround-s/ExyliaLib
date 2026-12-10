package net.exylia.lib.model.internal;

import net.exylia.lib.model.Model;
import net.exylia.lib.model.ModelPack;
import net.exylia.lib.model.Models;
import net.exylia.lib.pack.PackOutput;
import net.exylia.lib.pack.ResourcePacks;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * The models' part of the library's resource pack ({@link ResourcePacks}): every plugin's models written as item
 * models, one per bone, and the test whether a viewer is drawn a live model's pieces.
 *
 * <p>A player is drawn a model's pieces only when the pack their client loaded holds that very model: the pack
 * keeps, per model, a fingerprint of its files, and a live model compares its own. A model saved again in
 * Blockbench is therefore cubes for everybody until the rebuilt pack reaches them, never a missing model.
 */
@ApiStatus.Internal
public final class PackRuntime {

    /** The contributor's id in the library's pack. */
    public static final String CONTRIBUTOR = "exylialib:models";

    /** One model's plan and fingerprint under one prefix, worked out once per model read. */
    private record Prepared(String prefix, PackBuilder.Plan plan, String fingerprint) {
    }

    /**
     * What a live model needs to draw its pieces.
     *
     * @param plan        its pieces
     * @param prefix      its folder in the pack
     * @param fingerprint what its files are, against the pack's
     * @param items       per piece, the item it is drawn as
     */
    record Live(PackBuilder.Plan plan, String prefix, String fingerprint, ItemStack[] items) {
    }

    private static final Map<Model, Prepared> PREPARED = Collections.synchronizedMap(new WeakHashMap<>());
    /** What the last build held: models by prefix, pieces, and what it could not draw. */
    private static volatile int models;
    private static volatile int pieces;
    private static volatile List<String> report = List.of();

    private PackRuntime() {
    }

    /** Puts the models in the library's pack. Called once by ExyliaLib on start. */
    public static void register() {
        ResourcePacks.contribute(CONTRIBUTOR, PackRuntime::write);
    }

    public static ModelPack.Mode mode() {
        return ModelPack.Mode.valueOf(ResourcePacks.mode().name());
    }

    public static @Nullable String hash() {
        return ResourcePacks.hash();
    }

    public static int modelCount() {
        return models;
    }

    public static int pieceCount() {
        return pieces;
    }

    public static List<String> report() {
        return report;
    }

    public static File file() {
        return ResourcePacks.file();
    }

    /** Whether a player's client has the current pack. Safe from any thread. */
    public static boolean has(Player player) {
        return ResourcePacks.has(player);
    }

    /** Whether a viewer is drawn one live model's pieces: they have the pack, and the pack holds this model. */
    static boolean draws(Player viewer, Live live) {
        return ResourcePacks.holds(viewer, asset(live.prefix()), live.fingerprint());
    }

    private static String asset(String prefix) {
        return "model/" + prefix;
    }

    // ------------------------------------------------------------------ live models

    /**
     * What a model needs to be drawn as pieces, or {@code null} when the pack is off or the model has nothing the
     * pack draws. Worked out once per model read; cheap after.
     *
     * @param plugin the plugin that put it on: its folder in the pack
     */
    static @Nullable Live live(String plugin, Model model) {
        if (ResourcePacks.mode() == ResourcePacks.Mode.OFF) {
            return null;
        }
        Prepared prepared = prepared(plugin, model);
        if (prepared.plan().pieces().isEmpty()) {
            return null;
        }
        List<PackBuilder.Piece> parts = prepared.plan().pieces();
        ItemStack[] items = new ItemStack[parts.size()];
        for (int index = 0; index < items.length; index++) {
            items[index] = PackItems.of(PackBuilder.itemModel(prepared.prefix(), parts.get(index)));
        }
        return new Live(prepared.plan(), prepared.prefix(), prepared.fingerprint(), items);
    }

    private static Prepared prepared(String plugin, Model model) {
        String prefix = PackBuilder.prefix(plugin, model.name());
        Prepared known = PREPARED.get(model);
        if (known != null && known.prefix().equals(prefix)) {
            return known;
        }
        PackBuilder.Plan plan = PackBuilder.plan(model.rig());
        Prepared made = new Prepared(prefix, plan, PackBuilder.fingerprint(prefix, model.rig(), plan));
        PREPARED.put(model, made);
        return made;
    }

    // ------------------------------------------------------------------ building

    /** Builds the pack again once models stop changing for a couple of seconds. Safe from any thread. */
    public static void rebuildSoon() {
        ResourcePacks.rebuildSoon();
    }

    /** Every plugin's models, written into the pack. */
    private static void write(PackOutput out) {
        int modelCount = 0;
        int pieceCount = 0;
        List<String> lines = new ArrayList<>();
        for (Map.Entry<String, Map<String, Model>> plugin : Models.loaded().entrySet()) {
            for (Model model : plugin.getValue().values()) {
                Prepared prepared = prepared(plugin.getKey(), model);
                if (prepared.plan().pieces().isEmpty()) {
                    continue;
                }
                PackBuilder.files(prepared.prefix(), model.rig(), prepared.plan(), line -> {
                    lines.add(prepared.prefix() + ": " + line);
                    out.report(prepared.prefix() + ": " + line);
                }).forEach(out::put);
                out.asset(asset(prepared.prefix()), prepared.fingerprint());
                modelCount++;
                pieceCount += prepared.plan().pieces().size();
            }
        }
        models = modelCount;
        pieces = pieceCount;
        report = List.copyOf(lines);
    }
}
