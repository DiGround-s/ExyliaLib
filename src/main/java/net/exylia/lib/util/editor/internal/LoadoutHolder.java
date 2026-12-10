package net.exylia.lib.util.editor.internal;

import net.exylia.lib.debug.Debug;
import net.exylia.lib.task.Tasks;
import net.exylia.lib.text.Lore;
import net.exylia.lib.text.Phrases;
import net.exylia.lib.ui.ClickPolicy;
import net.exylia.lib.util.editor.Loadout;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * One open loadout editor, and the window it is drawn in.
 *
 * <p>State lives on the window, never in a {@code Map<UUID, Session>}: a player
 * with a chest open on top of an editor is looking at the chest, and a map would
 * still say the editor is theirs.
 *
 * <h2>The slots are real</h2>
 * Forty-one of them belong to the viewer while the window is open, which is what
 * makes this an editor rather than a screen of buttons. Everything else in the
 * window is cancelled, and {@link ClickPolicy} — the menu module's own — decides
 * which is which, so the shift-click and double-click cases that duplicate items
 * are refused here exactly as they are in a menu.
 */
@ApiStatus.Internal
public final class LoadoutHolder implements InventoryHolder {

    /**
     * What the viewer may do with the grid.
     *
     * <p>{@code EDIT} is the staff editor: items come and go from their own
     * inventory. {@code REARRANGE} lets a player only move what is already in
     * the grid, one whole stack at a time, and returns a carried stack to the
     * grid on close, so nothing ever leaves the window. {@code VIEW} moves
     * nothing at all and never saves.
     */
    public enum Mode { EDIT, REARRANGE, VIEW }

    static final int SIZE = 54;

    private static final int SLOT_LABEL = 5;
    private static final int SLOT_SAVE = 45;
    private static final int SLOT_IMPORT = 46;
    private static final int SLOT_CANCEL = 49;
    private static final int SLOT_CLEAR = 53;

    /** The head ExyliaCommons drew a cancel button with. */
    private static final String CANCEL_HEAD = "basehead-eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6"
            + "Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvMjIzZmI2NzQyOTcxNmIyMWJjNmU4"
            + "ZTdkNjY5Y2VkZGY2NWIxM2UwNzkwYTVjZTU1YjJlMDc3YjgyZDE5ZTEyNCJ9fX0=";

    /** Which grid slot each loadout position is drawn in. */
    private static final List<Integer> SLOTS = Loadout.editorSlots();

    private static final Set<Integer> INPUT_SLOTS = Set.copyOf(SLOTS);

    /** The grid slots a player may put items in. */
    static Set<Integer> inputSlots() {
        return INPUT_SLOTS;
    }

    private final Plugin plugin;
    private final String title;
    private final List<ItemStack> items;
    private final Consumer<List<ItemStack>> onSave;
    private final Runnable onCancel;
    private final UUID viewerId;
    private final Mode mode;
    private final @Nullable ItemStack label;

    private Inventory inventory;
    private boolean finished;

    LoadoutHolder(Plugin plugin, String title, List<ItemStack> items,
                  Consumer<List<ItemStack>> onSave, Runnable onCancel, Player viewer,
                  Mode mode, @Nullable ItemStack label) {
        this.plugin = plugin;
        this.mode = mode;
        this.label = label;
        this.title = title;
        this.items = items;
        this.onSave = onSave;
        this.onCancel = onCancel;
        this.viewerId = viewer.getUniqueId();
    }

    @Override
    public @NotNull Inventory getInventory() {
        return inventory;
    }

    Plugin plugin() {
        return plugin;
    }

    String title() {
        return title;
    }

    UUID viewerId() {
        return viewerId;
    }

    @Nullable Player viewer() {
        return Bukkit.getPlayer(viewerId);
    }

    void bind(Inventory inventory) {
        this.inventory = inventory;
    }

    /** Draws the frame, the buttons and the loadout it was opened on. */
    void draw() {
        ItemStack filler = Icons.button(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
        for (int slot = 0; slot < SIZE; slot++) {
            inventory.setItem(slot, INPUT_SLOTS.contains(slot) ? null : filler);
        }
        if (mode != Mode.EDIT) {
            drawLocked();
            write(items);
            return;
        }
        inventory.setItem(SLOT_LABEL, Icons.button(Material.ARMOR_STAND,
                Lore.name(Lore.Tone.INFO, Phrases.tr("Loadout"), "← " + Phrases.tr("Armour & offhand")),
                Lore.of(Lore.Tone.INFO).subtitle(Phrases.tr("Loadout layout"))
                        .section("✦", Phrases.tr("The five slots to the left"))
                        .line(Phrases.tr("  {letters_black}· {letters}1{letters_black}: {letters}Helmet"))
                        .line(Phrases.tr("  {letters_black}· {letters}2{letters_black}: {letters}Chestplate"))
                        .line(Phrases.tr("  {letters_black}· {letters}3{letters_black}: {letters}Leggings"))
                        .line(Phrases.tr("  {letters_black}· {letters}4{letters_black}: {letters}Boots"))
                        .line(Phrases.tr("  {letters_black}· {letters}5{letters_black}: {letters}Offhand"))
                        .line("")
                        .line(Phrases.tr(" {letters_black}The rows below are the inventory,"))
                        .line(Phrases.tr(" {letters_black}the last one being the hotbar."))
                        .lines()));
        inventory.setItem(SLOT_SAVE, Icons.button(Material.EMERALD,
                Lore.name(Lore.Tone.SUCCESS, Phrases.tr("Loadout"), Phrases.tr("Save & back")),
                Lore.of(Lore.Tone.SUCCESS).subtitle(Phrases.tr("Loadout action"))
                        .section(Phrases.tr("Information"))
                        .line(Phrases.tr(" {letters}Keeps the layout as it is now."))
                        .action(Phrases.tr("Click to save")).lines()));
        inventory.setItem(SLOT_IMPORT, Icons.button(Material.SHULKER_BOX,
                Lore.name(Lore.Tone.SUCCESS, Phrases.tr("Loadout"), Phrases.tr("Import my inventory")),
                Lore.of(Lore.Tone.SUCCESS).subtitle(Phrases.tr("Loadout action"))
                        .section(Phrases.tr("Information"))
                        .line(Phrases.tr(" {letters}Lays your own armour, offhand,"))
                        .line(Phrases.tr(" {letters}inventory and hotbar into the grid."))
                        .line(Phrases.tr(" {letters_black}Replaces whatever is there now."))
                        .action(Phrases.tr("Click to import")).lines()));
        inventory.setItem(SLOT_CANCEL, Icons.row(CANCEL_HEAD,
                Lore.name(Lore.Tone.ERROR, Phrases.tr("Loadout"), Phrases.tr("Cancel")),
                Lore.of(Lore.Tone.ERROR).subtitle(Phrases.tr("Loadout action"))
                        .section(Phrases.tr("Information"))
                        .line(Phrases.tr(" {letters}Leaves it exactly as it was."))
                        .action(Phrases.tr("Click to discard")).lines()));
        inventory.setItem(SLOT_CLEAR, Icons.button(Material.TNT,
                Lore.name(Lore.Tone.ERROR, Phrases.tr("Loadout"), Phrases.tr("Clear the grid")),
                Lore.of(Lore.Tone.ERROR).subtitle(Phrases.tr("Danger zone"))
                        .section(Phrases.tr("Information"))
                        .line(Phrases.tr(" {letters}Empties every slot."))
                        .line(Phrases.tr(" {letters_black}Nothing is written until you leave."))
                        .action(Phrases.tr("Click to clear")).lines()));
        write(items);
    }

    /** The rearrange and view windows: the caller's label, and only the ways out. */
    private void drawLocked() {
        if (label != null) inventory.setItem(SLOT_LABEL, label.clone());
        if (mode == Mode.VIEW) {
            inventory.setItem(SLOT_CANCEL, Icons.row(CANCEL_HEAD,
                    Lore.name(Lore.Tone.ERROR, Phrases.tr("Back"), Phrases.tr("Previous screen")),
                    Lore.of(Lore.Tone.ERROR).action(Phrases.tr("Click to go back")).lines()));
            return;
        }
        inventory.setItem(SLOT_SAVE, Icons.button(Material.EMERALD,
                Lore.name(Lore.Tone.SUCCESS, Phrases.tr("Layout"), Phrases.tr("Save")),
                Lore.of(Lore.Tone.SUCCESS).subtitle(Phrases.tr("Layout action"))
                        .section(Phrases.tr("Information"))
                        .line(Phrases.tr(" {letters}Keeps the layout as it is now."))
                        .line(Phrases.tr(" {letters}Closing the window keeps it too."))
                        .action(Phrases.tr("Click to save")).lines()));
        inventory.setItem(SLOT_CANCEL, Icons.row(CANCEL_HEAD,
                Lore.name(Lore.Tone.ERROR, Phrases.tr("Layout"), Phrases.tr("Cancel")),
                Lore.of(Lore.Tone.ERROR).subtitle(Phrases.tr("Layout action"))
                        .section(Phrases.tr("Information"))
                        .line(Phrases.tr(" {letters}Leaves it exactly as it was."))
                        .action(Phrases.tr("Click to discard")).lines()));
    }

    /**
     * A click in or under the window.
     *
     * @param viewer who clicked
     * @param inTop  whether it landed in the editor rather than their own bags
     * @param shift  whether it was a shift-click
     * @param twice  whether it was a double-click
     * @param slot   the slot, as the client numbered it
     * @param plain  whether it was an ordinary left click, the only click a
     *               locked grid takes: it moves a whole stack and nothing else
     * @return whether to cancel the click
     */
    boolean click(@NotNull Player viewer, boolean inTop, boolean shift, boolean twice, int slot, boolean plain) {
        if (finished) {
            return true;
        }
        if (mode != Mode.EDIT) {
            // Their own inventory, number keys, the off-hand key, drops,
            // shift, right clicks and creative clones all either move an item
            // out of the window or split a stack, so none of them is allowed.
            if (!inTop || !plain) return true;
            if (mode == Mode.REARRANGE && INPUT_SLOTS.contains(slot)) return false;
            if (!INPUT_SLOTS.contains(slot)) press(viewer, slot);
            return true;
        }
        ClickPolicy.Decision decision =
                ClickPolicy.decide(true, inTop, shift, twice, slot, INPUT_SLOTS);
        if (decision == ClickPolicy.Decision.ALLOW) {
            return false;
        }
        if (decision == ClickPolicy.Decision.BUTTON) {
            press(viewer, slot);
        }
        return true;
    }

    /** A drag over the window: allowed into the grid and nowhere else. */
    boolean refuseDrag(@NotNull Iterable<Integer> touched) {
        if (finished) return true;
        if (mode == Mode.VIEW) return true;
        if (mode == Mode.REARRANGE) {
            // A drag over one slot is a placed stack; over more it splits one.
            int count = 0;
            for (int slot : touched) {
                if (!INPUT_SLOTS.contains(slot) || ++count > 1) return true;
            }
            return false;
        }
        return ClickPolicy.refuseDrag(SIZE, touched, INPUT_SLOTS);
    }

    /**
     * Puts the stack a rearranging viewer still carries back into the grid,
     * before the window closes and the server hands it to their inventory.
     */
    void returnCursor(@NotNull Player viewer) {
        if (mode != Mode.REARRANGE) return;
        ItemStack carried = viewer.getItemOnCursor();
        viewer.setItemOnCursor(null);
        if (carried.getType().isAir()) return;
        for (int slot : SLOTS) {
            if (inventory.getItem(slot) == null) {
                inventory.setItem(slot, carried);
                return;
            }
        }
    }

    /** What closing the window does: the staff editor and a rearrangement save, a view does not. */
    void closed() {
        if (mode == Mode.VIEW) {
            finish();
            return;
        }
        save();
    }

    private void press(Player viewer, int slot) {
        switch (slot) {
            case SLOT_SAVE -> {
                if (mode == Mode.VIEW) return;
                save();
                viewer.closeInventory();
            }
            case SLOT_CANCEL -> {
                cancel();
                viewer.closeInventory();
            }
            case SLOT_IMPORT -> { if (mode == Mode.EDIT) write(Loadout.capture(viewer)); }
            case SLOT_CLEAR -> { if (mode == Mode.EDIT) write(List.of()); }
            default -> { }
        }
    }

    /** Writes a loadout into the grid, emptying whatever the positions held. */
    private void write(List<ItemStack> loadout) {
        for (int index = 0; index < SLOTS.size(); index++) {
            inventory.setItem(SLOTS.get(index), Loadout.at(loadout, index));
        }
    }

    /** What is in the grid now, in position order. */
    private List<ItemStack> read() {
        List<ItemStack> saved = new ArrayList<>(SLOTS.size());
        for (int slot : SLOTS) {
            saved.add(inventory.getItem(slot));
        }
        return Loadout.trim(saved);
    }

    /** Keeps the layout. The save button, and every ordinary close. */
    void save() {
        if (!finish()) {
            return;
        }
        List<ItemStack> saved = read();
        later(() -> onSave.accept(saved), "save a loadout");
    }

    /** Throws it away. The cancel button, and the owning plugin disabling. */
    void cancel() {
        if (!finish()) {
            return;
        }
        later(onCancel, "close a loadout editor");
    }

    boolean isFinished() {
        return finished;
    }

    private boolean finish() {
        if (finished) {
            return false;
        }
        finished = true;
        return true;
    }

    /**
     * Runs a caller's callback on the next tick, and not before.
     *
     * <p>Every ending happens inside a click or a close, and what a callback
     * almost always does is open the screen the editor was entered from. Opening
     * an inventory while the server is still handling the one that is closing is
     * how a client ends up looking at a window the server does not think it has
     * — so the callback waits a tick, and no caller has to know that.
     *
     * <p>It is also the one place control leaves the module, so the one place
     * that has to survive the code it hands control to.
     */
    private void later(Runnable callback, String what) {
        Runnable guarded = () -> {
            try {
                callback.run();
            } catch (RuntimeException broken) {
                Debug.of(plugin).error("A loadout editor could not " + what + ".", broken);
            }
        };
        Player viewer = viewer();
        if (viewer == null) {
            // Nobody left to schedule around: whoever is ending this is already
            // on the thread that owns the work.
            guarded.run();
            return;
        }
        // Told twice on purpose: a viewer who left mid-save still gets their
        // layout written, which is the half of this that is not about a screen.
        Tasks.of(EditorRuntime.scheduler(plugin)).runAtEntity(viewer, guarded, guarded);
    }
}
