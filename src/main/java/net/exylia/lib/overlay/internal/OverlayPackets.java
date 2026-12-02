package net.exylia.lib.overlay.internal;

import net.exylia.lib.packet.internal.EntityClicks;
import net.exylia.lib.packet.internal.PacketPeek;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.protocol.player.DiggingAction;
import com.github.retrooper.packetevents.protocol.player.Equipment;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import com.github.retrooper.packetevents.protocol.player.InteractionHand;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.util.Vector3i;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerAcknowledgeBlockChanges;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientAnimation;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientClickWindow;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientCreativeInventoryAction;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerBlockPlacement;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerDigging;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientUseItem;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityEquipment;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerHeldItemChange;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetSlot;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerWindowItems;
import io.github.retrooper.packetevents.util.SpigotConversionUtil;
import net.exylia.lib.overlay.OverlayLock;
import net.exylia.lib.overlay.OverlaySlots;
import net.exylia.lib.task.Tasks;
import net.exylia.lib.ui.ClickKind;
import net.exylia.lib.util.wizard.internal.WizardRuntime;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.PlayerInventory;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The one class in the module that names PacketEvents.
 *
 * <p>Loaded only after {@link OverlayRuntime} has confirmed the plugin is
 * present, so a server without it never resolves these imports.
 *
 * <p>Does two things, which are the same trick from two sides. Outbound, it
 * rewrites the slots an overlay owns in whatever the server was about to say
 * about the player's inventory, so the server can resync as often as it likes
 * and the client never learns the truth. Inbound, it refuses every message
 * that would move an item, because the client is looking at items the server
 * does not have and any move it asks for would be answered from the ones it
 * does.
 */
final class OverlayPackets extends PacketListenerAbstract implements OverlaySink {

    /**
     * The window id that writes straight into the client's own inventory.
     *
     * <p>Chosen over window zero because zero is only applied while no other
     * container is open: a player who opens a chest would watch their overlay
     * fall off. This one lands whatever is on screen, and the client ignores
     * the state id that comes with it, which is the other half of why it is
     * the right one — there is no container here whose state we could get
     * wrong.
     */
    private static final int PLAYER_INVENTORY = -2;

    /** How many of a container window's slots belong to the player below it. */
    private static final int PLAYER_REGION = 36;

    /** The equipment slots another player can see, in the order they are restated. */
    private static final EquipmentSlot[] WORN = {
            EquipmentSlot.MAIN_HAND, EquipmentSlot.OFF_HAND, EquipmentSlot.HELMET,
            EquipmentSlot.CHEST_PLATE, EquipmentSlot.LEGGINGS, EquipmentSlot.BOOTS};

    /** How far to look for the entity a click named. Wider than any reach. */
    private static final double REACH = 8;

    /**
     * The window each player has open, and how big its top half is.
     *
     * <p>A {@code SetSlot} for an open container carries no size, and the slot
     * cannot be placed without one. Learnt from the {@code WindowItems} the
     * server always sends when a window opens, which arrives before any
     * {@code SetSlot} for it.
     */
    private static final Map<UUID, int[]> WINDOWS = new ConcurrentHashMap<>();

    private OverlayPackets() {
        // Highest: outbound, the rewrite has to be the last word or another
        // plugin's edit would put the real item back. Inbound, everything else
        // has already seen the packet, so an anticheat still counts the click
        // it would have counted.
        super(PacketListenerPriority.HIGHEST);
    }

    /** Returns whether PacketEvents is loaded and ready. */
    private static boolean ready() {
        try {
            return PacketEvents.getAPI() != null && PacketEvents.getAPI().isLoaded()
                    && net.exylia.lib.internal.PacketEventsVersion.agrees();
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Starts listening, or returns {@code null} when PacketEvents is absent. */
    static @Nullable OverlaySink install() {
        if (!ready()) {
            return null;
        }
        OverlayPackets hooks = new OverlayPackets();
        PacketEvents.getAPI().getEventManager().registerListener(hooks);
        return hooks;
    }

    @Override
    public void close() {
        WINDOWS.clear();
        try {
            PacketEvents.getAPI().getEventManager().unregisterListener(this);
        } catch (Throwable ignored) {
            // Shutting down after PacketEvents already did is not a failure.
        }
    }

    // ------------------------------------------------------------------
    // Drawing
    // ------------------------------------------------------------------

    @Override
    public void slot(Player viewer, int index, @Nullable Object wire) {
        send(viewer, new WrapperPlayServerSetSlot(PLAYER_INVENTORY, 0, index, asItem(wire)));
    }

    @Override
    public Object wire(org.bukkit.inventory.ItemStack item) {
        return convert(item);
    }

    @Override
    public void equipment(Player owner) {
        List<Equipment> worn = worn(owner, OverlayRuntime.viewOf(owner.getUniqueId()));
        int entityId = owner.getEntityId();
        // A wrapper carries the buffer it was written into, so each viewer gets
        // their own rather than a second copy of somebody else's.
        for (Player viewer : owner.getTrackedBy()) {
            send(viewer, new WrapperPlayServerEntityEquipment(entityId, worn));
        }
    }

    /** Everything the rest of the server can see this player wearing and holding. */
    private static List<Equipment> worn(Player owner, @Nullable OverlayView view) {
        PlayerInventory inventory = owner.getInventory();
        int held = inventory.getHeldItemSlot();
        return List.of(
                new Equipment(EquipmentSlot.MAIN_HAND, shown(view, held, inventory.getItem(held))),
                new Equipment(EquipmentSlot.OFF_HAND, shown(view, OverlaySlots.OFFHAND, inventory.getItemInOffHand())),
                new Equipment(EquipmentSlot.HELMET, shown(view, OverlaySlots.HELMET, inventory.getHelmet())),
                new Equipment(EquipmentSlot.CHEST_PLATE, shown(view, OverlaySlots.CHESTPLATE, inventory.getChestplate())),
                new Equipment(EquipmentSlot.LEGGINGS, shown(view, OverlaySlots.LEGGINGS, inventory.getLeggings())),
                new Equipment(EquipmentSlot.BOOTS, shown(view, OverlaySlots.BOOTS, inventory.getBoots())));
    }

    /** What a slot should look like from outside: the overlay's item where it owns one. */
    private static com.github.retrooper.packetevents.protocol.item.ItemStack shown(
            @Nullable OverlayView view, int index, @Nullable org.bukkit.inventory.ItemStack real) {
        return view != null && !view.isSuspended() && view.owns(index) ? wire(view, index) : convert(real);
    }

    /**
     * What the overlay draws in a slot it owns, in the form a packet carries.
     *
     * <p>Converted when it was drawn. The fallback only covers an item drawn
     * before a sink existed, which never happens on a running server.
     */
    private static com.github.retrooper.packetevents.protocol.item.ItemStack wire(OverlayView view, int index) {
        Object wire = view.wireAt(index);
        return wire instanceof com.github.retrooper.packetevents.protocol.item.ItemStack item
                ? item
                : convert(view.itemAt(index));
    }

    private static com.github.retrooper.packetevents.protocol.item.ItemStack asItem(@Nullable Object wire) {
        return wire instanceof com.github.retrooper.packetevents.protocol.item.ItemStack item
                ? item
                : com.github.retrooper.packetevents.protocol.item.ItemStack.EMPTY;
    }

    private static void send(Player viewer, PacketWrapper<?> packet) {
        PacketEvents.getAPI().getPlayerManager().sendPacket(viewer, packet);
    }

    private static com.github.retrooper.packetevents.protocol.item.ItemStack convert(
            @Nullable org.bukkit.inventory.ItemStack item) {
        return item == null
                ? com.github.retrooper.packetevents.protocol.item.ItemStack.EMPTY
                : SpigotConversionUtil.fromBukkitItemStack(item);
    }

    // ------------------------------------------------------------------
    // Outbound: keeping the server from painting over the overlay
    // ------------------------------------------------------------------

    @Override
    public void onPacketSend(PacketSendEvent event) {
        // Before anything else, and before any wrapper is built. Decoding a
        // window's contents to look at them costs the same as decoding them to
        // change them, and on a busy server almost every one of these packets
        // belongs to somebody wearing nothing.
        if (!OverlayRuntime.anyActive()) {
            return;
        }
        PacketTypeCommon type = event.getPacketType();
        if (type == PacketType.Play.Server.CLOSE_WINDOW) {
            forgetWindow(event.getUser());
            return;
        }
        if (type == PacketType.Play.Server.ENTITY_EQUIPMENT) {
            // This one is about somebody else: it names an entity, not the
            // player it is being sent to.
            rewriteEquipment(event);
            return;
        }
        if (type == PacketType.Play.Server.SPAWN_ENTITY) {
            dress(event);
            return;
        }
        if (type == PacketType.Play.Server.HELD_ITEM_CHANGE) {
            // A slot the server picks itself — a plugin calling
            // setHeldItemSlot — fires no event, so it is learnt here.
            OverlayView view = OverlayRuntime.viewOf(uuidOf(event.getUser()));
            if (view != null) {
                view.held(new WrapperPlayServerHeldItemChange(event).getSlot());
            }
            return;
        }
        boolean slot = type == PacketType.Play.Server.SET_SLOT;
        boolean contents = type == PacketType.Play.Server.WINDOW_ITEMS;
        if (!slot && !contents) {
            return;
        }
        UUID id = uuidOf(event.getUser());
        OverlayView view = OverlayRuntime.viewOf(id);
        if (view == null || view.isSuspended()) {
            return;
        }
        if (contents) {
            rewriteContents(event, id, view);
        } else {
            rewriteSlot(event, id, view);
        }
    }

    /** Substitutes the overlay's item into one slot the server is announcing. */
    private void rewriteSlot(PacketSendEvent event, UUID id, OverlayView view) {
        WrapperPlayServerSetSlot packet = new WrapperPlayServerSetSlot(event);
        int window = packet.getWindowId();
        if (window == PLAYER_INVENTORY) {
            // One of ours, on its way out.
            return;
        }
        int index = indexOf(id, window, packet.getSlot());
        if (index < 0 || !view.owns(index)) {
            return;
        }
        view.realItem(index, packet.getItem().isEmpty());
        packet.setItem(wire(view, index));
        event.markForReEncode(true);
    }

    /** Substitutes the overlay's items into a whole window the server is announcing. */
    private void rewriteContents(PacketSendEvent event, UUID id, OverlayView view) {
        WrapperPlayServerWindowItems packet = new WrapperPlayServerWindowItems(event);
        int window = packet.getWindowId();
        List<com.github.retrooper.packetevents.protocol.item.ItemStack> contents =
                new ArrayList<>(packet.getItems());

        int topSize;
        if (window == 0) {
            if (contents.size() < OverlaySlots.PLAYER_MENU_SIZE) {
                return;
            }
            topSize = 0;
        } else {
            topSize = contents.size() - PLAYER_REGION;
            if (topSize < 0) {
                return;
            }
            if (id != null) {
                WINDOWS.put(id, new int[] {window, topSize});
            }
        }
        boolean changed = false;
        int from = window == 0 ? 0 : topSize;
        for (int slot = from; slot < contents.size(); slot++) {
            int index = window == 0
                    ? OverlaySlots.fromPlayerMenu(slot)
                    : OverlaySlots.fromContainer(slot, topSize);
            if (index < 0 || !view.owns(index)) {
                continue;
            }
            view.realItem(index, contents.get(slot).isEmpty());
            contents.set(slot, wire(view, index));
            changed = true;
        }
        if (changed) {
            packet.setItems(contents);
            event.markForReEncode(true);
        }
    }

    /**
     * Tells a viewer what an overlay's owner wears, as they start seeing them.
     *
     * <p>The server states an entity's equipment when the pairing starts only
     * if there is something real to state, so a body wearing nothing but an
     * overlay spawns bare for everybody who arrives after the overlay was
     * drawn — {@link #equipment(Player)} reaches only the viewers who were
     * already there. Sent after the spawn rather than instead of it: equipment
     * for an entity the client does not have yet is dropped.
     *
     * <p>Only the slots the overlay owns are stated. Every other one is the
     * real item, which the server states itself when there is one, so nothing
     * here has to read the owner's inventory from a Netty thread.
     */
    private void dress(PacketSendEvent event) {
        // Every entity that comes into view passes here; almost none of them
        // wear an overlay, so the id is read without decoding the packet.
        int entityId = PacketPeek.entityId(event, e -> new WrapperPlayServerSpawnEntity(e).getEntityId());
        OverlayView view = OverlayRuntime.viewOfEntity(entityId);
        if (view == null || view.isSuspended() || view.isClosed()) {
            return;
        }
        User user = event.getUser();
        if (user == null) {
            return;
        }
        List<Equipment> worn = drawnEquipment(view);
        if (worn.isEmpty()) {
            return;
        }
        event.getTasksAfterSend().add(() -> user.sendPacket(new WrapperPlayServerEntityEquipment(entityId, worn)));
    }

    /** The equipment slots an overlay owns, with what it draws in each. */
    static List<Equipment> drawnEquipment(OverlayView view) {
        List<Equipment> worn = new ArrayList<>(WORN.length);
        for (EquipmentSlot slot : WORN) {
            int index = indexOf(view, slot);
            if (view.owns(index)) {
                worn.add(new Equipment(slot, wire(view, index)));
            }
        }
        return worn;
    }

    /**
     * Substitutes the overlay's items into what the server tells everyone this
     * player is holding and wearing.
     *
     * <p>The wearer's own screen is drawn slot by slot; this is the other
     * half — the hand the rest of the server watches them swing. Without it a
     * staff member holds a compass on their own screen and their real sword to
     * everybody else.
     */
    private void rewriteEquipment(PacketSendEvent event) {
        // Checked before the wrapper is built: decoding means decoding every
        // item's components, for packets that are nearly all about somebody
        // wearing no overlay at all.
        OverlayView view = OverlayRuntime.viewOfEntity(
                PacketPeek.entityId(event, e -> new WrapperPlayServerEntityEquipment(e).getEntityId()));
        if (view == null || view.isSuspended()) {
            return;
        }
        WrapperPlayServerEntityEquipment packet = new WrapperPlayServerEntityEquipment(event);
        List<Equipment> worn = new ArrayList<>(packet.getEquipment());
        boolean changed = false;
        for (int position = 0; position < worn.size(); position++) {
            Equipment piece = worn.get(position);
            int index = indexOf(view, piece.getSlot());
            if (index < 0 || !view.owns(index)) {
                continue;
            }
            worn.set(position, new Equipment(piece.getSlot(), wire(view, index)));
            changed = true;
        }
        if (changed) {
            packet.setEquipment(worn);
            event.markForReEncode(true);
        }
    }

    /**
     * The inventory index an equipment slot stands for.
     *
     * <p>The main hand is whichever hotbar slot the player is on, which is why
     * this is asked of the view rather than answered from a table.
     */
    static int indexOf(OverlayView view, EquipmentSlot slot) {
        return switch (slot) {
            case MAIN_HAND -> view.heldSlot();
            case OFF_HAND -> OverlaySlots.OFFHAND;
            case HELMET -> OverlaySlots.HELMET;
            case CHEST_PLATE -> OverlaySlots.CHESTPLATE;
            case LEGGINGS -> OverlaySlots.LEGGINGS;
            case BOOTS -> OverlaySlots.BOOTS;
            default -> -1;
        };
    }

    // ------------------------------------------------------------------
    // Inbound: refusing every move
    // ------------------------------------------------------------------

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (!OverlayRuntime.anyActive()) {
            return;
        }
        OverlayView view = OverlayRuntime.viewOf(uuidOf(event.getUser()));
        if (view == null) {
            return;
        }
        Player player = event.getPlayer();
        if (player == null || view.isSuspended()) {
            // Another window has the screen: what the player sees is their own
            // inventory, and moving their own items is theirs to do.
            return;
        }
        PacketTypeCommon type = event.getPacketType();
        if (net.exylia.lib.screen.internal.ScreenRuntime.isOpen(player.getUniqueId()) && (type == PacketType.Play.Client.USE_ITEM
                || type == PacketType.Play.Client.PLAYER_BLOCK_PLACEMENT || type == PacketType.Play.Client.INTERACT_ENTITY
                || type == PacketType.Play.Client.ATTACK || type == PacketType.Play.Client.ANIMATION
                || type == PacketType.Play.Client.PLAYER_DIGGING)) {
            // A cursor screen owns every click: one on its tile must not also press the held button, which ran
            // the button's command (a menu reopening itself) right after the tile opened another screen.
            if (type != PacketType.Play.Client.PLAYER_DIGGING) event.setCancelled(true);
            return;
        }
        if (type == PacketType.Play.Client.CLICK_WINDOW) {
            click(event, view, player);
        } else if (type == PacketType.Play.Client.CREATIVE_INVENTORY_ACTION) {
            creative(event, view, player);
        } else if (type == PacketType.Play.Client.PLAYER_DIGGING) {
            digging(event, view, player);
        } else if (type == PacketType.Play.Client.USE_ITEM) {
            WrapperPlayClientUseItem used = new WrapperPlayClientUseItem(event);
            use(event, view, player, used.getHand(), null, used.getSequence());
        } else if (type == PacketType.Play.Client.PLAYER_BLOCK_PLACEMENT) {
            WrapperPlayClientPlayerBlockPlacement placement =
                    new WrapperPlayClientPlayerBlockPlacement(event);
            use(event, view, player, placement.getHand(), placement.getBlockPosition(), placement.getSequence());
        } else if (type == PacketType.Play.Client.INTERACT_ENTITY
                || type == PacketType.Play.Client.ATTACK) {
            interact(event, view, player);
        } else if (type == PacketType.Play.Client.ANIMATION) {
            swing(event, view, player);
        } else if (type == PacketType.Play.Client.PICK_ITEM
                || type == PacketType.Play.Client.PICK_ITEM_FROM_BLOCK
                || type == PacketType.Play.Client.PICK_ITEM_FROM_ENTITY) {
            // Middle-click in creative writes a slot the client chose. There is
            // no reading which one from here on every version, and there is no
            // version where letting it through is right.
            event.setCancelled(true);
            resync(view, player);
        }
    }

    /** A click inside a window: refused, and turned into a press when it is ours. */
    private void click(PacketReceiveEvent event, OverlayView view, Player player) {
        WrapperPlayClientClickWindow packet = new WrapperPlayClientClickWindow(event);
        int window = packet.getWindowId();
        int index = indexOf(view.id(), window, packet.getSlot());
        WrapperPlayClientClickWindow.WindowClickType clickType = packet.getWindowClickType();
        boolean owned = index >= 0 && view.owns(index);

        if (!OverlayClicks.refuses(view.definition().lock(), scatters(clickType),
                window == 0, index >= 0, owned)) {
            return;
        }
        event.setCancelled(true);
        resync(view, player);

        if (!owned) {
            return;
        }
        ClickKind kind = kindOf(clickType, packet.getButton());
        if (kind != null) {
            atPlayer(view, () -> view.press(index, kind, null, null));
        }
    }

    /** Whether a click moves an item to a slot the server picks rather than the player. */
    private static boolean scatters(WrapperPlayClientClickWindow.WindowClickType clickType) {
        return clickType == WrapperPlayClientClickWindow.WindowClickType.QUICK_MOVE
                || clickType == WrapperPlayClientClickWindow.WindowClickType.SWAP
                || clickType == WrapperPlayClientClickWindow.WindowClickType.PICKUP_ALL
                || clickType == WrapperPlayClientClickWindow.WindowClickType.QUICK_CRAFT;
    }

    /** A creative-mode slot write, the one path that turns a drawn item into a real one. */
    private void creative(PacketReceiveEvent event, OverlayView view, Player player) {
        WrapperPlayClientCreativeInventoryAction packet =
                new WrapperPlayClientCreativeInventoryAction(event);
        int index = OverlaySlots.fromPlayerMenu(packet.getSlot());
        boolean owned = index >= 0 && view.owns(index);
        if (view.definition().lock() != OverlayLock.FULL && !owned) {
            return;
        }
        event.setCancelled(true);
        resync(view, player);
        com.github.retrooper.packetevents.protocol.item.ItemStack written = packet.getItemStack();
        // The kind of click is not in the packet; a left click is what picks a button up.
        if (OverlayClicks.creativePress(owned, owned && view.pressedAt(index) != null,
                written == null || written.isEmpty())) {
            atPlayer(view, () -> view.press(index, ClickKind.LEFT, null, null));
        }
    }

    /** Dropping, swapping to the off-hand, and left-clicking a block. */
    private void digging(PacketReceiveEvent event, OverlayView view, Player player) {
        WrapperPlayClientPlayerDigging packet = new WrapperPlayClientPlayerDigging(event);
        DiggingAction action = packet.getAction();
        int held = view.heldSlot();

        if (action == DiggingAction.DROP_ITEM || action == DiggingAction.DROP_ITEM_STACK
                || action == DiggingAction.SWAP_ITEM_WITH_OFFHAND) {
            boolean owned = view.owns(held)
                    || (action == DiggingAction.SWAP_ITEM_WITH_OFFHAND
                        && view.owns(OverlaySlots.OFFHAND));
            if (view.definition().lock() != OverlayLock.FULL && !owned) {
                return;
            }
            event.setCancelled(true);
            resync(view, player);
            if (owned && view.pressedAt(held) != null) {
                ClickKind kind = switch (action) {
                    case DROP_ITEM -> ClickKind.DROP;
                    case DROP_ITEM_STACK -> ClickKind.CONTROL_DROP;
                    default -> ClickKind.SWAP;
                };
                atPlayer(view, () -> view.press(held, kind, null, null));
            }
            return;
        }

        // Left-clicking a block with a tool that is not really there. Refused
        // so the real item underneath does not break it, and bound so a staff
        // tool can answer a left click at all.
        if (action != DiggingAction.START_DIGGING) {
            return;
        }
        ClickKind kind = view.isSneaking() ? ClickKind.SHIFT_LEFT : ClickKind.LEFT;
        OverlayClicks.WorldPress press = worldPress(view, held, kind);
        if (press == OverlayClicks.WorldPress.PASS) {
            return;
        }
        event.setCancelled(true);
        settle(event, packet.getSequence());
        if (press == OverlayClicks.WorldPress.PRESS) {
            Vector3i at = packet.getBlockPosition();
            view.markWorldPress(kind);
            atPlayer(view, () -> view.press(held, kind, null, blockAt(player, at)));
        }
    }

    /**
     * What a press in the world does, for the slot the player is holding it in.
     *
     * <p>Whether the real item is there is what the server last said about
     * the slot, recorded by the outbound half: this runs on a Netty thread
     * for every swing, where reading the inventory is neither safe nor free.
     *
     * <p>A player inside a wizard is answering it with clicks, so every press
     * goes through to the wizard, which cancels the ones it consumes.
     */
    private static OverlayClicks.WorldPress worldPress(OverlayView view, int slot, ClickKind kind) {
        if (WizardRuntime.isRunning(view.id())) {
            return OverlayClicks.WorldPress.PASS;
        }
        return OverlayClicks.worldPress(
                view.pressedAt(slot) != null,
                view.owns(slot),
                view.isRealEmpty(slot),
                view.definition().emptyHand().bound(kind));
    }

    /** Right-clicking, in the air or on a block. */
    private void use(PacketReceiveEvent event, OverlayView view, Player player,
                     InteractionHand hand, @Nullable Vector3i at, int sequence) {
        int slot = hand == InteractionHand.OFF_HAND
                ? OverlaySlots.OFFHAND
                : view.heldSlot();
        ClickKind kind = view.isSneaking() ? ClickKind.SHIFT_RIGHT : ClickKind.RIGHT;
        OverlayClicks.WorldPress press = worldPress(view, slot, kind);
        if (press == OverlayClicks.WorldPress.PASS) {
            return;
        }
        event.setCancelled(true);
        // The client already used the drawn item: a bucket emptied into a water
        // block, a block or a seed placed, the stack in hand shrunk. Answer the
        // prediction so it rolls back, and draw the hand again.
        settle(event, sequence);
        resync(view, player);
        if (press == OverlayClicks.WorldPress.REFUSE) {
            return;
        }
        if (at == null) {
            // The air press a client sends straight after a block press it
            // predicted did nothing. One press, so one action.
            if (view.repeatsWorldPress(kind)) {
                return;
            }
        }
        view.markWorldPress(kind);
        atPlayer(view, () -> view.press(slot, kind, null, at == null ? null : blockAt(player, at)));
    }

    /** Clicking an entity, which is how a staff tool is pointed at somebody. */
    private void interact(PacketReceiveEvent event, OverlayView view, Player player) {
        EntityClicks.Press packet = EntityClicks.read(event);
        // A press can arrive twice (see EntityClicks). The twin is still refused —
        // the server turns it into an interaction carrying the item the player
        // really holds — but only once is bound, or every action would run twice.
        boolean twin = packet.twin();
        int slot = packet.hand() == InteractionHand.OFF_HAND
                ? OverlaySlots.OFFHAND
                : view.heldSlot();
        boolean attack = packet.attack();
        boolean sneaking = view.isSneaking();
        ClickKind kind = attack
                ? (sneaking ? ClickKind.SHIFT_LEFT : ClickKind.LEFT)
                : (sneaking ? ClickKind.SHIFT_RIGHT : ClickKind.RIGHT);
        OverlayClicks.WorldPress press = worldPress(view, slot, kind);
        if (press == OverlayClicks.WorldPress.PASS || view.definition().letsHitThrough(kind, view.pressedAt(slot))) {
            return;
        }
        event.setCancelled(true);
        if (twin || press == OverlayClicks.WorldPress.REFUSE) {
            return;
        }
        int entityId = packet.entityId();
        view.markWorldPress(kind);
        atPlayer(view, () -> view.press(slot, kind, nearby(player, entityId), null));
    }

    /**
     * Left-clicking the air, which is the only packet that says so.
     *
     * <p>A block press only reaches the server while the block is in reach, so
     * a tool aimed at the horizon — jump to where I am looking, the oldest
     * staff tool there is — sends nothing else at all. The swing is what the
     * client sends for every left click, in reach or not, and the click that
     * did land as a block or an entity press is swallowed by the mark that
     * press left behind.
     *
     * <p>Cancelled like every other press the overlay answers, and for a
     * reason the animation itself does not suggest: the server turns a swing
     * into a left click on the air, and that interaction carries the item the
     * player really holds. Left through, a lobby item lying under a staff tool
     * answers every left click its owner makes, in the plugin that put it
     * there, while the staff member is looking at something else entirely.
     * Everybody else seeing an arm that does not move is the smaller loss.
     *
     * <p>The cancel is decided before the repeat is: a swing that follows a
     * block or an entity press must not run the action twice, but it must
     * still not reach the world.
     */
    private void swing(PacketReceiveEvent event, OverlayView view, Player player) {
        if (new WrapperPlayClientAnimation(event).getHand() != InteractionHand.MAIN_HAND) {
            return;
        }
        int held = view.heldSlot();
        ClickKind kind = view.isSneaking() ? ClickKind.SHIFT_LEFT : ClickKind.LEFT;
        OverlayClicks.WorldPress press = worldPress(view, held, kind);
        if (press == OverlayClicks.WorldPress.PASS) {
            return;
        }
        event.setCancelled(true);
        if (press != OverlayClicks.WorldPress.PRESS || view.repeatsWorldPress(kind)) {
            return;
        }
        view.markWorldPress(kind);
        atPlayer(view, () -> view.press(held, kind, null, null));
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    /**
     * Puts a slot the client named into the player's inventory numbering.
     *
     * @return the inventory index, or {@code -1} when the slot is not one of
     *         the player's
     */
    private static int indexOf(UUID id, int window, int rawSlot) {
        if (window == 0) {
            return OverlaySlots.fromPlayerMenu(rawSlot);
        }
        int[] known = id == null ? null : WINDOWS.get(id);
        if (known == null || known[0] != window) {
            return -1;
        }
        return OverlaySlots.fromContainer(rawSlot, known[1]);
    }

    /**
     * Asks the server to say what it believes, so the client stops believing
     * what it predicted.
     *
     * <p>A refused click has already been drawn by the client, which moves the
     * item locally before the server answers. The answer never came, so this
     * asks for one; the outbound half of this class rewrites it on the way past,
     * and the overlay is intact again.
     */
    private static void resync(OverlayView view, Player player) {
        // One resend per tick, however many packets asked: each one is the
        // whole inventory, and a client spamming clicks asks every packet.
        if (!view.claimResync()) {
            return;
        }
        atPlayer(view, () -> {
            view.resynced();
            player.updateInventory();
        });
    }

    /**
     * Acknowledges a cancelled press's block prediction.
     *
     * <p>From 1.19 the client changes the world at once on a press and keeps the
     * change until the server acknowledges that press's sequence. A cancelled
     * packet is never acknowledged, so without this a button drawn as a bucket,
     * a seed or a block leaves a ghost behind where it was used.
     */
    private static void settle(PacketReceiveEvent event, int sequence) {
        User user = event.getUser();
        if (user != null) user.sendPacket(new WrapperPlayServerAcknowledgeBlockChanges(sequence));
    }

    private static void atPlayer(OverlayView view, Runnable work) {
        Tasks.of(view.plugin()).runAtEntity(view.viewer(), work);
    }

    /**
     * Finds the entity a click named, on the player's thread.
     *
     * <p>Searched near the player rather than looked up by id, because every
     * way of looking one up by id is either reflection into the server or a
     * scan of the whole world, and a click can only ever name something within
     * reach. The box is wider than reach so a moving target on a laggy
     * connection is still found.
     *
     * @return the entity, or {@code null} when it has already gone
     */
    private static @Nullable Entity nearby(Player player, int entityId) {
        for (Entity candidate : player.getNearbyEntities(REACH, REACH, REACH)) {
            if (candidate.getEntityId() == entityId) {
                return candidate;
            }
        }
        return null;
    }

    /** Resolves a block on the player's thread, where reading the world is safe. */
    private static @Nullable Block blockAt(Player player, Vector3i at) {
        return player.getWorld().getBlockAt(at.getX(), at.getY(), at.getZ());
    }

    private static @Nullable UUID uuidOf(@Nullable User user) {
        return user == null ? null : user.getUUID();
    }

    private static void forgetWindow(@Nullable User user) {
        UUID id = uuidOf(user);
        if (id != null) {
            WINDOWS.remove(id);
        }
    }

    @Override
    public void forget(UUID player) {
        WINDOWS.remove(player);
    }

    /**
     * Reads a click as the UI modules name it.
     *
     * <p>The same vocabulary a menu button answers to, so an overlay item and a
     * menu item are written the same way.
     *
     * @return the kind, or {@code null} for clicks nothing binds
     */
    static @Nullable ClickKind kindOf(WrapperPlayClientClickWindow.WindowClickType clickType,
                                      int button) {
        return switch (clickType) {
            case PICKUP -> button == 1 ? ClickKind.RIGHT : ClickKind.LEFT;
            case QUICK_MOVE -> button == 1 ? ClickKind.SHIFT_RIGHT : ClickKind.SHIFT_LEFT;
            case SWAP -> button == 40 ? ClickKind.SWAP : ClickKind.NUMBER_KEY;
            case CLONE -> ClickKind.MIDDLE;
            case THROW -> button == 1 ? ClickKind.CONTROL_DROP : ClickKind.DROP;
            case PICKUP_ALL -> ClickKind.DOUBLE;
            default -> null;
        };
    }
}
