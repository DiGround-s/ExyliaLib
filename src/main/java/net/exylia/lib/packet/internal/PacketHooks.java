package net.exylia.lib.packet.internal;

import net.kyori.adventure.text.format.NamedTextColor;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.component.ComponentTypes;
import com.github.retrooper.packetevents.protocol.component.builtin.item.ItemLore;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.player.DiggingAction;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.sound.SoundCategory;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3f;
import com.github.retrooper.packetevents.util.Vector3i;
import com.github.retrooper.packetevents.netty.buffer.ByteBufHelper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerChunkData;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerScoreboardObjective;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTeams;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateScore;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import net.exylia.lib.packet.ItemPlace;
import net.exylia.lib.packet.RevealStyle;
import net.exylia.lib.text.internal.Icons;
import net.kyori.adventure.text.Component;
import org.bukkit.GameMode;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientClickWindow;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerDigging;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerFlying;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerInput;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientVehicleMove;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBlockChange;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerCamera;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerChangeGameState;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDamageEvent;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDisplayScoreboard;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityAnimation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityEffect;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityEquipment;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityHeadLook;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityPositionSync;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRelativeMove;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRelativeMoveAndRotation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRotation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntitySoundEffect;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSoundEffect;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityStatus;
import com.github.retrooper.packetevents.protocol.teleport.RelativeFlag;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityTeleport;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityVelocity;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerHurtAnimation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerInitializeWorldBorder;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerMultiBlockChange;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerAbilities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAttributes;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoRemove;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerPositionAndLook;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerOpenWindow;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetCursorItem;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetPlayerInventory;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetSlot;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSystemChatMessage;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTabComplete;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerWindowItems;
import io.github.retrooper.packetevents.util.SpigotConversionUtil;
import io.github.retrooper.packetevents.util.SpigotReflectionUtil;
import org.bukkit.Location;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

/**
 * The one class in the module that names PacketEvents.
 *
 * <p>Loaded only after {@link PacketRuntime} has confirmed the plugin is
 * present, so a server without it never resolves these imports. Filters what
 * goes out to a viewer who may not see a player, and drops what comes in from
 * a player who may not move.
 */
final class PacketHooks extends PacketListenerAbstract implements PacketSink {

    private PacketHooks() {
        // High: decide after most plugins have rewritten the packet, so what is
        // dropped is what would have reached the client.
        super(PacketListenerPriority.HIGH);
    }

    /** Returns whether PacketEvents is loaded and ready. */
    static boolean ready() {
        try {
            return PacketEvents.getAPI() != null && PacketEvents.getAPI().isLoaded()
                    && net.exylia.lib.internal.PacketEventsVersion.agrees();
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Starts listening, or returns {@code null} when PacketEvents is absent. */
    static PacketSink install() {
        if (!ready()) {
            return null;
        }
        PacketHooks hooks = new PacketHooks();
        PacketEvents.getAPI().getEventManager().registerListener(hooks);
        return hooks;
    }

    /**
     * Loads PacketEvents' block-state table before anything asks for it in
     * anger.
     *
     * <p>The first block state anybody looks up by name makes PacketEvents
     * inflate a gzipped NBT asset of every block state the game has and build
     * its maps. That is around a tenth of a second, it happens inside whatever
     * called for it, and the first caller on this server is a block outline —
     * so a staff member switching on x-ray vision froze the server for a tick
     * over a hundred milliseconds. It is the same work wherever it runs; here
     * it runs once, at startup, on a thread nobody is waiting for.
     *
     * <p>{@code loadMappings0} is synchronised inside PacketEvents, so a lookup
     * that arrives while this is still running waits for it rather than racing
     * it, and one that arrives afterwards finds the table built.
     *
     * @param plugin the library, whose scheduler the load runs on
     */
    static void warmBlockStates(org.bukkit.plugin.Plugin plugin) {
        net.exylia.lib.task.Tasks.of(plugin).runAsync(() -> {
            try {
                // Any real block name: the table is loaded whole, for the
                // server's own version, whichever name asks for it.
                com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState
                        .getByString("stone");
            } catch (Throwable ignored) {
                // A version PacketEvents has no mappings for is not a reason to
                // fail startup; the lookup that needs them will say so.
            }
        });
    }

    @Override
    public void close() {
        try {
            PacketEvents.getAPI().getEventManager().unregisterListener(this);
        } catch (Throwable ignored) {
            // Shutting down after PacketEvents already did is not a failure.
        }
    }

    // Display entity metadata, as the protocol numbers it since 1.19.4.
    private static final int FLAGS = 0;
    private static final int TRANSLATION = 11;
    private static final int SCALE = 12;
    private static final int GLOW_COLOR = 22;
    private static final int BLOCK_STATE = 23;
    /** Entity flag 0x40: glowing. */
    private static final byte GLOWING = 0x40;
    private static final Vector3f OUTSET = new Vector3f(-0.005f, -0.005f, -0.005f);
    private static final Vector3f OVERSIZE = new Vector3f(1.01f, 1.01f, 1.01f);
    // Interaction entity metadata.
    private static final int INTERACTION_WIDTH = 8;
    private static final int INTERACTION_HEIGHT = 9;
    private static final int INTERACTION_RESPONSIVE = 10;

    /** Display slot 1: the sidebar. */
    private static final int SIDEBAR_SLOT = 1;

    /**
     * A camera view stays one while it lasts: the server's own abilities (a double jump turning flight on and off)
     * or game mode would hand the client its movement and field of view back, and the view would wander.
     */
    private static void holdCameraView(PacketSendEvent event, PacketTypeCommon type, UUID viewer) {
        if (type == PacketType.Play.Server.PLAYER_ABILITIES) {
            WrapperPlayServerPlayerAbilities abilities = new WrapperPlayServerPlayerAbilities(event);
            abilities.setInGodMode(true);
            abilities.setFlying(true);
            abilities.setFlightAllowed(true);
            abilities.setInCreativeMode(false);
            abilities.setFlySpeed(PacketRuntime.STILL);
            abilities.setFOVModifier(PacketRuntime.sliderFov(viewer) ? PacketRuntime.FOV_WALK : PacketRuntime.STILL);
            event.markForReEncode(true);
        } else if (type == PacketType.Play.Server.UPDATE_ATTRIBUTES) {
            // A sprint or a speed effect starting on the server must not move the speed the field of view rests on.
            if (!PacketRuntime.sliderFov(viewer) || !(event.getPlayer() instanceof Player player)) return;
            WrapperPlayServerUpdateAttributes attributes = new WrapperPlayServerUpdateAttributes(event);
            if (attributes.getEntityId() != player.getEntityId()) return;
            for (WrapperPlayServerUpdateAttributes.Property property : attributes.getProperties()) {
                if (property.getAttribute() == com.github.retrooper.packetevents.protocol.attribute.Attributes.MOVEMENT_SPEED) {
                    property.setValue(PacketRuntime.FOV_SPEED);
                    property.setModifiers(List.of());
                    event.markForReEncode(true);
                }
            }
        } else if (type == PacketType.Play.Server.CHANGE_GAME_STATE) {
            WrapperPlayServerChangeGameState state = new WrapperPlayServerChangeGameState(event);
            if (state.getReason() == WrapperPlayServerChangeGameState.Reason.CHANGE_GAME_MODE) {
                state.setValue(org.bukkit.GameMode.SPECTATOR.getValue());
                event.markForReEncode(true);
            }
        }
    }

    private static void send(Player player, PacketWrapper<?> packet) {
        PacketEvents.getAPI().getPlayerManager().sendPacket(player, packet);
    }

    // ------------------------------------------------------------------
    // Outbound: visibility
    // ------------------------------------------------------------------

    @Override
    public void onPacketSend(PacketSendEvent event) {
        if (PacketRuntime.filtersMessages()
                && event.getPacketType() == PacketType.Play.Server.SYSTEM_CHAT_MESSAGE
                && !readable(event)) {
            event.setCancelled(true);
            return;
        }
        User user = event.getUser();
        // No UUID before login completes: nothing is hidden from a player who
        // does not exist yet.
        UUID viewer = user == null ? null : user.getUUID();
        if (viewer == null) {
            return;
        }
        PacketTypeCommon type = event.getPacketType();
        if (PacketRuntime.inCameraView(viewer)) holdCameraView(event, type, viewer);
        if ((type == PacketType.Play.Server.CAMERA || type == PacketType.Play.Server.RESPAWN) && event.getPlayer() instanceof Player looking) {
            // A respawn gives the client a new body, and its view goes back to it without a camera packet.
            PacketRuntime.cameraMoved(looking, type == PacketType.Play.Server.CAMERA
                    && PacketPeek.leadingVarInt(event, e -> new WrapperPlayServerCamera(e).getCameraId()) != looking.getEntityId());
        }
        if (PacketRuntime.overlaysAnything()) {
            PacketRuntime.Overlay overlay = PacketRuntime.overlayOf(viewer);
            if (overlay != null) {
                drawOverlay(event, type, overlay);
            }
        }
        if (type == PacketType.Play.Server.OPEN_WINDOW) {
            ItemDecor.opened(viewer, PacketPeek.leadingVarInt(event,
                    e -> new WrapperPlayServerOpenWindow(e).getContainerId()));
        } else if ((ItemDecor.decoratesAnything() || Icons.any()) && carriesItems(type)) {
            decorate(event, type, viewer);
        } else if (Icons.any() && carriesBoardText(type)) {
            drawBoardIcons(event, type);
        }
        if (Borders.drawsAny() && isWorldBorder(type) && Borders.replaces(event.getPlayer())) {
            // The world's own border, on its way to somebody who sees one of
            // ours: it would overwrite it. Ours goes out past this listener.
            event.setCancelled(true);
            return;
        }
        if (Masks.any() && MaskPackets.carries(type) && event.getPlayer() instanceof Player masked
                && MaskPackets.apply(event, type, masked)) {
            event.setCancelled(true);
            return;
        }
        if (type == PacketType.Play.Server.BLOCK_CHANGE || type == PacketType.Play.Server.MULTI_BLOCK_CHANGE
                || type == PacketType.Play.Server.CHUNK_DATA) {
            Map<Long, BlockData> kept = PacketRuntime.keptOf(viewer);
            if (kept != null) keepBlocks(event, type, kept);
        }
        // Last of the block rewrites, so masks and kept fake blocks are drawn in the viewer's palette too.
        if (Palettes.any() && PalettePackets.carries(type) && event.getPlayer() instanceof Player paletted) {
            PaletteTable table = Palettes.tableFor(paletted);
            if (table != null) PalettePackets.apply(event, type, table);
        }
        if (PacketRuntime.hidesAnything(viewer)) {
            if (type == PacketType.Play.Server.PLAYER_INFO_UPDATE) {
                stripTabEntries(event, viewer);
                return;
            }
            if (type == PacketType.Play.Server.PLAYER_INFO_REMOVE) {
                keepListed(event, viewer);
                return;
            }
            if (type == PacketType.Play.Server.TAB_COMPLETE) {
                stripSuggestions(event, viewer);
                return;
            }
            if (type == PacketType.Play.Server.SOUND_EFFECT && hidesPlayerSound(event, viewer)) {
                event.setCancelled(true);
                return;
            }
            int entityId = subjectOf(event, type);
            if (entityId >= 0 && PacketRuntime.hidesEntity(viewer, entityId)) {
                event.setCancelled(true);
                return;
            }
        }
        // What reached this far reaches the client: follow it, and keep sealed boxes empty.
        Scenes.onSend(event, type, viewer);
        if (event.isCancelled()) return;
        if (PacketRuntime.ghostsRegistered()) {
            if (type == PacketType.Play.Server.TEAMS) keepGhostTeam(event, viewer);
            else if (type == PacketType.Play.Server.ENTITY_METADATA && GhostTeams.any()) drawFaint(event, viewer);
        }
        if (type == PacketType.Play.Server.ENTITY_METADATA) {
            RevealStyle style = PacketRuntime.revealStyle(viewer);
            if (style != null) {
                draw(event, style);
            }
        }
    }

    /** The player's own inventory window. */
    private static final int PLAYER_WINDOW = 0;

    // ------------------------------------------------------------------
    // Outbound: kept fake blocks and sealed boxes
    // ------------------------------------------------------------------

    /**
     * Rewrites the server's own blocks at kept positions to the kept ones; a whole chunk is let through
     * and the kept blocks in it sent again right after it.
     */
    private static void keepBlocks(PacketSendEvent event, PacketTypeCommon type, Map<Long, BlockData> kept) {
        if (type == PacketType.Play.Server.BLOCK_CHANGE) {
            WrapperPlayServerBlockChange change = new WrapperPlayServerBlockChange(event);
            Vector3i at = change.getBlockPosition();
            BlockData mine = kept.get(PacketRuntime.pack(at.getX(), at.getY(), at.getZ()));
            if (mine != null && change.getBlockId() != globalId(mine)) {
                change.setBlockID(globalId(mine));
                event.markForReEncode(true);
            }
            return;
        }
        if (type == PacketType.Play.Server.MULTI_BLOCK_CHANGE) {
            WrapperPlayServerMultiBlockChange change = new WrapperPlayServerMultiBlockChange(event);
            Vector3i section = change.getChunkPosition();
            boolean changed = false;
            for (WrapperPlayServerMultiBlockChange.EncodedBlock block : change.getBlocks()) {
                int x = (section.getX() << 4) | (block.getX() & 15);
                int y = (section.getY() << 4) | (block.getY() & 15);
                int z = (section.getZ() << 4) | (block.getZ() & 15);
                BlockData mine = kept.get(PacketRuntime.pack(x, y, z));
                if (mine != null && block.getBlockId() != globalId(mine)) {
                    block.setBlockId(globalId(mine));
                    changed = true;
                }
            }
            if (changed) event.markForReEncode(true);
            return;
        }
        if (!(event.getPlayer() instanceof Player viewer)) return;
        int chunkX;
        int chunkZ;
        if (event.getLastUsedWrapper() != null) {
            var column = new WrapperPlayServerChunkData(event).getColumn();
            chunkX = column.getX();
            chunkZ = column.getZ();
        } else {
            // The chunk's two coordinates lead the packet as plain ints: read without decoding the chunk.
            Object buffer = event.getByteBuf();
            int index = ByteBufHelper.readerIndex(buffer);
            try {
                chunkX = ByteBufHelper.readInt(buffer);
                chunkZ = ByteBufHelper.readInt(buffer);
            } finally {
                ByteBufHelper.readerIndex(buffer, index);
            }
        }
        event.getTasksAfterSend().add(() -> PacketRuntime.rekeep(viewer, chunkX, chunkZ));
    }

    // ------------------------------------------------------------------
    // Outbound: item lines
    // ------------------------------------------------------------------

    private static boolean carriesItems(PacketTypeCommon type) {
        return type == PacketType.Play.Server.SET_SLOT
                || type == PacketType.Play.Server.WINDOW_ITEMS
                || type == PacketType.Play.Server.SET_CURSOR_ITEM
                || type == PacketType.Play.Server.SET_PLAYER_INVENTORY;
    }

    private static boolean carriesBoardText(PacketTypeCommon type) {
        return type == PacketType.Play.Server.TEAMS
                || type == PacketType.Play.Server.UPDATE_SCORE
                || type == PacketType.Play.Server.SCOREBOARD_OBJECTIVE;
    }

    /**
     * Swaps sprites for glyphs in sidebar text on its way to a client too old
     * to draw them.
     *
     * <p>Three packets carry that text, depending on the client's version: the
     * objective holds the title, and a line is a score's display name from
     * 1.20.3 or a team's prefix and suffix before it.
     */
    private static void drawBoardIcons(PacketSendEvent event, PacketTypeCommon type) {
        if (!(event.getPlayer() instanceof Player viewer)) {
            return;
        }
        IconDowngrade.Limits limits = IconDowngrade.limitsOf(viewer);
        if (limits == null) {
            return;
        }
        if (type == PacketType.Play.Server.SCOREBOARD_OBJECTIVE) {
            WrapperPlayServerScoreboardObjective packet = new WrapperPlayServerScoreboardObjective(event);
            Component title = packet.getDisplayName();
            Component swapped = title == null ? null : IconDowngrade.swap(title, limits);
            if (swapped != title) {
                packet.setDisplayName(swapped);
                event.markForReEncode(true);
            }
        } else if (type == PacketType.Play.Server.UPDATE_SCORE) {
            WrapperPlayServerUpdateScore packet = new WrapperPlayServerUpdateScore(event);
            Component line = packet.getEntityDisplayName();
            Component swapped = line == null ? null : IconDowngrade.swap(line, limits);
            if (swapped != line) {
                packet.setEntityDisplayName(swapped);
                event.markForReEncode(true);
            }
        } else {
            WrapperPlayServerTeams packet = new WrapperPlayServerTeams(event);
            WrapperPlayServerTeams.ScoreBoardTeamInfo info = packet.getTeamInfo().orElse(null);
            if (info == null) {
                return;
            }
            Component prefix = IconDowngrade.swap(info.getPrefix(), limits);
            Component suffix = IconDowngrade.swap(info.getSuffix(), limits);
            if (prefix != info.getPrefix() || suffix != info.getSuffix()) {
                info.setPrefix(prefix);
                info.setSuffix(suffix);
                event.markForReEncode(true);
            }
        }
    }

    /**
     * Writes every plugin's lines under the items of one inventory packet.
     *
     * <p>Four packets carry them: one slot of a window, a whole window with
     * the cursor, and — split out of the first since 1.21.2 — the cursor alone
     * and one slot of the player's own inventory. Missing either of the last
     * two draws a bare item the moment anything is picked up.
     */
    private static void decorate(PacketSendEvent event, PacketTypeCommon type, UUID viewerId) {
        if (!(event.getPlayer() instanceof Player viewer) || viewer.getGameMode() == GameMode.CREATIVE) {
            return;
        }
        IconDowngrade.Limits limits = IconDowngrade.limitsOf(viewer);
        if (!ItemDecor.decoratesAnything() && limits == null) {
            return;
        }
        if (type == PacketType.Play.Server.SET_SLOT) {
            WrapperPlayServerSetSlot packet = new WrapperPlayServerSetSlot(event);
            ItemStack item = packet.getItem();
            ItemPlace place = ItemDecor.place(viewerId, packet.getWindowId(), packet.getSlot());
            ItemStack drawn = DrawnSlots.drawn(viewerId, packet.getWindowId(), packet.getSlot(), item, place, limits,
                    () -> decorated(viewer, limits, item, place));
            if (drawn != null) {
                packet.setItem(drawn);
                event.markForReEncode(true);
            }
        } else if (type == PacketType.Play.Server.WINDOW_ITEMS) {
            WrapperPlayServerWindowItems packet = new WrapperPlayServerWindowItems(event);
            List<ItemStack> items = new ArrayList<>(packet.getItems());
            boolean changed = false;
            for (int slot = 0; slot < items.size(); slot++) {
                ItemStack item = items.get(slot);
                ItemPlace place = ItemDecor.place(viewerId, packet.getWindowId(), slot);
                ItemStack drawn = DrawnSlots.drawn(viewerId, packet.getWindowId(), slot, item, place, limits,
                        () -> decorated(viewer, limits, item, place));
                if (drawn != null) {
                    items.set(slot, drawn);
                    changed = true;
                }
            }
            ItemStack carried = packet.getCarriedItem().orElse(null);
            ItemStack drawnCarried = carried == null ? null : decorated(viewer, limits, carried, ItemPlace.OWN);
            if (drawnCarried != null) {
                packet.setCarriedItem(drawnCarried);
                changed = true;
            }
            if (changed) {
                packet.setItems(items);
                event.markForReEncode(true);
            }
        } else if (type == PacketType.Play.Server.SET_CURSOR_ITEM) {
            WrapperPlayServerSetCursorItem packet = new WrapperPlayServerSetCursorItem(event);
            ItemStack drawn = decorated(viewer, limits, packet.getStack(), ItemPlace.OWN);
            if (drawn != null) {
                packet.setStack(drawn);
                event.markForReEncode(true);
            }
        } else {
            WrapperPlayServerSetPlayerInventory packet = new WrapperPlayServerSetPlayerInventory(event);
            ItemStack drawn = decorated(viewer, limits, packet.getStack(), ItemPlace.OWN);
            if (drawn != null) {
                packet.setStack(drawn);
                event.markForReEncode(true);
            }
        }
    }

    /**
     * A copy of the item with every plugin's lines under its lore and its icons
     * drawn the way this client can, or {@code null} when neither changes it.
     */
    private static ItemStack decorated(Player viewer, IconDowngrade.Limits limits, ItemStack item,
                                       ItemPlace place) {
        if (item == null || item.isEmpty()) {
            return null;
        }
        ItemStack lined = ItemDecor.decoratesAnything() ? decorated(viewer, item, place) : null;
        if (limits == null) {
            return lined;
        }
        ItemStack swapped = IconDowngrade.downgrade(lined == null ? item : lined, limits);
        return swapped == null ? lined : swapped;
    }

    /** A copy of the item with every plugin's lines under its lore, or {@code null} when none has any. */
    private static ItemStack decorated(Player viewer, ItemStack item, ItemPlace place) {
        // A fresh stack nobody else holds: handed over, so a lone provider gets it uncopied.
        List<Component> lines = ItemDecor.lines(viewer, SpigotConversionUtil.toBukkitItemStack(item), place);
        if (lines.isEmpty()) {
            return null;
        }
        ItemStack copy = item.copy();
        ItemLore own = copy.getComponentOr(ComponentTypes.LORE, null);
        List<Component> all = new ArrayList<>(own == null ? List.of() : own.getLines());
        // The client disconnects on a lore past 256 lines, and its own lore
        // may already be near that: the decoration is what gives way.
        all.addAll(lines.subList(0, Math.max(0, Math.min(lines.size(), MAX_LORE - all.size()))));
        copy.setComponent(ComponentTypes.LORE, new ItemLore(all));
        return copy;
    }

    /** The most lore lines a client accepts before it disconnects. */
    private static final int MAX_LORE = 256;

    /** Where hotbar slot 0 sits in the player's own inventory window. */
    private static final int HOTBAR_IN_WINDOW = 36;

    /**
     * Draws an overlaid item over the one slot it covers, in whichever
     * inventory packet is carrying that slot.
     *
     * <p>Only the player's own window: a container's window carries the
     * inventory too, at an offset that depends on the container, and the slot
     * is drawn again when it closes. The state id is left as the server sent
     * it, so the client's next click still matches.
     */
    private static void drawOverlay(PacketSendEvent event, PacketTypeCommon type, PacketRuntime.Overlay overlay) {
        if (type == PacketType.Play.Server.SET_SLOT) {
            WrapperPlayServerSetSlot packet = new WrapperPlayServerSetSlot(event);
            if (packet.getWindowId() == PLAYER_WINDOW && packet.getSlot() == HOTBAR_IN_WINDOW + overlay.slot()) {
                packet.setItem(overlayItem(overlay));
                event.markForReEncode(true);
            }
        } else if (type == PacketType.Play.Server.WINDOW_ITEMS) {
            WrapperPlayServerWindowItems packet = new WrapperPlayServerWindowItems(event);
            int index = HOTBAR_IN_WINDOW + overlay.slot();
            if (packet.getWindowId() == PLAYER_WINDOW && index < packet.getItems().size()) {
                List<ItemStack> drawn = new ArrayList<>(packet.getItems());
                drawn.set(index, overlayItem(overlay));
                packet.setItems(drawn);
                event.markForReEncode(true);
            }
        } else if (type == PacketType.Play.Server.SET_PLAYER_INVENTORY) {
            WrapperPlayServerSetPlayerInventory packet = new WrapperPlayServerSetPlayerInventory(event);
            if (packet.getSlot() == overlay.slot()) {
                packet.setStack(overlayItem(overlay));
                event.markForReEncode(true);
            }
        }
    }

    /**
     * The overlaid item as a packet carries it, converted once per overlay.
     *
     * <p>Handed out as a copy: a listener after this one may edit the stack in
     * the packet in place, and that must not reach the next packet.
     */
    private static ItemStack overlayItem(PacketRuntime.Overlay overlay) {
        if (overlay.encoded instanceof ItemStack encoded) {
            return encoded.copy();
        }
        ItemStack encoded = SpigotConversionUtil.fromBukkitItemStack(overlay.item());
        overlay.encoded = encoded;
        return encoded.copy();
    }

    /**
     * Takes the invisibility off a player on their way to one viewer.
     *
     * <p>The byte itself is {@link PacketRuntime#drawn computed there}, where
     * it can be tested without a server. The list is copied rather than edited
     * in place; what is decoded here belongs to the packet, not to us.
     */
    /**
     * Another plugin's team packet: the names this viewer's ghost team holds are kept out of it, and where it puts
     * every name is remembered so a name drawn solid again goes back there ({@link GhostTeams}).
     */
    private static void keepGhostTeam(PacketSendEvent event, UUID viewer) {
        WrapperPlayServerTeams packet = new WrapperPlayServerTeams(event);
        java.util.Collection<String> names = packet.getPlayers();
        int mode = packet.getTeamMode().ordinal();
        List<String> listed = names == null ? List.of() : List.copyOf(names);
        List<String> kept = GhostTeams.filter(viewer, packet.getTeamName(), mode, listed);
        if (kept == listed) return;
        if (kept.isEmpty() && mode >= 3) {
            event.setCancelled(true);
            return;
        }
        packet.setPlayers(kept);
        event.markForReEncode(true);
    }

    /** A player drawn faint to this viewer: their flags carry the invisible bit on the way. */
    private static void drawFaint(PacketSendEvent event, UUID viewer) {
        int id = PacketPeek.entityId(event, e -> new WrapperPlayServerEntityMetadata(e).getEntityId());
        if (!GhostTeams.faint(viewer, id)) return;
        WrapperPlayServerEntityMetadata packet = new WrapperPlayServerEntityMetadata(event);
        List<EntityData<?>> data = packet.getEntityMetadata();
        for (int i = 0; i < data.size(); i++) {
            EntityData<?> entry = data.get(i);
            if (entry.getIndex() != FLAGS || !(entry.getValue() instanceof Byte flags) || (flags & 0x20) != 0) continue;
            List<EntityData<?>> faint = new ArrayList<>(data);
            faint.set(i, new EntityData<>(FLAGS, EntityDataTypes.BYTE, (byte) (flags | 0x20)));
            packet.setEntityMetadata(faint);
            event.markForReEncode(true);
            return;
        }
    }

    private static void draw(PacketSendEvent event, RevealStyle style) {
        // Peeked: a staff member watching for the invisible is sent the
        // metadata of every entity around them, and almost none is a player.
        if (!PacketRuntime.isPlayerEntity(PacketPeek.entityId(event,
                e -> new WrapperPlayServerEntityMetadata(e).getEntityId()))) {
            return;
        }
        WrapperPlayServerEntityMetadata packet = new WrapperPlayServerEntityMetadata(event);
        List<EntityData<?>> data = packet.getEntityMetadata();
        List<EntityData<?>> redrawn = null;
        for (int i = 0; i < data.size(); i++) {
            EntityData<?> entry = data.get(i);
            if (entry.getIndex() != FLAGS || !(entry.getValue() instanceof Byte flags)) {
                continue;
            }
            byte shown = PacketRuntime.drawn(flags, style);
            if (shown == flags) {
                continue;
            }
            if (redrawn == null) {
                redrawn = new ArrayList<>(data);
            }
            redrawn.set(i, new EntityData<>(FLAGS, EntityDataTypes.BYTE, shown));
        }
        if (redrawn != null) {
            packet.setEntityMetadata(redrawn);
            event.markForReEncode(true);
        }
    }

    /**
     * Whether every message rule lets this line through.
     *
     * <p>The line is flattened to plain text first: a rule reads what the
     * player reads, not the colour codes and hover events around it. A line
     * that cannot be read at all — an unusual encoding, a component the
     * serializer refuses — passes, because dropping messages nobody can
     * inspect is how a server goes quiet for no reason anyone can find.
     */
    private static boolean readable(PacketSendEvent event) {
        Player receiver = event.getPlayer();
        if (receiver == null) {
            return true;
        }
        String text;
        try {
            // The bytes as they stand, unless an earlier listener decoded the line and its edits are
            // not in the buffer yet: then only the wrapper says what the receiver will read.
            text = flatten(event.getLastUsedWrapper() == null ? encoded(event.getByteBuf()) : null,
                    () -> new WrapperPlayServerSystemChatMessage(event).getMessage());
        } catch (Throwable unreadable) {
            return true;
        }
        return PacketRuntime.canRead(receiver, text);
    }

    /** The bytes left to read, without reading them; {@code null} for a buffer that will not say. */
    private static byte[] encoded(Object buffer) {
        try {
            byte[] bytes = new byte[ByteBufHelper.readableBytes(buffer)];
            ByteBufHelper.getBytes(buffer, ByteBufHelper.readerIndex(buffer), bytes);
            return bytes;
        } catch (Throwable unknown) {
            return null;
        }
    }

    /**
     * One line, the bytes it came in ({@code null} when not known) and what it reads as; replaced
     * whole, so a reader never sees half of one.
     */
    private record Flattened(Component message, byte[] encoded, String text) {
    }

    private static volatile Flattened lastFlattened;

    /**
     * A line as plain text, remembering the last one.
     *
     * <p>A broadcast goes out once per receiver, each decoded on its own, so
     * fifty players meant fifty serializations of equal components. Comparing
     * against the last one is far cheaper than walking it again; a line that
     * differs simply replaces it.
     */
    static String flatten(Component message) {
        return flatten(null, () -> message);
    }

    /**
     * The same, asked with the line still encoded: the same bytes read the
     * same, so a broadcast is decoded once rather than once per receiver.
     *
     * @param encoded the packet's bytes past its id, or {@code null} to compare the decoded line
     * @param decoded the line, decoded only when the bytes are not the last ones
     */
    static String flatten(byte[] encoded, Supplier<Component> decoded) {
        Flattened last = lastFlattened;
        if (encoded != null && last != null && Arrays.equals(encoded, last.encoded())) {
            return last.text();
        }
        Component message = decoded.get();
        if (last != null && last.message().equals(message)) {
            if (encoded != null) {
                lastFlattened = new Flattened(last.message(), encoded, last.text());
            }
            return last.text();
        }
        String text = PlainTextComponentSerializer.plainText().serialize(message);
        lastFlattened = new Flattened(message, encoded, text);
        return text;
    }

    private static boolean isWorldBorder(PacketTypeCommon type) {
        return type == PacketType.Play.Server.INITIALIZE_WORLD_BORDER
                || type == PacketType.Play.Server.WORLD_BORDER_LERP_SIZE
                || type == PacketType.Play.Server.WORLD_BORDER_SIZE
                || type == PacketType.Play.Server.WORLD_BORDER_CENTER
                || type == PacketType.Play.Server.WORLD_BORDER_WARNING_DELAY
                || type == PacketType.Play.Server.WORLD_BORDER_WARNING_REACH
                || type == PacketType.Play.Server.WORLD_BORDER;
    }

    /**
     * A player's own sounds (steps, swimming, splashes, landings) go out as a
     * position in the {@code PLAYERS} category, not as their entity: one
     * played where a player hidden from this viewer stands is theirs.
     */
    private static boolean hidesPlayerSound(PacketSendEvent event, UUID viewer) {
        WrapperPlayServerSoundEffect sound = new WrapperPlayServerSoundEffect(event);
        if (sound.getSoundCategory() != SoundCategory.PLAYER || !(event.getPlayer() instanceof Player listener)) {
            return false;
        }
        Vector3d at = sound.getPosition();
        return PacketRuntime.hidesSoundAt(viewer, listener.getWorld(), at.getX(), at.getY(), at.getZ());
    }

    /**
     * How far a player's own sound may sit from where they stand now: the
     * packet rounds to an eighth of a block, and the player may take one more
     * step before it goes out.
     */
    static final double OWN_SOUND_REACH = 1.0;

    static boolean standsAt(double px, double py, double pz, double x, double y, double z) {
        double dx = px - x;
        double dy = py - y;
        double dz = pz - z;
        return dx * dx + dy * dy + dz * dz <= OWN_SOUND_REACH * OWN_SOUND_REACH;
    }

    /**
     * The entity a packet is about, or {@code -1} when it has none.
     *
     * <p>With one player vanished this runs for every entity packet to every
     * viewer, on the Netty threads, so the id is {@linkplain PacketPeek peeked}
     * wherever the packet allows it.
     */
    private static int subjectOf(PacketSendEvent event, PacketTypeCommon type) {
        if (type == PacketType.Play.Server.ENTITY_STATUS) {
            return new WrapperPlayServerEntityStatus(event).getEntityId();
        }
        if (type == PacketType.Play.Server.ENTITY_SOUND_EFFECT) {
            return new WrapperPlayServerEntitySoundEffect(event).getEntityId();
        }
        // SOUND_EFFECT (see hidesPlayerSound) and PARTICLE carry a position,
        // not an entity: nothing to attribute them to here.
        return PacketPeek.leadsWithEntityId(type) ? PacketPeek.entityId(event, PacketHooks::decodedSubject) : -1;
    }

    /** The id as a wrapper reads it, for a packet an earlier listener already decoded. */
    private static int decodedSubject(PacketSendEvent event) {
        PacketTypeCommon type = event.getPacketType();
        if (type == PacketType.Play.Server.SPAWN_ENTITY) {
            return new WrapperPlayServerSpawnEntity(event).getEntityId();
        }
        if (type == PacketType.Play.Server.ENTITY_METADATA) {
            return new WrapperPlayServerEntityMetadata(event).getEntityId();
        }
        if (type == PacketType.Play.Server.ENTITY_RELATIVE_MOVE) {
            return new WrapperPlayServerEntityRelativeMove(event).getEntityId();
        }
        if (type == PacketType.Play.Server.ENTITY_RELATIVE_MOVE_AND_ROTATION) {
            return new WrapperPlayServerEntityRelativeMoveAndRotation(event).getEntityId();
        }
        if (type == PacketType.Play.Server.ENTITY_ROTATION) {
            return new WrapperPlayServerEntityRotation(event).getEntityId();
        }
        if (type == PacketType.Play.Server.ENTITY_HEAD_LOOK) {
            return new WrapperPlayServerEntityHeadLook(event).getEntityId();
        }
        if (type == PacketType.Play.Server.ENTITY_TELEPORT) {
            return new WrapperPlayServerEntityTeleport(event).getEntityId();
        }
        if (type == PacketType.Play.Server.ENTITY_POSITION_SYNC) {
            return new WrapperPlayServerEntityPositionSync(event).getId();
        }
        if (type == PacketType.Play.Server.ENTITY_VELOCITY) {
            return new WrapperPlayServerEntityVelocity(event).getEntityId();
        }
        if (type == PacketType.Play.Server.ENTITY_ANIMATION) {
            return new WrapperPlayServerEntityAnimation(event).getEntityId();
        }
        if (type == PacketType.Play.Server.ENTITY_EQUIPMENT) {
            return new WrapperPlayServerEntityEquipment(event).getEntityId();
        }
        if (type == PacketType.Play.Server.ENTITY_EFFECT) {
            return new WrapperPlayServerEntityEffect(event).getEntityId();
        }
        if (type == PacketType.Play.Server.DAMAGE_EVENT) {
            return new WrapperPlayServerDamageEvent(event).getEntityId();
        }
        return new WrapperPlayServerHurtAnimation(event).getEntityId();
    }

    /** Drops the hidden players' rows from a tab-list update, keeping the rest. */
    private static void stripTabEntries(PacketSendEvent event, UUID viewer) {
        WrapperPlayServerPlayerInfoUpdate packet = new WrapperPlayServerPlayerInfoUpdate(event);
        List<WrapperPlayServerPlayerInfoUpdate.PlayerInfo> kept = new ArrayList<>();
        boolean changed = false;
        for (WrapperPlayServerPlayerInfoUpdate.PlayerInfo entry : packet.getEntries()) {
            if (PacketRuntime.hidesProfile(viewer, entry.getProfileId())
                    && !PacketRuntime.keepsListed(viewer, entry.getProfileId())) {
                changed = true;
            } else {
                kept.add(entry);
            }
        }
        if (!changed) {
            return;
        }
        if (kept.isEmpty()) {
            event.setCancelled(true);
            return;
        }
        packet.setEntries(kept);
        event.markForReEncode(true);
    }

    /** Keeps the rows of players hidden in the world only on the tab list, when the server's hide takes them off. */
    private static void keepListed(PacketSendEvent event, UUID viewer) {
        WrapperPlayServerPlayerInfoRemove packet = new WrapperPlayServerPlayerInfoRemove(event);
        List<UUID> kept = new ArrayList<>();
        for (UUID profile : packet.getProfileIds()) {
            if (!PacketRuntime.keepsListed(viewer, profile)) kept.add(profile);
        }
        if (kept.size() == packet.getProfileIds().size()) {
            return;
        }
        if (kept.isEmpty()) {
            event.setCancelled(true);
            return;
        }
        packet.setProfileIds(kept);
        event.markForReEncode(true);
    }

    /**
     * Drops hidden players' names from command suggestions, whichever plugin
     * offered them.
     *
     * <p>A command that lists {@code getOnlinePlayers()} without asking
     * {@code canSee} would otherwise complete a vanished name for anybody who
     * presses tab.
     */
    private static void stripSuggestions(PacketSendEvent event, UUID viewer) {
        WrapperPlayServerTabComplete packet = new WrapperPlayServerTabComplete(event);
        List<WrapperPlayServerTabComplete.CommandMatch> matches = packet.getCommandMatches();
        List<WrapperPlayServerTabComplete.CommandMatch> kept = new ArrayList<>(matches.size());
        for (WrapperPlayServerTabComplete.CommandMatch match : matches) {
            if (!PacketRuntime.hidesName(viewer, match.getText())) {
                kept.add(match);
            }
        }
        if (kept.size() == matches.size()) {
            return;
        }
        // Emptied rather than cancelled: the client waits for an answer to
        // its request, and an empty one is what "nobody by that name" looks like.
        packet.setCommandMatches(kept);
        event.markForReEncode(true);
    }

    // ------------------------------------------------------------------
    // Inbound: inventory reconciliation and freeze
    // ------------------------------------------------------------------

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        User user = event.getUser();
        UUID player = user == null ? null : user.getUUID();
        if (player == null) {
            return;
        }
        reconcileItemClick(event);
        if (PacketRuntime.overlaysAnything() && event.getPacketType() == PacketType.Play.Client.PLAYER_DIGGING
                && keepsOverlay(event, player)) {
            return;
        }
        Location anchor = PacketRuntime.anchorOf(player);
        if (anchor == null) {
            return;
        }
        PacketTypeCommon type = event.getPacketType();
        boolean locked = PacketRuntime.rotationLocked(player);
        PacketRuntime.Pen pen = PacketRuntime.penOf(player);
        if (pen != null && event.getPlayer() instanceof Player penned) {
            PacketRuntime.keepPen(penned, pen);
        }
        if (type == PacketType.Play.Client.PLAYER_POSITION
                || type == PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION
                || locked && type == PacketType.Play.Client.PLAYER_ROTATION) {
            WrapperPlayClientPlayerFlying packet = new WrapperPlayClientPlayerFlying(event);
            var at = packet.getLocation();
            if (pen != null && packet.hasPositionChanged()) {
                if (pen.holds(at.getX(), at.getY(), at.getZ())) {
                    PacketRuntime.settle(player, at.getX(), at.getY(), at.getZ());
                    return;
                }
                if (pen.strays(at.getX(), at.getY(), at.getZ())) anchor = PacketRuntime.recentre(player, pen);
            }
            boolean turned = locked && packet.hasRotationChanged() && turned(anchor, at.getYaw(), at.getPitch());
            if (!turned && (!packet.hasPositionChanged() || !moved(anchor, at.getX(), at.getY(), at.getZ()))) {
                return;
            }
            snapBack(user, anchor, locked);
            if (locked) {
                event.setCancelled(true);
                return;
            }
            // The step is refused, the look is not: dropping the whole packet would leave the server
            // aiming every click from wherever the player looked before they last pressed a key.
            packet.setLocation(new com.github.retrooper.packetevents.protocol.world.Location(
                    anchor.getX(), anchor.getY(), anchor.getZ(), at.getYaw(), at.getPitch()));
            event.markForReEncode(true);
        } else if (type == PacketType.Play.Client.VEHICLE_MOVE) {
            WrapperPlayClientVehicleMove packet = new WrapperPlayClientVehicleMove(event);
            var at = packet.getPosition();
            if (pen != null && pen.holds(at.getX(), at.getY(), at.getZ())) {
                PacketRuntime.settle(player, at.getX(), at.getY(), at.getZ());
                return;
            }
            if (pen != null && pen.strays(at.getX(), at.getY(), at.getZ())) anchor = PacketRuntime.recentre(player, pen);
            if (!moved(anchor, at.getX(), at.getY(), at.getZ())) {
                return;
            }
            event.setCancelled(true);
            snapBack(user, anchor, locked);
        } else if (pen != null && EntityClicks.read(event) instanceof EntityClicks.Press press && press.entityId() == pen.hitbox()) {
            // A click on the pen's hitbox: the server never spawned it, and the swing that came with it is the click.
            event.setCancelled(true);
        } else if (pen == null && type == PacketType.Play.Client.PLAYER_INPUT) {
            // WASD held while frozen: swallowed so a vehicle does not creep. On foot, sneaking still goes
            // through: the client lowers its own camera either way, and a server that never hears of it
            // aims everything picked by where the player looks from eyes that are no longer there.
            if (event.getServerVersion().isOlderThan(ServerVersion.V_1_21_2)
                    || !(event.getPlayer() instanceof Player viewer) || viewer.isInsideVehicle()) {
                event.setCancelled(true);
                return;
            }
            WrapperPlayClientPlayerInput input = new WrapperPlayClientPlayerInput(event);
            input.setForward(false);
            input.setBackward(false);
            input.setLeft(false);
            input.setRight(false);
            input.setJump(false);
            input.setSprint(false);
            event.markForReEncode(true);
        }
    }

    /**
     * Lets the server execute the real click, then send its entire result.
     *
     * <p>Packet lore can change the client's merge prediction. Modern servers
     * execute a click with a stale state ID normally, but finish by sending
     * the full container and cursor instead of trusting the predicted slots.
     * Only the revision changes, to one the server does not hold: action, slot,
     * button and predicted item/hash payloads stay intact, including the hashed
     * protocol since 1.21.5.
     */
    private static void reconcileItemClick(PacketReceiveEvent event) {
        if (event.isCancelled() || event.getPacketType() != PacketType.Play.Client.CLICK_WINDOW
                || !ItemDecor.decoratesAnything()
                || event.getServerVersion().isOlderThan(ServerVersion.V_1_17_1)
                || !(event.getPlayer() instanceof Player viewer)
                || viewer.getGameMode() == GameMode.CREATIVE) {
            return;
        }
        // Once per tick per player: -1 makes the server send the whole
        // container back, and a client spamming clicks would get one per
        // packet. A click inside the same tick is still corrected by the
        // coalesced resend PacketRuntime.resyncAfterClick schedules.
        long now = System.nanoTime();
        Long last = PacketRuntime.RECONCILED.get(viewer.getUniqueId());
        if (last != null && now - last < ONE_TICK_NANOS) {
            return;
        }
        PacketRuntime.RECONCILED.put(viewer.getUniqueId(), now);
        WrapperPlayClientClickWindow packet = new WrapperPlayClientClickWindow(event);
        Optional<Integer> state = packet.getStateId();
        if (state.isEmpty() || state.get() < 0) {
            return;
        }
        packet.setStateID(Optional.of(staleRevision(state.get())));
        event.markForReEncode(true);
    }

    /**
     * A revision the server does not hold, written in as many bytes as the one it replaces.
     *
     * <p>An incoming packet is rewritten into the buffer it arrived in, and since Netty 4.2 (servers from 26.1)
     * that buffer cannot grow: -1 takes five VarInt bytes where a real revision takes one to three, and the
     * overflow disconnected the player with "Invalid packet" on every click. Flipping bit 6 keeps the VarInt
     * length (its boundaries sit at bits 7 and 14), and a client 64 revisions behind the server does not happen.
     */
    static int staleRevision(int revision) {
        return revision ^ 0x40;
    }

    private static final long ONE_TICK_NANOS = 50_000_000L;

    /**
     * Swallows a drop or a hand swap of an item only the client has.
     *
     * <p>With nothing real in the hand the server has no event to cancel and
     * nothing to send back, while the client has already taken the item out of
     * its hand. The packet is dropped and the inventory sent again, which the
     * overlay draws over — unless whoever drew it reads the drop as the end of
     * what it was drawn for, and takes the overlay down itself.
     */
    private static boolean keepsOverlay(PacketReceiveEvent event, UUID playerId) {
        PacketRuntime.Overlay overlay = PacketRuntime.overlayOf(playerId);
        Object sender = event.getPlayer();
        if (overlay == null || !(sender instanceof Player player)
                || player.getInventory().getHeldItemSlot() != overlay.slot()) {
            return false;
        }
        DiggingAction action = new WrapperPlayClientPlayerDigging(event).getAction();
        boolean drop = action == DiggingAction.DROP_ITEM || action == DiggingAction.DROP_ITEM_STACK;
        if (!drop && action != DiggingAction.SWAP_ITEM_WITH_OFFHAND) {
            return false;
        }
        event.setCancelled(true);
        // A hand swap is only refused: the overlay stays, and so does whatever
        // it was drawn for. Throwing it away is the player putting it down.
        PacketRuntime.dropped(player, drop ? overlay.onDrop() : null);
        return true;
    }

    private static boolean moved(Location anchor, double x, double y, double z) {
        double dx = x - anchor.getX();
        double dy = y - anchor.getY();
        double dz = z - anchor.getZ();
        return dx * dx + dy * dy + dz * dz > 1e-6;
    }

    /** Whether a rotation is off the anchor's, yaw compared modulo a full turn. */
    static boolean turned(Location anchor, float yaw, float pitch) {
        float dYaw = Math.abs(((yaw - anchor.getYaw()) % 360f + 540f) % 360f - 180f);
        return dYaw > 0.01f || Math.abs(pitch - anchor.getPitch()) > 0.01f;
    }

    /**
     * Puts the player back on the anchor, and on its rotation when locked.
     *
     * <p>Unlocked, the rotation is sent relative, as zero: an absolute one
     * could only be the rotation of the packet being answered, which is a
     * round trip old by the time it lands, and would turn the camera back by
     * whatever the mouse did in between — a stutter on every step for somebody
     * aiming while they hold a movement key. Locked, turning the camera back
     * is the point, so the anchor's rotation is sent as it is.
     */
    private static void snapBack(User user, Location anchor, boolean lockRotation) {
        user.sendPacket(new WrapperPlayServerPlayerPositionAndLook(
                anchor.getX(), anchor.getY(), anchor.getZ(),
                lockRotation ? anchor.getYaw() : 0f, lockRotation ? anchor.getPitch() : 0f,
                lockRotation ? (byte) 0 : RelativeFlag.YAW.or(RelativeFlag.PITCH).getMask(),
                ThreadLocalRandom.current().nextInt(1, Integer.MAX_VALUE), false));
    }

    // ------------------------------------------------------------------
    // Sink
    // ------------------------------------------------------------------

    @Override
    public void despawn(Player viewer, int entityId, UUID profile) {
        send(viewer, new WrapperPlayServerDestroyEntities(entityId));
        send(viewer, new WrapperPlayServerPlayerInfoRemove(profile));
    }

    @Override
    public void unlist(Player viewer, UUID profile) {
        send(viewer, new WrapperPlayServerPlayerInfoRemove(profile));
    }

    @Override
    public void blocks(Player viewer, SectionGroups.Section section, List<Location> positions,
                       Map<Location, BlockData> data) {
        if (positions.size() == 1) {
            Location at = positions.get(0);
            send(viewer, new WrapperPlayServerBlockChange(
                    new Vector3i(at.getBlockX(), at.getBlockY(), at.getBlockZ()),
                    SpigotConversionUtil.fromBukkitBlockData(data.get(at))));
            return;
        }
        var encoded = new WrapperPlayServerMultiBlockChange.EncodedBlock[positions.size()];
        for (int i = 0; i < encoded.length; i++) {
            Location at = positions.get(i);
            encoded[i] = new WrapperPlayServerMultiBlockChange.EncodedBlock(
                    SpigotConversionUtil.fromBukkitBlockData(data.get(at)),
                    at.getBlockX() & 15, at.getBlockY() & 15, at.getBlockZ() & 15);
        }
        send(viewer, new WrapperPlayServerMultiBlockChange(
                new Vector3i(section.x(), section.y(), section.z()), true, encoded));
    }

    /**
     * A block display the size of the block, invisible behind the world but
     * glowing through it.
     *
     * <p>Spawn and metadata go out together: a display with no metadata is a
     * zero-sized nothing, and the pair is what the client needs to draw the
     * outline. The scale is a hair over one so the outline sits outside the
     * real block's faces rather than fighting them.
     */
    @Override
    public void glowingBlock(Player viewer, int entityId, Location at, BlockData data, int argb) {
        send(viewer, new WrapperPlayServerSpawnEntity(entityId, Optional.of(UUID.randomUUID()),
                EntityTypes.BLOCK_DISPLAY,
                new Vector3d(at.getBlockX(), at.getBlockY(), at.getBlockZ()),
                0f, 0f, 0f, 0, Optional.empty()));
        send(viewer, new WrapperPlayServerEntityMetadata(entityId, List.of(
                new EntityData<>(FLAGS, EntityDataTypes.BYTE, GLOWING),
                new EntityData<>(TRANSLATION, EntityDataTypes.VECTOR3F, OUTSET),
                new EntityData<>(SCALE, EntityDataTypes.VECTOR3F, OVERSIZE),
                new EntityData<>(GLOW_COLOR, EntityDataTypes.INT, argb),
                new EntityData<>(BLOCK_STATE, EntityDataTypes.BLOCK_STATE, globalId(data)))));
    }

    /**
     * The protocol id of a block state, remembered per block data.
     *
     * <p>Converting one costs building the block's full string form and parsing
     * it back into a state, and an outline draws thousands of blocks that are
     * nearly always a handful of distinct kinds: the ores a staff member is
     * looking through the walls for, or the one block a region is drawn in.
     *
     * <p>Bounded because block data with properties on it — a stair's facing, a
     * log's axis — has more shapes than a fixed table would hold.
     */
    private static final Map<BlockData, Integer> BLOCK_IDS = new java.util.concurrent.ConcurrentHashMap<>();

    private static final int MAX_BLOCK_IDS = 4096;

    static int globalId(BlockData data) {
        Integer known = BLOCK_IDS.get(data);
        if (known != null) {
            return known;
        }
        int id = SpigotConversionUtil.fromBukkitBlockData(data).getGlobalId();
        if (BLOCK_IDS.size() < MAX_BLOCK_IDS) {
            BLOCK_IDS.put(data, id);
        }
        return id;
    }

    @Override
    public void hitbox(Player viewer, int entityId, Location at, float width, float height) {
        send(viewer, new WrapperPlayServerSpawnEntity(entityId, Optional.of(UUID.randomUUID()),
                EntityTypes.INTERACTION, new Vector3d(at.getX(), at.getY(), at.getZ()),
                0f, 0f, 0f, 0, Optional.empty()));
        // Responsive: a right-click on it swings the arm, so it reaches the server as a click too.
        send(viewer, new WrapperPlayServerEntityMetadata(entityId, List.of(
                new EntityData<>(INTERACTION_WIDTH, EntityDataTypes.FLOAT, width),
                new EntityData<>(INTERACTION_HEIGHT, EntityDataTypes.FLOAT, height),
                new EntityData<>(INTERACTION_RESPONSIVE, EntityDataTypes.BOOLEAN, true))));
    }

    @Override
    public void destroyEntities(Player viewer, int[] entityIds) {
        send(viewer, new WrapperPlayServerDestroyEntities(entityIds));
    }

    @Override
    public void ghostTeams(Player viewer, List<GhostTeams.Op> ops) {
        for (GhostTeams.Op op : ops) {
            switch (op.kind()) {
                case CREATE -> send(viewer, new WrapperPlayServerTeams(op.team(), WrapperPlayServerTeams.TeamMode.CREATE,
                        // 0x02 see friendly invisibles: the faint look. Friendly fire stays on, as a team here is a
                        // look and not an alliance.
                        new WrapperPlayServerTeams.ScoreBoardTeamInfo(Component.empty(), Component.empty(),
                                Component.empty(), WrapperPlayServerTeams.NameTagVisibility.ALWAYS,
                                WrapperPlayServerTeams.CollisionRule.NEVER, NamedTextColor.GRAY,
                                WrapperPlayServerTeams.OptionData.fromValue((byte) 0x03)), op.names()));
                case ADD -> send(viewer, new WrapperPlayServerTeams(op.team(), WrapperPlayServerTeams.TeamMode.ADD_ENTITIES,
                        java.util.Optional.empty(), op.names()));
                case REMOVE -> send(viewer, new WrapperPlayServerTeams(op.team(), WrapperPlayServerTeams.TeamMode.REMOVE_ENTITIES,
                        java.util.Optional.empty(), op.names()));
                case DISBAND -> send(viewer, new WrapperPlayServerTeams(op.team(), WrapperPlayServerTeams.TeamMode.REMOVE,
                        java.util.Optional.empty(), List.<String>of()));
            }
        }
    }

    @Override
    public void resendFlags(Player viewer, Player target) {
        // What the server would send now; the outbound filter adds the faint bit when it applies.
        byte flags = 0;
        if (target.getFireTicks() > 0) flags |= 0x01;
        if (target.isSneaking()) flags |= 0x02;
        if (target.isSprinting()) flags |= 0x08;
        if (target.isSwimming()) flags |= 0x10;
        if (target.isInvisible()) flags |= 0x20;
        if (target.isGlowing()) flags |= 0x40;
        if (target.isGliding()) flags |= (byte) 0x80;
        send(viewer, new WrapperPlayServerEntityMetadata(target.getEntityId(),
                List.of(new EntityData<>(FLAGS, EntityDataTypes.BYTE, flags))));
    }

    @Override
    public int newEntityId() {
        return SpigotReflectionUtil.generateEntityId();
    }

    @Override
    public void gameMode(Player viewer, int mode) {
        send(viewer, new WrapperPlayServerChangeGameState(
                WrapperPlayServerChangeGameState.Reason.CHANGE_GAME_MODE, mode));
    }

    @Override
    public void sidebarSlot(Player viewer, String objectiveName) {
        send(viewer, new WrapperPlayServerDisplayScoreboard(SIDEBAR_SLOT, objectiveName));
    }

    @Override
    public void abilities(Player viewer, boolean invulnerable, boolean flying,
                          boolean allowFlight, float flySpeed) {
        // The protocol's walking speed is half Bukkit's (0.2 there is 0.1 here).
        abilities(viewer, invulnerable, flying, allowFlight, flySpeed, viewer.getWalkSpeed() / 2);
    }

    @Override
    public void abilities(Player viewer, boolean invulnerable, boolean flying,
                          boolean allowFlight, float flySpeed, float walkSpeed) {
        send(viewer, new WrapperPlayServerPlayerAbilities(invulnerable, flying, allowFlight,
                viewer.getGameMode() == org.bukkit.GameMode.CREATIVE, flySpeed, walkSpeed));
    }

    @Override
    public void movementSpeed(Player viewer, boolean held) {
        org.bukkit.attribute.AttributeInstance real = viewer.getAttribute(net.exylia.lib.platform.Attributes.MOVEMENT_SPEED);
        if (!held && real == null) return;
        List<WrapperPlayServerUpdateAttributes.PropertyModifier> modifiers = new ArrayList<>();
        if (!held) {
            for (org.bukkit.attribute.AttributeModifier modifier : real.getModifiers()) {
                modifiers.add(new WrapperPlayServerUpdateAttributes.PropertyModifier(
                        new com.github.retrooper.packetevents.resources.ResourceLocation(modifier.getKey().toString()), modifier.getAmount(),
                        WrapperPlayServerUpdateAttributes.PropertyModifier.Operation.values()[modifier.getOperation().ordinal()]));
            }
        }
        send(viewer, new WrapperPlayServerUpdateAttributes(viewer.getEntityId(), List.of(new WrapperPlayServerUpdateAttributes.Property(
                com.github.retrooper.packetevents.protocol.attribute.Attributes.MOVEMENT_SPEED,
                held ? PacketRuntime.FOV_SPEED : real.getBaseValue(), modifiers))));
    }

    /** How far a portal may place a player, which every border packet repeats. Vanilla's value. */
    private static final int PORTAL_LIMIT = 29_999_984;

    /**
     * One packet for the whole border, whatever changed.
     *
     * <p>Sent silently: the listener above drops border packets on their way to
     * a viewer who sees one of ours, and this is that one.
     *
     * <p>From 1.21.11 the client moves a border by game ticks, and the packet
     * carries ticks: milliseconds there make every resize twenty times slower.
     * The format follows the server; Via converts it for older clients.
     */
    @Override
    public void border(Player viewer, double x, double z, double from, double to, long millis,
                       int warningBlocks, int warningSeconds) {
        long duration = PacketEvents.getAPI().getServerManager().getVersion()
                .isNewerThanOrEquals(ServerVersion.V_1_21_11) ? millis / 50 : millis;
        WrapperPlayServerInitializeWorldBorder packet =
                new WrapperPlayServerInitializeWorldBorder(x, z, from, to, duration, PORTAL_LIMIT, 0, 0);
        packet.setWarningBlocks(warningBlocks);
        packet.setWarningTime(warningSeconds);
        SilentPackets.send(viewer, packet);
    }
}
