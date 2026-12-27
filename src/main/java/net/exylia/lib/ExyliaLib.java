package net.exylia.lib;

import net.exylia.lib.config.ConfigFile;
import net.exylia.lib.config.Configs;
import net.exylia.lib.effect.Effects;
import net.exylia.lib.effect.internal.EffectRuntime;
import net.exylia.lib.effect.internal.HarmlessFireworks;
import net.exylia.lib.action.Actions;
import net.exylia.lib.chat.Chats;
import net.exylia.lib.cosmetic.Cosmetics;
import net.exylia.lib.session.Watchers;
import net.exylia.lib.block.Blocks;
import net.exylia.lib.block.internal.BlockListener;
import net.exylia.lib.chat.internal.ChatListener;
import net.exylia.lib.chat.internal.ChatRuntime;
import net.exylia.lib.command.Commands;
import net.exylia.lib.clan.internal.ClanRuntime;
import net.exylia.lib.database.Databases;
import net.exylia.lib.database.transfer.Transfers;
import net.exylia.lib.format.FormatSettings;
import net.exylia.lib.economy.EconomySettings;
import net.exylia.lib.economy.internal.BalanceCache;
import net.exylia.lib.economy.internal.CurrencyRegistry;
import net.exylia.lib.economy.internal.EconomyWatcher;
import net.exylia.lib.format.Formats;
import net.exylia.lib.display.DisplaySettings;
import net.exylia.lib.input.InputSettings;
import net.exylia.lib.util.worldguard.WorldGuardFlags;
import net.exylia.lib.text.LibraryMessages;
import net.exylia.lib.text.Phrases;
import net.exylia.lib.input.Inputs;
import net.exylia.lib.input.internal.ChatTransport;
import net.exylia.lib.input.internal.DialogTransport;
import net.exylia.lib.input.internal.InputListener;
import net.exylia.lib.util.editor.internal.EditorListener;
import net.exylia.lib.util.editor.internal.EditorRuntime;
import net.exylia.lib.input.internal.InputRuntime;
import net.exylia.lib.format.internal.FormatPlaceholders;
import net.exylia.lib.skull.internal.SkullRuntime;
import net.exylia.lib.schematic.internal.SchematicRuntime;
import net.exylia.lib.client.internal.ClientRuntime;
import net.exylia.lib.nametag.internal.NametagRuntime;
import net.exylia.lib.overlay.Overlays;
import net.exylia.lib.overlay.internal.OverlayListener;
import net.exylia.lib.overlay.internal.OverlayRuntime;
import net.exylia.lib.packet.Packets;
import net.exylia.lib.packet.internal.PacketRuntime;
import net.exylia.lib.util.combat.internal.CombatRuntime;
import net.exylia.lib.camera.Cameras;
import net.exylia.lib.camera.internal.CameraListener;
import net.exylia.lib.camera.internal.CameraRuntime;
import net.exylia.lib.display.Displays;
import net.exylia.lib.npc.Npcs;
import net.exylia.lib.replay.Replays;
import net.exylia.lib.npc.internal.NpcRuntime;
import net.exylia.lib.display.internal.DisplayRuntime;
import net.exylia.lib.hologram.internal.HologramRuntime;
import net.exylia.lib.internal.ExyliaLibUpdater;
import net.exylia.lib.item.internal.ItemCache;
import net.exylia.lib.ui.Menus;
import net.exylia.lib.ui.internal.MenuListener;
import net.exylia.lib.ui.internal.MenuRuntime;
import net.exylia.lib.internal.LibCommands;
import net.exylia.lib.internal.LibrarySettings;
import net.exylia.lib.internal.cleanup.CleanupRuntime;
import net.exylia.lib.debug.Debug;
import net.exylia.lib.internal.Teardown;
import net.exylia.lib.placeholder.Placeholders;
import net.exylia.lib.redis.Channels;
import net.exylia.lib.redis.internal.RedisRuntime;
import net.exylia.lib.ragdoll.Rigs;
import net.exylia.lib.reload.Reloads;
import net.exylia.lib.region.Regions;
import net.exylia.lib.region.internal.PlacedBlockListener;
import net.exylia.lib.region.internal.RegionListener;
import net.exylia.lib.region.internal.RegionRuntime;
import net.exylia.lib.region.internal.SelectionListener;
import net.exylia.lib.text.Prefixes;
import net.exylia.lib.util.Cooldowns;
import net.exylia.lib.util.preview.Previews;
import net.exylia.lib.util.crate.Crates;
import net.exylia.lib.util.showcase.Showcases;
import net.exylia.lib.util.teleport.Teleports;
import net.exylia.lib.util.reward.Rewards;
import net.exylia.lib.util.sequence.Sequences;
import net.exylia.lib.util.snapshot.Snapshots;
import net.exylia.lib.util.snapshot.internal.SnapshotRuntime;
import net.exylia.lib.util.wizard.Wizards;
import net.exylia.lib.util.wizard.internal.WizardRuntime;
import net.exylia.lib.placeholder.internal.BuiltIn;
import net.exylia.lib.placeholder.internal.PapiBridge;
import net.exylia.lib.platform.Platform;
import net.exylia.lib.schedule.Schedules;
import net.exylia.lib.schedule.internal.ScheduleRuntime;
import net.exylia.lib.scoreboard.internal.BoardManager;
import net.exylia.lib.session.Sessions;
import net.exylia.lib.scoreboard.internal.SidebarLibrary;
import net.exylia.lib.task.Tasks;
import net.exylia.lib.text.Colors;
import net.exylia.lib.text.Palette;
import net.exylia.lib.text.internal.Shadows;
import net.exylia.lib.text.internal.TextEngine;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Runtime plugin for ExyliaLib.
 *
 * <p>Consumers never touch this class. Everything is used through the static
 * entry points, such as {@link Tasks#of(org.bukkit.plugin.Plugin)}. This plugin
 * only exists so the library is loaded once by the server and so it can clean up
 * after plugins that depend on it.
 *
 * @since 1.0.0
 */
public final class ExyliaLib extends JavaPlugin implements Listener {

    /**
     * How long to wait before asking what client a player runs.
     *
     * <p>Modified clients announce themselves a moment after joining, so a
     * question asked immediately gets "vanilla" and that answer would be
     * remembered for the whole session.
     */
    private static final long CLIENT_HANDSHAKE_TICKS = 20L;

    /** How long after joining an admin is told about pending default changes. */
    private static final long UPDATES_NOTICE_TICKS = 60L;

    /**
     * How often long cooldowns are written out: five minutes.
     *
     * <p>Matched to the threshold that makes a cooldown persistent in the
     * first place, so nothing worth saving can be lost by more than the
     * interval that decided it was worth saving.
     */
    private static final long COOLDOWN_FLUSH_TICKS = 20L * 60L * 5L;

    /** How often a channel whose Redis was unreachable tries to subscribe again. */
    private static final long CHANNEL_RECONNECT_TICKS = 20L * 60L;

    private ConfigFile<Palette> palette;
    private ConfigFile<FormatSettings> formats;
    private ConfigFile<EconomySettings> economy;
    private ConfigFile<InputSettings> input;
    private ConfigFile<net.exylia.lib.screen.ScreenSettings> screens;
    private ConfigFile<net.exylia.lib.model.ModelPackSettings> modelPack;
    private ConfigFile<net.exylia.lib.pack.PackSettings> pack;
    private ConfigFile<DisplaySettings> displays;

    /**
     * Registers the ecosystem's WorldGuard flags.
     *
     * <p>The only moment they can be registered. WorldGuard locks its flag
     * registry as it enables, and every plugin's {@code onLoad} runs before any
     * plugin's {@code onEnable}, so this happens here whatever order the server
     * loads its plugins in.
     *
     * <p>It is done for the whole ecosystem rather than by each plugin: the
     * Exylia plugins are started by a licence loader that hands their code
     * control at enable, by which time the registry is shut.
     */
    @Override
    public void onLoad() {
        // First thing at startup: on a server older than the baseline, the
        // errors that follow make sense only once this has been read.
        net.exylia.lib.internal.MinimumVersion.check(getLogger());
        int flags = WorldGuardFlags.registerDefaults();
        if (flags > 0) {
            getLogger().info("Registered " + flags + " WorldGuard flag(s): "
                    + String.join(", ", WorldGuardFlags.names()));
        }
    }

    @Override
    public void onEnable() {
        // First, before anything that could throw. A release that fails to
        // start is exactly the one that most needs to fetch its replacement,
        // and this used to sit at the end of onEnable where a broken version
        // could never reach it.
        startUpdateCheck();
        // Right after the settings it reads, and before anything whose errors
        // it should count.
        net.exylia.lib.metrics.internal.MetricsRuntime.start(this);
        net.exylia.lib.web.internal.WebEditorRuntime.start(this);
        // At STARTUP, before any world loads: whatever a crash left in the
        // temporary world is deleted before anything can load it.
        net.exylia.lib.util.world.TemporaryWorld.start(this);

        getServer().getPluginManager().registerEvents(this, this);
        // Optional since plugins stopped hard-depending on it: say once what goes missing.
        if (getServer().getPluginManager().getPlugin("packetevents") == null) {
            getLogger().warning("PacketEvents is not installed. Every plugin still runs, but holograms, NPCs,");
            getLogger().warning("custom models, nametags, replays and packet glow are not drawn, and overlays");
            getLogger().warning("(staff hotbars and the like) are written as real items, saved first.");
            getLogger().warning("Install PacketEvents and restart to turn them on.");
        }
        // Nodes an auto-updated plugin added after its loader jar was installed.
        net.exylia.lib.internal.DeclaredPermissions declared = new net.exylia.lib.internal.DeclaredPermissions(this);
        getServer().getPluginManager().registerEvents(declared, this);
        declared.sweep();
        // One listener for every plugin's menus: an inventory event fires once,
        // and the window's holder says whose menu it is.
        getServer().getPluginManager().registerEvents(new MenuListener(), this);
        // One listener for every plugin's questions, for the same reason: a
        // chat or inventory event fires once and the session says whose it is.
        getServer().getPluginManager().registerEvents(new InputListener(), this);
        // Trade windows, for the same reason: the holder says whose trade it is.
        getServer().getPluginManager().registerEvents(new net.exylia.lib.trade.internal.TradeListener(), this);
        // Players whose stays are still being recovered keep their hands off everything.
        getServer().getPluginManager().registerEvents(new net.exylia.lib.session.internal.Recovering(), this);
        // Players changing mode keep their items still until they have arrived.
        getServer().getPluginManager().registerEvents(new net.exylia.lib.session.internal.TransitHolds(), this);
        // The chat answer to a prompt is taken out of chat separately: it has to
        // land on whichever chat event this server uses, or a legacy listener
        // reads the answer before the cancel reaches it.
        net.exylia.lib.chat.ChatIntercept.register(this, org.bukkit.event.EventPriority.HIGHEST, false,
                InputListener::onChat);
        // A secret answer (a webhook URL) is taken before any other plugin reads chat.
        net.exylia.lib.chat.ChatIntercept.register(this, org.bukkit.event.EventPriority.LOWEST, false,
                InputListener::onSensitiveChat);
        // And one for every plugin's list editors and icon pickers. Separate
        // from the menu listener because an editor window is not a menu window:
        // it carries its own holder, and a click in it is a row or a control
        // rather than a UiItem.
        EditorRuntime.init(this);
        getServer().getPluginManager().registerEvents(new EditorListener(), this);
        // One listener for every plugin's chat rules, and dormant until a
        // plugin registers one: both handlers read one map and return.
        ChatRuntime.init(this);
        getServer().getPluginManager().registerEvents(new ChatListener(this), this);
        RegionRuntime.init(this);
        getServer().getPluginManager().registerEvents(new RegionListener(), this);
        // Block ownership, for the regions that declare they need it. Dormant
        // otherwise: every handler reads one volatile flag and returns.
        getServer().getPluginManager().registerEvents(new PlacedBlockListener(this), this);
        // Enforcement of the common policies, for the owners that asked for it.
        // Dormant otherwise: every handler reads one volatile flag and returns.
        getServer().getPluginManager().registerEvents(
                new net.exylia.lib.region.internal.EnforcementListener(this), this);
        getServer().getPluginManager().registerEvents(new SelectionListener(), this);
        getServer().getPluginManager().registerEvents(
                new net.exylia.lib.region.internal.PolicyEditorListener(), this);
        // Clickable blocks: dormant until a plugin registers one, and every
        // handler returns on an empty map lookup.
        getServer().getPluginManager().registerEvents(new BlockListener(), this);
        // Placed-block record: one set lookup per block event until a plugin tracks a material.
        getServer().getPluginManager().registerEvents(
                new net.exylia.lib.block.internal.PlacedBlockTracker(this), this);
        getServer().getPluginManager().registerEvents(new HarmlessFireworks(), this);
        // Spawn origins carried over splits and conversions: one PDC read per transform.
        getServer().getPluginManager().registerEvents(
                new net.exylia.lib.util.internal.SpawnOriginListener(), this);
        // Effects plugins keep through a totem: dormant until one registers a rule.
        getServer().getPluginManager().registerEvents(
                new net.exylia.lib.util.internal.TotemEffectsListener(), this);
        // Games' PvpZones.allow rules over WorldGuard's pvp deny: one map read per refused hit.
        if (getServer().getPluginManager().getPlugin("WorldGuard") != null) {
            getServer().getPluginManager().registerEvents(
                    new net.exylia.lib.util.worldguard.internal.WorldGuardPvpListener(), this);
        }
        loadPalette();
        // ItemsAdder and Oraxen load their items after the server starts, so a
        // static item drawn before that holds the fallback until told.
        net.exylia.lib.item.internal.CustomItems.listen(this, () -> {
            ItemCache.invalidateAll();
            HologramRuntime.invalidateAll();
            Reloads.fireLibraryReload();
        });
        loadFormats();
        loadEconomy();
        loadInput();
        // The server's own look for the blocks every menu shares; read when a menu asks for one.
        net.exylia.lib.config.BundledFiles.refresh(this, ExyliaLib.class, "components.yml");
        loadScreens();
        loadDisplays();
        loadRigs();
        loadMessages();
        Placeholders.logger(getLogger());
        BuiltIn.register(this);
        FormatPlaceholders.register(this);
        // Scoreboards and holograms render off the main thread, where
        // PlaceholderAPI cannot be asked. This is the pass that asks for them.
        PapiBridge.startRefreshing(this);
        BoardManager.init(this, SidebarLibrary.load(this, getLogger()));
        HologramRuntime.init(this);
        net.exylia.lib.node.internal.NodeRuntime.init(this);
        net.exylia.lib.clientmob.internal.MobRuntime.init(this);
        // After holograms and before anything that draws: display effects are
        // packets, and their driver is one timer for every display on the
        // server rather than one per effect.
        DisplayRuntime.init(this);
        net.exylia.lib.model.internal.ModelRuntime.init(this);
        // Ragdolls are displays, so they need nothing of their own but the
        // background reader that turns a skin into the colours a body is drawn
        // in before anybody dies in it.
        net.exylia.lib.ragdoll.internal.SkinCache.init(this);
        // The default skins extras and preview bodies wear, read now so none is ever drawn in blocks.
        net.exylia.lib.npc.PreviewSkins.warmDefaults();
        for (org.bukkit.entity.Player online : getServer().getOnlinePlayers()) {
            Tasks.of(this).runAtEntity(online, () -> net.exylia.lib.npc.PreviewSkins.remember(online));
        }
        NpcRuntime.init(this);
        net.exylia.lib.npc.internal.PlacedRuntime.init(this);
        // After the NPC module, whose bodies a playback is made of.
        net.exylia.lib.replay.internal.ReplayRuntime.init(this);
        ClientRuntime.init(this);
        NametagRuntime.init(this);
        net.exylia.lib.tablist.internal.TabRuntime.init(this);
        PacketRuntime.init(this);
        // After the packet module, which a shot borrows the freeze and the
        // spectator view from, and whose driver is one timer for every camera
        // on the server rather than one per shot.
        CameraRuntime.init(this);
        getServer().getPluginManager().registerEvents(new CameraListener(), this);
        // After the packet, nametag and client modules a guide draws through.
        net.exylia.lib.guide.internal.GuideRuntime.init(this);
        MenuRuntime.init(this);
        // Overlays refuse a pickup and forget a player who leaves; everything
        // else they refuse is refused as a packet.
        OverlayRuntime.init(this);
        getServer().getPluginManager().registerEvents(new OverlayListener(), this);
        // Mouse-wheel tuning: one listener reads every plugin's sessions.
        net.exylia.lib.tuner.Tuner.init(this);
        getServer().getPluginManager().registerEvents(new net.exylia.lib.tuner.internal.TunerListener(), this);
        // In-world menus and the pointer every in-world screen shares: one listener for every plugin's
        // pointers, and the rule that hides players in a menu, under the library's own name.
        net.exylia.lib.spatial.SpatialMenus.init(this);
        net.exylia.lib.screen.internal.ScreenRuntime.init(this);
        net.exylia.lib.dialogue.internal.DialogueRuntime.init(this);
        ClanRuntime.init(this);
        CombatRuntime.init(this);
        net.exylia.lib.hook.skill.internal.SkillHookRuntime.register(this);
        net.exylia.lib.hook.pet.internal.PetHookRuntime.register(this);
        // Who set off a crystal, anchor or bed: one cache write per crystal hit
        // and per bed or anchor clicked where it explodes.
        getServer().getPluginManager().registerEvents(
                new net.exylia.lib.util.combat.internal.CulpritTracker(), this);
        net.exylia.lib.actionbar.internal.ActionBarRuntime.init(this);
        SkullRuntime.init(this);
        net.exylia.lib.discord.internal.WebhookRuntime.init(this);
        // Binds FastAsyncWorldEdit if the server has it, and says so once here
        // rather than once per refused call: whether an engine exists is a fact
        // about the server, not about any one request.
        SchematicRuntime.init(this);
        net.exylia.lib.util.preview.internal.PreviewRuntime.init(this);
        net.exylia.lib.util.teleport.internal.TeleportRuntime.init(this);
        // Respawns: Folia fires no respawn event after a death, so the module detects it.
        net.exylia.lib.respawn.internal.RespawnRuntime.init(this);
        net.exylia.lib.respawn.Respawns.of(this).after(player -> {
            // Re-sends the board, for the same reason as a world change.
            BoardManager.reinit(player);
            net.exylia.lib.npc.internal.PlacedRuntime.respawned(player);
            // Items owed while dead: an inventory handed to a corpse is cleared on respawn.
            net.exylia.lib.escrow.Escrow.respawned(player);
        });
        // One listener for every plugin's wizards, for the same reason menus
        // and questions have one: a block click fires once, and the run that
        // owns it is found by player rather than by plugin.
        WizardRuntime.init(this);
        // Starts only the database lifecycle. Each consumer loads database.yml
        // when it asks for its view, and opens lazily on its first repository.
        Databases.init(this);
        // The proxy bridge, over the Redis this plugin's own database.yml
        // names. After the database module, which is what reads that file.
        net.exylia.lib.proxy.internal.ProxyRuntime.init(this);
        // Players' menu style and screen preferences are library settings, kept in this plugin's own database: after
        // the database module, so a reload with players online can read theirs.
        net.exylia.lib.ui.MenuStyles.init(this);
        net.exylia.lib.screen.internal.WorldBoard.init(this);
        net.exylia.lib.screen.internal.ScreenPreferences.init(this);
        // The name-to-id directory. After the proxy and the skull module,
        // whose bridge and whose Mojang client are its two expensive tiers.
        net.exylia.lib.player.internal.PlayerRuntime.init(this);
        // Holds only this plugin reference, so that an export or an import runs
        // on the library's scheduler: a transfer scheduled on the consumer's own
        // would be cancelled halfway through a file the moment that consumer is
        // disabled.
        Transfers.init(this);
        // Registers the snapshot codec, which has to happen before anything can
        // compile a model that uses it: a codec registered afterwards never
        // reaches a model that is already compiled.
        SnapshotRuntime.init(this);
        // Only binds the debug view. The registry itself is a plain map with no
        // lifecycle: a claim exists because a plugin took one, and the module
        // has nothing to start.
        Sessions.init(this);
        // One asynchronous timer for every plugin's timetable. Started after the
        // modules a fire reaches into — a schedule that fires the moment the
        // server is up runs a plugin's handler, and that handler expects the
        // library it was written against to be there.
        ScheduleRuntime.init(this);
        Cooldowns.init(this, task -> Tasks.of(this).runAsync(task));
        // Long cooldowns are written every few minutes as well as on quit, so
        // a server that dies without a clean shutdown loses minutes rather
        // than everything.
        Tasks.of(this).runAsyncTimer(
                COOLDOWN_FLUSH_TICKS, COOLDOWN_FLUSH_TICKS, () -> {
                    Cooldowns.sweepExpired();
                    Cooldowns.flushAll();
                });
        // Subscriptions that could not be opened because Redis was down are
        // retried here. Publishing heals itself on the next message; a server
        // that only listens has nothing that would ever ask again.
        Tasks.of(this).runAsyncTimer(CHANNEL_RECONNECT_TICKS, CHANNEL_RECONNECT_TICKS,
                net.exylia.lib.redis.Channels::reconnect);
        // Housekeeping of the server's own folders, on a timer of its own. Last
        // because nothing else waits on it: the first pass is a minute away.
        CleanupRuntime.init(this);
        // Wipes: the network channel, the login gate during a wipe, and the
        // vanilla player files a full wipe asked to delete before this start.
        net.exylia.lib.database.wipe.internal.WipeRuntime.init(this);
        // A command framework that cannot start on this server version must
        // not take the whole library down with it: every other module still
        // works without the library's own commands.
        try {
            LibCommands.register(this);
        } catch (Throwable failure) {
            getLogger().log(java.util.logging.Level.SEVERE,
                    "Could not register the library's commands; everything else keeps running.", failure);
        }
        net.exylia.lib.internal.UpdatesMenu.init(this);
        net.exylia.lib.internal.SetupWizard.init(this);
        net.exylia.lib.network.internal.ServerPresence.start(this);
        // A tick after startup every plugin has enabled and read its files, so
        // pending defaults are announced once rather than file by file.
        Tasks.of(this).runLater(1L, () -> {
            // Rows the setup wizard set aside before a move to a shared database, now that every
            // plugin has opened its tables there.
            net.exylia.lib.internal.SetupWizard.afterStartup();
            net.exylia.lib.text.Text notice = net.exylia.lib.internal.ReloadCommand.updatesNotice();
            if (notice != null) {
                getLogger().warning(notice.plain() + " — /exylialib updates");
            }
        });
        getLogger().info("ExyliaLib " + version() + " ready on " + Platform.current() + ".");
    }

    /**
     * Stages a newer release in the background, if there is one.
     *
     * <p>Off the main thread: this talks to the network and the server should
     * not wait on it to finish starting. The shutdown pass is the one that
     * matters for a single-restart update; this pass covers servers that were
     * killed rather than stopped, and releases that cannot finish starting.
     */
    private void startUpdateCheck() {
        LibrarySettings settings = LibrarySettings.load(this);
        // Before any plugin opens a table: every scope this run reads follows the layer.
        net.exylia.lib.network.NetworkGroups.loadLayer(getDataFolder());
        Debug.all(settings.debug());
        // Applied before anything can parse a line, so the first item built
        // during startup is drawn in the style the owner asked for rather
        // than being cached in the other one.
        TextEngine.smallText(settings.smallText());
        TextEngine.shadow(Shadows.read(settings.textShadow()));
        SkullRuntime.fallback(settings.fallbackHead());
        // A new quality changes which pieces a skin needs, so every player
        // already online is prepared again rather than at their next death.
        if (net.exylia.lib.ragdoll.internal.SkinCache.quality(settings.ragdollSkinQuality())) {
            net.exylia.lib.ragdoll.internal.SkinCache.rewarm();
        }
        // The library first: a plugin release that needs a newer library is only staged once the
        // library that will run after the restart is new enough.
        Thread updateThread = new Thread(
            this::checkForUpdates,
            "ExyliaLib-Updater");
        updateThread.setDaemon(true);
        updateThread.start();

        // Keep looking while the server runs. The shutdown pass is what makes
        // an update a single restart, but it only happens on a clean stop: a
        // crash, a kill -9 or a host reboot never reaches onDisable, and that
        // server would sit on an old jar until someone stopped it properly.
        //
        // Releases in between are handled by the same code, because the check
        // compares against the version now running rather than against the one
        // already staged: the newest release wins and simply overwrites it.
        int minutes = settings.updateCheckMinutes();
        if ((settings.autoUpdate() || settings.pluginUpdates().enabled()) && minutes > 0) {
            long ticks = minutes * 60L * 20L;
            Tasks.of(this).runAsyncTimer(ticks, ticks, this::checkForUpdates);
        }
    }

    /** How many plugin updates each admin was last told about, so a join repeats nothing. */
    private final java.util.Map<java.util.UUID, Integer> pluginUpdatesTold = new java.util.concurrent.ConcurrentHashMap<>();
    /** How many available plugin updates each admin was last told about. */
    private final java.util.Map<java.util.UUID, Integer> pluginUpdatesAnnounced = new java.util.concurrent.ConcurrentHashMap<>();

    /** How long a stop waits for the last update check. */
    private static final long SHUTDOWN_UPDATE_CHECK_MS = 10_000L;

    /** The library's own update, then every Exylia plugin that names its repository. */
    private void checkForUpdates() {
        ExyliaLibUpdater.checkForUpdate(this);
        try {
            net.exylia.lib.internal.PluginUpdater.checkAll(this);
        } catch (RuntimeException failure) {
            // Never at the cost of the library's own update or a clean shutdown.
            getLogger().log(java.util.logging.Level.WARNING, "Plugin update check failed", failure);
        }
    }

    /**
     * Loads the shared colour palette and keeps it applied across reloads.
     *
     * <p>The palette lives here rather than in each plugin so a server owner
     * recolours everything from one file.
     */
    private void loadPalette() {
        palette = Configs.define(this, "colors", Palette.class).load();
        Colors.apply(palette.get());
        palette.onReload(values -> {
            Colors.apply(values);
            // The text of a board is unchanged, but what it parses into is not.
            BoardManager.invalidateAll();
            HologramRuntime.invalidateAll();
            // A static effect is drawn once and never re-parsed, so without
            // this a permanent boss bar would keep the old colours.
            EffectRuntime.invalidateAll();
            // Same reason: an item with no placeholders is rendered once and
            // copied, so its name and lore hold the previous palette.
            ItemCache.invalidateAll();
            // Plugins that kept something parsed — a menu built at startup —
            // are told, so they can rebuild it. Announced, never invoked.
            Reloads.fireLibraryReload();
        });
    }

    /**
     * Loads the shared number and date formats and keeps them applied across
     * reloads.
     *
     * <p>The same reason as the palette: a plugin says "this is money" and this
     * file decides what money looks like, so a server changes its currency
     * symbol once instead of in two thousand configuration files.
     *
     * <p>Nothing needs invalidating afterwards. Formats are read on every
     * render rather than cached into a component, so applying the new settings
     * is the whole of the reload — a board that re-sends itself for the palette
     * picks up the new symbol on the way.
     */
    private void loadFormats() {
        formats = Configs.define(this, "formats", FormatSettings.class).load();
        Formats.apply(formats.get());
        formats.onReload(Formats::apply);
    }

    /**
     * Reads {@code economy.yml} and finds whichever economies are installed.
     *
     * <p>Detection is reflective and every probe is guarded, so a server with
     * no economy plugin, or with a version whose API moved, starts normally and
     * reports that no currency is available rather than failing to enable.
     *
     * <p>The settings are applied before detection so the first fallback
     * decision already knows the order the owner chose, and re-applied on reload
     * so changing the default currency does not need a restart.
     */
    private void loadEconomy() {
        economy = Configs.define(this, "economy", EconomySettings.class).load();
        CurrencyRegistry.apply(economy.get());
        BalanceCache.apply(economy.get());
        CurrencyRegistry.init(this);
        // Detection at enable is a race the library loses whenever the economy
        // plugin starts later, so it also subscribes to them turning up.
        EconomyWatcher.install(this);
        economy.onReload(settings -> {
            CurrencyRegistry.apply(settings);
            BalanceCache.apply(settings);
        });
    }

    /**
     * Reads {@code input.yml} and starts the question runtime.
     *
     * <p>Transports are discovered reflectively, so a server without
     * PacketEvents or Floodgate simply has fewer ways to ask and falls back to
     * chat and menus rather than failing to start.
     */
    /**
     * Reads {@code displays.yml} and applies the ceiling on display effects.
     *
     * <p>A display is a packet per viewer, and an effect is a shape of them:
     * one kill effect can be seventy displays, and thirty players standing
     * close enough to see it turns that into two thousand spawns before a
     * single frame has moved. The ceiling is what stops a crowded arena from
     * becoming a packet flood, and it lives here because every plugin that
     * draws shares the same client.
     */
    /**
     * Reads {@code rigs.yml}: the props any plugin's bodies may carry.
     *
     * <p>Read here rather than by whoever uses them, because they belong to the
     * server rather than to a plugin. A hat the owner designed is reachable from
     * every {@code [RAGDOLL]} line on the box.
     */
    private void loadRigs() {
        net.exylia.lib.config.BundledFiles.refresh(this, ExyliaLib.class, "rigs.yml");
        java.io.File file = new java.io.File(getDataFolder(), "rigs.yml");
        Rigs.replace(org.bukkit.configuration.file.YamlConfiguration
                        .loadConfiguration(file).getConfigurationSection("rigs"),
                (where, problem) -> getLogger().warning("rigs.yml " + where + ": " + problem));
        if (Rigs.count() > 0) {
            getLogger().info("Loaded " + Rigs.count() + " rigs");
        }
    }

    private void loadDisplays() {
        displays = Configs.define(this, "displays", DisplaySettings.class).load();
        DisplayRuntime.apply(displays.get());
        net.exylia.lib.model.internal.ModelRuntime.ceiling(displays.get().maxModelParts());
        net.exylia.lib.model.internal.ModelRuntime.budget(displays.get().modelBudgetFull(),
                displays.get().modelBudgetHead());
        displays.onReload(settings -> {
            DisplayRuntime.apply(settings);
            net.exylia.lib.model.internal.ModelRuntime.ceiling(settings.maxModelParts());
            net.exylia.lib.model.internal.ModelRuntime.budget(settings.modelBudgetFull(), settings.modelBudgetHead());
        });
        // models.yml: the optional resource pack that draws each bone of a model as one item display.
        modelPack = Configs.define(this, "models", net.exylia.lib.model.ModelPackSettings.class).load();
        // pack.yml: the library's one resource pack (1.764.0); models.yml's keys still apply while it is off.
        pack = Configs.define(this, "pack", net.exylia.lib.pack.PackSettings.class).load();
        net.exylia.lib.model.internal.PackRuntime.register();
        net.exylia.lib.ui.internal.ChestSkins.register();
        Runnable applyPack = () -> net.exylia.lib.pack.internal.PackServer.apply(this, effectivePack(pack.get(),
                modelPack.get()));
        applyPack.run();
        modelPack.onReload(settings -> applyPack.run());
        pack.onReload(settings -> applyPack.run());
    }

    /** {@code pack.yml} when its mode is not off, else the model-pack keys of {@code models.yml}. */
    private static net.exylia.lib.pack.internal.PackServer.Effective effectivePack(
            net.exylia.lib.pack.PackSettings pack, net.exylia.lib.model.ModelPackSettings models) {
        if (pack.mode() != null && !pack.mode().trim().equalsIgnoreCase("off")) {
            return new net.exylia.lib.pack.internal.PackServer.Effective(pack.mode(), pack.port(), pack.url(),
                    pack.prompt(), pack.pictures(), pack.chestBackgrounds(), "pack.yml");
        }
        return new net.exylia.lib.pack.internal.PackServer.Effective(
                models.modelPack() == null ? "off" : models.modelPack(), models.port(), models.url(), "",
                pack.pictures(), pack.chestBackgrounds(), "models.yml");
    }

    /** Reads {@code screens.yml}, how every plugin's menus open. */
    private void loadScreens() {
        screens = Configs.define(this, "screens", net.exylia.lib.screen.ScreenSettings.class).load();
        net.exylia.lib.screen.ScreenSettings.apply(screens.get());
        // Each player's screen preferences take their defaults from the file, so they follow its reloads.
        screens.onReload(settings -> {
            net.exylia.lib.screen.ScreenSettings.apply(settings);
            net.exylia.lib.screen.internal.ScreenPreferences.register();
        });
    }

    private void loadInput() {
        input = Configs.define(this, "input", InputSettings.class).load();
        applyInput(input.get());
        input.onReload(this::applyInput);
        InputRuntime.init(this);
    }

    /**
     * Reads {@code messages.yml}, the text the library itself says.
     *
     * <p>Here rather than in each plugin's own messages: the gestures a guided
     * flow asks for and the lines the block selector sends describe the
     * library's own tools, so a plugin wording them was copying the same lines
     * — and a copy goes stale, which is how prompts naming a wooden axe
     * outlived the golden one the selector hands out.
     */
    private void loadMessages() {
        Phrases.load(this);
        LibraryMessages.load(this);
    }

    private void applyInput(InputSettings settings) {
        Inputs.defaultTimeout(java.time.Duration.ofSeconds(Math.max(1, settings.timeoutSeconds())));
        ChatTransport.setCancelWord(settings.cancelWord());
        DialogTransport.enabled(settings.preferDialogs());
    }

    /**
     * The shared palette's file, for the setup wizard to write into.
     *
     * @return {@code colors.yml}
     */
    @org.jetbrains.annotations.ApiStatus.Internal
    public ConfigFile<Palette> paletteFile() {
        return palette;
    }

    /**
     * How menus open, for the setup wizard to write into.
     *
     * @return {@code screens.yml}
     */
    @org.jetbrains.annotations.ApiStatus.Internal
    public ConfigFile<net.exylia.lib.screen.ScreenSettings> screensFile() {
        return screens;
    }

    /**
     * Reloads ExyliaLib's own configuration.
     *
     * <p>Exposed so a plugin can refresh the shared palette without a restart.
     */
    public void reloadPalette() {
        // The debug switch too: a server owner turning it on to chase a bug
        // should not have to restart to see the lines it was meant to show.
        LibrarySettings settings = LibrarySettings.reload();
        Debug.all(settings.debug());
        // Before the palette reloads, not after: switching the style changes
        // what every cached component looks like, and the palette's own
        // listener already re-sends every board, hologram, effect and item.
        // Applying it afterwards would leave all of them holding the previous
        // style until something else happened to invalidate them.
        TextEngine.smallText(settings.smallText());
        TextEngine.shadow(Shadows.read(settings.textShadow()));
        // Before ItemCache is invalidated below, so a menu rebuilt by the
        // palette listener already sees the new fallback rather than the old
        // one baked in.
        SkullRuntime.fallback(settings.fallbackHead());
        // A new quality changes which pieces a skin needs, so every player
        // already online is prepared again rather than at their next death.
        if (net.exylia.lib.ragdoll.internal.SkinCache.quality(settings.ragdollSkinQuality())) {
            net.exylia.lib.ragdoll.internal.SkinCache.rewarm();
        }
        // Before anything redraws: the menus and panels rebuilt below read
        // their words from the phrase table.
        Phrases.load(this);
        palette.reload();
        net.exylia.lib.internal.UpdatesMenu.reload();
        // Both files are the library's own shared configuration, and a server
        // owner running one reload command means both. Keeping formats.yml on a
        // separate command would guarantee that the one nobody remembers is the
        // one that stays stale.
        formats.reload();
        economy.reload();
        input.reload();
        screens.reload();
        // models.yml and pack.yml: each reload re-applies the resource pack.
        modelPack.reload();
        pack.reload();
        // Same reason: turning the log sweep on, or keeping fewer days of it,
        // should not need a restart.
        CleanupRuntime.reload();
        LibraryMessages.reload();
        net.exylia.lib.party.Parties.reload();
        // A rank edited in the permissions plugin is honoured now rather than
        // when the cached permission modifiers expire.
        net.exylia.lib.modifier.internal.ModifierRuntime.reload();
    }

    /**
     * Reads the plugin version in a way that works on every platform.
     *
     * <p>Paper deprecates {@code getDescription()} in favour of
     * {@code getPluginMeta()}, but that method does not exist on Spigot, where
     * calling it would fail at runtime. The deprecated call is the portable one.
     *
     * @return the running version
     */
    @SuppressWarnings("deprecation")
    public String version() {
        return getDescription().getVersion();
    }

    @Override
    public void onDisable() {
        Teardown down = new Teardown(getLogger(), "ExyliaLib");
        // First, before anything else can fail: PacketEvents outlives this jar
        // and would keep calling listeners whose classes can no longer load.
        down.step("LibPacketListeners", () -> net.exylia.lib.internal.LibPacketListeners.unregisterAll());
        // Before the tasks go: a report scheduled on a stopped plugin would run
        // inline, on the shutdown thread.
        down.step("MetricsRuntime", () -> net.exylia.lib.metrics.internal.MetricsRuntime.stop());
        down.step("WebEditorRuntime", () -> net.exylia.lib.web.internal.WebEditorRuntime.stop());
        // Stage any newer release now, while the server is on its way down.
        // The next start applies plugins/update/ before it loads anything, so
        // staging here is what turns updating into a single restart. Waited
        // for, so the JVM does not exit mid-download, but only up to one
        // overall deadline: with GitHub slow or unreachable every request
        // would take its full timeout, one per plugin, and a panel kills a
        // stop that hangs before the plugins after this one have saved. The
        // periodic check has usually staged it already; a download cut off
        // here leaves only a temporary file, never a half jar.
        //
        // Before the teardown below, not after: reading the settings goes
        // through Configs, which releaseAll() empties.
        Thread shutdownCheck = new Thread(this::checkForUpdates, "ExyliaLib-Updater-Shutdown");
        shutdownCheck.setDaemon(true);
        shutdownCheck.start();
        try {
            shutdownCheck.join(SHUTDOWN_UPDATE_CHECK_MS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        if (shutdownCheck.isAlive()) {
            getLogger().warning("The update check did not finish within "
                    + SHUTDOWN_UPDATE_CHECK_MS / 1000 + " seconds; stopping without it.");
        }

        down.step("EffectRuntime", () -> EffectRuntime.stopEverything());
        down.step("EffectRuntime", () -> EffectRuntime.releaseAll());
        down.step("Previews", () -> Previews.releaseAll());
        // Before the sequences and NPCs a turn put on screen: cancelling the
        // turn is what takes them away, and its own task has to be cancelled
        // while the scheduler is still there.
        down.step("Showcases", () -> Showcases.releaseAll());
        // Before the menus, blocks, actions and tasks a crate borrows, and
        // before the databases: reels in the air are paid out onto rows.
        down.step("Crates", () -> Crates.releaseAll());
        down.step("Abilities", () -> net.exylia.lib.ability.Abilities.releaseAll());
        down.step("Mobs", () -> net.exylia.lib.util.mob.Mobs.releaseAll());
        down.step("Models", () -> net.exylia.lib.model.Models.releaseAll());
        down.step("PackServer", () -> net.exylia.lib.pack.internal.PackServer.stop());
        down.step("Teleports", () -> Teleports.releaseAll());
        down.step("Sequences", () -> Sequences.releaseAll());
        // After the sequences that drew them, for the same reason as above.
        down.step("SpatialMenus", () -> net.exylia.lib.spatial.SpatialMenus.releaseAll());
        down.step("ScreenRuntime", () -> net.exylia.lib.screen.internal.ScreenRuntime.releaseAll());
        down.step("Displays", () -> Displays.releaseAll());
        down.step("Stage", () -> net.exylia.lib.stage.Stage.releaseAll());
        down.step("Ragdolls", () -> net.exylia.lib.ragdoll.Ragdolls.releaseAll());
        // Before the NPC module, for the reason its per-plugin release is.
        down.step("Replays", () -> Replays.releaseAll());
        down.step("Npcs", () -> Npcs.releaseAll());
        // Before releasing tasks: their refresh drivers are among them.
        down.step("BoardManager", () -> BoardManager.stopEverything());
        down.step("HologramRuntime", () -> HologramRuntime.removeEverything());
        down.step("NodeRuntime", () -> net.exylia.lib.node.internal.NodeRuntime.removeEverything());
        down.step("MobRuntime", () -> net.exylia.lib.clientmob.internal.MobRuntime.removeEverything());
        // Before the modules it draws through, for the same reason as on a disable.
        down.step("Guides", () -> net.exylia.lib.guide.Guides.releaseAll());
        down.step("ClientRuntime", () -> ClientRuntime.shutdown());
        down.step("NametagRuntime", () -> NametagRuntime.shutdown());
        // Before the task module: its timer is one of them.
        down.step("TabRuntime", () -> net.exylia.lib.tablist.internal.TabRuntime.shutdown());
        // Before the packet module: giving a view back, unfreezing and drawing
        // a client as itself again all go through it.
        down.step("Cameras", () -> Cameras.releaseAll());
        down.step("Packets", () -> Packets.releaseAll());
        // Before the task module, whose timers redraw them.
        down.step("Overlays", () -> Overlays.releaseAll());
        down.step("ClanRuntime", () -> ClanRuntime.shutdown());
        down.step("CombatRuntime", () -> CombatRuntime.shutdown());
        down.step("CulpritTracker", () -> net.exylia.lib.util.combat.internal.CulpritTracker.shutdown());
        down.step("ActionBarRuntime", () -> net.exylia.lib.actionbar.internal.ActionBarRuntime.shutdown());
        // Writes the texture cache before tasks go away: the save is inline.
        down.step("SkullRuntime", () -> SkullRuntime.shutdown());
        // A short inline flush of the webhook messages still queued: the async
        // scheduler that would have sent them is about to go.
        down.step("Webhooks", () -> net.exylia.lib.discord.Webhooks.releaseAll());
        // Before the task module, for the same reason a plugin's release is,
        // plus one: releasing the engine drops every loaded clipboard, and
        // those are tens of megabytes each.
        down.step("SchematicRuntime", () -> SchematicRuntime.shutdown());
        // After the schematics, so no paste is still writing into it.
        down.step("TemporaryWorld", () -> net.exylia.lib.util.world.TemporaryWorld.shutdown());
        // Before the task module, because the shared timer is one of its tasks,
        // and because a fire dispatched on the way down would schedule work on
        // a plugin that has already stopped.
        down.step("ScheduleRuntime", () -> ScheduleRuntime.stop());
        down.step("Schedules", () -> Schedules.releaseAll());
        // Writes whatever is pending before the maps are emptied.
        down.step("Cooldowns", () -> Cooldowns.clearEverything());
        down.step("SidebarLibrary", () -> SidebarLibrary.close());
        // Before the modules a run borrows from, for the same reason its
        // per-plugin release goes first: ending one gives back a question, a
        // block selector and a menu.
        down.step("Wizards", () -> Wizards.releaseAll());
        // Before the task module: a pending question owns a timeout task, and
        // a player left staring at a form nobody will answer is worse than one
        // told the server is stopping.
        down.step("InputRuntime", () -> InputRuntime.shutdown());
        down.step("Inputs", () -> Inputs.releaseAll());
        // Before the menu module, for the same reason its per-plugin release
        // goes first: an editor lives in a window, and closing the window first
        // would strand the working copy nobody approved.
        down.step("EditorRuntime", () -> EditorRuntime.releaseAll());
        down.step("UpdatesMenu", () -> net.exylia.lib.internal.UpdatesMenu.release());
        down.step("WipeRuntime", () -> {
            net.exylia.lib.database.wipe.internal.WipeRuntime.release();
        });
        down.step("Menus", () -> Menus.releaseAll());
        down.step("Trades", () -> net.exylia.lib.trade.Trades.releaseAll());
        down.step("Regions", () -> Regions.releaseAll());
        down.step("Blocks", () -> Blocks.releaseAll());
        down.step("PlacedBlockRuntime", () -> net.exylia.lib.region.internal.PlacedBlockRuntime.unwatch());
        down.step("Chats", () -> Chats.releaseAll());
        down.step("Cosmetics", () -> Cosmetics.releaseAll());
        down.step("Unlockables", () -> net.exylia.lib.cosmetic.Unlockables.releaseAll());
        down.step("Watchers", () -> Watchers.releaseAll());
        down.step("Effects", () -> net.exylia.lib.util.Effects.releaseAll());
        // Before the database module, for the same reason a plugin's release is:
        // a pending store is somebody's repository.
        down.step("Rewards", () -> Rewards.releaseAll());
        // Same reason, and nothing else: every stored snapshot was durable the
        // moment it was taken, so a shutdown has nothing left to write.
        down.step("Snapshots", () -> Snapshots.releaseAll());
        down.step("NetworkCooldowns", () -> net.exylia.lib.util.NetworkCooldowns.releaseAll());
        down.step("Kits", () -> net.exylia.lib.kits.Kits.releaseAll());
        down.step("Notices", () -> net.exylia.lib.notice.Notices.releaseAll());
        down.step("Escrow", () -> net.exylia.lib.escrow.Escrow.releaseAll());
        down.step("ServerCommands", () -> net.exylia.lib.command.ServerCommands.releaseAll());
        down.step("Logs", () -> net.exylia.lib.log.Logs.releaseAll());
        down.step("SettingsRuntime", () -> net.exylia.lib.settings.internal.SettingsRuntime.releaseAll());
        down.step("Modes", () -> net.exylia.lib.modes.Modes.releaseAll());
        down.step("Accounts", () -> net.exylia.lib.player.Accounts.releaseAll());
        // Writes everybody's time while the database is still open: on a full
        // stop the players are still online when plugins are disabled.
        down.step("Playtime", () -> net.exylia.lib.playtime.Playtime.releaseAll());
        // Writes what was sampled while the database is still open.
        down.step("Leaderboards", () -> net.exylia.lib.leaderboard.Leaderboards.releaseAll());
        // Writes the counted money while the database is still open.
        down.step("Ledger", () -> net.exylia.lib.ledger.Ledger.releaseAll());
        // Before the datasources and the Redis client it shares: a subscriber
        // thread must stop before the pool that feeds it is closed.
        down.step("Channels", () -> Channels.releaseAll());
        down.step("ProxyRuntime", () -> net.exylia.lib.proxy.internal.ProxyRuntime.shutdown());
        // After every plugin has had its own onDisable — they run before this
        // one — so a last write queued there has already been handed to the
        // pool. Before the task module, because the pool's own close is
        // synchronous and cancelling the tasks first would leave it open.
        down.step("Databases", () -> {
            Databases.releaseAll();
        });
        // Nothing to close: a transfer in flight owns its own streams and shuts
        // them in a finally. This drops the library reference so a transfer
        // asked for after this point is refused rather than scheduled onto a
        // plugin that is gone.
        down.step("Transfers", () -> Transfers.releaseAll());
        // After the datasources, because a repository closing may still write,
        // and a write still caches. Closing the cache first would leave the
        // last writes of a shutdown invisible to the rest of the network.
        down.step("RedisRuntime", () -> {
            RedisRuntime.shutdown();
        });
        down.step("Tasks", () -> Tasks.releaseAll());
        down.step("Configs", () -> Configs.releaseAll());
        down.step("DefaultUpdates", () -> net.exylia.lib.config.internal.DefaultUpdates.releaseAll());
        down.step("Placeholders", () -> Placeholders.releaseAll());
        down.step("Actions", () -> Actions.releaseAll());
        down.step("Commands", () -> Commands.releaseAll());
        down.step("RuntimeCommands", () -> net.exylia.lib.command.RuntimeCommands.releaseAll());
        down.step("Interactions", () -> net.exylia.lib.interaction.Interactions.releaseAll());
        down.step("ExpressionFunctions", () -> net.exylia.lib.screen.ExpressionFunctions.releaseAll());
        down.step("Prefixes", () -> Prefixes.releaseAll());
        down.step("Reloads", () -> Reloads.releaseAll());
        down.step("Sessions", () -> Sessions.releaseAll());
        down.step("Parties", () -> net.exylia.lib.party.Parties.shutdown());
        down.step("PlayerRuntime", () -> net.exylia.lib.player.internal.PlayerRuntime.shutdown());
        down.step("Debug", () -> Debug.releaseAll());
        // Last of all: the release staged above (or by a plugin's loader) goes over this jar now,
        // rather than trusting the server's update folder, which some servers never apply.
        down.step("LibrarySelfInstall", () -> net.exylia.lib.internal.LibrarySelfInstall.run(this));
    }

    /**
     * Stops a leaving player's effects.
     *
     * <p>Without this they would leak. The task module stops an entity timer
     * once the entity is gone, which means a display driven by one is never
     * told that its viewer left: its task is cancelled, but the display itself
     * stays registered and is never cleaned up.
     *
     * @param event the quit event
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        Teardown down = new Teardown(getLogger(), event.getPlayer().getName());
        down.step("Effects", () -> Effects.stopFor(event.getPlayer()));
        down.step("BoardManager", () -> BoardManager.stopFor(event.getPlayer()));
        down.step("HologramRuntime", () -> HologramRuntime.forget(event.getPlayer()));
        down.step("NodeRuntime", () -> net.exylia.lib.node.internal.NodeRuntime.forget(event.getPlayer()));
        down.step("MobRuntime", () -> net.exylia.lib.clientmob.internal.MobRuntime.forget(event.getPlayer()));
        down.step("PlacedRuntime", () -> net.exylia.lib.npc.internal.PlacedRuntime.forget(event.getPlayer()));
        down.step("ClientRuntime", () -> ClientRuntime.forget(event.getPlayer()));
        down.step("NametagRuntime", () -> NametagRuntime.forget(event.getPlayer()));
        down.step("TabRuntime", () -> net.exylia.lib.tablist.internal.TabRuntime.forget(event.getPlayer()));
        down.step("ClanRuntime", () -> ClanRuntime.forget(event.getPlayer().getUniqueId()));
        down.step("CombatRuntime", () -> CombatRuntime.forget(event.getPlayer().getUniqueId()));
        down.step("SkillHookRuntime", () -> net.exylia.lib.hook.skill.internal.SkillHookRuntime.forget(event.getPlayer().getUniqueId()));
        down.step("PetHookRuntime", () -> net.exylia.lib.hook.pet.internal.PetHookRuntime.forget(event.getPlayer().getUniqueId()));
        down.step("ActionBarRuntime", () -> net.exylia.lib.actionbar.internal.ActionBarRuntime.forget(event.getPlayer().getUniqueId()));
        down.step("Cooldowns", () -> Cooldowns.forget(event.getPlayer().getUniqueId()));
        down.step("PreviewSkins", () -> net.exylia.lib.npc.PreviewSkins.forget(event.getPlayer().getUniqueId()));
        down.step("NetworkCooldowns", () -> net.exylia.lib.util.NetworkCooldowns.left(event.getPlayer().getUniqueId()));
        // Before Playtime: a playtime board's last sample reads the session Playtime drops.
        down.step("Leaderboards", () -> net.exylia.lib.leaderboard.Leaderboards.left(event.getPlayer()));
        down.step("Playtime", () -> net.exylia.lib.playtime.Playtime.left(event.getPlayer()));
        down.step("SettingsRuntime", () -> net.exylia.lib.settings.internal.SettingsRuntime.left(event.getPlayer().getUniqueId()));
        down.step("ModifierRuntime", () -> net.exylia.lib.modifier.internal.ModifierRuntime.forget(event.getPlayer().getUniqueId()));
        // Before the menu module: an editor is a window, and a player who left
        // is not coming back to a working copy nobody can see. Their clipboard
        // goes with them.
        down.step("EditorRuntime", () -> EditorRuntime.forget(event.getPlayer().getUniqueId()));
        down.step("MenuRuntime", () -> MenuRuntime.forgetEverywhere(event.getPlayer().getUniqueId()));
        down.step("ConfigMenu", () -> net.exylia.lib.web.internal.ConfigMenu.forget(event.getPlayer().getUniqueId()));
        // Their half of a trade goes back into the inventory that is about to be saved.
        down.step("Trades", () -> net.exylia.lib.trade.Trades.left(event.getPlayer()));
        down.step("ClickGuard", () -> net.exylia.lib.ui.ClickGuard.forget(event.getPlayer().getUniqueId()));
        // Before the input module: ending a run cancels the question it was
        // waiting on, and a question already forgotten cannot be cancelled.
        down.step("WizardRuntime", () -> WizardRuntime.forget(event.getPlayer().getUniqueId()));
        down.step("InputRuntime", () -> InputRuntime.forget(event.getPlayer().getUniqueId()));
        down.step("SpotsMenu", () -> net.exylia.lib.spot.internal.SpotsMenu.forget(event.getPlayer().getUniqueId()));
        // A tick later, not now: every plugin's own quit handling has to have
        // had its turn first, because a mode that puts a leaving player's
        // things back releases its own claim as part of doing so. What is left
        // by then is a claim somebody forgot, and dropping it is the difference
        // between a player who can rejoin and one nothing will accept.
        java.util.UUID left = event.getPlayer().getUniqueId();
        Tasks.of(this).runLater(1L, () -> Sessions.forget(left));
    }

    /**
     * Re-sends a player's board after a world change.
     *
     * <p>The client can lose the sidebar objective when it switches worlds, and
     * another plugin is free to claim it in between.
     *
     * @param event the world change event
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        BoardManager.reinit(event.getPlayer());
        // Feather drops waypoints along with the world they belonged to.
        ClientRuntime.resend(event.getPlayer(), true);
    }

    /**
     * Puts back what a player's modified client forgot while they were away.
     *
     * <p>Delayed on purpose: a modified client announces itself a moment after
     * joining, so asking immediately would find a vanilla player and remember
     * that answer for the whole session.
     *
     * <p>A join is also the third moment a sidebar can be lost, alongside a
     * world change and a respawn, and the worst of the three: every plugin
     * that shows a board on join is racing every other one, and several of
     * them only decide what to show once a database has answered. The board a
     * player ends up looking at is then whichever plugin's query finished
     * last. Reclaiming a second later settles it in favour of the board this
     * library was asked for, and costs nothing for a player who has none.
     *
     * @param event the join event
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        org.bukkit.entity.Player player = event.getPlayer();
        // Their name against their id, so a command aimed at them keeps
        // working once they have left. This is also the moment a name that
        // changed is corrected: the directory holds what the id last
        // answered to, and this is the server learning it first-hand.
        net.exylia.lib.player.internal.PlayerRuntime.remember(player);
        // An outgoing metadata packet carries an entity id and nothing else, so
        // the way back to the player has to be recorded while they are here.
        NametagRuntime.register(player);
        net.exylia.lib.tablist.internal.TabRuntime.join(player);
        BoardManager.reinit(player);
        // Their skin is a picture on Mojang's texture server, and an effect
        // cannot wait for one. Read now, used whenever they die.
        net.exylia.lib.ragdoll.Ragdolls.warm(player);
        // Their skin for previews that show other players, read on their own thread now and again once a
        // skin plugin (SkinsRestorer) has applied theirs.
        net.exylia.lib.npc.PreviewSkins.remember(player);
        Tasks.of(this).runAtEntityLater(player, 40L, () -> net.exylia.lib.npc.PreviewSkins.remember(player));
        // Reading a file is not something the main thread should wait for.
        java.util.UUID id = player.getUniqueId();
        Tasks.of(this).runAsync(() -> Cooldowns.load(id));
        // Both only start a database call and return: the answer lands off
        // this thread, and a network cooldown refuses until it has.
        net.exylia.lib.util.NetworkCooldowns.joined(id);
        // Schedules its read for a few seconds on; nothing waits for it here.
        net.exylia.lib.notice.Notices.joined(player);
        // Owed payouts and items, a few seconds on, on the player's own thread.
        net.exylia.lib.escrow.Escrow.joined(player);
        net.exylia.lib.command.ServerCommands.joined(player);
        net.exylia.lib.settings.internal.SettingsRuntime.joined(id);
        // Permissions are settled by the time a player joins; whatever was
        // read before (an offline payout) knew none of them.
        net.exylia.lib.modifier.internal.ModifierRuntime.forget(id);
        net.exylia.lib.player.Accounts.joined(player);
        net.exylia.lib.playtime.Playtime.joined(player);
        net.exylia.lib.leaderboard.Leaderboards.joined(player);
        net.exylia.lib.actionbar.internal.ActionBarRuntime.joined(player);
        // An entity timer dies with its entity, so a player who leaves during
        // the wait costs nothing and needs no online check of its own.
        Tasks.of(this).runAtEntityLater(player, CLIENT_HANDSHAKE_TICKS, () -> {
            ClientRuntime.redetect(player);
        });
        // Once per batch of changes, and after the join messages so the line
        // is not buried under them.
        // Plugin updates waiting for a restart, once per player and number waiting.
        int readyPlugins = net.exylia.lib.internal.PluginUpdater.staged();
        if (readyPlugins > 0 && player.hasPermission("exylialib.admin")
                && !Integer.valueOf(readyPlugins).equals(pluginUpdatesTold.put(id, readyPlugins))) {
            Tasks.of(this).runAtEntityLater(player, UPDATES_NOTICE_TICKS, () -> net.exylia.lib.text.Text.of(
                    net.exylia.lib.text.Phrases.tr("{primary}&lEXYLIALIB {letters_black}•<reset> {info}{0} {letters}plugin update(s) ready. {warning}Restart to apply them {muted}(/exylialib plugins)",
                            readyPlugins)).send(player));
        }
        // Newer releases nobody installed yet: only an admin's command downloads them.
        int availablePlugins = net.exylia.lib.internal.PluginUpdater.available();
        if (availablePlugins > 0 && player.hasPermission("exylialib.admin")
                && !Integer.valueOf(availablePlugins).equals(pluginUpdatesAnnounced.put(id, availablePlugins))) {
            Tasks.of(this).runAtEntityLater(player, UPDATES_NOTICE_TICKS, () -> net.exylia.lib.text.Text.of(
                    net.exylia.lib.text.Phrases.tr("{primary}&lEXYLIALIB {letters_black}•<reset> {info}{0} {letters}plugin update(s) available. {warning}Run /exylialib plugins to install them",
                            availablePlugins)).send(player));
        }
        // A fresh install not set up yet: the first admins to join are offered the wizard.
        net.exylia.lib.internal.SetupWizard.joined(player);
        if (player.hasPermission(net.exylia.lib.config.internal.DefaultUpdates.PERMISSION)
                && net.exylia.lib.config.internal.DefaultUpdates.shouldNotify(id)) {
            Tasks.of(this).runAtEntityLater(player, UPDATES_NOTICE_TICKS, () -> {
                net.exylia.lib.text.Text notice = net.exylia.lib.internal.ReloadCommand.updatesNotice();
                if (notice != null) {
                    notice.send(player);
                }
            });
        }
    }

    /**
     * Takes a player's sidebar slot back after a teleport.
     *
     * <p>A teleport inside the same world sends no world change and clears
     * nothing on the client, but it is where other plugins decide the player
     * moved somewhere their own board belongs. Two ticks later, so whatever
     * they show goes first and this settles it.
     *
     * @param event the teleport event
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onTeleport(PlayerTeleportEvent event) {
        org.bukkit.entity.Player player = event.getPlayer();
        Tasks.of(this).runAtEntityLater(player, 2L, () -> BoardManager.reclaim(player));
    }

    /**
     * Releases a plugin's resources when it is disabled.
     *
     * <p>Runs at {@link EventPriority#MONITOR} so no other listener can still
     * be reacting to the disable when the modules go away. It does <em>not</em>
     * run after the plugin's own {@code onDisable}: both Bukkit's
     * {@code JavaPluginLoader} and Paper's {@code PaperPluginInstanceManager}
     * fire this event and only then call {@code setEnabled(false)}, which is
     * what invokes {@code onDisable}. This method is therefore the last thing
     * before the plugin's own teardown, not the first thing after it.
     *
     * <p>That ordering splits the work in two. What is released here is what
     * must not outlive the classloader: a button whose action comes from a
     * dying plugin must not answer another click, and a packet must not be
     * sent on behalf of code that is going away. What a plugin legitimately
     * uses <em>from</em> {@code onDisable} — its repositories above all, since
     * a last save is the single most common thing an {@code onDisable} does —
     * is deferred by {@link #releaseAfterDisable(org.bukkit.plugin.Plugin)} instead.
     *
     * @param event the disable event
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onPluginDisable(PluginDisableEvent event) {
        Teardown down = new Teardown(getLogger(), event.getPlugin().getName());
        String pluginName = event.getPlugin().getName();
        // Before the tuner, the displays and the NPCs: a spatial menu put the player's hotbar, freeze and
        // hiding on, and takes them off while the modules that did it are still up.
        down.step("SpatialMenus", () -> net.exylia.lib.spatial.SpatialMenus.release(event.getPlugin()));
        // A double jump takes the flight it gave back before the player's data is saved.
        down.step("DoubleJump", () -> net.exylia.lib.movement.DoubleJump.release(event.getPlugin()));
        down.step("JumpPads", () -> net.exylia.lib.movement.JumpPads.release(event.getPlugin()));
        down.step("Hotbars", () -> net.exylia.lib.hotbar.Hotbars.release(event.getPlugin()));
        down.step("ClientNodes", () -> net.exylia.lib.node.ClientNodes.release(event.getPlugin()));
        down.step("ClientMobs", () -> net.exylia.lib.clientmob.ClientMobs.release(event.getPlugin()));
        down.step("KitRooms", () -> net.exylia.lib.kitroom.KitRooms.release(pluginName));
        down.step("SetupChoices", () -> net.exylia.lib.setup.SetupChoices.release(pluginName));
        down.step("ScreenRuntime", () -> net.exylia.lib.screen.internal.ScreenRuntime.release(event.getPlugin()));
        // First: ending a tuning session stops its boss bars and lets the
        // plugin save, which needs the effects and tasks below still up.
        down.step("Tuner", () -> net.exylia.lib.tuner.Tuner.release(pluginName));
        // Before the task module: a display cancels its own task when stopped,
        // and doing it the other way round would leave the effect on screen.
        down.step("EffectRuntime", () -> EffectRuntime.stopAll(pluginName));
        down.step("EffectRuntime", () -> EffectRuntime.release(pluginName));
        // Before the sequence module: a preview owns a run and must put its
        // player back before that run is cancelled underneath it.
        down.step("Previews", () -> Previews.release(pluginName));
        // Before the sequences and NPCs its turns put on screen.
        down.step("Showcases", () -> Showcases.release(pluginName));
        // Before the menus, blocks, actions and tasks a crate borrows: reels in
        // the air are cancelled and paid out onto the player's row, which the
        // plugin's database, released a tick later, still writes.
        down.step("Crates", () -> Crates.release(pluginName));
        // Before the task module: passive ability effects are taken off their
        // holders and running area breaks hand over the drops they collected.
        down.step("Abilities", () -> net.exylia.lib.ability.Abilities.release(pluginName));
        // Before the task module and the sequences an effect skill plays: live
        // mobs are taken out of the world, which a plugin that is going away
        // can no longer run.
        down.step("Mobs", () -> net.exylia.lib.util.mob.Mobs.release(pluginName));
        down.step("Models", () -> net.exylia.lib.model.Models.release(pluginName));
        // Before the task module, for the same reason: a sequence schedules the
        // frames of its own animation, and a frame belonging to a classloader
        // that is going away must not fire.
        down.step("Sequences", () -> Sequences.release(pluginName));
        // Before its displays: the stages a plugin left open are found by them.
        down.step("Stage", () -> net.exylia.lib.stage.Stage.release(event.getPlugin()));
        down.step("Chairs", () -> net.exylia.lib.stage.Chairs.release(event.getPlugin()));
        // After the sequences that drew them, so nothing spawns a display
        // between the two: what is on a client stays on that client until it
        // relogs, and no part of the server will take it off afterwards.
        down.step("Displays", () -> Displays.release(pluginName));
        down.step("Ragdolls", () -> net.exylia.lib.ragdoll.Ragdolls.release(pluginName));
        // Before the NPC module, which a playback borrows its bodies from:
        // stopping one takes its own bodies away, and released the other way
        // round it would be reaching for NPCs that had already gone.
        down.step("Replays", () -> Replays.release(pluginName));
        // Same reason again: a body left standing wears somebody's name until
        // that player relogs, and the server has no record of it to clean up.
        down.step("Npcs", () -> Npcs.release(pluginName));
        down.step("BoardManager", () -> BoardManager.stopAll(pluginName));
        down.step("HologramRuntime", () -> HologramRuntime.removeAll(pluginName));
        // Deleting a team clears its members' markers, and taking down this
        // plugin's waypoints and cooldowns is a packet too — all of them to
        // players who are still here. It has to happen while the client module
        // is still up, not on the way out with the rest of the shutdown.
        // Before the client, nametag and packet modules: taking a guide down is
        // a packet to a player who is still here, and its waypoints, glows and
        // outlines are put out through those modules.
        down.step("Guides", () -> net.exylia.lib.guide.Guides.release(pluginName));
        down.step("ClientRuntime", () -> ClientRuntime.release(pluginName));
        // Same reason: putting a nametag back to normal is a packet to a player
        // who is still on the server.
        down.step("NametagRuntime", () -> NametagRuntime.release(pluginName));
        // Players who are still here get their tab list back.
        down.step("TabRuntime", () -> net.exylia.lib.tablist.internal.TabRuntime.release(pluginName));
        // Before the packet module, and for its own reason: a player left
        // looking through a camera nobody took away is looking out of an
        // entity that no longer exists, and cannot walk, see their own body
        // or get out of it.
        down.step("Cameras", () -> Cameras.release(pluginName));
        // Same again: unhiding, unfreezing and restoring blocks are packets.
        down.step("Packets", () -> Packets.release(pluginName));
        // A rule belongs to a classloader that is going away, and chat keeps
        // flowing: drop it before it can be asked again.
        down.step("Chats", () -> Chats.release(pluginName));
        // Same reason: a modifier provider is asked on every payout.
        down.step("ModifierRuntime", () -> net.exylia.lib.modifier.internal.ModifierRuntime.release(pluginName));
        // And a price provider is asked for every block an autosell breaks.
        down.step("PriceRuntime", () -> net.exylia.lib.price.internal.PriceRuntime.release(pluginName));
        // A wand used on a block would otherwise ask a target that is gone.
        down.step("SellTargetRuntime", () -> net.exylia.lib.price.internal.SellTargetRuntime.release(pluginName));
        // Same reason: a combat bridge is asked on every damage event, and one
        // from a dying classloader would keep answering for a plugin that is gone.
        down.step("CombatRuntime", () -> net.exylia.lib.util.combat.internal.CombatRuntime.release(event.getPlugin()));
        // Its players would otherwise stay without skills until they log out.
        down.step("SkillHookRuntime", () -> net.exylia.lib.hook.skill.internal.SkillHookRuntime.release(pluginName));
        down.step("PetHookRuntime", () -> net.exylia.lib.hook.pet.internal.PetHookRuntime.release(pluginName));
        // An action bar segment is asked every two ticks for every player.
        down.step("ActionBarRuntime", () -> net.exylia.lib.actionbar.internal.ActionBarRuntime.release(pluginName));
        down.step("Cosmetics", () -> Cosmetics.release(pluginName));
        // A store or a battle pass would otherwise grant through a classloader that is gone.
        down.step("Unlockables", () -> net.exylia.lib.cosmetic.Unlockables.release(pluginName));
        down.step("Watchers", () -> Watchers.release(pluginName));
        down.step("Effects", () -> net.exylia.lib.util.Effects.release(pluginName));
        down.step("MetricsRuntime", () -> net.exylia.lib.metrics.internal.MetricsRuntime.release(pluginName));
        down.step("WebEditorRuntime", () -> net.exylia.lib.web.internal.WebEditorRuntime.release(pluginName));
        down.step("ConfigMenu", () -> net.exylia.lib.web.internal.ConfigMenu.release(pluginName));
        // And so is taking an overlay off: the player is still here, still
        // looking at buttons whose actions come from a classloader that is
        // going away.
        down.step("Overlays", () -> Overlays.release(pluginName));
        // Before all three of the modules a run borrows from, because ending
        // one hands work back to each of them: it cancels the question it was
        // waiting on, releases the player's block selector, and schedules the
        // menu it promised to reopen. Released after any of them, a run would
        // be reaching into a module that is already gone.
        down.step("Wizards", () -> Wizards.release(pluginName));
        // Before the menu module, and for the reason its own release runs early:
        // an editor is shown in a window, so closing the menus first would take
        // the screen away and leave the working copy behind.
        down.step("EditorRuntime", () -> EditorRuntime.release(pluginName));
        // Before the task module: closing a window cancels what its buttons
        // started, and a menu whose actions come from a dying classloader
        // must not answer another click.
        // After the menus, which draw with items but never use one: the guard
        // only answers a player's own click, and by here there is nobody left
        // holding anything of this plugin's to click with.
        down.step("Items", () -> net.exylia.lib.item.Items.release(pluginName));
        down.step("Menus", () -> Menus.release(pluginName));
        // Before the task module, and while the escrow a return may owe through
        // is still open (it is released a tick later): items in a trade window
        // go back to their owners now.
        down.step("Trades", () -> net.exylia.lib.trade.Trades.release(pluginName));
        // Same reason, and one more: a pending question holds a future the
        // dying plugin is waiting on. Ending it as SHUT_DOWN releases that
        // waiter; leaving it would hand a player a form whose answer has
        // nowhere left to go.
        down.step("InputRuntime", () -> InputRuntime.releasePlugin(pluginName));
        down.step("Inputs", () -> Inputs.release(pluginName));
        // Reconciliation uses ExyliaLib's scheduler, but publication must still happen
        // before the dying plugin's own task scheduler is cancelled.
        down.step("Regions", () -> Regions.release(pluginName));
        // A registration whose handler comes from a dying classloader must not
        // answer another click. The blocks themselves stay standing.
        down.step("Blocks", () -> Blocks.release(pluginName));
        down.step("Walls", () -> net.exylia.lib.block.Walls.release(pluginName));
        down.step("PlacedBlocks", () -> net.exylia.lib.block.PlacedBlocks.release(pluginName));
        // Before the task module: a pending warmup owns an entity timer
        // belonging to this plugin and must be cancelled before its scheduler
        // goes away.
        down.step("Teleports", () -> Teleports.release(pluginName));
        down.step("Respawns", () -> net.exylia.lib.respawn.Respawns.release(pluginName));
        down.step("Objectives", () -> net.exylia.lib.objectives.Objectives.release(pluginName));
        // Same reason, and it is the whole point of this module's cleanup: a
        // paste in flight is a chain of tasks on that plugin's own scheduler,
        // so cancelling the scheduler first would leave the stage that
        // completes the future unable to run — a caller waiting forever, which
        // is exactly the ExyliaCommons bug this module exists to fix.
        down.step("SchematicRuntime", () -> SchematicRuntime.release(pluginName));
        // Before the task module too, though for the opposite reason: the
        // timetable's own timer belongs to the library and survives, so what
        // has to stop is the shared tick walking a list whose handler is about
        // to be a dead classloader.
        down.step("Schedules", () -> Schedules.release(pluginName));
        down.step("Tasks", () -> Tasks.release(pluginName));
        down.step("Placeholders", () -> Placeholders.unregisterAll(pluginName));
        down.step("Actions", () -> Actions.release(pluginName));
        down.step("Commands", () -> Commands.release(pluginName));
        down.step("RuntimeCommands", () -> net.exylia.lib.command.RuntimeCommands.release(pluginName));
        down.step("Interactions", () -> net.exylia.lib.interaction.Interactions.release(pluginName));
        down.step("ExpressionFunctions", () -> net.exylia.lib.screen.ExpressionFunctions.release(pluginName));
        down.step("Prefixes", () -> Prefixes.release(pluginName));
        down.step("Reloads", () -> Reloads.release(pluginName));
        // Only the record, never the handlers: undoing a hold means calling
        // into a classloader that is being dismantled. A player left mid
        // activity by a plugin that is going away is free again, which is the
        // one state the rest of the server can still act on.
        down.step("Sessions", () -> Sessions.forgetPlugin(pluginName));
        down.step("Recovering", () -> net.exylia.lib.session.internal.Recovering.forgetPlugin(pluginName));
        down.step("DeathDrops", () -> net.exylia.lib.session.DeathDrops.forgetPlugin(pluginName));
        down.step("Combat", () -> net.exylia.lib.util.combat.Combat.forgetPlugin(pluginName));
        down.step("PvpZones", () -> net.exylia.lib.util.PvpZones.forgetPlugin(pluginName));

        // Everything a plugin still uses from its own onDisable, which has not
        // run yet. Scheduled on the library's scheduler, which is still up:
        // the dying plugin's own was just cancelled above.
        //
        // Unless this library is already down. The server disables plugins in
        // the reverse of the order it loaded them, so one that declares
        // ExyliaLib stops before it; one that does not, or that was loaded
        // before a library installed while the server ran, can stop after. A
        // stopped plugin has no next tick, so this would run here and now —
        // before the dying plugin's onDisable rather than after it, taking its
        // database away one line ahead of its last save. The whole-server
        // teardown in onDisable() has already released these modules anyway.
        if (isEnabled()) {
            Tasks.of(this).run(() -> releaseAfterDisable(event.getPlugin()));
        }
    }

    /**
     * Releases the modules a plugin is still entitled to use while it shuts
     * itself down.
     *
     * <p>Runs one tick after {@link PluginDisableEvent}, which is the first
     * moment the plugin's {@code onDisable} is guaranteed to have finished —
     * the event fires before it, not after. Released from the event itself,
     * these took the plugin's database out from under its last save: a
     * {@code saveAll} issued from {@code onDisable} arrived at a target whose
     * final owner had already let go, so it came back as "the database target
     * is closing because its last plugin was disabled" and the rows were lost.
     * Silently: the write failed on the way out, when nobody is watching the
     * console and the server is seconds from exiting.
     *
     * <p>On a full server stop this task never runs, because the scheduler
     * stops with the server. That is not a leak and not a second path: the
     * whole-server teardown in {@link #onDisable()} releases the same modules,
     * and it runs after every plugin's {@code onDisable} for the same reason
     * this one does. This method exists for the case the shutdown path cannot
     * cover — a single plugin disabled while the server keeps running.
     *
     * <p>Takes the {@code Plugin} object rather than its name, because a
     * reload tool disables and enables within one tick: by the time this runs,
     * a second load of the same plugin can already be up and holding state of
     * its own under the same name. Every module released here is asked to let
     * go of <em>this</em> load only.
     *
     * @param plugin the load that was disabled
     */
    private void releaseAfterDisable(org.bukkit.plugin.Plugin plugin) {
        Teardown down = new Teardown(getLogger(), plugin.getName());
        // Whoever still waits for an answer gets it as cancelled. Here rather than at disable, where what the callback
        // schedules is cancelled with the plugin's tasks: now it runs at once. First, while its database is open.
        down.step("DialogueRuntime", () -> net.exylia.lib.dialogue.internal.DialogueRuntime.release(plugin));
        down.step("HudTiming", () -> net.exylia.lib.hud.HudTiming.release(plugin));
        // Before the database module: a claim reads the plugin's pending table,
        // and a reward handed to a player whose plugin is going away must not be
        // marked as claimed by a repository that is about to close.
        down.step("Rewards", () -> Rewards.release(plugin));
        // Here rather than at disable: a message sent from onDisable still goes.
        down.step("Webhooks", () -> net.exylia.lib.discord.Webhooks.release(plugin));
        // Before the database module for the same reason, and for no other: a
        // snapshot this plugin took is already a row, so nothing has to be
        // written on the way out. Forgetting the repository is the whole job.
        down.step("Snapshots", () -> Snapshots.release(plugin));
        // Before the database module for the same reason: they hold the
        // plugin's repositories, and a join must not write through a closed one.
        down.step("NetworkCooldowns", () -> net.exylia.lib.util.NetworkCooldowns.release(plugin));
        down.step("Kits", () -> net.exylia.lib.kits.Kits.release(plugin));
        down.step("Notices", () -> net.exylia.lib.notice.Notices.release(plugin));
        down.step("Escrow", () -> net.exylia.lib.escrow.Escrow.release(plugin));
        down.step("ServerCommands", () -> net.exylia.lib.command.ServerCommands.release(plugin));
        // Writes the plugin's queued log entries while its database is still open.
        down.step("Logs", () -> net.exylia.lib.log.Logs.release(plugin));
        down.step("SettingsRuntime", () -> net.exylia.lib.settings.internal.SettingsRuntime.release(plugin));
        down.step("Modes", () -> net.exylia.lib.modes.Modes.release(plugin));
        down.step("Accounts", () -> net.exylia.lib.player.Accounts.release(plugin));
        // Writes the host's players' time through its database before it closes,
        // then hands hosting to the next plugin that opened it.
        down.step("Playtime", () -> net.exylia.lib.playtime.Playtime.release(plugin));
        // Writes the host's sampled rows through its database, then hands hosting on.
        down.step("Leaderboards", () -> net.exylia.lib.leaderboard.Leaderboards.release(plugin));
        // Writes the host's ledger counts through its database, then hands hosting on.
        down.step("Ledger", () -> net.exylia.lib.ledger.Ledger.release(plugin));
        // Here rather than in the event, so a plugin can still announce its
        // own shutdown from onDisable; before the datasources it shares a
        // client with.
        down.step("Channels", () -> Channels.release(plugin));
        down.step("Wipes", () -> {
            net.exylia.lib.database.wipe.Wipes.release(plugin);
        });
        down.step("Imports", () -> net.exylia.lib.imports.Imports.release(plugin));
        // Drops the plugin's repositories and datasource lease. A target closes
        // only after its last owning plugin releases it.
        down.step("Databases", () -> {
            Databases.release(plugin);
        });
        // After the database module: resolving a datasource reads the plugin's
        // database.yml through Configs, so forgetting its files first would
        // strand a repository asked for during the plugin's own teardown.
        down.step("Configs", () -> Configs.release(plugin));
        down.step("DefaultUpdates", () -> net.exylia.lib.config.internal.DefaultUpdates.release(plugin.getName()));
        down.step("Parties", () -> net.exylia.lib.party.Parties.release(plugin.getName()));
        // Only memory from here on: what is handed out per plugin, kept until now because an
        // onDisable may still use it.
        down.step("Queues", () -> net.exylia.lib.queue.Queues.release(plugin));
        down.step("Loggers", () -> net.exylia.lib.session.Loggers.release(plugin));
        down.step("Stays", () -> net.exylia.lib.session.Stays.release(plugin));
        down.step("Spectators", () -> net.exylia.lib.spectate.Spectators.release(plugin));
        down.step("Trackers", () -> net.exylia.lib.tracker.Trackers.release(plugin));
        down.step("Eliminations", () -> net.exylia.lib.elimination.Eliminations.release(plugin));
        down.step("ClickSpots", () -> net.exylia.lib.spot.ClickSpots.release(plugin));
        down.step("GuidePlaces", () -> net.exylia.lib.guide.GuidePlaces.release(plugin));
        down.step("BlockFills", () -> net.exylia.lib.block.fill.BlockFills.release(plugin));
        down.step("Indicators", () -> net.exylia.lib.display.Indicators.release(plugin));
        down.step("CrateScene", () -> net.exylia.lib.spatial.crate.CrateScene.release(plugin));
        down.step("MenuStyles", () -> net.exylia.lib.ui.MenuStyles.release(plugin));
        down.step("ScreenSet", () -> net.exylia.lib.screen.ScreenSet.release(plugin));
        down.step("Screens", () -> net.exylia.lib.screen.Screens.release(plugin));
        down.step("Huds", () -> net.exylia.lib.hud.Huds.release(plugin));
        // Players it kept out of somebody's view, given back on the library's scheduler.
        down.step("PlayerShade", () -> net.exylia.lib.camera.internal.PlayerShade.release(plugin, Tasks.of(this)));
        // The modules above may have asked for this load's scheduler again
        // after the disable event released it; a dead one must not stay.
        down.step("Tasks", () -> Tasks.release(plugin));
        // Last: everything above reports through it, so a line written while
        // the plugin lets go still names the plugin it belongs to.
        down.step("Debug", () -> Debug.release(plugin));
    }
}
