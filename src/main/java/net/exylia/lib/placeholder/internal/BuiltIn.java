package net.exylia.lib.placeholder.internal;

import com.sun.management.OperatingSystemMXBean;
import net.exylia.lib.placeholder.Placeholders;
import net.exylia.lib.placeholder.Request;
import net.exylia.lib.proxy.NetworkServer;
import net.exylia.lib.proxy.Proxy;
import net.exylia.lib.session.Claim;
import net.exylia.lib.session.Sessions;
import net.exylia.lib.task.Tasks;
import net.exylia.lib.text.Phrases;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.Optional;

/**
 * The placeholders every plugin would otherwise write again.
 *
 * <p>Registered once by ExyliaLib, so a scoreboard, a join message and a menu
 * title all read the same {@code %player_name%} without three plugins declaring
 * it. They are deliberately limited to what the server itself can answer:
 * anything about economy, clans or ranks belongs to the plugin that owns that
 * data.
 *
 * <p>Only the {@code network_*} ones are marked async safe: they read the
 * proxy's cached server list and nothing else. The rest read live Bukkit
 * state, and claiming otherwise would invite a plugin to call them off the
 * main thread.
 */
public final class BuiltIn {

    /**
     * The extended operating system bean, or {@code null} on a JVM without it.
     *
     * <p>Held rather than looked up per call: the bean samples the processor
     * between two readings of it, so a fresh one every second would compare a
     * reading against nothing and answer that the load is unknown.
     */
    private static final OperatingSystemMXBean SYSTEM = system();

    /**
     * How long a processor reading is reused before another is taken.
     *
     * <p>Both loads are a delta: the bean subtracts two samples of counters
     * the kernel moves in hundredths of a second. A sidebar asks for them once
     * per player per refresh — dozens of times a second on a full server — and
     * each of those calls spans less time than the counters' own resolution,
     * so the delta comes back as nothing and the line reads {@code 0%} for the
     * life of the server. Sampled once a second and shared by every caller,
     * the delta is over a second, which is what the number is supposed to
     * mean.
     */
    private static final long SAMPLE_NANOS = 1_000_000_000L;

    private static volatile long sampledAt = Long.MIN_VALUE / 2;
    private static volatile int systemLoad;
    private static volatile int processLoad;

    /**
     * The last tick readings, taken once a second on the server thread.
     *
     * <p>Placeholders are rendered from async tasks (a scoreboard's frame),
     * and Folia answers {@code getTPS()} and {@code getAverageTickTime()} only
     * on a ticking region: anywhere else they throw. Sampled on the global
     * region (the main thread on Paper) and shared, every caller reads a
     * field, and a sidebar asking per player per frame no longer averages
     * the tick history each time.
     */
    private static volatile double tps = 20;
    private static volatile double mspt;

    private BuiltIn() {
    }

    private static void sampleTicks() {
        try {
            tps = Bukkit.getTPS()[0];
            mspt = Bukkit.getAverageTickTime();
        } catch (RuntimeException unsupported) {
            // A fork without the figures keeps the last reading.
        }
    }

    /**
     * Registers the built-in placeholders.
     *
     * @param plugin ExyliaLib itself, which owns them
     */
    public static void register(Plugin plugin) {
        Tasks.of(plugin).runTimer(1, 20, BuiltIn::sampleTicks);
        Placeholders.group(plugin, "player")
                .describe("Information about the player reading the text")
                .add("name", request -> request.hasViewer() ? request.viewer().getName() : null)
                .add("displayname", request -> request.hasViewer() ? request.viewer().getDisplayName() : null)
                .add("uuid", request -> request.hasViewer() ? request.viewer().getUniqueId() : null)
                .add("world", request -> request.hasViewer() ? request.viewer().getWorld().getName() : null)
                .add("health", request -> request.hasViewer() ? request.viewer().getHealth() : null)
                .add("level", request -> request.hasViewer() ? request.viewer().getLevel() : null)
                .add("food", request -> request.hasViewer() ? request.viewer().getFoodLevel() : null)
                .add("gamemode", request -> request.hasViewer() ? request.viewer().getGameMode() : null)
                .add("ping", request -> request.hasViewer() ? request.viewer().getPing() : null)
                .add("x", request -> request.hasViewer() ? request.viewer().getLocation().getBlockX() : null)
                .add("y", request -> request.hasViewer() ? request.viewer().getLocation().getBlockY() : null)
                .add("z", request -> request.hasViewer() ? request.viewer().getLocation().getBlockZ() : null)
                // What the reader is doing, in the words of the plugin holding
                // them ("Event", "duel", "FFA"), or nothing while they are free.
                .add("activity", request -> request.hasViewer()
                        ? Sessions.holder(request.viewer()).map(Claim::kind).orElse("")
                        : null)
                .add("busy", request -> request.hasViewer() ? !Sessions.isFree(request.viewer()) : null)
                // Whether a HUD is drawn for the reader: a sidebar or boss bar plugin shows its own only when false.
                .add("hud", request -> request.hasViewer() ? net.exylia.lib.hud.Huds.visible(request.viewer()) : null)
                .register();

        Placeholders.group(plugin, "target")
                .describe("Information about the player the text is about")
                .add("name", request -> request.target() != null ? request.target().getName() : null)
                .add("uuid", request -> request.target() != null ? request.target().getUniqueId() : null)
                .register();

        Placeholders.group(plugin, "server")
                .describe("Information about the server")
                .add("online", request -> Bukkit.getOnlinePlayers().size())
                .add("max", request -> Bukkit.getMaxPlayers())
                // %server_playing% counts every player some plugin holds;
                // %server_playing_<name>% only the ones held by that plugin or
                // in that activity: %server_playing_exyliaduels%, %server_playing_ffa%.
                .add("playing", request -> playing(String.join(" ", request.args())))
                .add("tps", request -> round(tps))
                .add("mspt", request -> millis(mspt))
                .add("cpu_system", request -> {
                    sample();
                    return systemLoad;
                })
                .add("cpu_process", request -> {
                    sample();
                    return processLoad;
                })
                .add("ram_used", request -> megabytes(used()))
                .add("ram_max", request -> megabytes(Runtime.getRuntime().maxMemory()))
                .add("ram_percent", request -> {
                    long max = Runtime.getRuntime().maxMemory();
                    return max <= 0 ? 0 : (int) Math.round(100.0 * used() / max);
                })
                .register();

        // The proxy's view of the network, as of its last refresh: never a
        // request, so a hologram or a sidebar reads them every frame for free.
        Placeholders.group(plugin, "network")
                .describe("Information about the servers of the network")
                .async()
                .add("online", request -> networkOnline())
                // %network_players% is everybody; %network_players_<server>% one server.
                .add("players", request -> request.args().isEmpty()
                        ? networkOnline()
                        : server(request).map(NetworkServer::players).orElse(0))
                .add("state", request -> state(server(request)))
                // %network_status_<key>%: the line a server publishes through NetworkStatus.
                .add("status", request -> net.exylia.lib.network.NetworkStatus.read(plugin, String.join("_", request.args())))
                .register();
    }

    /**
     * Everybody on the network.
     *
     * <p>The servers' own counts when the proxy has listed them, the names it
     * knows otherwise, and never fewer than this server holds: off a network
     * the answer is this server's count rather than zero. The online
     * collection is Paper's copy-on-write view, safe to size from any thread.
     */
    private static int networkOnline() {
        int sum = Proxy.servers().stream().mapToInt(NetworkServer::players).sum();
        return Math.max(Math.max(sum, Proxy.players().size()), Bukkit.getOnlinePlayers().size());
    }

    /**
     * The server a {@code network_*_<server>} placeholder names.
     *
     * <p>A name arrives split on underscores, so it is joined back with them:
     * {@code %network_players_bed_wars%} asks for {@code bed_wars}.
     */
    private static Optional<NetworkServer> server(Request request) {
        return request.args().isEmpty() ? Optional.empty() : Proxy.server(String.join("_", request.args()));
    }

    /**
     * A server's state in the server's language, coloured by what it means.
     *
     * <p>Unknown when the proxy did not list it: no bridge, a proxy too old to
     * list servers, or a name it does not have. Owners restyle these three in
     * {@code plugins/ExyliaLib/lang/<code>/phrases.yml}.
     */
    private static String state(Optional<NetworkServer> server) {
        if (server.isEmpty()) {
            return Phrases.tr("{muted}Unknown");
        }
        return server.get().online() ? Phrases.tr("{success}Online") : Phrases.tr("{error}Offline");
    }

    /**
     * How many players are held, by anyone when {@code name} is blank.
     *
     * <p>A name matches a claim's plugin or its activity, ignoring case, with
     * underscores and spaces the same: a placeholder name has no spaces, so
     * {@code ffa_kit_editor} has to reach the activity "FFA kit editor". The
     * name arrives split on underscores and rejoined with spaces.
     */
    private static long playing(String name) {
        if (name.isBlank()) {
            return Sessions.all().size();
        }
        return Sessions.all().stream()
                .filter(claim -> claim.plugin().equalsIgnoreCase(name)
                        || claim.kind().replace('_', ' ').equalsIgnoreCase(name))
                .count();
    }

    /**
     * The heap in use, in bytes.
     *
     * <p>What the JVM holds minus what it is not using: the total alone is
     * memory the server asked for and may already have handed back, which is
     * not the number somebody watching a laggy server is looking for.
     */
    private static long used() {
        Runtime runtime = Runtime.getRuntime();
        return runtime.totalMemory() - runtime.freeMemory();
    }

    /**
     * Bytes as whole megabytes.
     *
     * <p>Megabytes rather than gigabytes: a heap is configured in megabytes,
     * so this is the unit the number is compared against.
     */
    private static long megabytes(long bytes) {
        return bytes / (1024L * 1024L);
    }

    /** TPS is reported to two decimals, which is how server owners read it. */
    private static double round(double value) {
        return Math.round(Math.min(value, 20.0) * 100.0) / 100.0;
    }

    /**
     * Milliseconds to one decimal.
     *
     * <p>A tick is fifty milliseconds long, so the first decimal is already a
     * fiftieth of the budget: a second one is noise on a sidebar line.
     */
    private static double millis(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    /**
     * Takes a fresh processor reading, at most once a second.
     *
     * <p>Racing callers may both sample; they write the same two numbers, and
     * a reading taken twice is not worth a lock on the path a scoreboard uses.
     */
    private static void sample() {
        if (SYSTEM == null || System.nanoTime() - sampledAt < SAMPLE_NANOS) {
            return;
        }
        sampledAt = System.nanoTime();
        systemLoad = percent(systemLoad, SYSTEM.getCpuLoad());
        processLoad = percent(processLoad, SYSTEM.getProcessCpuLoad());
    }

    /**
     * A processor load as a whole percentage.
     *
     * <p>Both loads answer with a negative number, or with no number at all,
     * when they cannot be read — no extended bean, or a reading taken before
     * there are two samples to compare. The previous answer is kept rather
     * than shown as zero: a load that cannot be read for one second is not a
     * server that stopped working.
     *
     * @param previous what the last readable sample said
     * @param load     the load, between zero and one, or negative when unknown
     */
    private static int percent(int previous, double load) {
        return load < 0 || Double.isNaN(load) ? previous : (int) Math.round(load * 100.0);
    }

    /** The extended bean where the JVM has one, {@code null} where it does not. */
    private static OperatingSystemMXBean system() {
        return java.lang.management.ManagementFactory.getOperatingSystemMXBean()
                instanceof OperatingSystemMXBean bean ? bean : null;
    }

    /** Returns a player by name, used by placeholders that name somebody else. */
    static Player online(String name) {
        return Bukkit.getPlayerExact(name);
    }
}
