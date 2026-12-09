package net.exylia.lib.model.internal;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import net.exylia.lib.model.Model;
import net.exylia.lib.model.ModelPack;
import net.exylia.lib.model.ModelPackSettings;
import net.exylia.lib.model.Models;
import net.exylia.lib.platform.Features;
import net.exylia.lib.task.Tasks;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;

/**
 * The resource-pack mode of the model engine: builds the pack from every plugin's models, serves it or writes it,
 * and knows which players have it.
 *
 * <p>A player is drawn a model's pieces only when the pack their client loaded holds that very model: the pack
 * keeps, per model, a fingerprint of its files, and a live model compares its own. A model saved again in
 * Blockbench is therefore cubes for everybody until the rebuilt pack reaches them, never a missing model.
 */
@ApiStatus.Internal
public final class PackRuntime {

    /** The pack's id on every client: offering it again replaces the old one. */
    static final UUID PACK_ID = UUID.nameUUIDFromBytes("exylia:model-pack".getBytes(StandardCharsets.UTF_8));
    /** How long a rebuild waits for more changes, in ticks. */
    private static final long SETTLE_TICKS = 40;

    /** A built pack. */
    private record Built(byte[] zip, byte[] sha1, String hash, Map<String, String> models, List<String> report,
                         int pieces) {
    }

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

    private static volatile ModelPack.Mode mode = ModelPack.Mode.OFF;
    private static volatile String url = "";
    private static volatile int port;
    private static volatile @Nullable Built current;
    private static volatile @Nullable Plugin library;
    private static final Map<Model, Prepared> PREPARED = Collections.synchronizedMap(new WeakHashMap<>());
    /** Per player, the hash last offered to them, and the hash their client said it loaded. */
    private static final Map<UUID, String> SENT = new ConcurrentHashMap<>();
    private static final Map<UUID, String> LOADED = new ConcurrentHashMap<>();
    private static final AtomicLong GENERATION = new AtomicLong();
    private static @Nullable HttpServer http;
    private static @Nullable ExecutorService httpThreads;
    private static boolean listening;

    private PackRuntime() {
    }

    // ------------------------------------------------------------------ settings

    /** Applies {@code models.yml}. Called by ExyliaLib on start and on reload. */
    public static synchronized void apply(Plugin owner, ModelPackSettings settings) {
        library = owner;
        ModelPack.Mode wanted;
        try {
            wanted = ModelPack.Mode.valueOf(settings.modelPack().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            owner.getLogger().warning("models.yml: model-pack \"" + settings.modelPack()
                    + "\" is not off, send or external; it stays off.");
            wanted = ModelPack.Mode.OFF;
        }
        if (wanted != ModelPack.Mode.OFF && !Features.itemModel()) {
            owner.getLogger().warning("models.yml: model-pack needs a 1.21.4 or newer server (item models); it"
                    + " stays off.");
            wanted = ModelPack.Mode.OFF;
        }
        ModelPack.Mode was = mode;
        mode = wanted;
        if (was != wanted) {
            // Built again for the new mode: written for external, offered for send.
            current = null;
        }
        String base = settings.url() == null ? "" : settings.url().trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        boolean moved = !base.equals(url) || settings.port() != port;
        url = base;
        if (wanted == ModelPack.Mode.SEND) {
            if (http == null || settings.port() != port) {
                stopServer();
                port = settings.port();
                startServer(owner);
            }
            if (url.isEmpty()) {
                owner.getLogger().warning("models.yml: model-pack is send but model-pack-url is empty; the pack is"
                        + " served on port " + port + " and offered to nobody until it is set.");
            }
        } else {
            stopServer();
            port = settings.port();
            if (was == ModelPack.Mode.SEND) {
                // Taken off whoever was sent it: their models go back to cubes.
                for (Player player : Bukkit.getOnlinePlayers()) {
                    if (SENT.remove(player.getUniqueId()) != null) {
                        Tasks.of(owner).runAtEntity(player, () -> player.removeResourcePack(PACK_ID));
                    }
                }
                LOADED.clear();
            }
        }
        if (!listening) {
            listening = true;
            Bukkit.getPluginManager().registerEvents(new Listener() {
                @EventHandler(priority = EventPriority.MONITOR)
                public void onJoin(PlayerJoinEvent event) {
                    offer(event.getPlayer());
                }

                @EventHandler(priority = EventPriority.MONITOR)
                public void onStatus(PlayerResourcePackStatusEvent event) {
                    status(event);
                }

                @EventHandler(priority = EventPriority.MONITOR)
                public void onQuit(PlayerQuitEvent event) {
                    SENT.remove(event.getPlayer().getUniqueId());
                    LOADED.remove(event.getPlayer().getUniqueId());
                }
            }, owner);
        }
        if (wanted != ModelPack.Mode.OFF) {
            if (moved && wanted == ModelPack.Mode.SEND) {
                SENT.clear();
            }
            rebuildSoon();
        }
    }

    /** Stops serving, on shutdown. */
    public static synchronized void stop() {
        stopServer();
        mode = ModelPack.Mode.OFF;
        SENT.clear();
        LOADED.clear();
    }

    public static ModelPack.Mode mode() {
        return mode;
    }

    public static @Nullable String hash() {
        Built built = current;
        return built == null ? null : built.hash();
    }

    public static int modelCount() {
        Built built = current;
        return built == null ? 0 : built.models().size();
    }

    public static int pieceCount() {
        Built built = current;
        return built == null ? 0 : built.pieces();
    }

    public static List<String> report() {
        Built built = current;
        return built == null ? List.of() : built.report();
    }

    public static File file() {
        Plugin owner = library;
        return new File(owner == null ? new File("plugins/ExyliaLib") : owner.getDataFolder(), "model-pack.zip");
    }

    // ------------------------------------------------------------------ who has it

    /** Whether a player's client has the current pack. Safe from any thread. */
    public static boolean has(Player player) {
        Built built = current;
        if (built == null) {
            return false;
        }
        return switch (mode) {
            case OFF -> false;
            case SEND -> built.hash().equals(LOADED.get(player.getUniqueId()));
            case EXTERNAL -> modern(player);
        };
    }

    /** Whether a viewer is drawn one live model's pieces: they have the pack, and the pack holds this model. */
    static boolean draws(Player viewer, Live live) {
        Built built = current;
        return built != null && live.fingerprint().equals(built.models().get(live.prefix())) && has(viewer);
    }

    /** A Java client of 1.21.4 or newer: one that reads item models. */
    private static boolean modern(Player player) {
        if (net.exylia.lib.client.Clients.isBedrock(player)) {
            return false;
        }
        try {
            return !net.exylia.lib.internal.PacketEventsPresent.installed()
                    || net.exylia.lib.packet.ClientVersions.reaches(player, "1.21.4");
        } catch (RuntimeException | LinkageError unknown) {
            return true;
        }
    }

    private static void status(PlayerResourcePackStatusEvent event) {
        if (!PACK_ID.equals(event.getID())) {
            return;
        }
        UUID player = event.getPlayer().getUniqueId();
        switch (event.getStatus()) {
            case SUCCESSFULLY_LOADED -> {
                String sent = SENT.get(player);
                if (sent != null) {
                    LOADED.put(player, sent);
                }
            }
            case ACCEPTED, DOWNLOADED -> {
            }
            default -> LOADED.remove(player);
        }
    }

    /** Offers the current pack to a player who has not been offered it, on their thread. */
    private static void offer(Player player) {
        Built built = current;
        if (mode != ModelPack.Mode.SEND || built == null || url.isEmpty() || http == null || !modern(player)) {
            return;
        }
        if (built.hash().equals(SENT.get(player.getUniqueId()))) {
            return;
        }
        SENT.put(player.getUniqueId(), built.hash());
        player.addResourcePack(PACK_ID, url + "/" + built.hash() + ".zip", built.sha1(), null, false);
    }

    // ------------------------------------------------------------------ live models

    /**
     * What a model needs to be drawn as pieces, or {@code null} when the pack is off or the model has nothing the
     * pack draws. Worked out once per model read; cheap after.
     *
     * @param plugin the plugin that put it on: its folder in the pack
     */
    static @Nullable Live live(String plugin, Model model) {
        if (mode == ModelPack.Mode.OFF) {
            return null;
        }
        Prepared prepared = prepared(plugin, model);
        if (prepared.plan().pieces().isEmpty()) {
            return null;
        }
        List<PackBuilder.Piece> pieces = prepared.plan().pieces();
        ItemStack[] items = new ItemStack[pieces.size()];
        for (int index = 0; index < items.length; index++) {
            items[index] = PackItems.of(PackBuilder.itemModel(prepared.prefix(), pieces.get(index)));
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
        Plugin owner = library;
        if (mode == ModelPack.Mode.OFF || owner == null || !owner.isEnabled()) {
            return;
        }
        long mine = GENERATION.incrementAndGet();
        Tasks.of(owner).runAsyncLater(SETTLE_TICKS, () -> {
            if (GENERATION.get() == mine) {
                build(owner);
            }
        });
    }

    private static synchronized void build(Plugin owner) {
        if (mode == ModelPack.Mode.OFF) {
            return;
        }
        try {
            Map<String, byte[]> files = new LinkedHashMap<>();
            Map<String, String> models = new LinkedHashMap<>();
            List<String> report = new ArrayList<>();
            int pieces = 0;
            for (Map.Entry<String, Map<String, Model>> plugin : Models.loaded().entrySet()) {
                for (Model model : plugin.getValue().values()) {
                    Prepared prepared = prepared(plugin.getKey(), model);
                    if (prepared.plan().pieces().isEmpty()) {
                        continue;
                    }
                    files.putAll(PackBuilder.files(prepared.prefix(), model.rig(), prepared.plan(),
                            line -> report.add(prepared.prefix() + ": " + line)));
                    models.put(prepared.prefix(), prepared.fingerprint());
                    pieces += prepared.plan().pieces().size();
                }
            }
            byte[] zip = PackBuilder.zip(files);
            byte[] sha1 = PackBuilder.sha1(zip);
            String hash = HexFormat.of().formatHex(sha1);
            Built before = current;
            if (before != null && before.hash().equals(hash)) {
                return;
            }
            current = new Built(zip, sha1, hash, Map.copyOf(models), List.copyOf(report), pieces);
            owner.getLogger().info("Model pack: " + models.size() + " models, " + pieces + " pieces, "
                    + zip.length / 1024 + " KB (" + hash.substring(0, 8) + ")");
            if (mode == ModelPack.Mode.EXTERNAL) {
                write(zip);
            }
            if (mode == ModelPack.Mode.SEND) {
                // Everybody offered the old one gets the new one; it replaces the old by its id.
                for (Player player : Bukkit.getOnlinePlayers()) {
                    Tasks.of(owner).runAtEntity(player, () -> offer(player));
                }
            }
        } catch (RuntimeException | LinkageError failure) {
            owner.getLogger().log(Level.WARNING, "The model pack could not be built.", failure);
        }
    }

    private static void write(byte[] zip) {
        File target = file();
        try {
            Files.createDirectories(target.getParentFile().toPath());
            File temporary = new File(target.getParentFile(), target.getName() + ".tmp");
            Files.write(temporary.toPath(), zip);
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException failure) {
            Plugin owner = library;
            if (owner != null) {
                owner.getLogger().warning("The model pack could not be written to " + target + ": "
                        + failure.getMessage());
            }
        }
    }

    // ------------------------------------------------------------------ serving

    private static void startServer(Plugin owner) {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
            ExecutorService threads = Executors.newFixedThreadPool(2, runnable -> {
                Thread thread = new Thread(runnable, "ExyliaLib model pack");
                thread.setDaemon(true);
                return thread;
            });
            server.setExecutor(threads);
            server.createContext("/", PackRuntime::serve);
            server.start();
            http = server;
            httpThreads = threads;
        } catch (IOException | RuntimeException | LinkageError failure) {
            owner.getLogger().warning("models.yml: the model pack cannot be served on port " + port + ": "
                    + failure.getMessage());
        }
    }

    private static void stopServer() {
        HttpServer server = http;
        http = null;
        if (server != null) {
            server.stop(0);
        }
        ExecutorService threads = httpThreads;
        httpThreads = null;
        if (threads != null) {
            threads.shutdownNow();
        }
    }

    /** Hands out the current pack, whatever the path asks for; nothing else is served. */
    private static void serve(HttpExchange exchange) throws IOException {
        try (exchange) {
            Built built = current;
            String method = exchange.getRequestMethod();
            boolean head = method.equalsIgnoreCase("HEAD");
            if (built == null || !head && !method.equalsIgnoreCase("GET")) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            exchange.getResponseHeaders().set("Content-Type", "application/zip");
            exchange.sendResponseHeaders(200, head ? -1 : built.zip().length);
            if (!head) {
                try (OutputStream body = exchange.getResponseBody()) {
                    body.write(built.zip());
                }
            }
        }
    }
}
