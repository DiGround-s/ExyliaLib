package net.exylia.lib.internal;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import net.exylia.lib.ExyliaLib;
import net.exylia.lib.action.Actions;
import net.exylia.lib.config.Configs;
import net.exylia.lib.config.internal.DefaultUpdates;
import net.exylia.lib.database.Databases;
import net.exylia.lib.database.PluginDatabase;
import net.exylia.lib.database.transfer.TableTransfer;
import net.exylia.lib.database.transfer.TransferOutcome;
import net.exylia.lib.database.transfer.TransferReport;
import net.exylia.lib.database.wipe.internal.WipeMenu;
import net.exylia.lib.database.wipe.internal.WipePanels;
import net.exylia.lib.database.wipe.internal.WipeRequest;
import net.exylia.lib.debug.Debug;
import net.exylia.lib.effect.Effects;
import net.exylia.lib.hologram.internal.HologramRuntime;
import net.exylia.lib.platform.Platform;
import net.exylia.lib.proxy.Proxy;
import net.exylia.lib.proxy.ProxyReply;
import net.exylia.lib.proxy.ProxyPlayer;
import net.exylia.lib.proxy.internal.ProxyRuntime;
import net.exylia.lib.redis.Redis;
import net.exylia.lib.region.Regions;
import net.exylia.lib.scoreboard.internal.BoardManager;
import net.exylia.lib.internal.ExyliaLibUpdater.UpdateOutcome;
import net.exylia.lib.internal.ExyliaLibUpdater.UpdateStatus;
import net.exylia.lib.task.Tasks;
import net.exylia.lib.text.Phrases;
import net.exylia.lib.text.Text;
import net.exylia.lib.ui.Menus;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import revxrsal.commands.annotation.Command;
import revxrsal.commands.annotation.CommandPlaceholder;
import revxrsal.commands.annotation.Default;
import revxrsal.commands.annotation.Optional;
import revxrsal.commands.annotation.Subcommand;
import revxrsal.commands.annotation.SuggestWith;
import revxrsal.commands.autocomplete.SuggestionProvider;
import revxrsal.commands.bukkit.actor.BukkitCommandActor;
import revxrsal.commands.bukkit.annotation.CommandPermission;
import revxrsal.commands.node.ExecutionContext;

import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

/**
 * The library's own command, {@code /exylialib}.
 *
 * <p>Registered through Lamp, the framework the whole ecosystem standardises
 * on, and confined to this package: nothing outside it names a Lamp type.
 *
 * <h2>What it reloads</h2>
 * {@code reload} refreshes the library's own runtime settings — the shared
 * palette ({@code colors.yml}), number and date formats
 * ({@code formats.yml}), economy detection ({@code economy.yml}) and the
 * question runtime ({@code input.yml}) — plus {@code config.yml} itself
 * (debug, small text, auto-update). It never touches a consumer plugin's own
 * configuration: a plugin reloads itself through its own command, exactly as
 * {@code docs/reload.md} describes.
 *
 * <h2>What {@code /exylialib} shows</h2>
 * A read-only diagnostic built from data the library already exposes
 * through public static entry points ({@link Effects}, {@link Menus},
 * {@link Actions}, {@link Regions}, {@link Databases}, {@link Redis},
 * {@link Configs}, {@link Proxy}) or that Bukkit itself exposes
 * ({@link org.bukkit.plugin.PluginManager#getPlugins()}), plus one ping to
 * the proxy bridge. It is what the bare {@code /exylialib} prints.
 *
 * <h2>Permission</h2>
 * Every subcommand — including the read-only ones — sits behind
 * {@code exylialib.admin}, except {@code wipe}, which is behind
 * {@code exylialib.admin.wipe}: it is the only one that destroys data, and a
 * server that hands the admin node to a moderator should be able to hand it
 * without that. The values shown (plugin names, module counts) are
 * not secrets, but a server's admin commands are conventionally gated by one
 * node, and splitting the four here would only make that node harder to
 * reason about for no real gain in usability.
 */
@Command("exylialib")
public final class ReloadCommand {

    /** How long a wipe confirmation stays typeable. */
    static final long CONFIRM_SECONDS = 60L;

    /** The table argument that means every table the plugin registered. */
    static final String ALL_TABLES = "*";

    /**
     * The word {@link #ALL_TABLES} is also accepted as.
     *
     * <p>Both are suggested and both work. {@code *} is what the panels print,
     * because it cannot be read as a table called "all"; {@code all} is what an
     * admin types when they are not looking at a panel, and refusing it would
     * only teach them that the command is fussy.
     */
    static final String ALL_TABLES_WORD = "all";

    private final Runnable paletteReload;
    private final Supplier<String> version;
    private final Supplier<Platform> platform;
    private final Supplier<LibrarySettings> settings;
    private final Supplier<List<Dependent>> dependents;

    /**
     * Where a dump is written and looked for.
     *
     * <p>One folder for the whole server rather than one per plugin: a
     * migration moves several plugins at once, and an owner should be able to
     * copy one directory rather than hunt through {@code plugins/} for it.
     */
    private final Supplier<Path> dumpFolder;

    /** How a transfer is started, injected so a test does not need a database. */
    private final TransferAccess transfers;

    /**
     * Wipes somebody has asked for and not yet confirmed, one per sender.
     *
     * <p>Expiring rather than cleared by hand: a confirmation nobody types is
     * the normal case — somebody reads what it would delete and thinks better
     * of it — and an entry that outlived that decision is a code still live
     * minutes later, when the same admin is running something else. Sixty
     * seconds is long enough to read the panel and short enough that the
     * command that follows is the one that was being thought about.
     */
    private final Cache<String, PendingWipe> pendingWipes = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofSeconds(CONFIRM_SECONDS))
            .maximumSize(64)
            .build();

    /**
     * How an update check is started, injected so a test does not need a
     * network. Returns a future because the check talks to GitHub and the
     * command runs on the main thread.
     */
    private final Supplier<CompletableFuture<UpdateOutcome>> updateCheck;

    public ReloadCommand(@NotNull ExyliaLib plugin) {
        this(plugin::reloadPalette, plugin::version, Platform::current,
                LibrarySettings::get, () -> dependentsOf(plugin),
                () -> plugin.getDataFolder().toPath().resolve("dumps"),
                TransferAccess.live(), () -> checkAsync(plugin));
    }

    /** Test seam: every data source is injected. */
    ReloadCommand(Runnable paletteReload, Supplier<String> version, Supplier<Platform> platform,
                  Supplier<LibrarySettings> settings, Supplier<List<Dependent>> dependents) {
        this(paletteReload, version, platform, settings, dependents,
                () -> Path.of("dumps"), TransferAccess.live());
    }

    /** Test seam: the transfer side too, so no database has to exist. */
    ReloadCommand(Runnable paletteReload, Supplier<String> version, Supplier<Platform> platform,
                  Supplier<LibrarySettings> settings, Supplier<List<Dependent>> dependents,
                  Supplier<Path> dumpFolder, TransferAccess transfers) {
        this(paletteReload, version, platform, settings, dependents, dumpFolder, transfers,
                () -> CompletableFuture.completedFuture(
                        new UpdateOutcome(UpdateStatus.UP_TO_DATE, version.get(), null)));
    }

    /** Test seam: the update side too, so no network has to exist. */
    ReloadCommand(Runnable paletteReload, Supplier<String> version, Supplier<Platform> platform,
                  Supplier<LibrarySettings> settings, Supplier<List<Dependent>> dependents,
                  Supplier<Path> dumpFolder, TransferAccess transfers,
                  Supplier<CompletableFuture<UpdateOutcome>> updateCheck) {
        this.paletteReload = paletteReload;
        this.version = version;
        this.platform = platform;
        this.settings = settings;
        this.dependents = dependents;
        this.dumpFolder = dumpFolder;
        this.transfers = transfers;
        this.updateCheck = updateCheck;
    }

    /**
     * Runs the check off the main thread and hands back its answer.
     *
     * <p>The check is an HTTP round trip and, when there is something to fetch,
     * a two-megabyte download. On the main thread that is the server frozen for
     * as long as GitHub takes.
     */
    private static CompletableFuture<UpdateOutcome> checkAsync(ExyliaLib plugin) {
        CompletableFuture<UpdateOutcome> answer = new CompletableFuture<>();
        Tasks.of(plugin).runAsync(() -> {
            try {
                answer.complete(ExyliaLibUpdater.stageNow(plugin));
            } catch (Throwable failure) {
                // Completed rather than rethrown: a sender who typed the
                // command is owed an answer, and an uncaught throwable on the
                // async thread would leave them watching nothing happen.
                answer.complete(new UpdateOutcome(
                        UpdateStatus.FAILED, plugin.version(), String.valueOf(failure.getMessage())));
            }
        });
        return answer;
    }

    /**
     * Reloads the library's own runtime settings.
     *
     * <p>One command refreshes {@code config.yml}, {@code colors.yml},
     * {@code formats.yml}, {@code economy.yml} and {@code input.yml} — the
     * whole of {@link ExyliaLib#reloadPalette()}. The palette's own listener
     * re-sends every scoreboard, hologram, effect and item; plugins are not
     * involved and never need reloading from here.
     *
     * @param sender who asked
     */
    @Subcommand("reload")
    @CommandPermission("exylialib.admin")
    public void reload(@NotNull CommandSender sender) {
        long started = System.currentTimeMillis();
        paletteReload.run();
        long took = System.currentTimeMillis() - started;

        Text.of(header()
                + "\n" + Phrases.tr("{letters_black}▎ {success}Reloaded {letters_black}» {letters}colours, formats, economy and input are live everywhere.")
                + "\n" + Phrases.tr("{letters_black}▎ {secondary}Took {letters_black}» {info}{0}ms", took)
        ).send(sender);
    }

    /**
     * Shows everything about the library on this server in one panel: what it
     * is, how it reaches the network, what its modules hold, its databases and
     * who depends on it.
     *
     * <p>It is the bare command: a list of subcommands told an admin less
     * than this does, and tab completion already lists them.
     *
     * <p>{@code info} and {@code stats} used to split this in two, and neither
     * said whether the proxy bridge worked — the one thing a cross-server
     * problem needs answered first. The bridge line is not the cached
     * {@link Proxy#isAvailable()} flag but a ping sent now and timed, so a
     * proxy that went away since the last tick reads as gone. The panel is
     * sent once that ping ends: at once when there is no Redis, at most five
     * seconds later when the proxy is silent.
     *
     * <p>The dependent list is the union of two signals — see
     * {@link #dependentsOf(Plugin)} for why neither is enough alone: a
     * {@code plugin.yml} {@code depend}/{@code softdepend} declaration, and
     * every plugin {@link Debug#registeredPlugins()} has seen call
     * {@code Debug.of(this)}.
     *
     * @param sender who asked
     */
    @CommandPlaceholder
    @CommandPermission("exylialib.admin")
    public void status(@NotNull CommandSender sender) {
        // Read here, on the main thread: the ping completes on the Redis
        // subscriber thread, where module counters are not safe to walk.
        String library = librarySection();
        String rest = modulesSection() + databaseSection() + dependentsSection();
        String serverId = ProxyRuntime.networkServerId().orElse(null);
        List<String> previous = ProxyRuntime.networkPreviousIds().orElse(List.of());
        long started = System.nanoTime();
        Proxy.request("ping", "").thenAccept(reply -> {
            long millis = (System.nanoTime() - started) / 1_000_000L;
            // Only a player has a server on the proxy to ask about; asked once
            // the ping is back, so a silent proxy costs one wait, not two.
            CompletableFuture<String> proxyName = reply.isOk() && sender instanceof Player player
                    ? Proxy.find(player.getUniqueId().toString())
                            .thenApply(found -> found.map(ProxyPlayer::server).orElse(null))
                            .completeOnTimeout(null, 2, TimeUnit.SECONDS)
                    : CompletableFuture.completedFuture(null);
            proxyName.thenAccept(name -> Text.of(library
                    + networkSection(reply, millis, serverId, previous, name, Proxy.players().size()) + rest)
                    .send(sender));
        });
    }

    private String librarySection() {
        LibrarySettings current = settings.get();
        StringBuilder text = new StringBuilder(header());
        text.append("\n").append(Phrases.tr("{letters_black}▎ {secondary}Platform {letters_black}» {info}{0}",
                platform.get()));
        text.append("\n").append(Phrases.tr("{letters_black}▎ {secondary}Auto-update {letters_black}» {0}",
                        onOff(current.autoUpdate())))
                .append(current.autoUpdate()
                        ? Phrases.tr(" {letters}(every {info}{0}{letters}min)", current.updateCheckMinutes())
                        : "");
        text.append("\n").append(Phrases.tr("{letters_black}▎ {secondary}Debug {letters_black}» {0}",
                onOff(current.debug())));
        text.append("\n").append(Phrases.tr("{letters_black}▎ {secondary}Small text {letters_black}» {0}",
                onOff(current.smallText())));
        return text.toString();
    }

    /**
     * The network block: Redis, this server's name on it, and what the proxy
     * answered to a ping just now.
     *
     * @param reply    the ping's answer
     * @param millis   how long it took
     * @param serverId this server's {@code server-id}, or {@code null} without Redis
     * @param players  names on the network as of the last refresh
     */
    static String networkSection(ProxyReply reply, long millis, @Nullable String serverId, int players) {
        return networkSection(reply, millis, serverId, List.of(), null, players);
    }

    /**
     * The network block, with the names this server had before and the name
     * the proxy knows the asking player's server by.
     *
     * @param previous  the {@code previous-ids}, empty for none
     * @param proxyName what the proxy calls this server, or {@code null} when
     *                  nobody could be asked
     */
    static String networkSection(ProxyReply reply, long millis, @Nullable String serverId,
                                 List<String> previous, @Nullable String proxyName, int players) {
        StringBuilder text = new StringBuilder("\n\n").append(Phrases.tr("{secondary}Network:"));
        text.append("\n").append(Phrases.tr("{letters_black}▎ {letters}Redis {letters_black}» {0}",
                Redis.isActive() ? Phrases.tr("{success}on {letters_black}({0})", Redis.stats()) : Phrases.tr("{muted}off")));
        if (serverId != null) {
            text.append("\n").append(Phrases.tr("{letters_black}▎ {letters}Server id {letters_black}» {info}{0}", serverId));
        }
        if (!previous.isEmpty()) {
            text.append("\n").append(Phrases.tr("{letters_black}▎ {letters}Previous ids {letters_black}» {info}{0}",
                    String.join(", ", previous)));
        }
        text.append("\n").append(Phrases.tr("{letters_black}▎ {letters}Proxy bridge {letters_black}» {0}", switch (reply.status()) {
            case OK -> Phrases.tr("{success}{0} {letters_black}({info}{1}ms{letters_black})", reply.detail(), millis);
            case NO_BRIDGE -> Phrases.tr("{muted}off {letters_black}— {letters}no plugin turns Redis on");
            case TIMEOUT -> Phrases.tr("{error}no answer {letters_black}— {letters}is ExyliaProxyUtils on the proxy, on the same Redis and key-prefix?");
            case UNKNOWN_MODULE -> Phrases.tr("{warning}answered, but too old to know ping {letters_black}— {letters}update ExyliaProxyUtils");
            default -> Phrases.tr("{error}{0}", reply.detail());
        }));
        if (reply.isOk() && proxyName != null && serverId != null) {
            text.append("\n").append(Phrases.tr("{letters_black}▎ {letters}Proxy name {letters_black}» {0}",
                    proxyName.equalsIgnoreCase(serverId)
                            ? Phrases.tr("{success}✔ {info}{0}", proxyName)
                            : Phrases.tr("{error}✘ {info}{0} {letters_black}(server-id is {1}, they must match)",
                                    proxyName, serverId)));
        }
        if (reply.isOk()) {
            text.append("\n").append(Phrases.tr("{letters_black}▎ {letters}Network players {letters_black}» {info}{0}", players));
        }
        return text.toString();
    }

    private static String modulesSection() {
        return "\n\n" + Phrases.tr("{secondary}Modules:")
                + "\n" + Phrases.tr("{letters_black}▎ {letters}Scoreboards {letters_black}» {info}{0}", BoardManager.activeCount())
                + "\n" + Phrases.tr("{letters_black}▎ {letters}Holograms {letters_black}» {0}",
                hologramsLine(HologramRuntime.isSupported(), HologramRuntime.count()))
                + "\n" + Phrases.tr("{letters_black}▎ {letters}Effects {letters_black}» {info}{0}", Effects.active())
                + "\n" + Phrases.tr("{letters_black}▎ {letters}Menus {letters_black}» {info}{0} {letters}plugins", Menus.registered())
                + "\n" + Phrases.tr("{letters_black}▎ {letters}Actions {letters_black}» {info}{0}", Actions.registered())
                + "\n" + Phrases.tr("{letters_black}▎ {letters}Regions {letters_black}» {info}{0} {letters}plugins", Regions.registered())
                + "\n" + Phrases.tr("{letters_black}▎ {letters}Configs loaded {letters_black}» {info}{0}", Configs.loaded().size());
    }

    private static String databaseSection() {
        StringBuilder text = new StringBuilder("\n\n").append(Phrases.tr("{secondary}Database:"));
        text.append("\n").append(Phrases.tr("{letters_black}▎ {letters}Engine {letters_black}» {info}{0} {letters_black}({1}{letters_black})",
                Databases.engine(), onOff(Databases.isReady())));
        // One line per plugin: an aggregate says "on" while a single plugin's
        // database is unreachable, which is how an outage stays invisible on a
        // server where the other nine are fine.
        for (String name : Databases.registeredPlugins()) {
            PluginDatabase view = Databases.find(name);
            if (view == null) {
                continue;
            }
            String state = view.status();
            text.append("\n{letters_black}▎ {letters}").append(name)
                    .append(" {letters_black}» ")
                    .append(state.endsWith("ready") ? "{info}" : "{warning}").append(state);
        }
        return text.toString();
    }

    private String dependentsSection() {
        List<Dependent> plugins = dependents.get();
        StringBuilder text = new StringBuilder("\n\n").append(Phrases.tr("{secondary}Depending plugins:"));
        if (plugins.isEmpty()) {
            text.append("\n").append(Phrases.tr("{letters_black}▎ {muted}none found on this server"));
        }
        for (Dependent dependent : plugins) {
            text.append("\n{letters_black}▎ {letters}").append(dependent.name())
                    .append(" {letters_black}» {info}v").append(dependent.version());
        }
        return text.toString();
    }

    // ---------------------------------------------------------------- update

    /**
     * Checks GitHub now and stages a newer release if there is one.
     *
     * <p>Runs regardless of {@code auto-update}: that setting governs the
     * checks nobody asked for, and this one was typed. The jar is verified
     * to be the release it claims and written to the update folder, which the
     * server applies while it discovers plugins — so the answer is always
     * "restart", never "done".
     *
     * @param sender who asked
     */
    @Subcommand("update")
    @CommandPermission("exylialib.admin")
    public void update(@NotNull CommandSender sender) {
        Text.of(header()
                + "\n" + Phrases.tr("{letters_black}▎ {secondary}Checking {letters_black}» {letters}asking GitHub for the newest release...")
        ).send(sender);

        updateCheck.get().thenAccept(outcome ->
                Text.of(updatePanel(outcome)).send(sender));
    }

    /**
     * Checks every Exylia plugin that names its repository and stages what is newer.
     *
     * <p>Runs whatever {@code plugin-updates.enabled} says: an admin asking is the decision.
     * The owners, skip list and majors setting still apply.
     *
     * @param sender who asked
     */
    @Subcommand("plugins")
    @CommandPermission("exylialib.admin")
    public void plugins(@NotNull CommandSender sender) {
        org.bukkit.plugin.Plugin library = org.bukkit.Bukkit.getPluginManager().getPlugin("ExyliaLib");
        if (library == null) return;
        Text.of(header()
                + "\n" + Phrases.tr("{letters_black}▎ {secondary}Checking {letters_black}» {letters}asking GitHub for each plugin's newest release...")
        ).send(sender);
        LibrarySettings current = settings.get();
        LibrarySettings.PluginUpdates updates = current == null ? new LibrarySettings.PluginUpdates() : current.pluginUpdates();
        Tasks.of(library).runAsync(() -> Text.of(pluginsPanel(PluginUpdater.stageAll(library, updates))).send(sender));
    }

    /**
     * The panel a finished plugin check prints: one line per plugin.
     *
     * @param outcomes what the check found
     * @return the text, palette tokens included
     */
    static String pluginsPanel(List<PluginUpdater.Outcome> outcomes) {
        StringBuilder text = new StringBuilder("{primary}&lEXYLIALIB&r ").append(Phrases.tr("{muted}plugin updates"));
        if (outcomes.isEmpty()) {
            return text.append("\n").append(Phrases.tr("{letters_black}▎ {muted}No installed plugin names a repository to update from."))
                    .toString();
        }
        boolean staged = false;
        for (PluginUpdater.Outcome outcome : outcomes) {
            String latest = outcome.latest() == null ? "?" : outcome.latest();
            text.append("\n").append(switch (outcome.status()) {
                case UP_TO_DATE -> Phrases.tr("{letters_black}▎ {letters}{0} {letters_black}» {success}up to date {muted}({1})",
                        outcome.plugin(), outcome.current());
                case AVAILABLE -> Phrases.tr("{letters_black}▎ {letters}{0} {letters_black}» {info}{1} {letters}→ {success}{2} {muted}(available)",
                        outcome.plugin(), outcome.current(), latest);
                case STAGED, ALREADY_STAGED -> Phrases.tr("{letters_black}▎ {letters}{0} {letters_black}» {info}{1} {letters}→ {success}{2} {muted}(ready)",
                        outcome.plugin(), outcome.current(), latest);
                case MAJOR_HELD -> Phrases.tr("{letters_black}▎ {letters}{0} {letters_black}» {warning}{1} {letters}is a new major version; install it by hand",
                        outcome.plugin(), latest);
                case NEEDS_LIBRARY -> Phrases.tr("{letters_black}▎ {letters}{0} {letters_black}» {warning}{1} {letters}waits for a newer ExyliaLib",
                        outcome.plugin(), latest);
                case SKIPPED -> Phrases.tr("{letters_black}▎ {letters}{0} {letters_black}» {muted}skipped: {1}",
                        outcome.plugin(), String.valueOf(outcome.detail()));
                case FAILED -> Phrases.tr("{letters_black}▎ {letters}{0} {letters_black}» {error}failed: {1}",
                        outcome.plugin(), String.valueOf(outcome.detail()));
            });
            staged |= outcome.status() == PluginUpdater.Status.STAGED || outcome.status() == PluginUpdater.Status.ALREADY_STAGED;
        }
        if (staged) text.append("\n\n").append(Phrases.tr("{warning}➥ Restart the server to apply them"));
        return text.toString();
    }

    /**
     * The panel a finished check prints.
     *
     * <p>A pure function of the outcome, so every branch is testable without a
     * network.
     *
     * @param outcome what the check found
     * @return the text, palette tokens included
     */
    static String updatePanel(UpdateOutcome outcome) {
        StringBuilder text = new StringBuilder("{primary}&lEXYLIALIB&r ").append(Phrases.tr("{muted}update"));
        switch (outcome.status()) {
            case UP_TO_DATE, DISABLED -> text
                    .append("\n").append(Phrases.tr("{letters_black}▎ {success}Up to date {letters_black}» {letters}running {info}{0}{letters}, which is the newest release.",
                            outcome.version()));
            case STAGED -> text
                    .append("\n").append(Phrases.tr("{letters_black}▎ {success}Staged {letters_black}» {info}{0} {letters}downloaded and verified.",
                            outcome.version()))
                    .append("\n\n").append(Phrases.tr("{warning}➥ Restart the server to apply it"))
                    .append("\n").append(Phrases.tr("{letters_black}▎ {muted}A reload cannot swap a library every plugin is bound to."));
            case ALREADY_STAGED -> text
                    .append("\n").append(Phrases.tr("{letters_black}▎ {secondary}Already staged {letters_black}» {info}{0} {letters}is waiting in the update folder.",
                            outcome.version()))
                    .append("\n\n").append(Phrases.tr("{warning}➥ Restart the server to apply it"));
            case FAILED -> text
                    .append("\n").append(Phrases.tr("{letters_black}▎ {error}Failed {letters_black}» {letters}{0}",
                            outcome.detail() == null ? Phrases.tr("the check did not finish") : outcome.detail()))
                    .append("\n").append(Phrases.tr("{letters_black}▎ {muted}Still running {letters}{0}{muted}. Nothing was changed.",
                            outcome.version()));
        }
        return text.toString();
    }

    // -------------------------------------------------------------- transfer

    /**
     * Writes one plugin's tables into a dump.
     *
     * <p>The tables found are named before the work starts, not only counted.
     * A plugin only appears in {@link Databases#find(String)} once it has asked
     * for its first repository, so one that registers a record type lazily
     * exports fewer tables than it owns — and the only way anybody notices is
     * by reading the names against what they expected.
     *
     * @param sender     who asked
     * @param pluginName the plugin whose tables to export
     */
    @Subcommand("export")
    @CommandPermission("exylialib.admin")
    public void export(@NotNull CommandSender sender,
                       @SuggestWith(KnownPlugins.class) @NotNull String pluginName) {
        List<String> tables = transfers.tablesOf(pluginName);
        if (tables == null || tables.isEmpty()) {
            Text.of(unknownPlugin(pluginName, transfers.plugins())).send(sender);
            return;
        }
        Path folder = dumpFolder.get();
        Text.of(header()
                + "\n" + Phrases.tr("{letters_black}▎ {secondary}Exporting {letters_black}» {info}{0} {letters}({1} tables)",
                        pluginName, tables.size())
                + "\n" + Phrases.tr("{letters_black}▎ {secondary}Tables {letters_black}» {letters}{0}",
                        String.join("{letters_black}, {letters}", tables))
                + "\n" + Phrases.tr("{letters_black}▎ {muted}A table a plugin registers lazily is not listed here and will not be exported.")
        ).send(sender);

        transfers.export(pluginName, folder).thenAccept(report ->
                Text.of(reportPanel(Phrases.tr("Export"), pluginName, report)).send(sender));
    }

    /**
     * Reads a dump into one plugin's tables.
     *
     * <p>The file argument is a name inside the dump folder rather than a whole
     * path: an admin typing a path into chat is one slash away from reading
     * something the server should not, and the folder is where {@code export}
     * put it anyway.
     *
     * @param sender     who asked
     * @param pluginName the plugin whose tables to write
     * @param fileName   the dump's file name, inside the dump folder
     * @param force      whether to write into tables that already hold rows
     */
    @Subcommand("import")
    @CommandPermission("exylialib.admin")
    public void importDump(@NotNull CommandSender sender,
                           @SuggestWith(KnownPlugins.class) @NotNull String pluginName,
                           @NotNull String fileName,
                           @Optional @Default("false") boolean force) {
        List<String> tables = transfers.tablesOf(pluginName);
        if (tables == null || tables.isEmpty()) {
            Text.of(unknownPlugin(pluginName, transfers.plugins())).send(sender);
            return;
        }
        Path file = dumpFolder.get().resolve(safeName(fileName));
        Text.of(header()
                + "\n" + Phrases.tr("{letters_black}▎ {secondary}Importing {letters_black}» {info}{0}", pluginName)
                + "\n" + Phrases.tr("{letters_black}▎ {secondary}File {letters_black}» {letters}{0}", file.getFileName())
                + "\n" + Phrases.tr("{letters_black}▎ {secondary}Mode {letters_black}» {0}",
                        force ? Phrases.tr("{warning}force {letters}(merge)") : Phrases.tr("{letters}safe"))
        ).send(sender);

        transfers.importFrom(pluginName, file, force).thenAccept(report ->
                Text.of(importPanel(pluginName, fileName, report)).send(sender));
    }

    /**
     * Empties a plugin's tables, in two steps, after a dump is written.
     *
     * <p>Two steps because there is no undo. The first run deletes nothing: it
     * names what would go and hands back a code. The second run is the same
     * command with that code on the end, and only that sender's code, only
     * within {@value #CONFIRM_SECONDS} seconds, and only for the same plugin
     * and table, will do anything. A confirmation that is merely "run it
     * again" is confirmed by an arrow-up and an enter, which is how the
     * accident this is guarding against actually happens.
     *
     * <p>An export runs first, always, and a wipe whose export failed does not
     * happen. That is the difference between a mistake somebody recovers from
     * in one command and a mistake that ends the conversation.
     *
     * @param sender     who asked
     * @param pluginName the plugin whose tables to empty
     * @param table      one table's name, or {@code *} for every registered one
     * @param code       the code from the first run, on the second run
     */
    @Subcommand("wipe")
    @CommandPermission("exylialib.admin.wipe")
    public void wipe(@NotNull CommandSender sender,
                     @SuggestWith(WipePlugins.class) @NotNull String pluginName,
                     @SuggestWith(WipeTargets.class) @NotNull String table,
                     @Optional String code) {
        WipeRequest request;
        try {
            request = WipeRequest.parse(pluginName, table);
        } catch (IllegalArgumentException unknown) {
            Text.of(Phrases.tr("{primary}&lWIPE&r {muted}{0}", pluginName) + "\n{letters_black}▎ {error}"
                    + unknown.getMessage()).send(sender);
            return;
        }
        if (request != null) {
            confirmed(sender, request, "/exylialib wipe " + pluginName + " " + table, code);
            return;
        }
        List<String> tables = transfers.tablesOf(pluginName);
        if (tables == null || tables.isEmpty()) {
            Text.of(unknownPlugin(pluginName, transfers.plugins())).send(sender);
            return;
        }
        boolean everything = ALL_TABLES.equals(table) || ALL_TABLES_WORD.equalsIgnoreCase(table);
        if (!everything && tables.stream().noneMatch(known -> known.equalsIgnoreCase(table))) {
            Text.of(unknownTable(pluginName, table, tables)).send(sender);
            return;
        }
        String target = everything ? null : table;

        String who = String.valueOf(sender.getName());
        if (code == null) {
            String issued = newCode();
            pendingWipes.put(who, new PendingWipe(pluginName, target, issued));
            Text.of(wipePreview(pluginName, target, everything ? tables : List.of(table),
                    issued, dumpFolder.get())).send(sender);
            return;
        }

        PendingWipe pending = pendingWipes.getIfPresent(who);
        if (pending == null || !pending.matches(pluginName, target, code)) {
            Text.of(badConfirmation(pluginName, table)).send(sender);
            return;
        }
        // Taken before the work starts, not after: a code that survives its own
        // wipe is a second wipe one arrow-up away.
        pendingWipes.invalidate(who);

        Text.of(header()
                + "\n" + (everything
                        ? Phrases.tr("{letters_black}▎ {secondary}Wiping {letters_black}» {info}{0} {letters}({1} tables)",
                                pluginName, tables.size())
                        : Phrases.tr("{letters_black}▎ {secondary}Wiping {letters_black}» {info}{0} {letters}({1})",
                                pluginName, table))
                + "\n" + Phrases.tr("{letters_black}▎ {secondary}Backup {letters_black}» {letters}writing a dump first, into {0}",
                        dumpFolder.get().getFileName())
        ).send(sender);

        transfers.export(pluginName, dumpFolder.get()).thenCompose(backup -> {
            if (backup.outcome() == TransferOutcome.FAILED) {
                Text.of(wipeAborted(pluginName, backup)).send(sender);
                return CompletableFuture.completedFuture(null);
            }
            return transfers.wipe(pluginName, target).thenAccept(report ->
                    Text.of(wipePanel(pluginName, target, backup, report)).send(sender));
        });
    }

    /**
     * Opens the wipe screens, or tells the console how to wipe without them.
     *
     * @param sender who asked
     * @since 1.439.0
     */
    @Subcommand("wipe")
    @CommandPermission("exylialib.admin.wipe")
    public void wipeMenu(@NotNull CommandSender sender) {
        if (sender instanceof Player player) {
            WipeMenu.open(player);
            return;
        }
        Text.of(wipeHelp()).send(sender);
    }

    /**
     * Lists every table the wipes know, plugin by plugin, with its kind and
     * rows. Reads only: it finds the tables exactly as a wipe would.
     *
     * @param sender who asked
     * @since 1.549.0
     */
    @Subcommand("wipe tables")
    @CommandPermission("exylialib.admin.wipe")
    public void wipeTables(@NotNull CommandSender sender) {
        WipeRequest every = Objects.requireNonNull(WipeRequest.parse(ALL_TABLES_WORD, ALL_TABLES_WORD));
        transfers.plan(every).thenAccept(planned -> Text.of(WipePanels.tables(planned)).send(sender));
    }

    /** What the console reads instead of the screens. */
    static String wipeHelp() {
        return Phrases.tr("{primary}&lWIPE&r {muted}{0}", "/exylialib wipe")
                + "\n" + Phrases.tr("{letters_black}▎ {secondary}Presets {letters_black}» {letters}@season, @players")
                + "\n" + Phrases.tr("{letters_black}▎ {secondary}Kinds {letters_black}» {letters}@progress, @world, @account, @history, @cache, @setup, @unspecified")
                + "\n{letters_black}▎ {muted}/exylialib wipe <plugin|all> <table|@kind|@preset|all> [code]"
                + "\n{letters_black}▎ {muted}/exylialib resetplayer <player> [plugin|all] [@kind ...] [code]"
                + "\n" + Phrases.tr("{letters_black}▎ {letters}Every run shows what goes and a code; run it again with the code to confirm.");
    }

    /**
     * Deletes one player's rows in every plugin, in two steps, after a dump.
     *
     * <p>Only tables that declare an {@code @Owner} column are touched, and
     * only the kinds a player reset allows. The player is kicked and locked out
     * of the network while it runs; a player online on another server is
     * refused.
     *
     * @param sender who asked
     * @param player the player's name or id
     * @param plugin one plugin, or {@code all}
     * @param rest   {@code @kind} words and, on the second run, the code
     * @since 1.439.0
     */
    @Subcommand("resetplayer")
    @CommandPermission("exylialib.admin.wipe")
    public void resetPlayer(@NotNull CommandSender sender,
                            @NotNull String player,
                            @Optional @SuggestWith(WipePlugins.class) String plugin,
                            @Optional @SuggestWith(WipeTargets.class) String rest) {
        ResetArguments arguments = ResetArguments.of(plugin, rest);
        transfers.resolve(player).thenAccept(found -> {
            if (found.isEmpty()) {
                Text.of(Phrases.tr("{primary}&lRESET&r {muted}{0}", player) + "\n"
                        + Phrases.tr("{letters_black}▎ {error}Nobody by that name has played here.")).send(sender);
                return;
            }
            WipeRequest request;
            try {
                request = WipeRequest.player(found.get().id(), found.get().name(), arguments.plugin(),
                        arguments.kinds());
            } catch (IllegalArgumentException refused) {
                Text.of(Phrases.tr("{primary}&lRESET&r {muted}{0}", player) + "\n{letters_black}▎ {error}"
                        + refused.getMessage()).send(sender);
                return;
            }
            StringBuilder line = new StringBuilder("/exylialib resetplayer ").append(found.get().name())
                    .append(' ').append(arguments.plugin() == null ? "all" : arguments.plugin());
            arguments.kinds().forEach(kind -> line.append(' ').append(kind));
            confirmed(sender, request, line.toString(), arguments.code());
        });
    }

    /**
     * What follows the player of {@code resetplayer}: a plugin, kinds, a code,
     * each optional.
     *
     * @param plugin the plugin, or {@code null} for every plugin
     * @param kinds  the {@code @kind} words
     * @param code   the confirmation, or {@code null} on the first run
     */
    record ResetArguments(@Nullable String plugin, List<String> kinds, @Nullable String code) {

        static ResetArguments of(@Nullable String plugin, @Nullable String rest) {
            List<String> words = new java.util.ArrayList<>();
            if (plugin != null && !plugin.isBlank()) words.add(plugin.trim());
            if (rest != null && !rest.isBlank()) words.addAll(List.of(rest.trim().split("\\s+")));
            String chosen = null;
            String code = null;
            List<String> kinds = new java.util.ArrayList<>();
            for (int i = 0; i < words.size(); i++) {
                String word = words.get(i);
                if (word.startsWith("@")) kinds.add(word.toLowerCase(java.util.Locale.ROOT));
                else if (word.matches("\\d{6}")) code = word;
                else if (i == 0 && !WipeRequest.everyPlugin(word)) chosen = word;
            }
            return new ResetArguments(chosen, List.copyOf(kinds), code);
        }
    }

    /**
     * The two-step flow of a planned wipe: the first run counts and shows a
     * code, the second, with that code, runs it.
     */
    private void confirmed(CommandSender sender, WipeRequest request, String line, @Nullable String code) {
        String who = String.valueOf(sender.getName());
        String key = request.describe();
        if (code == null) {
            String issued = newCode();
            pendingWipes.put(who, new PendingWipe(key, null, issued));
            transfers.plan(request).thenAccept(planned ->
                    Text.of(WipePanels.preview(planned, line + " " + issued, CONFIRM_SECONDS)).send(sender));
            return;
        }
        PendingWipe pending = pendingWipes.getIfPresent(who);
        if (pending == null || !pending.matches(key, null, code)) {
            Text.of(Phrases.tr("{primary}&lWIPE&r {muted}{0}", line)
                    + "\n" + Phrases.tr("{letters_black}▎ {error}That confirmation is not valid.")
                    + "\n" + Phrases.tr("{letters_black}▎ {muted}Nothing was deleted.")
                    + "\n\n" + Phrases.tr("{warning}➥ Start again:")
                    + "\n{letters_black}▎ {muted}" + line).send(sender);
            return;
        }
        pendingWipes.invalidate(who);
        Text.of(Phrases.tr("{secondary}➥ {letters}Backing up, then deleting. This can take a while.")).send(sender);
        transfers.run(request, sender, dumpFolder.get(),
                outcome -> Text.of(WipePanels.result(request, outcome)).send(sender));
    }

    /** The plugins a wipe can name, and {@code all}. */
    public static final class WipePlugins implements SuggestionProvider<BukkitCommandActor> {

        @Override
        public java.util.Collection<String> getSuggestions(
                @NotNull ExecutionContext<BukkitCommandActor> context) {
            List<String> names = new java.util.ArrayList<>(Databases.registeredPlugins());
            names.add(ALL_TABLES_WORD);
            return names;
        }
    }

    /** A code short enough to type and long enough not to be guessed at. */
    private static String newCode() {
        return Integer.toString(ThreadLocalRandom.current().nextInt(100000, 1000000));
    }

    /** One wipe waiting for its code, and what that code was issued for. */
    record PendingWipe(@NotNull String plugin, @Nullable String table, @NotNull String code) {

        /**
         * Whether a second command is the one this was issued for.
         *
         * <p>The plugin and the table are checked as well as the code, so a
         * code issued for one table cannot confirm a wipe of another: an admin
         * who edits the plugin name in the line they are about to re-send has
         * changed what the command does, and the code they are carrying over
         * was never shown for it.
         */
        boolean matches(String plugin, @Nullable String table, String code) {
            return this.plugin.equalsIgnoreCase(plugin)
                    && java.util.Objects.equals(this.table, table)
                    && this.code.equalsIgnoreCase(code);
        }
    }

    /**
     * What the first run prints: what would go, and the line that would do it.
     *
     * <p>Pure, so the wording of the one panel nobody should misread is
     * testable without a database or a server.
     */
    static String wipePreview(String pluginName, @Nullable String table, List<String> tables,
                              String code, Path dumpFolder) {
        return Phrases.tr("{primary}&lWIPE&r {muted}{0}", pluginName)
                + "\n" + Phrases.tr("{letters_black}▎ {error}This deletes rows. There is no undo.")
                + "\n" + Phrases.tr("{letters_black}▎ {secondary}Target {letters_black}» {letters}{0}",
                        table == null ? Phrases.tr("every registered table ({0})", tables.size()) : table)
                + "\n" + Phrases.tr("{letters_black}▎ {secondary}Tables {letters_black}» {letters}{0}",
                        String.join("{letters_black}, {letters}", tables))
                + "\n" + Phrases.tr("{letters_black}▎ {secondary}Backup {letters_black}» {letters}a dump is written into {0} first, and the wipe is cancelled if it fails",
                        dumpFolder.getFileName())
                + "\n\n" + Phrases.tr("{warning}➥ Confirm within {0}s:", CONFIRM_SECONDS)
                + "\n{letters_black}▎ {muted}/exylialib wipe " + pluginName + " "
                + (table == null ? ALL_TABLES : table) + " " + code;
    }

    /** The refusal when a code is wrong, missing or too late. */
    static String badConfirmation(String pluginName, String table) {
        return Phrases.tr("{primary}&lWIPE&r {muted}{0}", pluginName)
                + "\n" + Phrases.tr("{letters_black}▎ {error}That confirmation is not valid.")
                + "\n" + Phrases.tr("{letters_black}▎ {letters}A code is issued for one sender, one plugin and one table, and expires after {0} seconds.",
                        CONFIRM_SECONDS)
                + "\n" + Phrases.tr("{letters_black}▎ {muted}Nothing was deleted.")
                + "\n\n" + Phrases.tr("{warning}➥ Start again:")
                + "\n{letters_black}▎ {muted}/exylialib wipe " + pluginName + " " + table;
    }

    /** The refusal when a plugin has no table by that name. */
    static String unknownTable(String pluginName, String table, List<String> known) {
        return Phrases.tr("{primary}&lWIPE&r {muted}{0}", pluginName)
                + "\n" + Phrases.tr("{letters_black}▎ {error}{0} has no table named {1}.", pluginName, table)
                + "\n" + Phrases.tr("{letters_black}▎ {secondary}Tables {letters_black}» {letters}{0}",
                        String.join("{letters_black}, {letters}", known))
                + "\n" + Phrases.tr("{letters_black}▎ {muted}Use {0} (or {1}) to wipe every one of them.",
                        ALL_TABLES, ALL_TABLES_WORD);
    }

    /** What a wipe prints when the dump that would have saved it failed. */
    static String wipeAborted(String pluginName, TransferReport backup) {
        StringBuilder text = new StringBuilder(Phrases.tr("{primary}&lWIPE&r {muted}{0}", pluginName))
                .append("\n").append(Phrases.tr("{letters_black}▎ {error}Cancelled {letters_black}» {letters}the backup export failed, so nothing was deleted."));
        for (String problem : backup.problems()) {
            text.append("\n{letters_black}▎ {warning}").append(problem);
        }
        return text.toString();
    }

    /** What a finished wipe prints: the dump it took first, then the rows it removed. */
    static String wipePanel(String pluginName, @Nullable String table, TransferReport backup,
                            TransferReport report) {
        StringBuilder text = new StringBuilder(reportPanel(Phrases.tr("Wipe"), pluginName, report));
        if (backup.file() != null) {
            text.append("\n").append(Phrases.tr("{letters_black}▎ {secondary}Backup {letters_black}» {letters}{0} {muted}({1} rows)",
                    backup.file().getFileName(), backup.rows()));
        }
        if (report.outcome() != TransferOutcome.FAILED) {
            text.append("\n\n").append(Phrases.tr("{warning}➥ Restart the server to apply it."))
                    .append("\n").append(table == null
                            ? Phrases.tr("{letters_black}▎ {letters}{0} still holds these rows in memory; until the restart, writes to its tables are ignored so they cannot come back. Wipe other tables first if you need to.",
                                    pluginName)
                            : Phrases.tr("{letters_black}▎ {letters}{0} still holds these rows in memory; until the restart, writes to {1} are ignored so they cannot come back. Wipe other tables first if you need to.",
                                    pluginName, table))
                    .append("\n\n").append(Phrases.tr("{warning}➥ Restore it with:"))
                    .append("\n{letters_black}▎ {muted}/exylialib import ").append(pluginName)
                    .append(' ').append(backup.file() == null ? "<dump>" : backup.file().getFileName())
                    .append(" true");
        }
        return text.toString();
    }

    /**
     * The tables an argument can name: the ones the plugin already typed
     * registers, plus {@code *}.
     *
     * <p>Reads the plugin argument out of the raw input rather than out of
     * {@code context.getResolvedArgumentOrNull}: while this argument is being
     * completed the one before it is <em>not</em> in the context. Lamp tests
     * the whole line to build the suggestion context, the test fails on this
     * very argument being absent, and a failed test calls
     * {@code clearResolvedArguments()} — so the plugin name that was already
     * typed and parsed is thrown away before any suggestion provider sees it.
     * The typed line still has it.
     *
     * <p>A plugin that has not been typed yet suggests only {@code *}, which
     * is the one answer that is right whatever comes before it.
     */
    public static final class WipeTargets implements SuggestionProvider<BukkitCommandActor> {

        @Override
        public java.util.Collection<String> getSuggestions(
                @NotNull ExecutionContext<BukkitCommandActor> context) {
            String plugin = typedPlugin(context.input().source());
            PluginDatabase database = plugin == null ? null : Databases.find(plugin);
            if (database == null) {
                List<String> names = new java.util.ArrayList<>(List.of(ALL_TABLES, ALL_TABLES_WORD));
                names.addAll(WipeRequest.words());
                return names;
            }
            List<String> names = new java.util.ArrayList<>(database.tables().keySet());
            names.add(ALL_TABLES);
            names.add(ALL_TABLES_WORD);
            names.addAll(WipeRequest.words());
            return names;
        }
    }

    /**
     * The plugin name out of a half-typed {@code wipe} line.
     *
     * <p>The word after {@code wipe}, whatever the line is prefixed with: a
     * slash, a namespace, or nothing, depending on the platform that handed
     * the completion over.
     *
     * @param input the line as typed, without the trailing cursor
     * @return the plugin name, or {@code null} when it has not been typed yet
     */
    static @Nullable String typedPlugin(@Nullable String input) {
        if (input == null) {
            return null;
        }
        String[] words = input.trim().split("\\s+");
        for (int i = 0; i < words.length - 1; i++) {
            if (words[i].equalsIgnoreCase("wipe")) {
                return words[i + 1];
            }
        }
        return null;
    }

    /**
     * The panel a finished transfer prints.
     *
     * <p>A pure function of the report so both branches — and every problem
     * line — are testable without a database, a file or a server.
     *
     * @param what       {@code "Export"} or {@code "Import"}
     * @param pluginName whose tables these were
     * @param report     what happened
     * @return the text, palette tokens included
     */
    static String reportPanel(String what, String pluginName, TransferReport report) {
        StringBuilder text = new StringBuilder("{primary}&l" + what.toUpperCase(java.util.Locale.ROOT)
                + "&r {muted}" + pluginName);
        text.append("\n").append(Phrases.tr("{letters_black}▎ {secondary}Result {letters_black}» {0}",
                outcome(report.outcome())));
        text.append("\n").append(Phrases.tr("{letters_black}▎ {secondary}Rows {letters_black}» {info}{0}",
                report.rows()));
        text.append("\n").append(Phrases.tr("{letters_black}▎ {secondary}Took {letters_black}» {info}{0}ms",
                report.took().toMillis()));
        if (report.file() != null) {
            text.append("\n").append(Phrases.tr("{letters_black}▎ {secondary}File {letters_black}» {letters}{0}",
                    report.file().getFileName()));
        }
        for (TableTransfer table : report.tables()) {
            text.append("\n{letters_black}▎ {letters}").append(table.table())
                    .append(" {letters_black}» ")
                    .append(table.skipped() ? Phrases.tr("{muted}skipped")
                            : table.drifted() ? Phrases.tr("{warning}{0} {letters}(layout drifted)", table.rows())
                              : "{info}" + table.rows());
        }
        if (!report.problems().isEmpty()) {
            text.append("\n\n").append(Phrases.tr("{secondary}Problems:"));
            for (String problem : report.problems()) {
                text.append("\n{letters_black}▎ {warning}").append(problem);
            }
        }
        return text.toString();
    }

    /**
     * The import panel, which adds the one thing an export never needs to say.
     *
     * <p>A refusal has to hand back the exact command that would go through,
     * and it has to say plainly that force merges. Somebody who reads "force"
     * as "replace" and runs it has silently mixed two servers into one table,
     * and nothing anywhere reports that.
     */
    static String importPanel(String pluginName, String fileName, TransferReport report) {
        String panel = reportPanel(Phrases.tr("Import"), pluginName, report);
        boolean refused = report.outcome() == TransferOutcome.FAILED
                && report.problems().stream().anyMatch(line -> line.startsWith("Refused:"));
        if (!refused) {
            return panel;
        }
        return panel
                + "\n\n" + Phrases.tr("{warning}➥ Re-run with force to write anyway:")
                + "\n{letters_black}▎ {muted}/exylialib import " + pluginName + " " + fileName
                + " true"
                + "\n" + Phrases.tr("{letters_black}▎ {error}force MERGES, it does not replace{letters}: rows whose key is in the dump are overwritten, rows that are not in the dump stay exactly where they are.");
    }

    /** The refusal when a name matches no plugin that stores anything. */
    static String unknownPlugin(String pluginName, List<String> known) {
        return "{primary}&lEXYLIALIB&r " + Phrases.tr("{muted}transfer")
                + "\n" + Phrases.tr("{letters_black}▎ {error}{0} has no registered tables.", pluginName)
                + "\n" + Phrases.tr("{letters_black}▎ {letters}A plugin appears here once it has asked for its first repository.")
                + "\n" + Phrases.tr("{letters_black}▎ {secondary}Available {letters_black}» {0}",
                        known.isEmpty() ? Phrases.tr("{muted}none") : "{letters}" + String.join("{letters_black}, {letters}", known));
    }

    private static String outcome(TransferOutcome outcome) {
        return switch (outcome) {
            case SUCCESS -> Phrases.tr("{success}success");
            case PARTIAL -> Phrases.tr("{warning}partial");
            case FAILED -> Phrases.tr("{error}failed");
        };
    }

    /**
     * A file name with no way out of the dump folder.
     *
     * <p>{@code Path.resolve} on {@code ../../server.properties} leaves the
     * folder, and this argument arrives from a chat box. Taking only the last
     * element of whatever was typed is what keeps the resolve inside.
     */
    static String safeName(String typed) {
        Path name = Path.of(typed).getFileName();
        return name == null ? typed : name.toString();
    }

    /**
     * The plugins an argument can name: the ones that actually store something.
     *
     * <p>Public and with a no-argument constructor because Lamp builds it
     * itself from {@code @SuggestWith}. It reads the same registry the command
     * does, so a name that is suggested is a name that resolves.
     */
    /** Suggests {@code all}, the plugins with pending changes, and each change's number. */
    public static final class UpdateTargets implements SuggestionProvider<BukkitCommandActor> {

        @Override
        public java.util.Collection<String> getSuggestions(
                @NotNull ExecutionContext<BukkitCommandActor> context) {
            List<DefaultUpdates.Pending> pending = DefaultUpdates.pending();
            List<String> targets = new java.util.ArrayList<>();
            targets.add(ALL_TABLES_WORD);
            pending.stream().map(DefaultUpdates.Pending::plugin).distinct().forEach(targets::add);
            pending.forEach(entry -> targets.add(String.valueOf(entry.id())));
            return targets;
        }
    }

    public static final class KnownPlugins implements SuggestionProvider<BukkitCommandActor> {

        @Override
        public java.util.Collection<String> getSuggestions(
                @NotNull ExecutionContext<BukkitCommandActor> context) {
            return Databases.registeredPlugins();
        }
    }

    /**
     * Shared header: bold name, muted version, for every subcommand's output.
     *
     * <p>The bold code is closed with {@code &r} right after the name. Legacy
     * codes are not scoped to the word they were written next to — an unclosed
     * {@code &l} stays open for the rest of the string, which is everything
     * else this text builds. Without the reset, the whole panel renders bold.
     */
    /**
     * Opens the rewards players are still owed, across every plugin.
     *
     * <p>A player gets the menu, straight on one player's batches when a name
     * is given; the console gets a summary of who is owed what.
     *
     * @param sender who asked
     * @param player whose rewards, or {@code null} for everybody
     */
    @Subcommand("pendingrewards")
    @CommandPermission(PendingRewardsMenu.PERMISSION)
    public void pendingRewards(@NotNull CommandSender sender,
                               @Optional @SuggestWith(OnlinePlayers.class) @Nullable String player) {
        if (!(sender instanceof org.bukkit.entity.Player viewer)) {
            PendingRewardsMenu.panel(sender, header());
            return;
        }
        if (player == null) {
            PendingRewardsMenu.open(viewer);
            return;
        }
        org.bukkit.OfflinePlayer target = known(player);
        if (target == null) {
            Text.of(header() + "\n" + Phrases.tr("{letters_black}▎ {error}Nobody called {0} has played here.", player))
                    .send(sender);
            return;
        }
        PendingRewardsMenu.open(viewer, target.getUniqueId(),
                target.getName() != null ? target.getName() : player);
    }

    /**
     * Opens the staff audit log every plugin records into.
     *
     * <p>A player gets the menu; the console gets the newest lines. {@code *}
     * reads everybody's entries, and {@code *} or {@code all} for the plugin
     * or the action means no filter.
     *
     * @param sender who asked
     * @param player whose entries, or {@code *}
     * @param plugin only this plugin's, or {@code null}
     * @param action only this action, or {@code null}
     */
    @Subcommand("logs")
    @CommandPermission(net.exylia.lib.log.internal.LogsMenu.PERMISSION)
    public void logs(@NotNull CommandSender sender,
                     @SuggestWith(LogPlayers.class) @NotNull String player,
                     @Optional @SuggestWith(LogPlugins.class) @Nullable String plugin,
                     @Optional @SuggestWith(LogActions.class) @Nullable String action) {
        String onlyPlugin = anyIsNull(plugin);
        String onlyAction = anyIsNull(action);
        if (player.equals(net.exylia.lib.log.internal.LogsMenu.EVERYBODY)) {
            showLogs(sender, new net.exylia.lib.log.internal.LogsMenu.Filter(null,
                    net.exylia.lib.text.LibraryMessages.get().logs().everybody(), onlyPlugin, onlyAction));
            return;
        }
        net.exylia.lib.player.ExyliaPlayers.then(sender, player, found -> showLogs(sender,
                new net.exylia.lib.log.internal.LogsMenu.Filter(found.id(), found.name(), onlyPlugin, onlyAction)));
    }

    private static @Nullable String anyIsNull(@Nullable String filter) {
        return filter == null || filter.equals("*") || filter.equalsIgnoreCase("all") ? null : filter;
    }

    private void showLogs(CommandSender sender, net.exylia.lib.log.internal.LogsMenu.Filter filter) {
        if (sender instanceof org.bukkit.entity.Player viewer) {
            net.exylia.lib.log.internal.LogsMenu.open(viewer, filter);
            return;
        }
        net.exylia.lib.log.internal.LogsMenu.print(sender, header(), filter);
    }

    /** Suggests {@code *}, the players online and every name the network knows. */
    public static final class LogPlayers implements SuggestionProvider<BukkitCommandActor> {

        @Override
        public java.util.Collection<String> getSuggestions(
                @NotNull ExecutionContext<BukkitCommandActor> context) {
            java.util.Set<String> names = new java.util.LinkedHashSet<>();
            names.add(net.exylia.lib.log.internal.LogsMenu.EVERYBODY);
            Bukkit.getOnlinePlayers().forEach(online -> names.add(online.getName()));
            names.addAll(net.exylia.lib.player.ExyliaPlayers.names());
            return names;
        }
    }

    /** Suggests the plugins keeping a log. */
    public static final class LogPlugins implements SuggestionProvider<BukkitCommandActor> {

        @Override
        public java.util.Collection<String> getSuggestions(
                @NotNull ExecutionContext<BukkitCommandActor> context) {
            List<String> plugins = new java.util.ArrayList<>(net.exylia.lib.log.Logs.plugins());
            plugins.add(0, "*");
            return plugins;
        }
    }

    /** Suggests the actions of the plugin typed before, or of every plugin. */
    public static final class LogActions implements SuggestionProvider<BukkitCommandActor> {

        @Override
        public java.util.Collection<String> getSuggestions(
                @NotNull ExecutionContext<BukkitCommandActor> context) {
            return net.exylia.lib.log.Logs.actions(anyIsNull(typedLogsPlugin(context.input().source())));
        }
    }

    /** The plugin out of a half-typed {@code logs <player> <plugin>} line, or {@code null}. */
    static @Nullable String typedLogsPlugin(@Nullable String input) {
        if (input == null) {
            return null;
        }
        String[] words = input.trim().split("\\s+");
        for (int i = 0; i < words.length - 2; i++) {
            if (words[i].equalsIgnoreCase("logs")) {
                return words[i + 2];
            }
        }
        return null;
    }

    /**
     * A player by name, online or not.
     *
     * <p>ponytail: walks every offline player when the name is not online; a
     * lookup by the server's name cache if big servers ever feel it.
     */
    private static org.bukkit.OfflinePlayer known(String name) {
        org.bukkit.entity.Player online = Bukkit.getPlayerExact(name);
        if (online != null) return online;
        for (org.bukkit.OfflinePlayer offline : Bukkit.getOfflinePlayers()) {
            if (name.equalsIgnoreCase(offline.getName())) return offline;
        }
        return null;
    }

    /** Suggests the players who are online. */
    public static final class OnlinePlayers implements SuggestionProvider<BukkitCommandActor> {

        @Override
        public java.util.Collection<String> getSuggestions(
                @NotNull ExecutionContext<BukkitCommandActor> context) {
            return Bukkit.getOnlinePlayers().stream().map(org.bukkit.entity.Player::getName).toList();
        }
    }

    /**
     * Lists the default changes that plugin updates shipped and nobody has decided on.
     *
     * <p>New keys reach every file on their own. A changed default does not: a
     * value still equal to its old default may be exactly what the owner
     * wants, so it waits here until somebody applies or keeps it.
     *
     * @param sender who asked
     */
    @Subcommand("updates")
    @CommandPermission(DefaultUpdates.PERMISSION)
    public void updates(@NotNull CommandSender sender) {
        if (sender instanceof org.bukkit.entity.Player player) {
            UpdatesMenu.open(player);
            return;
        }
        updatesPanel(header(), DefaultUpdates.pending()).send(sender);
    }

    /**
     * Writes pending defaults into their files and reloads what they belong to.
     *
     * @param sender who asked
     * @param target a change's number, a plugin's name, or {@code all}
     */
    @Subcommand("updates apply")
    @CommandPermission(DefaultUpdates.PERMISSION)
    public void applyUpdates(@NotNull CommandSender sender,
                             @SuggestWith(UpdateTargets.class) @NotNull String target) {
        decide(sender, target, true);
    }

    /**
     * Marks pending defaults as reviewed, leaving every value as it is.
     *
     * @param sender who asked
     * @param target a change's number, a plugin's name, or {@code all}
     */
    @Subcommand("updates keep")
    @CommandPermission(DefaultUpdates.PERMISSION)
    public void keepUpdates(@NotNull CommandSender sender,
                             @SuggestWith(UpdateTargets.class) @NotNull String target) {
        decide(sender, target, false);
    }

    private void decide(CommandSender sender, String target, boolean apply) {
        DefaultUpdates.Decision decision = DefaultUpdates.decide(updateTarget(target), apply);
        decisionPanel(header(), target, decision, apply, DefaultUpdates.pending().size()).send(sender);
    }

    /**
     * The line that tells an admin there is something to review.
     *
     * @return the line, or {@code null} when nothing is pending
     */
    public static @Nullable Text updatesNotice() {
        List<DefaultUpdates.Pending> pending = DefaultUpdates.pending();
        if (pending.isEmpty()) {
            return null;
        }
        String plugins = String.join(", ", pending.stream().map(DefaultUpdates.Pending::plugin).distinct().toList());
        return Text.of((pending.size() == 1
                        ? Phrases.tr("{primary}✦ {letters}A plugin update brought {info}%count% {letters}new default text or setting {letters_black}» {letters}%plugins%{letters}. Your current values were kept.")
                        : Phrases.tr("{primary}✦ {letters}Plugin updates brought {info}%count% {letters}new default texts or settings {letters_black}» {letters}%plugins%{letters}. Your current values were kept."))
                        + " <click:run_command:'/exylialib updates'><hover:show_text:'" + Phrases.tr("{letters}An update changed some of its default values.<newline>{letters}So nothing changes behind your back, they wait<newline>{letters}in a list: apply or keep each one, or all at once.") + "'>"
                        + Phrases.tr("{warning}[See changes]") + "</hover></click>")
                .with("%count%", pending.size())
                .with("%plugins%", plugins);
    }

    /** Which pending changes a command argument means: a number, a plugin, or all of them. */
    static java.util.function.Predicate<DefaultUpdates.Pending> updateTarget(String target) {
        if (ALL_TABLES_WORD.equalsIgnoreCase(target) || ALL_TABLES.equals(target)) {
            return pending -> true;
        }
        try {
            int id = Integer.parseInt(target);
            return pending -> pending.id() == id;
        } catch (NumberFormatException notANumber) {
            return pending -> pending.plugin().equalsIgnoreCase(target);
        }
    }

    /**
     * The review list, grouped by plugin and file.
     *
     * <p>Keys and values are inserted as literal text: a lore line full of
     * palette tokens is shown as written, not painted.
     */
    static Text updatesPanel(String header, List<DefaultUpdates.Pending> pending) {
        StringBuilder raw = new StringBuilder(header).append(" ").append(Phrases.tr("{muted}updates"));
        if (pending.isEmpty()) {
            return Text.of(raw.append("\n").append(Phrases.tr("{letters_black}▎ {success}Nothing to review. {letters}New defaults are added on their own; changed ones wait here.")).toString());
        }
        Map<String, Object> values = new LinkedHashMap<>();
        String plugin = null;
        String file = null;
        for (DefaultUpdates.Pending entry : pending) {
            int id = entry.id();
            if (!entry.plugin().equals(plugin)) {
                plugin = entry.plugin();
                file = null;
                raw.append("\n{letters_black}▎ {secondary}&l%plugin").append(id).append("%&r ")
                        .append(updateLinks(plugin, true));
                values.put("%plugin" + id + "%", plugin);
            }
            if (!entry.file().equals(file)) {
                file = entry.file();
                raw.append("\n{letters_black}▎ {info}%file").append(id).append('%');
                values.put("%file" + id + "%", file);
            }
            net.exylia.lib.config.internal.DefaultsMerge.Kind kind = entry.change().kind();
            raw.append("\n{letters_black}▎  {letters}%key").append(id).append("% {letters_black}» ");
            if (kind == net.exylia.lib.config.internal.DefaultsMerge.Kind.ADDED) {
                raw.append(Phrases.tr("{success}new ")).append("{highlight}%next").append(id).append('%');
                values.put("%next" + id + "%", shown(entry.change().shipped()));
            } else {
                raw.append("{muted}%now").append(id).append("% {letters_black}→ ");
                values.put("%now" + id + "%", shown(entry.change().current()));
                if (kind == net.exylia.lib.config.internal.DefaultsMerge.Kind.REMOVED) {
                    raw.append(Phrases.tr("{error}removed"));
                } else {
                    raw.append("{highlight}%next").append(id).append('%');
                    values.put("%next" + id + "%", shown(entry.change().shipped()));
                }
            }
            raw.append(' ').append(updateLinks(String.valueOf(id), false));
            values.put("%key" + id + "%", entry.change().dotted());
        }
        raw.append("\n{letters_black}▎ ").append(updateLinks(ALL_TABLES_WORD, true));

        Text text = Text.of(raw.toString());
        for (Map.Entry<String, Object> value : values.entrySet()) {
            text = text.with(value.getKey(), value.getValue());
        }
        return text;
    }

    /** What a decision did, and what is left. */
    static Text decisionPanel(String header, String target, DefaultUpdates.Decision decision,
                              boolean apply, int remaining) {
        StringBuilder raw = new StringBuilder(header).append(" ").append(Phrases.tr("{muted}updates"));
        int decided = apply ? decision.applied() : decision.kept();
        if (decided == 0 && decision.stale() == 0) {
            raw.append("\n").append(Phrases.tr("{letters_black}▎ {warning}Nothing pending matches {letters}%target%{warning}."));
        } else if (apply) {
            raw.append("\n").append(decided == 1
                    ? Phrases.tr("{letters_black}▎ {success}Applied {info}{0} {letters}change.", decided)
                    : Phrases.tr("{letters_black}▎ {success}Applied {info}{0} {letters}changes.", decided));
        } else {
            raw.append("\n").append(decided == 1
                    ? Phrases.tr("{letters_black}▎ {secondary}Kept {info}{0} {letters}value as it was.", decided)
                    : Phrases.tr("{letters_black}▎ {secondary}Kept {info}{0} {letters}values as they were.", decided));
        }
        if (decision.stale() > 0) {
            raw.append("\n").append(Phrases.tr("{letters_black}▎ {warning}{0} {letters}changed on disk since the list was shown, and were left alone.",
                    decision.stale()));
        }
        if (!decision.reloaded().isEmpty()) {
            raw.append("\n").append(Phrases.tr("{letters_black}▎ {secondary}Reloaded {letters_black}» {letters}{0}",
                    String.join("{letters_black}, {letters}", decision.reloaded())));
        }
        if (!decision.manual().isEmpty()) {
            raw.append("\n").append(Phrases.tr("{letters_black}▎ {warning}Reload {letters}{0} {warning}to see it live.",
                    String.join(", ", decision.manual())));
        }
        if (remaining > 0) {
            raw.append("\n").append(Phrases.tr("{letters_black}▎ {info}{0} {letters}still to review <click:run_command:'/exylialib updates'>{warning}[Review]</click>",
                    remaining));
        }
        return Text.of(raw.toString()).with("%target%", target);
    }

    private static String updateLinks(String target, boolean all) {
        return "<click:run_command:'/exylialib updates apply " + target + "'>"
                + (all ? Phrases.tr("{success}[Apply all]") : Phrases.tr("{success}[Apply]")) + "</click> "
                + "<click:run_command:'/exylialib updates keep " + target + "'>"
                + (all ? Phrases.tr("{muted}[Keep all]") : Phrases.tr("{muted}[Keep]")) + "</click>";
    }

    /** A value short enough for one chat line. */
    static String shown(@Nullable Object value) {
        if (value == null) {
            return Phrases.tr("nothing");
        }
        if (value instanceof List<?> list) {
            return list.size() == 1 ? Phrases.tr("1 line") : Phrases.tr("{0} lines", list.size());
        }
        if (value instanceof Map<?, ?>) {
            return Phrases.tr("a section");
        }
        String text = String.valueOf(value);
        return text.length() > 40 ? text.substring(0, 39) + "…" : text;
    }

    private String header() {
        return "{primary}&lEXYLIALIB&r {muted}v" + version.get();
    }

    private static String onOff(boolean value) {
        return value ? Phrases.tr("{success}on") : Phrases.tr("{error}off");
    }

    /**
     * Formats the holograms line: a count when the module is supported, or an
     * explicit "not supported" note when it is not.
     *
     * <p>Without PacketEvents, {@link HologramRuntime#count()} is always
     * {@code 0}, which reads exactly like "nothing is displayed" when the
     * truth is "the feature is off". Extracted as a pure function so the two
     * branches are testable without depending on {@code HologramRuntime}'s
     * global, JVM-wide {@code available} flag.
     *
     * @param supported whether {@link HologramRuntime#isSupported()} reported true
     * @param count     the live hologram count, ignored when unsupported
     * @return the formatted line, palette tokens included
     */
    static String hologramsLine(boolean supported, int count) {
        return supported ? "{info}" + count : Phrases.tr("{muted}N/A (PacketEvents not present)");
    }

    /** One plugin found to depend on ExyliaLib, and the version it reports. */
    record Dependent(String name, String version) {
    }

    /**
     * Finds every plugin that actually uses the library, combining two
     * signals that neither covers alone.
     *
     * <p>{@code plugin.yml}'s {@code depend}/{@code softdepend} is what a
     * plugin <em>declared</em> — accurate when present, but easy to miss: a
     * plugin can call {@code Databases.of(this)} or {@code Menus.of(this)}
     * without ever naming the library, and Bukkit still starts it in the
     * right order by luck of load ordering. {@link Debug#registeredPlugins()}
     * is the opposite: it only knows a plugin once it has actually called
     * into the library — {@code Debug.of(this)} is the one call nearly every
     * module reaches for when it logs on a consumer's behalf — but it says
     * nothing about a plugin that has not logged anything yet.
     *
     * <p>The union of both is the closest this command gets to ground truth
     * without adding a registry the library did not already have. A plugin
     * only in the declared list, but silent so far, still gets a fair
     * mention; one only seen through {@code Debug} still gets listed even
     * though it never declared the dependency. The library itself is always
     * excluded, and only enabled plugins are considered.
     *
     * @param library the running ExyliaLib instance, excluded from its own list
     * @return the dependents, sorted by name
     */
    @SuppressWarnings("deprecation") // getDescription(): the portable call, see ExyliaLib#version()
    static List<Dependent> dependentsOf(Plugin library) {
        java.util.Set<String> seen = Debug.registeredPlugins();
        java.util.Map<String, Dependent> found = new java.util.TreeMap<>();
        for (Plugin candidate : Bukkit.getPluginManager().getPlugins()) {
            if (!candidate.isEnabled() || candidate.getName().equals(library.getName())) {
                continue;
            }
            boolean declared = dependsOnLibrary(candidate, library.getName());
            boolean active = seen.contains(candidate.getName());
            if (declared || active) {
                found.put(candidate.getName(),
                        new Dependent(candidate.getName(), candidate.getDescription().getVersion()));
            }
        }
        return List.copyOf(found.values());
    }

    /**
     * Whether a plugin's description names {@code libraryName} in either
     * dependency list, compared case-insensitively since {@code plugin.yml}
     * authors are inconsistent about casing.
     *
     * <p>Extracted as a pure function of {@link Plugin#getDescription()} so it
     * is testable without a fake {@code PluginManager} plugin list.
     *
     * @param candidate    the plugin whose description is inspected
     * @param libraryName  the name to look for, e.g. {@code "ExyliaLib"}
     * @return whether the candidate declares a dependency on that name
     */
    @SuppressWarnings("deprecation") // getDescription(): the portable call, see ExyliaLib#version()
    static boolean dependsOnLibrary(Plugin candidate, String libraryName) {
        return namesMatch(candidate.getDescription().getDepend(), libraryName)
                || namesMatch(candidate.getDescription().getSoftDepend(), libraryName);
    }

    private static boolean namesMatch(List<String> names, String libraryName) {
        if (names == null) {
            return false;
        }
        for (String name : names) {
            if (name.equalsIgnoreCase(libraryName)) {
                return true;
            }
        }
        return false;
    }
}
