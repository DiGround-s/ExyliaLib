package net.exylia.lib.pads;

import net.exylia.lib.display.DisplayHandle;
import net.exylia.lib.node.ClientNode;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Step-on pads for one viewer, as tycoon-like games draw them: each pad stands where what it sells shows, a label over
 * it says the name, the price and "Ready in 12s" (ticking), and stepping on it buys. The plugin says what is on sale
 * and how a pad looks; this keeps what is drawn in step with it.
 *
 * <pre>{@code
 * StepPads<Entry> pads = new StepPads<>();             // one per viewer, on the viewer's thread
 *
 * // Every refresh (a few times a second): what is on sale now.
 * List<StepPads.Offer<Entry>> offers = forSale.stream().map(e -> new StepPads.Offer<>(e, place(e.pad()), 1.5,
 *         canPay(e), canPay(e))).toList();
 * pads.show(offers, offer -> drawPad(viewer, offer), ready -> chime(viewer, ready));
 * pads.labels(entry -> label(viewer, entry));          // "Ready in 12s" ticks, the label is not redrawn
 *
 * // On move:
 * Entry stood = pads.at(player.getLocation());
 * if (stood != null) buy(player, stood);
 * }</pre>
 *
 * <ul>
 *   <li><b>One offer per spot.</b> Two offers on one block would draw two pads in one place; the first wins.</li>
 *   <li><b>Only what changed is drawn again.</b> A pad whose key and look are the same stays on screen (a pad's
 *       preview can be a whole model, many displays); the others are drawn, and pads no longer offered go.</li>
 *   <li><b>Ready flips are told once.</b> {@code becameReady} runs when an offer that was not ready at the last
 *       {@link #show} is ready now, whether or not its look changed.</li>
 * </ul>
 *
 * <p>Not thread-safe: one instance belongs to one viewer and is used on that viewer's thread.
 *
 * @param <K> what a pad sells; compared with {@code equals}
 * @since 1.688.0
 */
public final class StepPads<K> {

    /**
     * One thing on sale.
     *
     * @param key   what it sells
     * @param at    the block a player stands in to take it (the pad's floor), in its world
     * @param half  how far from the block's middle a player still stands on it, along X and Z
     * @param ready whether it can be taken now
     * @param look  what its drawing depends on beyond the key (ready or not, a level...); a change draws it again.
     *              {@code null} when the drawing never changes
     */
    public record Offer<K>(@NotNull K key, @NotNull Location at, double half, boolean ready, @Nullable Object look) {
    }

    /**
     * What one pad put on screen.
     *
     * @param node  a clickable block, or null
     * @param label the text over it, changed in place by {@link #labels}, or null
     * @param parts every other display it drew
     */
    public record Drawn(@Nullable ClientNode node, @Nullable DisplayHandle label, @NotNull List<DisplayHandle> parts) {

        /** Takes all of it off screen. */
        public void remove() {
            if (node != null) node.remove();
            if (label != null) label.remove();
            parts.forEach(p -> {
                if (p != null) p.remove();
            });
        }
    }

    /** Draws one pad for its offer. */
    @FunctionalInterface
    public interface Drawer<K> {
        @NotNull Drawn draw(@NotNull Offer<K> offer);
    }

    private record Pad<K>(Offer<K> offer, Drawn drawn) {
    }

    private final List<Pad<K>> pads = new ArrayList<>();

    /**
     * Brings the pads on screen in step with {@code offers}: unchanged pads stay, changed and new ones are drawn,
     * the rest go.
     *
     * @param offers      what is on sale now, in order (a later offer on a spot already taken is left out)
     * @param drawer      draws a pad that is new or whose look changed
     * @param becameReady told of each offer that just became ready, or null
     */
    public void show(@NotNull List<Offer<K>> offers, @NotNull Drawer<K> drawer, @Nullable Consumer<Offer<K>> becameReady) {
        List<Offer<K>> wanted = onePerSpot(offers);
        Map<K, Boolean> was = new HashMap<>();
        for (Pad<K> p : pads) was.put(p.offer().key(), p.offer().ready());
        List<Pad<K>> before = new ArrayList<>(pads);
        pads.clear();
        for (Offer<K> offer : wanted) {
            if (becameReady != null && offer.ready() && Boolean.FALSE.equals(was.get(offer.key()))) becameReady.accept(offer);
            Pad<K> kept = null;
            for (Pad<K> p : before) {
                if (p.offer().key().equals(offer.key()) && Objects.equals(p.offer().look(), offer.look())) kept = p;
            }
            if (kept != null) {
                before.remove(kept);
                pads.add(new Pad<>(offer, kept.drawn()));
            } else {
                pads.add(new Pad<>(offer, drawer.draw(offer)));
            }
        }
        before.forEach(p -> p.drawn().remove());
    }

    /** Writes each pad's label again in place (the "Ready in" line ticks); pads without a label are skipped. */
    public void labels(@NotNull Function<K, Component> text) {
        for (Pad<K> p : pads) {
            DisplayHandle label = p.drawn().label();
            if (label != null) label.text(text.apply(p.offer().key()));
        }
    }

    /** What the pad a player stands on sells: within its half width of the block's middle, on its block's height. */
    public @Nullable K at(@NotNull Location feet) {
        for (Pad<K> p : pads) {
            Location at = p.offer().at();
            if (at.getWorld() != null && feet.getWorld() != null && !at.getWorld().equals(feet.getWorld())) continue;
            if (Math.abs(feet.getX() - (at.getBlockX() + 0.5)) <= p.offer().half()
                    && Math.abs(feet.getZ() - (at.getBlockZ() + 0.5)) <= p.offer().half()
                    && feet.getBlockY() == at.getBlockY()) return p.offer().key();
        }
        return null;
    }

    /** What the pad whose clickable block is {@code node} sells, or null. */
    public @Nullable K clicked(@NotNull ClientNode node) {
        for (Pad<K> p : pads) if (p.drawn().node() == node) return p.offer().key();
        return null;
    }

    /** What the pads on screen sell, in order. */
    public @NotNull List<K> keys() {
        List<K> out = new ArrayList<>(pads.size());
        for (Pad<K> p : pads) out.add(p.offer().key());
        return out;
    }

    /** Whether no pad is on screen. */
    public boolean isEmpty() {
        return pads.isEmpty();
    }

    /** Takes every pad off screen. */
    public void clear() {
        pads.forEach(p -> p.drawn().remove());
        pads.clear();
    }

    /** {@code offers} with every offer on a spot an earlier one took left out. */
    public static <K> @NotNull List<Offer<K>> onePerSpot(@NotNull List<Offer<K>> offers) {
        Set<List<Object>> spots = new HashSet<>();
        List<Offer<K>> out = new ArrayList<>(offers.size());
        for (Offer<K> o : offers) {
            Location at = o.at();
            if (spots.add(List.of(String.valueOf(at.getWorld() == null ? "" : at.getWorld().getName()),
                    at.getBlockX(), at.getBlockY(), at.getBlockZ()))) out.add(o);
        }
        return out;
    }
}
