package net.exylia.lib.screen.internal;

import net.exylia.lib.screen.Screen;
import net.exylia.lib.screen.ScreenSession;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.Plugin;

import net.kyori.adventure.text.Component;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Who has which screen open, and what closes it. One screen per player across every plugin.
 *
 * <p>Internal: free to change without notice.
 */
public final class ScreenRuntime {

    private static final Map<UUID, LiveScreen> OPEN = new ConcurrentHashMap<>();
    /**
     * Viewer to the players a closed screen hid who were offline then, with the plugin that hid them: only that one
     * can show them again, disabled or not, and it is not kept in memory for it.
     */
    private static final Map<UUID, Map<UUID, WeakReference<Plugin>>> REVEAL = new ConcurrentHashMap<>();

    /** Shows {@code hidden} to {@code viewer} again when they next join. */
    static void revealOnJoin(Player viewer, UUID hidden, Plugin plugin) {
        REVEAL.computeIfAbsent(viewer.getUniqueId(), id -> new ConcurrentHashMap<>()).put(hidden, new WeakReference<>(plugin));
    }

    private static final Map<UUID, ChatHold> CHAT = new ConcurrentHashMap<>();
    private static volatile Plugin library;
    private static volatile boolean warned;

    private ScreenRuntime() {
    }

    /** Installs the close rules under the library's name. Called by the library on enable. */
    public static void init(Plugin library) {
        ScreenRuntime.library = library;
        library.getServer().getPluginManager().registerEvents(new Closer(), library);
        // A screen stands in front of the player's eyes; a camera looks from somewhere else, at a small panel in the world.
        net.exylia.lib.packet.internal.PacketRuntime.onCameraHeld(held -> {
            if (OPEN.containsKey(held.getUniqueId()) && library.isEnabled()) {
                net.exylia.lib.task.Tasks.of(library).runAtEntity(held, () -> close(held.getUniqueId()));
            }
        });
        net.exylia.lib.effect.internal.SoundBuilder.onPlayed(ScreenRuntime::heard);
        if (net.exylia.lib.packet.internal.PacketRuntime.isAvailable()) ScreenPackets.install();
        for (Player online : library.getServer().getOnlinePlayers()) {
            CHAT.put(online.getUniqueId(), new ChatHold());
        }
    }

    /** Screens found to read the cursor as it moves ({@link ScreenSession#pointer}), by plugin and name: at the eyes from then on. */
    private static final java.util.Set<String> EYES_ONLY = ConcurrentHashMap.newKeySet();

    static void needsEyes(Plugin plugin, Screen screen) {
        if (screen.name() != null) EYES_ONLY.add(plugin.getName() + ":" + screen.name());
    }

    /**
     * Whether a screen is shown at the eyes whatever style its player has: it says so ({@link Screen#flat}), it is a timed
     * game ({@link Screen#fit} off), it was seen reading the cursor as it moves, or it is the one that measures a window.
     */
    static boolean eyesOnly(Plugin plugin, Screen screen) {
        return screen.flat() || !screen.fit() || FitPanel.SCREEN.equals(screen.name())
                || screen.name() != null && EYES_ONLY.contains(plugin.getName() + ":" + screen.name());
    }

    /**
     * Shows a screen the way its player sees them: in the world for the BOARD style, at the eyes for any other, whether the
     * plugin knows about boards or not. One opened from a screen that has to be at the eyes stays there with it.
     */
    public static ScreenSession open(Plugin plugin, Player player, Screen screen) {
        LiveScreen before = OPEN.get(player.getUniqueId());
        boolean stays = before != null && before.open() && !before.board() && eyesOnly(before.plugin(), before.screen());
        return open(plugin, player, screen,
                !stays && net.exylia.lib.ui.MenuStyles.of(plugin).drawn(player) == net.exylia.lib.ui.MenuStyle.BOARD, false);
    }

    /**
     * {@code null} for a viewer who left, whose client cannot draw a screen, or whose view a camera holds.
     *
     * @param board in the world in front of them, unless the screen has to be at the eyes
     * @param asked whether the plugin knows it is a board: a closeInventory() in any of its clicks closes it then
     */
    public static ScreenSession open(Plugin plugin, Player player, Screen screen, boolean board, boolean asked) {
        if (!net.exylia.lib.packet.Packets.isAvailable()) {
            if (!warned) {
                warned = true;
                plugin.getLogger().log(Level.WARNING, "Screens need PacketEvents; " + player.getName()
                        + "'s screen was not opened.");
            }
            return null;
        }
        if (!canSee(player) || refused(player)) return null;
        ScreenPackets.install();
        close(player.getUniqueId());
        LiveScreen live = new LiveScreen(plugin, player, screen, board && !eyesOnly(plugin, screen));
        live.asked = asked;
        OPEN.put(player.getUniqueId(), live);
        try {
            plugin.getServer().getPluginManager().callEvent(new net.exylia.lib.screen.ScreenOpenEvent(player, live));
        } catch (RuntimeException failure) {
            plugin.getLogger().log(Level.WARNING, "A ScreenOpenEvent listener failed for " + player.getName(), failure);
        }
        if (live.board()) {
            // Nobody is held still: it shows where they are, on the ground or not.
            if (live.open() && OPEN.get(player.getUniqueId()) == live) {
                live.aim();
                live.show();
            }
            return live.open() ? live : null;
        }
        // Held in mid-air the viewer would float for everyone to see and count as flying: brought down to the
        // floor first, and the screen shows there. At once (in this call) when they already stand.
        net.exylia.lib.stage.Footing.ground(plugin, player).thenRun(() -> {
            if (!live.standing() && live.open() && OPEN.get(player.getUniqueId()) == live && player.isOnline()) {
                live.aim();
                live.show();
            }
        });
        return live;
    }

    /**
     * Whether a screen can be shown to this player at all: they are here and their client draws one (Java, 1.20.2 or
     * newer). Anyone else would be held still in front of nothing, with a session that says it is open.
     */
    static boolean canSee(Player player) {
        return player.isOnline() && net.exylia.lib.ui.MenuStyles.canShowScreens(player);
    }

    /**
     * Whether a camera holds this player (a cinematic, a replay, a spectator's target), telling them so: a screen is
     * drawn at their eyes and could not be seen or clicked from there. It can be opened again once the view is back.
     */
    public static boolean refused(Player player) {
        if (!cameraHeld(player)) return false;
        net.exylia.lib.camera.internal.CameraRuntime.say(player, net.exylia.lib.text.Text.of(
                net.exylia.lib.text.Phrases.tr("{warning}Menus open again when this view ends.")).build());
        return true;
    }

    /** Whether a camera holds this player now. */
    public static boolean cameraHeld(Player player) {
        return net.exylia.lib.packet.Packets.isAvailable()
                && net.exylia.lib.packet.internal.PacketRuntime.cameraHeld(player.getUniqueId());
    }

    public static boolean hides(Player viewer, Player target) {
        LiveScreen live = OPEN.get(viewer.getUniqueId());
        return live != null && live.hides(target);
    }

    public static ScreenSession session(Plugin plugin, Player player) {
        LiveScreen live = OPEN.get(player.getUniqueId());
        return live != null && live.plugin() == plugin ? live : null;
    }

    /** Whether any plugin's screen is open for this player now. Any thread. */
    public static boolean isOpen(UUID player) {
        return OPEN.containsKey(player);
    }

    /** Whether a screen is open at this player's eyes: one in the world leaves them their view and their steps. Any thread. */
    public static boolean atEyes(UUID player) {
        LiveScreen live = OPEN.get(player);
        return live != null && !live.board();
    }

    /** Whether this player's open screen polls their client's rotation now (see {@code Screens#cursorPolled}). Any thread. */
    public static boolean polled(UUID player) {
        LiveScreen live = OPEN.get(player);
        return live != null && live.polled();
    }

    static LiveScreen live(UUID player) {
        return OPEN.get(player);
    }

    /** Called by a session as it closes, so a newer one is never removed. */
    static void closed(LiveScreen live) {
        if (OPEN.remove(live.viewer().getUniqueId(), live) && !live.board()) {
            CLOSED_AT.put(live.viewer().getUniqueId(), System.currentTimeMillis());
        }
    }

    /** When each player's last screen closed, for the anticheat grace after it. */
    private static final Map<UUID, Long> CLOSED_AT = new ConcurrentHashMap<>();
    /** How long after a screen closes its turned-back camera and cancelled clicks may still trip an anticheat. */
    private static final long SHIELD_GRACE_MS = 3000L;

    /**
     * Whether an anticheat flag on {@code player} comes from a screen or a held camera rather than from play: the
     * cursor is the player's rotation, clicks land on a packet-only entity at the eyes and their swings are dropped,
     * and the camera is turned back by teleports, all of which aim and combat checks read as cheating. Nobody can
     * fight from behind a screen (the world is sealed and other players hidden), so these flags are only noise.
     * Any thread.
     */
    public static boolean shielded(UUID player) {
        if (atEyes(player) || net.exylia.lib.packet.internal.PacketRuntime.cameraHeld(player)) return true;
        Long closed = CLOSED_AT.get(player);
        if (closed == null) return false;
        if (System.currentTimeMillis() - closed < SHIELD_GRACE_MS) return true;
        CLOSED_AT.remove(player, closed);
        return false;
    }

    /** What a screen quiets while it is up. Safe to repeat: a screen coming back from an input does. */
    static void quietBegin(Player player) {
        net.exylia.lib.screen.ScreenSettings settings = net.exylia.lib.screen.ScreenSettings.get();
        if (settings.hideSidebar()) {
            net.exylia.lib.camera.internal.CameraRuntime.screenSidebar(player, true);
        }
        ChatHold chat = CHAT.get(player.getUniqueId());
        if (!settings.quietChat() || chat == null) return;
        if (chat.begin()) proxyHold(player, true);
    }

    /**
     * Asks the proxy to hold the chat it sends itself, which never passes through this server. Needs ExyliaProxyUtils
     * 2.4.0+ with PacketEvents on the proxy; anywhere else the request is simply not answered.
     */
    private static void proxyHold(Player player, boolean on) {
        if (net.exylia.lib.proxy.Proxy.isAvailable()) {
            net.exylia.lib.proxy.Proxy.request(player, "chat-hold", on ? "on" : "off");
        }
    }

    /** Gives it all back, whatever the settings say by now. */
    static void quietEnd(Player player) {
        net.exylia.lib.camera.internal.CameraRuntime.screenSidebar(player, false);
        ChatHold chat = CHAT.get(player.getUniqueId());
        if (chat == null || !chat.holding()) return;
        proxyHold(player, false);
        chat.end().forEach(player::sendMessage);
    }

    /** On a network thread. A chat line that could wait reached {@code player}: whether it must. */
    static boolean chatLine(UUID player, Component line) {
        ChatHold chat = CHAT.get(player);
        if (chat == null || !chat.hold(line)) return false;
        LiveScreen live = OPEN.get(player);
        if (live != null) live.answer(line);
        return true;
    }

    private static boolean holdChat(Player viewer, io.papermc.paper.event.player.AsyncChatEvent event) {
        ChatHold chat = CHAT.get(viewer.getUniqueId());
        if (chat == null || !chat.holding()) return false;
        return chat.hold(event.renderer().render(event.getPlayer(), event.getPlayer().displayName(), event.message(), viewer));
    }

    /** A screen closed: a moment later, so hopping from one screen to the next does not flicker. */
    static void quietEndSoon(Player player) {
        Plugin owner = library;
        if (owner == null || !owner.isEnabled()) {
            quietEnd(player);
            return;
        }
        net.exylia.lib.task.Tasks.of(owner).runAtEntityLater(player, 2L, () -> {
            LiveScreen open = OPEN.get(player.getUniqueId());
            if (open == null || open.away() || open.board()) quietEnd(player);
        });
    }

    private static void close(UUID player) {
        LiveScreen live = OPEN.get(player);
        if (live != null) live.close();
    }


    /** Redraws every screen {@code plugin} has open whose session passes {@code which}. */
    public static void redrawAll(Plugin plugin, java.util.function.Predicate<ScreenSession> which) {
        for (LiveScreen live : OPEN.values()) {
            if (live.plugin() != plugin || !live.open()) continue;
            try {
                if (which.test(live)) live.redraw();
            } catch (RuntimeException failure) {
                plugin.getLogger().log(Level.WARNING, "A redrawAll test failed", failure);
            }
        }
    }

    /**
     * Steps the player's open screen aside until {@code done} completes, as {@link ScreenSession#aside} does; for
     * inputs started while a screen is up. Nothing when none is open.
     */
    public static void asideUntil(UUID player, java.util.concurrent.CompletionStage<?> done) {
        LiveScreen live = OPEN.get(player);
        if (live != null && !live.away()) live.aside(() -> done);
    }

    /** Closes the screens a disabled plugin opened. Called by the library. */
    public static void release(Plugin plugin) {
        ScreenRoutes.release(plugin);
        EYES_ONLY.removeIf(key -> key.startsWith(plugin.getName() + ":"));
        for (LiveScreen live : List.copyOf(OPEN.values())) {
            if (live.plugin() == plugin) end(live);
        }
    }

    /** Closes every screen, on library shutdown. */
    public static void releaseAll() {
        for (LiveScreen live : List.copyOf(OPEN.values())) end(live);
    }

    /** Closes one screen whatever goes wrong with it, so the others still close. */
    private static void end(LiveScreen live) {
        try {
            live.close();
        } catch (RuntimeException | LinkageError failure) {
            OPEN.remove(live.viewer().getUniqueId(), live);
            live.plugin().getLogger().log(Level.WARNING, "A screen did not close cleanly for "
                    + live.viewer().getName(), failure);
        }
    }

    // ------------------------------------------------------------------
    // The sound of a refused action
    // ------------------------------------------------------------------

    /** Whose click is running an action, and whether the library played them a sound since. */
    private static final Map<UUID, Boolean> ANSWERED = new ConcurrentHashMap<>();

    /** The library played {@code viewer} a sound. Any thread. */
    public static void heard(Player viewer) {
        if (!ANSWERED.isEmpty()) ANSWERED.computeIfPresent(viewer.getUniqueId(), (id, before) -> true);
    }

    /**
     * Runs an action a screen's click calls; one that is refused or fails is heard, as it is in a chest. Nothing when
     * the refusal already sounded: a message with a sound in it, an error toast.
     */
    static void answer(Player viewer, java.util.function.Supplier<
            java.util.concurrent.CompletionStage<net.exylia.lib.action.ActionResult>> action) {
        UUID id = viewer.getUniqueId();
        ANSWERED.put(id, false);
        action.get().thenAccept(result -> {
            if (result == null || result.status() != net.exylia.lib.action.ActionResult.Status.DENIED
                    && result.status() != net.exylia.lib.action.ActionResult.Status.FAILED) return;
            Plugin owner = library;
            if (owner == null || !owner.isEnabled() || !viewer.isOnline()) return;
            // A moment later: what the action says may be on its way to the viewer's thread.
            net.exylia.lib.task.Tasks.of(owner).runAtEntityLater(viewer, 1L, () -> {
                if (Boolean.FALSE.equals(ANSWERED.remove(id))) {
                    viewer.playSound(viewer.getLocation(), "entity.villager.no", org.bukkit.SoundCategory.MASTER, 0.35f, 1f);
                }
            });
        });
    }

    /** The player whose screen click is running as a chest click now, on this thread. */
    private static final ThreadLocal<UUID> AS_CHEST = new ThreadLocal<>();

    /**
     * Runs a screen click that stands for a click in a chest menu (a chest-skin card, or a plugin action a routed
     * screen calls with the menu behind it): code written for the chest closes the menu with
     * {@code closeInventory()} before a game or a prompt, and that close closes the screen. A
     * {@code closeInventory()} made anywhere else (a screen's own action, a state change) leaves it up.
     */
    public static void asChest(UUID viewer, Runnable click) {
        UUID before = AS_CHEST.get();
        AS_CHEST.set(viewer);
        try {
            click.run();
        } finally {
            if (before == null) {
                AS_CHEST.remove();
                // A close the click asked for happens once it finished: when the click went on to ask something
                // (closeInventory() then a prompt, as chest code does) the screen steps aside for it and comes
                // back after the answer instead (1.517.0).
                LiveScreen asked = CLOSE_AFTER.get();
                CLOSE_AFTER.remove();
                if (asked != null && OPEN.get(viewer) == asked && !asked.away()
                        && !net.exylia.lib.input.internal.InputRuntime.hasActive(viewer)) {
                    asked.close();
                }
            } else {
                AS_CHEST.set(before);
            }
        }
    }

    /** The screen a chest click closed with closeInventory(), closed when that click ends. */
    private static final ThreadLocal<LiveScreen> CLOSE_AFTER = new ThreadLocal<>();

    /** Whether a window close is {@code closeInventory()} called with nothing but the player's own inventory open. */
    static boolean closesScreen(org.bukkit.event.inventory.InventoryCloseEvent event) {
        return event.getReason() == org.bukkit.event.inventory.InventoryCloseEvent.Reason.PLUGIN
                && event.getView().getTopInventory().getType() == org.bukkit.event.inventory.InventoryType.CRAFTING;
    }

    static final class Closer implements Listener {

        /**
         * Chat is sent per viewer and signed, so a viewer is taken off the list and the packet never exists. What they
         * would have read is rendered for them and waits with the system messages. Last in line, so the text, the
         * renderer and the viewers are final and a cancelled message is not held.
         */
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onChat(io.papermc.paper.event.player.AsyncChatEvent event) {
            try {
                event.viewers().removeIf(viewer -> viewer instanceof Player other && !other.equals(event.getPlayer())
                        && holdChat(other, event));
            } catch (UnsupportedOperationException fixedList) {
                // A plugin called this event with a list that cannot change: that chat is shown.
            }
        }

        /** Whoever joins stays out of sight of every open screen, as everyone online did when it opened. */
        @EventHandler(priority = EventPriority.MONITOR)
        public void onJoin(org.bukkit.event.player.PlayerJoinEvent event) {
            Player joined = event.getPlayer();
            ScreenPreferences.joined(joined);
            CHAT.put(joined.getUniqueId(), new ChatHold());
            for (LiveScreen screen : OPEN.values()) screen.hideLater(joined);
            REVEAL.forEach((viewerId, pending) -> {
                WeakReference<Plugin> hiddenBy = pending.remove(joined.getUniqueId());
                if (pending.isEmpty()) REVEAL.remove(viewerId, pending);
                Player viewer = org.bukkit.Bukkit.getPlayer(viewerId);
                Plugin owner = hiddenBy == null ? null : hiddenBy.get();
                Plugin runs = library;
                if (owner == null || viewer == null || runs == null || !runs.isEnabled()) return;
                // On the library's scheduler: a disabled plugin has none, and may still show what it hid.
                net.exylia.lib.task.Tasks.of(runs).runAtEntity(viewer, () -> {
                    if (joined.isOnline()) viewer.showPlayer(owner, joined);
                });
            });
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onQuit(PlayerQuitEvent event) {
            close(event.getPlayer().getUniqueId());
            // close() stamps it; nobody left to shield.
            CLOSED_AT.remove(event.getPlayer().getUniqueId());
            CHAT.remove(event.getPlayer().getUniqueId());
            // A new login starts with nobody hidden.
            REVEAL.remove(event.getPlayer().getUniqueId());
            MiniMap.forget(event.getPlayer().getUniqueId());
            ANSWERED.remove(event.getPlayer().getUniqueId());
            sweep(event.getPlayer());
        }

        /** What another quit listener or a late callback opened after this one ran: nobody will ever close it. */
        private static void sweep(Player gone) {
            Plugin owner = library;
            if (owner == null || !owner.isEnabled()) return;
            net.exylia.lib.task.Tasks.of(owner).runLater(1L, () -> {
                UUID id = gone.getUniqueId();
                LiveScreen late = OPEN.get(id);
                if (late != null && late.viewer() == gone) end(late);
                net.exylia.lib.stage.Stage.left(gone);
                if (org.bukkit.Bukkit.getPlayer(id) == null) {
                    CLOSED_AT.remove(id);
                    ANSWERED.remove(id);
                }
            });
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onDeath(PlayerDeathEvent event) {
            close(event.getEntity().getUniqueId());
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onWorld(PlayerChangedWorldEvent event) {
            close(event.getPlayer().getUniqueId());
        }

        /**
         * A viewer on a real vehicle (a horse, a boat) keeps it while Shift is held to close the screen: the sneak
         * that would get them off is the screen's. Other dismounts (the vehicle gone, a plugin's) go ahead.
         */
        @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
        public void onDismount(org.bukkit.event.entity.EntityDismountEvent event) {
            if (!(event.getEntity() instanceof Player player) || !player.isSneaking() || !event.isCancellable()) return;
            if (OPEN.containsKey(player.getUniqueId()) && !net.exylia.lib.screen.ScreenSettings.get().closeWithShift()
                    && event.getDismounted().isValid()) {
                event.setCancelled(true);
            }
        }

                /** The screen stands where the eyes were: a real move (a match found, a warp) leaves it behind. */
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onTeleport(PlayerTeleportEvent event) {
            LiveScreen live = OPEN.get(event.getPlayer().getUniqueId());
            // Not shown yet (the viewer brought down to the floor first): it shows wherever they arrive.
            if (live != null && !live.standing()) return;
            // A board follows its player, and a world change closes it.
            if (live != null && live.board()) return;
            if (event.getTo() == null || event.getFrom().getWorld() != event.getTo().getWorld()
                    || event.getFrom().distanceSquared(event.getTo()) > 1) {
                close(event.getPlayer().getUniqueId());
            }
        }

        /**
         * A window opened over a screen (a chest, an anvil, another plugin's inventory) covers it and takes the
         * input, so the screen closes. Not while it stepped aside for an input, which may be such a window.
         */
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onInventory(org.bukkit.event.inventory.InventoryOpenEvent event) {
            LiveScreen live = OPEN.get(event.getPlayer().getUniqueId());
            if (live != null && !live.away()) live.close();
        }

        /**
         * {@code player.closeInventory()} with no window open (a menu drawn on a screen never opens one) closes the
         * screen, as it would the chest: an action that closes the menu before a game, a teleport or a prompt
         * takes over works in both menu styles. Only the plugin's own close of the player's own inventory: a real
         * window closing (an input's, another plugin's) is not the screen, and nothing closes while it stepped
         * aside for an input. Since 1.514.0 only inside {@link #asChest}: a click written for a chest; a
         * closeInventory() from anywhere else leaves the screen alone.
         */
        @EventHandler(priority = EventPriority.MONITOR)
        public void onInventoryClose(org.bukkit.event.inventory.InventoryCloseEvent event) {
            if (!closesScreen(event)) return;
            LiveScreen live = OPEN.get(event.getPlayer().getUniqueId());
            // Only a close made by the screen's own click (an action that closes the menu before a game or a
            // prompt): plugins also call closeInventory() defensively from state changes, which must not.
            if (live != null && !live.away() && event.getPlayer().getUniqueId().equals(AS_CHEST.get())) CLOSE_AFTER.set(live);
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onDamage(EntityDamageEvent event) {
            if (event.getEntity() instanceof Player player) close(player.getUniqueId());
        }
    }
}
