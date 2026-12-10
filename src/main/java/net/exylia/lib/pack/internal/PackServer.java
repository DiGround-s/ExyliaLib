package net.exylia.lib.pack.internal;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import net.exylia.lib.pack.PackContributor;
import net.exylia.lib.pack.PackGlyph;
import net.exylia.lib.pack.PackOutput;
import net.exylia.lib.pack.ResourcePacks;
import net.exylia.lib.platform.Features;
import net.exylia.lib.task.Tasks;
import net.kyori.adventure.key.Key;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.stream.Stream;

/**
 * The library's one resource pack: built from every contributor, served or written, and tracked per player.
 *
 * <p>Built off the main thread a couple of seconds after the last change; offered again only when its hash changes.
 * Every read ({@link #has}, {@link #holds}, {@link #glyph}) is a memory lookup, safe from any thread.
 */
@ApiStatus.Internal
public final class PackServer {

    /**
     * The pack's id on every client. It is the id the model pack had (1.728.0), so a client holding that one has it
     * replaced instead of holding both.
     */
    public static final UUID PACK_ID = UUID.nameUUIDFromBytes("exylia:model-pack".getBytes(StandardCharsets.UTF_8));
    /** The font pictures are characters of. */
    public static final Key UI_FONT = Key.key(PackZip.NAMESPACE, "ui");
    /** The first character handed out: the start of the private use area. */
    static final int FIRST_CHAR = 0xE000;
    /** The last one: the private use area ends here. */
    static final int LAST_CHAR = 0xF8FF;
    /** How long a rebuild waits for more changes, in ticks. */
    private static final long SETTLE_TICKS = 40;

    /** A built pack. */
    record Built(byte[] zip, byte[] sha1, String hash, Map<String, byte[]> files, Map<String, String> assets,
                 Map<String, PackGlyph> glyphs, Map<Integer, String> spaces, List<String> report) {
    }

    /** The widest single space character, in font pixels; wider shifts are several. */
    static final int WIDEST_SPACE = 512;

    /** One picture asked for. */
    private record GlyphFile(byte[] png, int height, int ascent) {
    }

    /** What contributors write during one build. */
    static final class Output implements PackOutput {
        final Map<String, byte[]> files = new TreeMap<>();
        final Map<String, String> assets = new TreeMap<>();
        private final Map<String, GlyphFile> glyphs = new TreeMap<>();
        final List<String> report = new ArrayList<>();
        private String contributor = "";

        @Override
        public void put(@NotNull String path, byte @NotNull [] bytes) {
            files.put(path, bytes);
        }

        @Override
        public void asset(@NotNull String key, @NotNull String fingerprint) {
            assets.put(key, fingerprint);
        }

        @Override
        public void glyph(@NotNull String key, byte @NotNull [] png, int height, int ascent) {
            glyphs.put(key, new GlyphFile(png, Math.max(1, height), Math.max(-512, Math.min(ascent, height))));
        }

        @Override
        public void report(@NotNull String line) {
            report.add(contributor.isEmpty() ? line : contributor + ": " + line);
        }

        /** The space characters of the last {@link #fonts}: advance in font pixels to its character. */
        final Map<Integer, String> spaces = new TreeMap<>();

        /**
         * Writes the {@code exylia:ui} font: one character a picture, handed out in key order so the same pictures
         * always get the same characters, then spaces of every power of two either way, for {@link #shift}.
         */
        Map<String, PackGlyph> fonts() {
            Map<String, PackGlyph> out = new LinkedHashMap<>();
            if (glyphs.isEmpty()) {
                return out;
            }
            JsonArray providers = new JsonArray();
            int next = FIRST_CHAR;
            for (Map.Entry<String, GlyphFile> entry : glyphs.entrySet()) {
                if (next > LAST_CHAR) {
                    report("more pictures than characters: " + entry.getKey() + " and after are drawn without the pack");
                    break;
                }
                BufferedImage image;
                try {
                    image = ImageIO.read(new ByteArrayInputStream(entry.getValue().png()));
                } catch (IOException unreadable) {
                    image = null;
                }
                if (image == null) {
                    report(entry.getKey() + " is not a PNG");
                    continue;
                }
                String text = Character.toString(next);
                String file = "font/ui/" + Integer.toHexString(next) + ".png";
                files.put("assets/" + PackZip.NAMESPACE + "/textures/" + file, entry.getValue().png());
                JsonObject provider = new JsonObject();
                provider.addProperty("type", "bitmap");
                provider.addProperty("file", PackZip.NAMESPACE + ":" + file);
                provider.addProperty("height", entry.getValue().height());
                provider.addProperty("ascent", entry.getValue().ascent());
                JsonArray chars = new JsonArray();
                chars.add(text);
                provider.add("chars", chars);
                providers.add(provider);
                out.put(entry.getKey(), new PackGlyph(UI_FONT, text, image.getWidth(), image.getHeight()));
                next++;
            }
            JsonObject advances = new JsonObject();
            for (int step = 1; step <= WIDEST_SPACE && next + 1 <= LAST_CHAR; step <<= 1) {
                for (int sign : new int[]{-1, 1}) {
                    String text = Character.toString(next++);
                    advances.addProperty(text, sign * step);
                    spaces.put(sign * step, text);
                }
            }
            JsonObject space = new JsonObject();
            space.addProperty("type", "space");
            space.add("advances", advances);
            providers.add(space);
            JsonObject font = new JsonObject();
            font.add("providers", providers);
            files.put("assets/" + PackZip.NAMESPACE + "/font/ui.json", PackZip.json(font));
            return out;
        }
    }

    private static final Map<String, PackContributor> CONTRIBUTORS = new ConcurrentSkipListMap<>();
    private static volatile ResourcePacks.Mode mode = ResourcePacks.Mode.OFF;
    private static volatile String url = "";
    private static volatile int port;
    /** The client prompt's line, as legacy text (what {@code Player#addResourcePack} takes). */
    private static volatile @Nullable String prompt;
    private static volatile @Nullable Built current;
    private static volatile @Nullable Plugin library;
    /** Per player, the hash last offered to them, and the hash their client said it loaded. */
    private static final Map<UUID, String> SENT = new ConcurrentHashMap<>();
    private static final Map<UUID, String> LOADED = new ConcurrentHashMap<>();
    /** Players whose client declined or failed a server pack this session. */
    private static final Set<UUID> REFUSED = ConcurrentHashMap.newKeySet();
    private static final AtomicLong GENERATION = new AtomicLong();
    private static @Nullable HttpServer http;
    private static @Nullable ExecutorService httpThreads;
    private static boolean listening;

    private PackServer() {
    }

    // ------------------------------------------------------------------ settings

    /**
     * The settings that apply: {@code pack.yml} when its mode is not off, else the model-pack keys of
     * {@code models.yml}, as before {@code pack.yml} existed.
     */
    public record Effective(String mode, int port, String url, String prompt, boolean pictures,
                            boolean chestBackgrounds, String source) {
    }

    private static volatile boolean pictures = true;
    private static volatile boolean chestBackgrounds = true;

    /** Whether screen and HUD pictures are drawn from the pack ({@code pictures} in pack.yml). */
    public static boolean pictures() {
        return pictures;
    }

    /** Whether chest menus get the pack's backgrounds ({@code chest-backgrounds} in pack.yml). */
    public static boolean chestBackgrounds() {
        return chestBackgrounds;
    }

    /** Applies the settings. Called by ExyliaLib on start and on every reload of either file. */
    public static synchronized void apply(Plugin owner, Effective settings) {
        library = owner;
        boolean toggled = pictures != settings.pictures() || chestBackgrounds != settings.chestBackgrounds();
        pictures = settings.pictures();
        chestBackgrounds = settings.chestBackgrounds();
        ResourcePacks.Mode wanted;
        try {
            wanted = ResourcePacks.Mode.valueOf(settings.mode().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            owner.getLogger().warning(settings.source() + ": \"" + settings.mode()
                    + "\" is not off, send or external; the resource pack stays off.");
            wanted = ResourcePacks.Mode.OFF;
        }
        if (wanted != ResourcePacks.Mode.OFF && !Features.itemModel()) {
            owner.getLogger().warning(settings.source() + ": the resource pack needs a 1.21.4 or newer server; it"
                    + " stays off.");
            wanted = ResourcePacks.Mode.OFF;
        }
        ResourcePacks.Mode was = mode;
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
        String line = settings.prompt() == null ? "" : settings.prompt().trim();
        prompt = line.isEmpty() ? null : net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
                .legacySection().serialize(net.exylia.lib.text.Text.of(line).build());
        if (wanted == ResourcePacks.Mode.SEND) {
            if (http == null || settings.port() != port) {
                stopServer();
                port = settings.port();
                startServer(owner);
            }
            if (url.isEmpty()) {
                owner.getLogger().warning(settings.source() + ": the resource pack is send but its url is empty;"
                        + " it is served on port " + port + " and offered to nobody until it is set.");
            }
        } else {
            stopServer();
            port = settings.port();
            if (was == ResourcePacks.Mode.SEND) {
                // Taken off whoever was sent it: they are drawn the vanilla way again.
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
                    UUID id = event.getPlayer().getUniqueId();
                    SENT.remove(id);
                    LOADED.remove(id);
                    REFUSED.remove(id);
                }
            }, owner);
        }
        if (wanted != ResourcePacks.Mode.OFF) {
            if (moved && wanted == ResourcePacks.Mode.SEND) {
                SENT.clear();
            }
            if (toggled) {
                current = null;
            }
            rebuildSoon();
        }
    }

    /** Stops serving, on shutdown. */
    public static synchronized void stop() {
        stopServer();
        mode = ResourcePacks.Mode.OFF;
        current = null;
        SENT.clear();
        LOADED.clear();
        REFUSED.clear();
    }

    // ------------------------------------------------------------------ contributors

    public static void contribute(String id, PackContributor contributor) {
        CONTRIBUTORS.put(id, contributor);
        rebuildSoon();
    }

    public static void withdraw(String id) {
        if (CONTRIBUTORS.remove(id) != null) {
            rebuildSoon();
        }
    }

    public static List<String> contributors() {
        return List.copyOf(CONTRIBUTORS.keySet());
    }

    // ------------------------------------------------------------------ reads

    public static ResourcePacks.Mode mode() {
        return mode;
    }

    public static @Nullable String hash() {
        Built built = current;
        return built == null ? null : built.hash();
    }

    public static int size() {
        Built built = current;
        return built == null ? 0 : built.zip().length;
    }

    public static int glyphCount() {
        Built built = current;
        return built == null ? 0 : built.glyphs().size();
    }

    public static List<String> report() {
        Built built = current;
        return built == null ? List.of() : built.report();
    }

    /** The zip {@code external} writes. */
    public static File file() {
        return new File(folder(), "pack.zip");
    }

    private static File folder() {
        Plugin owner = library;
        return owner == null ? new File("plugins/ExyliaLib") : owner.getDataFolder();
    }

    /** How many online players have the current pack. */
    public static int holders() {
        int count = 0;
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (has(player)) {
                count++;
            }
        }
        return count;
    }

    /** Whether a player's client has the current pack. */
    public static boolean has(Player player) {
        Built built = current;
        if (built == null) {
            return false;
        }
        return switch (mode) {
            case OFF -> false;
            case SEND -> built.hash().equals(LOADED.get(player.getUniqueId()));
            case EXTERNAL -> modern(player) && !REFUSED.contains(player.getUniqueId());
        };
    }

    /** Whether a player has the current pack, and it holds this asset at this fingerprint. */
    public static boolean holds(Player player, String key, String fingerprint) {
        Built built = current;
        return built != null && fingerprint.equals(built.assets().get(key)) && has(player);
    }

    /** Whether the current pack holds this asset at this fingerprint, whoever has it. */
    public static boolean built(String key, String fingerprint) {
        Built built = current;
        return built != null && fingerprint.equals(built.assets().get(key));
    }

    public static @Nullable PackGlyph glyph(String key) {
        Built built = current;
        return built == null ? null : built.glyphs().get(key);
    }

    public static @Nullable PackGlyph glyph(Player player, String key) {
        Built built = current;
        return built == null || !has(player) ? null : built.glyphs().get(key);
    }

    /**
     * Characters of the {@code exylia:ui} font that move what follows {@code pixels} font pixels (left when
     * negative), or an empty string when the pack has no spaces.
     */
    public static String shift(int pixels) {
        Built built = current;
        return built == null ? "" : shift(built.spaces(), pixels);
    }

    static String shift(Map<Integer, String> spaces, int pixels) {
        if (spaces.isEmpty() || pixels == 0) return "";
        StringBuilder out = new StringBuilder();
        int sign = pixels < 0 ? -1 : 1;
        int left = Math.abs(pixels);
        for (int step = WIDEST_SPACE; step >= 1; step >>= 1) {
            String one = spaces.get(sign * step);
            if (one == null) continue;
            while (left >= step) {
                out.append(one);
                left -= step;
            }
        }
        return out.toString();
    }

    /** A Java client of 1.21.4 or newer: one that reads item models. */
    static boolean modern(Player player) {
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
        UUID player = event.getPlayer().getUniqueId();
        PlayerResourcePackStatusEvent.Status status = event.getStatus();
        boolean ours = PACK_ID.equals(event.getID());
        switch (status) {
            case SUCCESSFULLY_LOADED -> {
                REFUSED.remove(player);
                String sent = SENT.get(player);
                if (ours && sent != null) {
                    LOADED.put(player, sent);
                }
            }
            case ACCEPTED, DOWNLOADED -> {
            }
            case DECLINED, FAILED_DOWNLOAD, INVALID_URL, FAILED_RELOAD, DISCARDED -> {
                REFUSED.add(player);
                if (ours) {
                    LOADED.remove(player);
                }
            }
            default -> {
                if (ours) {
                    LOADED.remove(player);
                }
            }
        }
    }

    /** Offers the current pack to a player who has not been offered it, on their thread. */
    private static void offer(Player player) {
        Built built = current;
        if (mode != ResourcePacks.Mode.SEND || built == null || url.isEmpty() || http == null || !modern(player)) {
            return;
        }
        if (built.hash().equals(SENT.get(player.getUniqueId()))) {
            return;
        }
        SENT.put(player.getUniqueId(), built.hash());
        player.addResourcePack(PACK_ID, url + "/" + built.hash() + ".zip", built.sha1(), prompt, false);
    }

    // ------------------------------------------------------------------ building

    /** Builds the pack again once contributors stop changing for a couple of seconds. Safe from any thread. */
    public static void rebuildSoon() {
        Plugin owner = library;
        if (mode == ResourcePacks.Mode.OFF || owner == null || !owner.isEnabled()) {
            return;
        }
        long mine = GENERATION.incrementAndGet();
        Tasks.of(owner).runAsyncLater(SETTLE_TICKS, () -> {
            if (GENERATION.get() == mine) {
                build(owner);
            }
        });
    }

    /** Writes every contributor into one pack. Pure: the same contributors give the same bytes. */
    static Built assemble(Map<String, PackContributor> contributors) {
        Output out = new Output();
        for (Map.Entry<String, PackContributor> entry : contributors.entrySet()) {
            out.contributor = entry.getKey();
            try {
                entry.getValue().write(out);
            } catch (RuntimeException | LinkageError failure) {
                out.report("failed: " + failure);
            }
        }
        out.contributor = "";
        Map<String, PackGlyph> glyphs = out.fonts();
        out.files.put("pack.mcmeta", PackZip.mcmeta("Exylia"));
        byte[] zip = PackZip.zip(out.files, "Exylia");
        byte[] sha1 = PackZip.sha1(zip);
        return new Built(zip, sha1, HexFormat.of().formatHex(sha1), Map.copyOf(out.files),
                Map.copyOf(out.assets), Map.copyOf(glyphs), Map.copyOf(out.spaces), List.copyOf(out.report));
    }

    private static synchronized void build(Plugin owner) {
        if (mode == ResourcePacks.Mode.OFF) {
            return;
        }
        try {
            Built built = assemble(CONTRIBUTORS);
            Built before = current;
            if (before != null && before.hash().equals(built.hash())) {
                return;
            }
            current = built;
            owner.getLogger().info("Resource pack: " + built.files().size() + " files, " + built.glyphs().size()
                    + " pictures, " + built.zip().length / 1024 + " KB (" + built.hash().substring(0, 8) + ")");
            if (mode == ResourcePacks.Mode.EXTERNAL) {
                write(owner, built);
            }
            if (mode == ResourcePacks.Mode.SEND) {
                // Everybody offered the old one gets the new one; it replaces the old by its id.
                for (Player player : Bukkit.getOnlinePlayers()) {
                    Tasks.of(owner).runAtEntity(player, () -> offer(player));
                }
            }
        } catch (RuntimeException | LinkageError failure) {
            owner.getLogger().log(Level.WARNING, "The resource pack could not be built.", failure);
        }
    }

    // ------------------------------------------------------------------ external

    private static void write(Plugin owner, Built built) {
        try {
            File zip = file();
            atomically(zip, built.zip());
            // The name the model pack was written under (1.728.0): kept up to date where a server already uses it.
            File legacy = new File(folder(), "model-pack.zip");
            if (legacy.isFile()) {
                atomically(legacy, built.zip());
            }
            Path unzipped = new File(folder(), "pack").toPath();
            replaceFolder(unzipped, built.files());
            Plugin nexo = Bukkit.getPluginManager().getPlugin("Nexo");
            if (nexo != null) {
                Path external = nexo.getDataFolder().toPath().resolve("pack").resolve("external_packs")
                        .resolve("ExyliaLib");
                replaceFolder(external, built.files());
                owner.getLogger().info("Resource pack: copied into " + external + "; run /nexo reload pack to send"
                        + " it with Nexo's pack.");
            } else {
                owner.getLogger().info("Resource pack: written to " + zip + " and " + unzipped + ". ItemsAdder: add"
                        + " that folder under resource-pack.zip.merge_other_plugins_resourcepacks_folders; Oraxen,"
                        + " CraftEngine or your own pack: merge its assets/exylia folder.");
            }
        } catch (IOException | RuntimeException failure) {
            owner.getLogger().warning("The resource pack could not be written: " + failure.getMessage());
        }
    }

    private static void atomically(File target, byte[] bytes) throws IOException {
        Files.createDirectories(target.getParentFile().toPath());
        File temporary = new File(target.getParentFile(), target.getName() + ".tmp");
        Files.write(temporary.toPath(), bytes);
        Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    /** Replaces a folder the library owns with the pack's files. */
    static void replaceFolder(Path folder, Map<String, byte[]> files) throws IOException {
        if (Files.isDirectory(folder)) {
            try (Stream<Path> walk = Files.walk(folder)) {
                for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(path);
                }
            }
        }
        for (Map.Entry<String, byte[]> file : new TreeMap<>(files).entrySet()) {
            Path target = folder.resolve(file.getKey()).normalize();
            if (!target.startsWith(folder)) {
                continue;
            }
            Files.createDirectories(target.getParent());
            Files.write(target, file.getValue());
        }
    }

    // ------------------------------------------------------------------ serving

    private static void startServer(Plugin owner) {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
            ExecutorService threads = Executors.newFixedThreadPool(2, runnable -> {
                Thread thread = new Thread(runnable, "ExyliaLib resource pack");
                thread.setDaemon(true);
                return thread;
            });
            server.setExecutor(threads);
            server.createContext("/", PackServer::serve);
            server.start();
            http = server;
            httpThreads = threads;
        } catch (IOException | RuntimeException | LinkageError failure) {
            owner.getLogger().warning("The resource pack cannot be served on port " + port + ": "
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
