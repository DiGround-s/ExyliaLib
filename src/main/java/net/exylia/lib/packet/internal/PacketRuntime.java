package net.exylia.lib.packet.internal;

import net.exylia.lib.debug.Debug;
import net.exylia.lib.packet.BlockMasks;
import net.exylia.lib.packet.FakeBlocks;
import net.exylia.lib.packet.FakeGameMode;
import net.exylia.lib.packet.GlowingBlocks;
import net.exylia.lib.packet.ItemLineProvider;
import net.exylia.lib.packet.ItemLines;
import net.exylia.lib.packet.MessageRule;
import net.exylia.lib.packet.Messages;
import net.exylia.lib.packet.Movement;
import net.exylia.lib.packet.PluginPackets;
import net.exylia.lib.packet.Reveal;
import net.exylia.lib.packet.RevealStyle;
import net.exylia.lib.packet.SilentContainer;
import net.exylia.lib.packet.Visibility;
import net.exylia.lib.packet.VisibilityRule;
import net.exylia.lib.packet.Volume;
import net.exylia.lib.packet.WorldBorders;
import net.exylia.lib.task.Tasks;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerKickEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The packet module's working parts.
 *
 * <p>Holds what every helper remembers — who is hidden from whom, who is
 * frozen where, which blocks each viewer was shown — and answers the packet
 * listener's questions from it. PacketEvents itself is only ever touched
 * through {@link PacketSink}, installed lazily on first use and only after
 * the plugin is confirmed present.
 */
public final class PacketRuntime {

    private static final Map<String, Impl> BY_PLUGIN = new ConcurrentHashMap<>();
    /** One plugin, one rule. */
    private static final Map<String, VisibilityRule> RULES = new ConcurrentHashMap<>();
    /** One plugin, one rule, for the lines a viewer must not read. */
    private static final Map<String, MessageRule> MESSAGE_RULES = new ConcurrentHashMap<>();
    /** viewer -> targets they may not see. */
    private static final Map<UUID, Set<UUID>> HIDDEN = new ConcurrentHashMap<>();
    /** Plugins whose rule hides in the world only, leaving the target on the tab list. */
    private static final Set<String> LISTED_RULES = ConcurrentHashMap.newKeySet();
    /** plugin -> its ghost rule: true draws the target faint to that viewer. */
    private static final Map<String, VisibilityRule> GHOST_RULES = new ConcurrentHashMap<>();
    /** viewer -> the hidden targets whose row stays on that viewer's tab list. */
    private static final Map<UUID, Set<UUID>> LISTED = new ConcurrentHashMap<>();
    /** entity id -> player, the way back from a packet to its subject. */
    private static final Map<Integer, UUID> ENTITY_IDS = new ConcurrentHashMap<>();
    /** frozen player -> anchor. */
    private static final Map<UUID, Location> ANCHORS = new ConcurrentHashMap<>();
    /** frozen player -> plugin that froze them. */
    private static final Map<UUID, String> FROZEN_BY = new ConcurrentHashMap<>();
    /** Frozen players whose camera is locked to the anchor's rotation as well. */
    private static final Set<UUID> ROTATION_LOCKED = ConcurrentHashMap.newKeySet();
    /** Confined player -> the square they may walk in. Their anchor follows them inside it. */
    private static final Map<UUID, Pen> PENS = new ConcurrentHashMap<>();
    /** When each pen's hitbox was last sent to its player. */
    private static final Map<UUID, Long> PEN_SENT = new ConcurrentHashMap<>();
    /** How often a pen's hitbox is sent again while its player plays. */
    private static final long PEN_RESEND_MILLIS = 2000L;
    /** viewer -> fake block positions they were shown. */
    private static final Map<UUID, Set<Location>> FAKED = new ConcurrentHashMap<>();
    /** viewer -> outlined position to the client-side entity drawing it. */
    static final Map<UUID, Map<Location, Integer>> OUTLINED = new ConcurrentHashMap<>();
    /** viewer -> how the invisible are drawn to them, and who asked for it. */
    private static final Map<UUID, Revealing> REVEALING = new ConcurrentHashMap<>();
    /** faked spectator -> real game mode at the time. */
    private static final Map<UUID, GameMode> SPECTATING = new ConcurrentHashMap<>();
    /** Told when a client starts ({@code true}) or stops drawing a camera view. */
    private static final Set<UUID> CAMERA_HELD = ConcurrentHashMap.newKeySet();
    private static final List<java.util.function.Consumer<Player>> CAMERA_HELD_HOOKS = new java.util.concurrent.CopyOnWriteArrayList<>();
    private static final List<java.util.function.BiConsumer<Player, Boolean>> CAMERA_VIEW_HOOKS =
            new java.util.concurrent.CopyOnWriteArrayList<>();
    private static final Set<String> WARNED = ConcurrentHashMap.newKeySet();

    private static volatile Plugin lib;
    private static volatile PacketSink sink;
    private static volatile boolean tried;
    private static volatile boolean listening;

    /** One viewer's reveal, and the plugin that owns it. */
    private record Revealing(String plugin, RevealStyle style) {
    }

    private PacketRuntime() {
    }

    /** Remembers the library plugin; listeners are installed on first use. */
    public static void init(Plugin plugin) {
        lib = plugin;
        // Installed now rather than at the first packet: installing it later
        // means loading PacketEvents' block-state table inside whatever asked
        // for the first outline, which is a hundred milliseconds of the server
        // thread at a moment nobody chose. See PacketHooks.warmBlockStates.
        if (Bukkit.getPluginManager().getPlugin("packetevents") != null) {
            sink();
            if (sink != null) {
                PacketHooks.warmBlockStates(plugin);
            }
        }
    }

    /** The library plugin, once {@link #init} ran. */
    static @Nullable Plugin lib() {
        return lib;
    }

    /**
     * Whether any plugin draws this player's client as a spectator: such a client
     * draws invisible entities see-through.
     */
    /**
     * The flying and walking speed a client in a camera view is told. A flying client's field of view is
     * 1.1 × (movement speed / walking speed + 1) / 2, held between 0.1 and 1.5: a walking speed next to nothing
     * holds it at 1.5 whatever the player does (a sprint, a jump, a speed or slowness effect), and the flying
     * speed next to nothing keeps the keys from moving them. Only a player who set FOV effects to 0% sees 1.0.
     */
    static final float STILL = 1.0E-4f;

    /**
     * A movement speed the client holds whatever a sprint adds (the attribute stops at this) with a walking speed that
     * makes its field of view scale exactly 1 in the air: 1.1 x (speed / walk + 1) / 2. FOV Effects then has
     * nothing to scale and only the FOV slider counts.
     */
    static final double FOV_SPEED = 1024;
    static final float FOV_WALK = (float) (FOV_SPEED * 1.1 / 0.9);
    /** Players whose camera view leaves the field of view to their FOV slider. */
    private static final java.util.Set<UUID> SLIDER_FOV = ConcurrentHashMap.newKeySet();

    /**
     * Leaves the field of view of a camera view to the player's FOV slider alone, or gives the client its real movement
     * speed back. Call it after starting the view and before ending it.
     */
    public static void sliderFov(Player player, boolean on) {
        PacketSink out = sink();
        if (out == null) return;
        if (on) {
            SLIDER_FOV.add(player.getUniqueId());
            out.abilities(player, true, true, true, STILL, FOV_WALK);
            out.movementSpeed(player, true);
        } else if (SLIDER_FOV.remove(player.getUniqueId())) {
            out.movementSpeed(player, false);
        }
    }

    static boolean sliderFov(UUID player) {
        return SLIDER_FOV.contains(player);
    }

    public static boolean inCameraView(UUID player) {
        return SPECTATING.containsKey(player);
    }

    /** Whether the client looks out of another entity's eyes: a cinematic, a replay, a spectator's target. */
    public static boolean cameraHeld(UUID player) {
        return CAMERA_HELD.contains(player);
    }

    /** Registers what to tell when a client's view goes to another entity. May run on any thread. */
    public static void onCameraHeld(java.util.function.Consumer<Player> hook) {
        CAMERA_HELD_HOOKS.add(hook);
    }

    /** From the camera packets on their way out: the one record that covers every camera, ours or not. */
    static void cameraMoved(Player player, boolean toAnother) {
        if (!toAnother) {
            CAMERA_HELD.remove(player.getUniqueId());
        } else if (CAMERA_HELD.add(player.getUniqueId())) {
            for (java.util.function.Consumer<Player> hook : CAMERA_HELD_HOOKS) hook.accept(player);
        }
    }

    /** Registers what to tell when a client starts or stops drawing a camera view. */
    public static void onCameraView(java.util.function.BiConsumer<Player, Boolean> hook) {
        CAMERA_VIEW_HOOKS.add(hook);
    }

    private static void cameraViewChanged(Player player, boolean enabled) {
        for (java.util.function.BiConsumer<Player, Boolean> hook : CAMERA_VIEW_HOOKS) {
            try {
                hook.accept(player, enabled);
            } catch (RuntimeException failed) {
                // A module's bookkeeping is not worth a camera that never ends.
            }
        }
    }

    public static boolean isAvailable() {
        return sink() != null;
    }

    /** player -> the item drawn in a hotbar slot that does not hold it. */
    private static final Map<UUID, Overlay> OVERLAYS = new ConcurrentHashMap<>();

    /** One drawn item, the hotbar slot it is drawn in, and what a drop of it means. */
    static final class Overlay {
        private final int slot;
        private final ItemStack item;
        private final @Nullable Runnable onDrop;
        /**
         * The item as PacketEvents writes it, converted on its first draw.
         *
         * <p>Converting goes through the server's own item serialization, and
         * the overlay is drawn into every inventory packet the player gets.
         * Typed {@code Object} so this class never names PacketEvents; two
         * threads converting at once both arrive at the same stack.
         */
        volatile Object encoded;

        Overlay(int slot, ItemStack item, @Nullable Runnable onDrop) {
            this.slot = slot;
            this.item = item;
            this.onDrop = onDrop;
        }

        int slot() {
            return slot;
        }

        ItemStack item() {
            return item;
        }

        @Nullable Runnable onDrop() {
            return onDrop;
        }
    }

    /**
     * Draws an item in one of a player's hotbar slots, whatever the server has
     * there, until it is removed.
     *
     * <p>The server's own inventory packets for that slot are rewritten on
     * their way out, so every redraw the server sends keeps it; nothing is
     * sent here. {@code Player#updateInventory} draws it now.
     *
     * @param player     who sees it
     * @param hotbarSlot 0–8
     * @param item       what they see
     * @param onDrop     what a drop of the drawn item means, on the player's
     *                   thread, or {@code null} to swallow the drop and keep
     *                   drawing it
     */
    public static void overlay(UUID player, int hotbarSlot, ItemStack item, @Nullable Runnable onDrop) {
        OVERLAYS.put(player, new Overlay(hotbarSlot, item.clone(), onDrop));
        sink();
    }

    /** Stops drawing a player's overlay. The next inventory packet shows the truth. */
    public static void removeOverlay(UUID player) {
        OVERLAYS.remove(player);
    }

    /** The hotbar slot a player's overlay is drawn in, or {@code -1} for none. */
    public static int overlaySlot(UUID player) {
        Overlay overlay = OVERLAYS.get(player);
        return overlay == null ? -1 : overlay.slot();
    }

    /** Whether anybody has an overlay, asked before a packet is decoded. */
    static boolean overlaysAnything() {
        return !OVERLAYS.isEmpty();
    }

    static @Nullable Overlay overlayOf(UUID player) {
        return OVERLAYS.get(player);
    }

    /**
     * Answers a player's attempt to drop an item only their client has.
     *
     * <p>The owner of the overlay decides what that means — a selection reads
     * it as "give me my inventory back" — and is told on the player's thread,
     * where it may write to the inventory. Nobody listening leaves the overlay
     * where it is, and either way the client is sent the truth again: it has
     * already taken the drawn item out of its own hand.
     *
     * @param player who dropped it
     */
    static void dropped(Player player, @Nullable Runnable onDrop) {
        Plugin plugin = lib;
        if (plugin == null) {
            return;
        }
        Tasks.of(plugin).runAtEntity(player, () -> {
            if (onDrop != null) {
                onDrop.run();
            }
            player.updateInventory();
        });
    }

    /**
     * Puts an objective back in a player's sidebar slot.
     *
     * <p>Used by the scoreboard module to take the slot back from whatever
     * claimed it. Does nothing without PacketEvents; the caller falls back to
     * re-sending the whole board.
     *
     * @return {@code true} when the packet was sent
     */
    public static boolean sidebarSlot(Player viewer, String objectiveName) {
        PacketSink current = sink();
        if (current == null) {
            return false;
        }
        current.sidebarSlot(viewer, objectiveName);
        return true;
    }

    public static PluginPackets of(Plugin plugin) {
        if (sink() == null && WARNED.add(plugin.getName())) {
            Debug.of(plugin).warn("PacketEvents is not available: vanish falls back to hidePlayer, freezing to"
                    + " movement checks, and the other packet helpers do nothing.");
        }
        return BY_PLUGIN.computeIfAbsent(plugin.getName(), name -> new Impl(plugin));
    }

    /** Undoes everything a plugin did, when it is disabled. */
    public static void release(String pluginName) {
        Impl impl = BY_PLUGIN.remove(pluginName);
        RULES.remove(pluginName);
        LISTED_RULES.remove(pluginName);
        GHOST_RULES.remove(pluginName);
        MESSAGE_RULES.remove(pluginName);
        if (impl != null) {
            impl.clear();
        }
        Mirrors.release(pluginName);
        Palettes.release(pluginName);
        if (sink != null) Scenes.release(pluginName);
        if (ItemDecor.unregister(pluginName)) {
            // Its lines are on screen until the slots are sent again.
            resendAll();
        }
    }

    /** Drops the listeners and everything remembered. */
    public static void shutdown() {
        // First, so releasing each plugin below schedules no resend on a
        // library that is going down.
        ItemDecor.shutdown();
        for (String name : new ArrayList<>(BY_PLUGIN.keySet())) {
            release(name);
        }
        PacketSink current = sink;
        if (current != null) {
            current.close();
        }
        sink = null;
        tried = false;
        listening = false;
        if (current != null) Scenes.clear();
        HIDDEN.clear();
        LISTED.clear();
        ENTITY_IDS.clear();
        ANCHORS.clear();
        FROZEN_BY.clear();
        ROTATION_LOCKED.clear();
        PENS.clear();
        FAKED.clear();
        OUTLINED.clear();
        SPECTATING.clear();
        SLIDER_FOV.clear();
        REVEALING.clear();
        GhostTeams.clear();
        GHOST_RULES.clear();
        OVERLAYS.clear();
        MESSAGE_RULES.clear();
        WARNED.clear();
        Mirrors.shutdown();
        Borders.shutdown();
        Masks.shutdown();
        Palettes.shutdown();
    }

    /** Installs a sink directly and resets state. For tests. */
    static void install(@Nullable PacketSink value) {
        shutdown();
        sink = value;
        tried = true;
    }

    /**
     * The sink, installed on first use.
     *
     * <p>The plugin-manager check is what keeps {@link PacketHooks} from ever
     * being loaded on a server without PacketEvents.
     */
    static PacketSink sink() {
        if (!tried) {
            synchronized (PacketRuntime.class) {
                if (!tried) {
                    tried = true;
                    if (Bukkit.getPluginManager().getPlugin("packetevents") != null) {
                        sink = PacketHooks.install();
                    }
                }
            }
        }
        ensureListening();
        return sink;
    }

    private static void ensureListening() {
        Plugin plugin = lib;
        if (listening || plugin == null) {
            return;
        }
        synchronized (PacketRuntime.class) {
            if (!listening) {
                listening = true;
                // Everyone already on: the join handler only covers the rest.
                for (Player online : Bukkit.getOnlinePlayers()) {
                    ENTITY_IDS.put(online.getEntityId(), online.getUniqueId());
                }
                Bukkit.getPluginManager().registerEvents(new BukkitHooks(), plugin);
                net.exylia.lib.respawn.Respawns.of(plugin).after(player -> {
                    RESYNCING.remove(player.getUniqueId());
                    // A respawn resets the client's border like a world change does.
                    Borders.resend(player);
                });
            }
        }
    }

    // ------------------------------------------------------------------
    // Answers for the packet listener. Cheap, lock-free, any thread.
    // ------------------------------------------------------------------

    /** Whether anybody is filtering messages at all, asked before a line is decoded. */
    static boolean filtersMessages() {
        return !MESSAGE_RULES.isEmpty();
    }

    /** Whether every rule lets this viewer read this line. */
    static boolean canRead(Player viewer, String message) {
        for (MessageRule rule : MESSAGE_RULES.values()) {
            if (!rule.canRead(viewer, message)) {
                return false;
            }
        }
        return true;
    }

    static boolean hidesAnything(UUID viewer) {
        Set<UUID> hidden = HIDDEN.get(viewer);
        return hidden != null && !hidden.isEmpty();
    }

    /**
     * Whether a player hidden from this viewer stands where this sound was
     * played: their steps, swimming, splashes and landings carry a position,
     * not their entity id. Only the viewer's hidden targets are looked at.
     */
    static boolean hidesSoundAt(UUID viewer, @Nullable org.bukkit.World world, double x, double y, double z) {
        Set<UUID> hidden = HIDDEN.get(viewer);
        if (hidden == null || world == null) {
            return false;
        }
        for (UUID target : hidden) {
            Player player = Bukkit.getPlayer(target);
            // A plain read of the position: safe off the target's thread, at worst a tick old.
            if (player != null && player.getWorld() == world) {
                Location at = player.getLocation();
                if (PacketHooks.standsAt(at.getX(), at.getY(), at.getZ(), x, y, z)) {
                    return true;
                }
            }
        }
        return false;
    }

    static boolean hidesProfile(UUID viewer, UUID target) {
        Set<UUID> hidden = HIDDEN.get(viewer);
        return hidden != null && hidden.contains(target);
    }

    /** Whether this hidden target's row stays on the viewer's tab list. */
    static boolean keepsListed(UUID viewer, UUID target) {
        Set<UUID> kept = LISTED.get(viewer);
        return kept != null && kept.contains(target);
    }

    /** Whether every rule hiding {@code target} from {@code viewer} leaves them on the tab list. */
    static boolean listedHide(Player viewer, Player target) {
        for (Map.Entry<String, VisibilityRule> rule : RULES.entrySet()) {
            if (!LISTED_RULES.contains(rule.getKey()) && !rule.getValue().canSee(viewer, target)) {
                return false;
            }
        }
        return true;
    }

    /** Whether this word is the name of an online player hidden from this viewer (a listed one is not). */
    static boolean hidesName(UUID viewer, String word) {
        Set<UUID> hidden = HIDDEN.get(viewer);
        if (hidden == null) {
            return false;
        }
        for (UUID target : hidden) {
            if (keepsListed(viewer, target)) {
                continue;
            }
            Player player = Bukkit.getPlayer(target);
            if (player != null && player.getName().equalsIgnoreCase(word)) {
                return true;
            }
        }
        return false;
    }

    static boolean hidesEntity(UUID viewer, int entityId) {
        UUID target = ENTITY_IDS.get(entityId);
        return target != null && hidesProfile(viewer, target);
    }

    /** How the invisible are drawn to this viewer, or {@code null} for not at all. */
    static @Nullable RevealStyle revealStyle(UUID viewer) {
        Revealing revealing = REVEALING.get(viewer);
        return revealing == null ? null : revealing.style();
    }

    /** Entity flag 0x20: invisible. */
    private static final byte INVISIBLE = 0x20;
    /** Entity flag 0x40: glowing. */
    private static final byte GLOWING = 0x40;

    /**
     * The shared entity flags as a revealed player is drawn.
     *
     * <p>Only the invisibility bit is answered — cleared for a whole body, or
     * joined by the glow bit for an outline — so sneaking, sprinting and
     * burning stay as the server sent them. Flags with nothing hidden in them
     * come back untouched.
     */
    public static byte drawn(byte flags, RevealStyle style) {
        if ((flags & INVISIBLE) == 0) {
            return flags;
        }
        return style == RevealStyle.OUTLINE
                ? (byte) (flags | GLOWING)
                : (byte) (flags & ~INVISIBLE);
    }

    /**
     * Whether an entity id belongs to a player.
     *
     * <p>Asked before an invisible entity is drawn: an armour stand holding a
     * hologram is invisible on purpose and must stay that way.
     */
    static boolean isPlayerEntity(int entityId) {
        return ENTITY_IDS.containsKey(entityId);
    }

    static @Nullable Location anchorOf(UUID player) {
        return ANCHORS.get(player);
    }

    static boolean rotationLocked(UUID player) {
        return ROTATION_LOCKED.contains(player);
    }

    /**
     * The box a confined player may walk in, {@code reach} to each side of {@code centre} turned with its
     * yaw, from a little under their feet to a jump over their head, and the client-side hitbox that fills it.
     */
    record Pen(Location centre, Volume box, int hitbox) {

        boolean holds(double x, double y, double z) {
            return box.holds(x, y, z);
        }

        /**
         * Gone, not stepping out: under the floor or over the ceiling (a fall, a flight, an elytra), or more
         * than a block past an edge (lag, a pearl, knockback). Such a player goes back to the centre rather
         * than to where they last stood, which may itself be over nothing.
         */
        boolean strays(double x, double y, double z) {
            return y < box.bottom() || y > box.top() || !box.holdsColumn(x, z, 1.0);
        }
    }

    /** How far under the pen's floor a player may be before they are put back: a dropped half slab, no more. */
    static final double PEN_BELOW = 0.55;
    /** How far over it: a jump and a bit, never a flight out of a room. */
    static final double PEN_ABOVE = 2.6;

    /** The anchor put back on a pen's centre, for a player who strayed from it. */
    static Location recentre(UUID player, Pen pen) {
        Location anchor = ANCHORS.get(player);
        Location back = pen.centre().clone();
        if (anchor != null) {
            back.setYaw(anchor.getYaw());
            back.setPitch(anchor.getPitch());
        }
        ANCHORS.put(player, back);
        return back;
    }

    /** When each player was last let go, for the flying kick's grace. */
    private static final Map<UUID, Long> LET_GO = new ConcurrentHashMap<>();
    private static final long LET_GO_GRACE_MILLIS = 5000L;

    /** Fake blocks a viewer keeps through the server's own updates: packed position to what they see. */
    private static final Map<UUID, Map<Long, BlockData>> KEPT = new ConcurrentHashMap<>();
    static long pack(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }

    static @Nullable Map<Long, BlockData> keptOf(UUID viewer) {
        Map<Long, BlockData> kept = KEPT.get(viewer);
        return kept == null || kept.isEmpty() ? null : kept;
    }

    /** Sends a viewer the blocks they keep in one chunk again, after the server sent the chunk's real ones. */
    static void rekeep(Player viewer, int chunkX, int chunkZ) {
        Map<Long, BlockData> kept = KEPT.get(viewer.getUniqueId());
        PacketSink out = sink;
        if (kept == null || out == null) return;
        Map<Location, BlockData> here = new HashMap<>();
        kept.forEach((packed, data) -> {
            int x = (int) (packed >> 38);
            int z = (int) (packed << 26 >> 38);
            int y = (int) (packed << 52 >> 52);
            if (x >> 4 == chunkX && z >> 4 == chunkZ) here.put(new Location(viewer.getWorld(), x, y, z), data);
        });
        if (!here.isEmpty()) SectionGroups.group(here.keySet()).forEach((section, positions) ->
                out.blocks(viewer, section, positions, here));
    }

    static @Nullable Pen penOf(UUID player) {
        return PENS.get(player);
    }

    /** Moves a confined player's anchor to where they now stand inside their pen. */
    static void settle(UUID player, double x, double y, double z) {
        ANCHORS.computeIfPresent(player, (id, anchor) ->
                new Location(anchor.getWorld(), x, y, z, anchor.getYaw(), anchor.getPitch()));
    }

    /**
     * Sends a pen's hitbox again once it has gone a while unsent. A client can drop it without the server
     * hearing (a chunk sent again round it, a room's blocks redrawn), and without it every click at
     * nothing makes the client ignore the next ones for half a second: sent again, it is never gone long.
     */
    static void keepPen(Player player, Pen pen) {
        long now = System.currentTimeMillis();
        Long last = PEN_SENT.get(player.getUniqueId());
        if (last != null && now - last < PEN_RESEND_MILLIS) {
            return;
        }
        PEN_SENT.put(player.getUniqueId(), now);
        PacketSink out = sink;
        if (out != null) {
            out.hitbox(player, pen.hitbox(), pen.centre().clone().subtract(0, 2, 0), penWidth(pen.box().reach()), 10f);
        }
    }

    /** Wide enough to hold the eyes from any corner of a pen {@code inside} to each side. */
    static float penWidth(double inside) {
        return (float) (2 * (inside * Math.sqrt(2) + 1));
    }

    /** Forgets a player's pen and takes its hitbox out of their client. */
    private static void unpen(UUID player) {
        PEN_SENT.remove(player);
        Pen pen = PENS.remove(player);
        PacketSink out = sink;
        Player online = Bukkit.getPlayer(player);
        if (pen != null && out != null && online != null) {
            out.destroyEntities(online, new int[]{pen.hitbox()});
        }
    }

    /** Whether any plugin's rule says {@code viewer} may see {@code target}. */
    static boolean allowed(Player viewer, Player target) {
        if (viewer.equals(target)) {
            return true;
        }
        for (VisibilityRule rule : RULES.values()) {
            if (!rule.canSee(viewer, target)) {
                return false;
            }
        }
        return true;
    }

    /** Whether any plugin draws anybody faint: until then no team packet needs watching. */
    static boolean ghostsRegistered() {
        return !GHOST_RULES.isEmpty();
    }

    /** Whether any plugin's ghost rule draws {@code target} faint to {@code viewer}. */
    static boolean ghosted(Player viewer, Player target) {
        for (VisibilityRule rule : GHOST_RULES.values()) {
            if (rule.canSee(viewer, target)) return true;
        }
        return false;
    }

    /** Draws one target faint or whole to one viewer, telling their client what changed. */
    static void ghost(@Nullable PacketSink out, Player viewer, Player target, boolean faint) {
        if (out == null) return;
        List<GhostTeams.Op> ops = GhostTeams.set(viewer.getUniqueId(), viewer.getName(), target.getName(),
                target.getEntityId(), faint);
        if (ops.isEmpty()) return;
        out.ghostTeams(viewer, ops);
        out.resendFlags(viewer, target);
    }

    /** Forgets a player who left, as a viewer and as a subject. */
    public static void forget(Player player) {
        UUID id = player.getUniqueId();
        PEN_SENT.remove(id);
        HIDDEN.remove(id);
        for (Set<UUID> hidden : HIDDEN.values()) {
            hidden.remove(id);
        }
        GhostTeams.forget(id);
        PacketSink ghostOut = sink;
        GhostTeams.leave(player.getName(), player.getEntityId()).forEach((viewerId, ops) -> {
            Player viewer = Bukkit.getPlayer(viewerId);
            if (viewer != null && ghostOut != null) ghostOut.ghostTeams(viewer, ops);
        });
        // The server sends a quit's tab removal only to those who saw the player; the listed rows go by hand.
        LISTED.remove(id);
        PacketSink out = sink;
        for (Map.Entry<UUID, Set<UUID>> kept : LISTED.entrySet()) {
            Player viewer = kept.getValue().remove(id) ? Bukkit.getPlayer(kept.getKey()) : null;
            if (viewer != null && out != null) out.unlist(viewer, id);
        }
        ENTITY_IDS.remove(player.getEntityId());
        ANCHORS.remove(id);
        FROZEN_BY.remove(id);
        ROTATION_LOCKED.remove(id);
        PENS.remove(id);
        LET_GO.remove(id);
        FAKED.remove(id);
        KEPT.remove(id);
        Masks.forget(id);
        Palettes.forget(id);
        if (sink != null) Scenes.forget(id);
        OUTLINED.remove(id);
        SPECTATING.remove(id);
        SLIDER_FOV.remove(id);
        CAMERA_HELD.remove(id);
        REVEALING.remove(id);
        OVERLAYS.remove(id);
        Mirrors.forget(player);
        ItemDecor.forget(id);
        RESYNCING.remove(id);
        RECONCILED.remove(id);
        Borders.forget(player);
    }

    // ------------------------------------------------------------------

    /** Sends a viewer's inventory and open window again, on their thread. */
    static void resend(Player viewer) {
        Plugin plugin = lib;
        if (plugin != null && sink() != null) {
            Tasks.of(plugin).runAtEntity(viewer, viewer::updateInventory);
        }
    }

    /** {@link #resend} a tick later, once whatever changed has been applied. */
    static void resendLater(Player viewer) {
        Plugin plugin = lib;
        if (plugin != null && sink() != null) {
            Tasks.of(plugin).runAtEntityLater(viewer, 1, viewer::updateInventory);
        }
    }

    /** Players with a resend already queued for the next tick, so a burst of clicks sends once. */
    private static final Set<UUID> RESYNCING = ConcurrentHashMap.newKeySet();

    /** When each player's last click was turned into a full resend; see PacketHooks. */
    static final Map<UUID, Long> RECONCILED = new ConcurrentHashMap<>();

    /**
     * Sends the window again a tick after a click, when items carry lines.
     *
     * <p>The client predicts a click with the items it was shown, and those
     * carry lines the server's do not. Most of the time the server's answer
     * puts every slot right; when a prediction and the server part ways — a
     * shift-click that lands in another slot, a cancelled click in a menu — a
     * slot the answer skipped kept the prediction, and the player saw an item
     * twice until the window was sent again. Sending it again after every
     * click is one packet at the speed a person clicks, and leaves nothing
     * behind.
     */
    static void resyncAfterClick(org.bukkit.entity.HumanEntity who) {
        if (!(who instanceof Player player) || !ItemDecor.decoratesAnything()
                || player.getGameMode() == GameMode.CREATIVE) {
            return;
        }
        Plugin plugin = lib;
        if (plugin == null || sink() == null || !RESYNCING.add(player.getUniqueId())) {
            return;
        }
        // A task for a dead player never runs; the respawn clears the mark.
        Tasks.of(plugin).runAtEntityLater(player, 1, () -> {
            RESYNCING.remove(player.getUniqueId());
            player.updateInventory();
        });
    }

    static void resendAll() {
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            resend(viewer);
        }
    }

    /** Takes every viewer's outline off these blocks. */
    static void unoutline(java.util.Collection<org.bukkit.block.Block> blocks) {
        if (OUTLINED.isEmpty() || blocks.isEmpty()) {
            return;
        }
        PacketSink out = sink();
        for (Map.Entry<UUID, Map<Location, Integer>> viewer : OUTLINED.entrySet()) {
            java.util.List<Integer> gone = new java.util.ArrayList<>();
            for (org.bukkit.block.Block block : blocks) {
                Integer id = viewer.getValue().remove(block.getLocation());
                if (id != null) {
                    gone.add(id);
                }
            }
            Player online = Bukkit.getPlayer(viewer.getKey());
            if (gone.isEmpty() || out == null || online == null) {
                continue;
            }
            out.destroyEntities(online, gone.stream().mapToInt(Integer::intValue).toArray());
        }
    }

    /** Bukkit's side: the safety net under the packet path, and cleanup. */
    static final class BukkitHooks implements Listener {

        @EventHandler(priority = EventPriority.MONITOR)
        public void onJoin(PlayerJoinEvent event) {
            ENTITY_IDS.put(event.getPlayer().getEntityId(), event.getPlayer().getUniqueId());
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onQuit(PlayerQuitEvent event) {
            forget(event.getPlayer());
        }

        /**
         * Any move, same world or not: Folia fires no {@code PlayerChangedWorldEvent}, and while a move into another
         * world is under way the listener still reads the old world and lets that world's own border through. Sent
         * again once the move has landed, and once more a little later for a Folia move between regions.
         */
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onMoved(PlayerTeleportEvent event) {
            Borders.resendAfterMove(event.getPlayer());
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onWorldChange(PlayerChangedWorldEvent event) {
            // The client dropped every chunk of the old world; so do we.
            FAKED.remove(event.getPlayer().getUniqueId());
            KEPT.remove(event.getPlayer().getUniqueId());
            Masks.forget(event.getPlayer().getUniqueId());
            // Its entities went with them: forget without sending a despawn.
            OUTLINED.remove(event.getPlayer().getUniqueId());
            Borders.resend(event.getPlayer());
        }

        // An outline is a display of the block drawn over it: once the block is gone it would float
        // there as a ghost, so it goes with the block.
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onBreak(org.bukkit.event.block.BlockBreakEvent event) {
            unoutline(java.util.List.of(event.getBlock()));
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onBlockExplode(org.bukkit.event.block.BlockExplodeEvent event) {
            unoutline(event.blockList());
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onEntityExplode(org.bukkit.event.entity.EntityExplodeEvent event) {
            unoutline(event.blockList());
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onOpen(InventoryOpenEvent event) {
            // Read here, on the server thread, for the packet thread to use
            // once the window's number goes out.
            Inventory top = event.getView().getTopInventory();
            ItemDecor.opening(event.getPlayer().getUniqueId(), top.getSize(), top.getHolder(false));
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onClose(InventoryCloseEvent event) {
            ItemDecor.closed(event.getPlayer().getUniqueId());
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onClick(InventoryClickEvent event) {
            resyncAfterClick(event.getWhoClicked());
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onDrag(InventoryDragEvent event) {
            resyncAfterClick(event.getWhoClicked());
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onGameMode(PlayerGameModeChangeEvent event) {
            // Entering creative: the client must hold the items as they are,
            // before it hands any of them back. Leaving it: draw the lines again.
            boolean creativeBefore = event.getPlayer().getGameMode() == GameMode.CREATIVE;
            boolean creativeAfter = event.getNewGameMode() == GameMode.CREATIVE;
            if (creativeBefore != creativeAfter && ItemDecor.decoratesAnything()) {
                resendLater(event.getPlayer());
            }
        }

        @EventHandler(ignoreCancelled = true)
        public void onMove(PlayerMoveEvent event) {
            Location anchor = ANCHORS.get(event.getPlayer().getUniqueId());
            Location to = event.getTo();
            if (anchor == null || to == null || !anchor.getWorld().equals(to.getWorld())) {
                return;
            }
            UUID id = event.getPlayer().getUniqueId();
            Pen pen = PENS.get(id);
            if (pen != null && pen.holds(to.getX(), to.getY(), to.getZ())) {
                settle(id, to.getX(), to.getY(), to.getZ());
                return;
            }
            if (pen != null && pen.strays(to.getX(), to.getY(), to.getZ())) {
                anchor = recentre(id, pen);
            }
            boolean locked = ROTATION_LOCKED.contains(id);
            if (anchor.distanceSquared(to) > 1e-6
                    || locked && PacketHooks.turned(anchor, to.getYaw(), to.getPitch())) {
                // A bounce-back inside a move listener: an allowed exception to the Teleports rule.
                Location back = anchor.clone();
                if (!locked) {
                    back.setYaw(to.getYaw());
                    back.setPitch(to.getPitch());
                }
                event.setTo(back);
            }
        }

        /** Nothing a held player does in their box hurts them on landing. */
        @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
        public void onFall(EntityDamageEvent event) {
            if (event.getCause() == EntityDamageEvent.DamageCause.FALL && event.getEntity() instanceof Player player
                    && ANCHORS.containsKey(player.getUniqueId())) {
                event.setCancelled(true);
                player.setFallDistance(0);
            }
        }

        /**
         * A held player stands on what the server may not have (a room's floor over nothing), and the
         * server, seeing them float, would kick them for flying.
         */
        @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
        public void onKick(PlayerKickEvent event) {
            UUID id = event.getPlayer().getUniqueId();
            Long let = LET_GO.get(id);
            // The server counts the floating up while they are held and kicks the moment they are let go,
            // before the barriers under them are gone from their client: a few seconds' grace after.
            if (event.getCause() == PlayerKickEvent.Cause.FLYING_PLAYER
                    && (ANCHORS.containsKey(id) || let != null && System.currentTimeMillis() - let < LET_GO_GRACE_MILLIS)) {
                event.setCancelled(true);
            }
        }

        private static final Set<String> LEAVING_CAUSES = Set.of("ENDER_PEARL", "CHORUS_FRUIT", "CONSUMABLE_EFFECT",
                "NETHER_PORTAL", "END_PORTAL", "END_GATEWAY");

        /** A pearl, a chorus fruit or a portal would take a held player out of their box: refused. */
        @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
        public void onTeleport(PlayerTeleportEvent event) {
            if (!ANCHORS.containsKey(event.getPlayer().getUniqueId())) {
                return;
            }
            // By name: the chorus fruit's cause was renamed CONSUMABLE_EFFECT in 1.21.2.
            if (LEAVING_CAUSES.contains(event.getCause().name())) {
                event.setCancelled(true);
            }
        }

        /** Gliding needs a fall; a held player has none to start. */
        @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
        public void onGlide(EntityToggleGlideEvent event) {
            if (event.isGliding() && event.getEntity() instanceof Player player
                    && ANCHORS.containsKey(player.getUniqueId())) {
                event.setCancelled(true);
            }
        }
    }

    // ------------------------------------------------------------------

    /** One plugin's helpers. */
    private static final class Impl implements PluginPackets, Visibility, FakeBlocks,
            Movement, FakeGameMode, Reveal {

        private final Plugin plugin;
        private final String name;
        private final SilentContainer containers;
        private final BlockOutlines outlines;
        private final Borders borders;
        private final Masks masks;

        /** Its own object rather than another face of this one: {@code clear()} is already taken here. */
        private final ItemLines itemLines = new ItemLines() {
            @Override
            public void provider(@NotNull ItemLineProvider provider) {
                ItemDecor.register(plugin, provider);
            }

            @Override
            public void clearProvider() {
                if (ItemDecor.unregister(name)) {
                    resendAll();
                }
            }

            @Override
            public void refresh(@NotNull Player viewer) {
                resend(viewer);
            }

            @Override
            public void refreshAll() {
                resendAll();
            }
        };

        private final Messages messages = new Messages() {
            @Override
            public void rule(@NotNull MessageRule rule) {
                MESSAGE_RULES.put(name, rule);
            }

            @Override
            public void clearRule() {
                MESSAGE_RULES.remove(name);
            }
        };

        Impl(Plugin plugin) {
            this.plugin = plugin;
            this.name = plugin.getName();
            this.containers = new Mirrors(plugin);
            this.outlines = new BlockOutlines(plugin);
            this.borders = new Borders(plugin);
            this.masks = new Masks(plugin);
        }

        /**
         * The plugin every hide and show is made in the name of.
         *
         * <p>One for the whole server, never the calling plugin. The server
         * keeps a hide per plugin, and only that plugin's show undoes it, while
         * the record of who is hidden is shared by every plugin here: a player
         * hidden by vanish and shown by an arena was still hidden by vanish,
         * and nothing would ever show them again. The calling plugin is only
         * the answer on a server where the library never initialised.
         */
        private Plugin handle() {
            Plugin shared = lib;
            return shared != null ? shared : plugin;
        }

        @Override public @NotNull Visibility visibility() { return this; }
        @Override public @NotNull Reveal reveal() { return this; }
        @Override public @NotNull FakeBlocks fakeBlocks() { return this; }
        @Override public @NotNull GlowingBlocks glowingBlocks() { return outlines; }
        @Override public @NotNull Movement movement() { return this; }
        @Override public @NotNull FakeGameMode fakeGameMode() { return this; }
        @Override public @NotNull SilentContainer silentContainer() { return containers; }
        @Override public @NotNull Messages messages() { return messages; }
        @Override public @NotNull WorldBorders worldBorders() { return borders; }
        @Override public @NotNull ItemLines itemLines() { return itemLines; }
        @Override public @NotNull BlockMasks blockMasks() { return masks; }

        /** Puts back everything this plugin changed. */
        void clear() {
            borders.release();
            masks.unmaskAll();
            for (UUID id : new ArrayList<>(FROZEN_BY.keySet())) {
                if (name.equals(FROZEN_BY.get(id))) {
                    ANCHORS.remove(id);
                    FROZEN_BY.remove(id);
                    ROTATION_LOCKED.remove(id);
                    unpen(id);
                }
            }
            for (UUID id : new ArrayList<>(REVEALING.keySet())) {
                Revealing revealing = REVEALING.get(id);
                if (revealing != null && name.equals(revealing.plugin())) {
                    REVEALING.remove(id);
                }
            }
            for (Player viewer : Bukkit.getOnlinePlayers()) {
                clear(viewer);
                outlines.clear(viewer);
                if (SPECTATING.containsKey(viewer.getUniqueId())) {
                    cameraView(viewer, false);
                }
            }
            // With this plugin's rule gone, everyone it hid may be visible again.
            for (Player target : Bukkit.getOnlinePlayers()) {
                refresh(target);
            }
        }

        // ---- Visibility ----

        @Override
        public void rule(@NotNull VisibilityRule rule) {
            rule(rule, false);
        }

        @Override
        public void rule(@NotNull VisibilityRule rule, boolean listed) {
            if (listed) LISTED_RULES.add(name);
            else LISTED_RULES.remove(name);
            RULES.put(name, rule);
        }

        @Override
        public void ghosts(@NotNull VisibilityRule rule) {
            GHOST_RULES.put(name, rule);
        }

        @Override
        public void refresh(@NotNull Player target) {
            // Without packets the hide is Bukkit's hidePlayer alone: the target vanishes from the
            // world and the tab list, but what other plugins send about them is not filtered.
            PacketSink out = sink();
            UUID targetId = target.getUniqueId();
            ENTITY_IDS.put(target.getEntityId(), targetId);
            for (Player viewer : Bukkit.getOnlinePlayers()) {
                if (!viewer.equals(target)) {
                    refreshPair(out, viewer, target, targetId);
                }
            }
        }

        @Override
        public void refresh(@NotNull Player viewer, @NotNull Player target) {
            if (viewer.equals(target)) {
                return;
            }
            ENTITY_IDS.put(target.getEntityId(), target.getUniqueId());
            refreshPair(sink(), viewer, target, target.getUniqueId());
        }

        private void refreshPair(PacketSink out, Player viewer, Player target, UUID targetId) {
            Set<UUID> hidden = HIDDEN.computeIfAbsent(viewer.getUniqueId(),
                    ignored -> ConcurrentHashMap.newKeySet());
            Set<UUID> kept = LISTED.computeIfAbsent(viewer.getUniqueId(),
                    ignored -> ConcurrentHashMap.newKeySet());
            boolean allowed = allowed(viewer, target);
            boolean listed = !allowed && out != null && listedHide(viewer, target);
            ghost(out, viewer, target, allowed && !GHOST_RULES.isEmpty() && ghosted(viewer, target));
            if (!allowed && hidden.add(targetId)) {
                // The record first: whatever the tracker sends from here on
                // is filtered before the despawn even arrives.
                if (listed) kept.add(targetId);
                Tasks.of(plugin).runAtEntity(viewer, () -> {
                    // A target who rejoined is still hidden by UUID from before, so the server never sent
                    // their row: a show sends it (its spawn is filtered) and the hide below keeps it.
                    if (listed && !viewer.canSee(target)) viewer.showPlayer(handle(), target);
                    viewer.hidePlayer(handle(), target);
                    if (out == null) return;
                    if (listed) out.destroyEntities(viewer, new int[]{target.getEntityId()});
                    else out.despawn(viewer, target.getEntityId(), targetId);
                });
            } else if (!allowed && (listed ? kept.add(targetId) : kept.remove(targetId))) {
                // Still hidden, but whether the row stays changed (vanish on or off over a listed hide).
                if (listed) {
                    // A show re-adds the row (its spawn is filtered, the target is still hidden), and the
                    // hide's own removal is dropped.
                    Tasks.of(plugin).runAtEntity(viewer, () -> {
                        viewer.showPlayer(handle(), target);
                        viewer.hidePlayer(handle(), target);
                    });
                } else if (out != null) {
                    out.unlist(viewer, targetId);
                }
            } else if (allowed && (hidden.remove(targetId) | kept.remove(targetId) | !viewer.canSee(target))) {
                // Not only when the record says hidden. The record is
                // forgotten on quit before the plugins that hid the player
                // hear about it, but the server keeps the hide on the
                // viewer by the target's UUID; without this a player who
                // quit hidden came back invisible to that viewer for good.
                Tasks.of(plugin).runAtEntity(viewer, () -> viewer.showPlayer(handle(), target));
            }
    }

        @Override
        public boolean canSee(@NotNull Player viewer, @NotNull Player target) {
            return !hidesProfile(viewer.getUniqueId(), target.getUniqueId());
        }

        // ---- FakeBlocks ----

        @Override
        public void show(@NotNull Player viewer, @NotNull Map<Location, BlockData> blocks) {
            PacketSink out = sink();
            if (out == null || blocks.isEmpty()) {
                return;
            }
            Map<Location, BlockData> here = new HashMap<>();
            for (Map.Entry<Location, BlockData> entry : blocks.entrySet()) {
                Location at = entry.getKey();
                if (at.getWorld() != null && at.getWorld().equals(viewer.getWorld())) {
                    here.put(at.getBlock().getLocation(), entry.getValue());
                }
            }
            Set<Location> shown = FAKED.computeIfAbsent(viewer.getUniqueId(),
                    ignored -> ConcurrentHashMap.newKeySet());
            shown.addAll(here.keySet());
            SectionGroups.group(here.keySet()).forEach((section, positions) ->
                    out.blocks(viewer, section, positions, here));
        }

        @Override
        public void keep(@NotNull Player viewer, @NotNull Map<Location, BlockData> blocks) {
            Map<Long, BlockData> kept = KEPT.computeIfAbsent(viewer.getUniqueId(), ignored -> new ConcurrentHashMap<>());
            for (Map.Entry<Location, BlockData> entry : blocks.entrySet()) {
                Location at = entry.getKey();
                if (at.getWorld() != null && at.getWorld().equals(viewer.getWorld())) {
                    kept.put(pack(at.getBlockX(), at.getBlockY(), at.getBlockZ()), entry.getValue());
                }
            }
            show(viewer, blocks);
        }

        @Override
        public void seal(@NotNull Player viewer, @Nullable Volume box) {
            if (sink() != null) Scenes.seal(viewer, name, box);
        }

        @Override
        public void spare(@NotNull Player viewer, int entityId, boolean on) {
            if (sink() != null) Scenes.spare(viewer, entityId, on);
        }

        @Override
        public void clear(@NotNull Player viewer) {
            KEPT.remove(viewer.getUniqueId());
            Set<Location> shown = FAKED.remove(viewer.getUniqueId());
            if (shown != null) {
                restore(viewer, shown);
            }
        }

        @Override
        public void clear(@NotNull Player viewer, @NotNull Collection<Location> positions) {
            Map<Long, BlockData> kept = KEPT.get(viewer.getUniqueId());
            if (kept != null) {
                for (Location at : positions) {
                    kept.remove(pack(at.getBlockX(), at.getBlockY(), at.getBlockZ()));
                }
            }
            Set<Location> shown = FAKED.get(viewer.getUniqueId());
            if (shown == null) {
                return;
            }
            List<Location> restore = new ArrayList<>();
            for (Location at : positions) {
                Location key = at.getBlock().getLocation();
                if (shown.remove(key)) {
                    restore.add(key);
                }
            }
            restore(viewer, restore);
        }

        private void restore(Player viewer, Collection<Location> positions) {
            // While the server stops every client is about to be dropped, and Folia
            // refuses region tasks once its regions have halted.
            if (positions.isEmpty() || !viewer.isOnline() || Bukkit.isStopping()) {
                return;
            }
            // The real block is read on the region that owns it: on Folia a fake
            // block can sit far from the viewer, outside the viewer's region.
            for (Location at : positions) {
                Tasks.of(plugin).runAtLocation(at, () -> {
                    if (viewer.isOnline() && at.getWorld().equals(viewer.getWorld())) {
                        viewer.sendBlockChange(at, at.getBlock().getBlockData());
                        // A block change alone brings a sign back blank: what it holds comes separately.
                        if (!at.getBlock().getType().isAir()
                                && at.getBlock().getState(false) instanceof org.bukkit.block.TileState tile) {
                            viewer.sendBlockUpdate(at, tile);
                        }
                    }
                });
            }
        }

        // ---- Movement ----

        @Override
        public void freeze(@NotNull Player player) {
            freeze(player, false);
        }

        @Override
        public void freeze(@NotNull Player player, boolean lockRotation) {
            UUID id = player.getUniqueId();
            unpen(id);
            if (lockRotation) {
                ROTATION_LOCKED.add(id);
            } else {
                ROTATION_LOCKED.remove(id);
            }
            ANCHORS.put(id, player.getLocation().clone());
            FROZEN_BY.put(id, name);
            sink();
        }

        @Override
        public void confine(@NotNull Player player, @NotNull Location centre, double reach) {
            freeze(player);
            // The body is 0.6 wide: kept that far in, it never pokes through a wall.
            double inside = Math.max(0, reach - 0.35);
            PacketSink out = sink();
            int hitbox = out == null ? -1 : out.newEntityId();
            // From a dropped half slab under the lower of the centre and the feet to a jump over the higher.
            double feet = player.getLocation().getY();
            Volume box = new Volume(centre.getX(), centre.getZ(), centre.getYaw(), inside,
                    Math.min(centre.getY(), feet) - PEN_BELOW, Math.max(centre.getY(), feet) + PEN_ABOVE);
            PENS.put(player.getUniqueId(), new Pen(centre.clone(), box, hitbox));
            if (out != null) {
                // Wide enough to hold the eyes from any corner, from below the feet to well over the head.
                out.hitbox(player, hitbox, centre.clone().subtract(0, 2, 0), penWidth(inside), 10f);
                PEN_SENT.put(player.getUniqueId(), System.currentTimeMillis());
            }
        }

        @Override
        public void unfreeze(@NotNull Player player) {
            if (name.equals(FROZEN_BY.get(player.getUniqueId()))) {
                LET_GO.put(player.getUniqueId(), System.currentTimeMillis());
                FROZEN_BY.remove(player.getUniqueId());
                ANCHORS.remove(player.getUniqueId());
                ROTATION_LOCKED.remove(player.getUniqueId());
                unpen(player.getUniqueId());
            }
        }

        @Override
        public boolean isFrozen(@NotNull Player player) {
            return name.equals(FROZEN_BY.get(player.getUniqueId()));
        }

        // ---- Reveal ----

        @Override
        public void show(@NotNull Player viewer, @NotNull RevealStyle style) {
            if (sink() == null) {
                return;
            }
            REVEALING.put(viewer.getUniqueId(), new Revealing(name, style));
            retrack(viewer);
        }

        @Override
        public void hide(@NotNull Player viewer) {
            Revealing revealing = REVEALING.get(viewer.getUniqueId());
            if (revealing == null || !name.equals(revealing.plugin())) {
                return;
            }
            REVEALING.remove(viewer.getUniqueId());
            retrack(viewer);
        }

        @Override
        public @Nullable RevealStyle styleOf(@NotNull Player viewer) {
            Revealing revealing = REVEALING.get(viewer.getUniqueId());
            return revealing == null || !name.equals(revealing.plugin()) ? null : revealing.style();
        }

        /**
         * Has the invisible players around a viewer tracked again.
         *
         * <p>The flags reach a client once, when they change: a viewer who
         * turns this on afterwards would keep the render they were already
         * given. Rebuilding that byte here would mean guessing what else is in
         * it — sneaking, sprinting, on fire — so the players are dropped and
         * tracked again instead, and the metadata the server sends next goes
         * through the filter.
         */
        private void retrack(Player viewer) {
            Tasks.of(plugin).runAtEntity(viewer, () -> {
                List<Player> invisible = new ArrayList<>();
                for (Player target : Bukkit.getOnlinePlayers()) {
                    if (!target.equals(viewer) && target.isInvisible()
                            && target.getWorld().equals(viewer.getWorld())
                            && !hidesProfile(viewer.getUniqueId(), target.getUniqueId())) {
                        invisible.add(target);
                        viewer.hidePlayer(handle(), target);
                    }
                }
                if (invisible.isEmpty()) {
                    return;
                }
                Tasks.of(plugin).runAtEntityLater(viewer, 1, () -> {
                    for (Player target : invisible) {
                        // Vanish may have claimed them in between: showing one
                        // back would undo the hide it just asked for.
                        if (target.isOnline()
                                && !hidesProfile(viewer.getUniqueId(), target.getUniqueId())) {
                            viewer.showPlayer(handle(), target);
                        }
                    }
                });
            });
        }

        // ---- FakeGameMode ----

        @Override
        public void cameraView(@NotNull Player player, boolean enabled) {
            PacketSink out = sink();
            if (out == null) {
                return;
            }
            UUID id = player.getUniqueId();
            if (enabled) {
                boolean started = SPECTATING.putIfAbsent(id, player.getGameMode()) == null;
                out.gameMode(player, GameMode.SPECTATOR.getValue());
                // A camera view holds still: no flying off on a key press (the server pulls the player back a
                // moment later, and the view jumps), and no field of view that swells with a sprint, a jump or a
                // speed effect.
                out.abilities(player, true, true, true, STILL, STILL);
                if (started) cameraViewChanged(player, true);
            } else if (SPECTATING.remove(id) != null) {
                out.gameMode(player, player.getGameMode().getValue());
                trueAbilities(out, player);
                cameraViewChanged(player, false);
                // Once more when things have settled: a client left on a view's fly speed cannot fly.
                if (plugin.isEnabled()) {
                    Tasks.of(plugin).runAtEntityLater(player, 2, () -> {
                        PacketSink now = sink();
                        if (now != null && player.isOnline() && !SPECTATING.containsKey(id)) trueAbilities(now, player);
                    });
                }
            }
        }

        /** What the server holds for this player. The protocol's fly and walk speeds are half Bukkit's. */
        private static void trueAbilities(PacketSink out, Player player) {
            GameMode mode = player.getGameMode();
            out.abilities(player, player.isInvulnerable() || mode == GameMode.CREATIVE || mode == GameMode.SPECTATOR,
                    player.isFlying(), player.getAllowFlight(), player.getFlySpeed() / 2, player.getWalkSpeed() / 2);
        }

        @Override
        public boolean isCameraView(@NotNull Player player) {
            return SPECTATING.containsKey(player.getUniqueId());
        }
    }
}
