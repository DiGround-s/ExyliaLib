package net.exylia.lib.imports.internal;

import net.exylia.lib.imports.ImportContext;
import net.exylia.lib.imports.ImportPlan;
import net.exylia.lib.imports.ImportRun;
import net.exylia.lib.imports.ImportSource;
import net.exylia.lib.imports.Imports;
import net.exylia.lib.log.Logs;
import net.exylia.lib.task.Tasks;
import net.exylia.lib.text.Phrases;
import net.exylia.lib.text.Prefixes;
import net.exylia.lib.text.Text;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.logging.Level;

/**
 * One plugin's imports: its sources and the flow around them.
 *
 * <p>One import at a time per plugin, read and written on the async pool; the
 * screens live in {@link ImportMenu}.
 */
public final class ImportRuntime {

    static final String AUDIT = "import";
    private static final int PRINTED = 10;
    private static final long PROGRESS_EVERY_MS = 3000;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private static final Map<String, ImportRuntime> BY_PLUGIN = new ConcurrentHashMap<>();

    private final Plugin plugin;
    private final Map<String, ImportSource> sources = new LinkedHashMap<>();
    private final AtomicBoolean busy = new AtomicBoolean();
    private volatile @Nullable String permission;
    private volatile @Nullable String root;
    private volatile @Nullable Consumer<Player> back;

    private ImportRuntime(Plugin plugin) {
        this.plugin = plugin;
    }

    public static @NotNull ImportRuntime of(@NotNull Plugin plugin) {
        return BY_PLUGIN.computeIfAbsent(plugin.getName(), name -> {
            Logs.of(plugin).action(AUDIT, "HOPPER");
            return new ImportRuntime(plugin);
        });
    }

    static @Nullable ImportRuntime find(@NotNull String pluginName) {
        return BY_PLUGIN.get(pluginName);
    }

    public static void release(@NotNull Plugin plugin) {
        BY_PLUGIN.remove(plugin.getName());
    }

    // ---------------------------------------------------------------- setup

    public void permission(@NotNull String node) {
        permission = node;
    }

    public void root(@NotNull String root) {
        this.root = root.startsWith("/") ? root.substring(1) : root;
    }

    public void back(@NotNull Consumer<Player> back) {
        this.back = back;
    }

    public void source(@NotNull ImportSource source) {
        synchronized (sources) {
            sources.put(source.id(), source);
        }
    }

    public @NotNull List<ImportSource> sources() {
        synchronized (sources) {
            return List.copyOf(sources.values());
        }
    }

    Plugin plugin() {
        return plugin;
    }

    @Nullable Consumer<Player> backTo() {
        return back;
    }

    @Nullable ImportSource source(@NotNull String raw) {
        String key = raw.trim().toLowerCase(Locale.ROOT).replace(" ", "");
        synchronized (sources) {
            ImportSource exact = sources.get(key);
            if (exact != null) return exact;
            for (ImportSource source : sources.values()) {
                if (source.name().equalsIgnoreCase(key) || source.folder().equalsIgnoreCase(key)) return source;
            }
        }
        return null;
    }

    boolean allowed(@NotNull CommandSender sender) {
        if (sender instanceof ConsoleCommandSender) return true;
        String node = permission;
        return node == null ? sender.isOp() : sender.hasPermission(node);
    }

    String root() {
        String set = root;
        if (set != null) return set;
        String name = plugin.getName().toLowerCase(Locale.ROOT);
        if (name.startsWith("exylia") && name.length() > 6) name = name.substring(6);
        return name + "admin";
    }

    /** {@code plugins/<folder>} of a source. */
    Path folder(@NotNull ImportSource source) {
        return plugins().resolve(source.folder());
    }

    private Path plugins() {
        return plugin.getDataFolder().toPath().toAbsolutePath().getParent();
    }

    private Path imports() {
        return plugin.getDataFolder().toPath().resolve("imports");
    }

    // ---------------------------------------------------------------- flow

    public void open(@NotNull Player player) {
        if (!allowed(player)) {
            send(player, refusal(Phrases.tr("{error}You may not import here.")));
            return;
        }
        ImportMenu.sources(player, this);
    }

    public void command(@NotNull CommandSender sender, @NotNull String raw, @Nullable String option) {
        if (!allowed(sender)) {
            send(sender, refusal(Phrases.tr("{error}You may not import here.")));
            return;
        }
        ImportSource source = source(raw);
        if (source == null) {
            send(sender, refusal(Phrases.tr("{error}No source called {highlight}{0}{error}. Sources: {letters}{1}",
                    Text.escape(raw), String.join(", ", sources().stream().map(ImportSource::id).toList()))));
            return;
        }
        String flag = option == null ? "" : option.trim().toLowerCase(Locale.ROOT).replaceFirst("^--", "-");
        Imports.Mode mode = switch (flag) {
            case "" -> Imports.Mode.PREVIEW;
            case "-dry" -> Imports.Mode.DRY;
            case "-confirm" -> Imports.Mode.CONFIRMED;
            default -> null;
        };
        if (mode == null) {
            send(sender, refusal(Phrases.tr("{error}Unknown option {highlight}{0}{error}: use {letters}-dry {error}or {letters}-confirm{error}.",
                    Text.escape(option))));
            return;
        }
        run(sender, source.id(), mode);
    }

    public void run(@NotNull CommandSender sender, @NotNull String id, @NotNull Imports.Mode mode) {
        ImportSource source = source(id);
        if (source == null) {
            send(sender, refusal(Phrases.tr("{error}No source called {highlight}{0}{error}. Sources: {letters}{1}",
                    Text.escape(id), String.join(", ", sources().stream().map(ImportSource::id).toList()))));
            return;
        }
        if (!busy.compareAndSet(false, true)) {
            send(sender, refusal(Phrases.tr("{error}Another import is running. Wait for it to finish.")));
            return;
        }
        send(sender, plain(Phrases.tr("{letters}Reading {highlight}{0}{letters}…", source.name())));
        async(() -> read(source)).whenComplete((plan, failed) -> {
            if (failed != null) {
                busy.set(false);
                failure(sender, source, failed);
                return;
            }
            report(source, plan, null);
            if (plan.empty()) {
                busy.set(false);
                send(sender, refusal(Phrases.tr("{warning}Nothing to import from {highlight}{0}{warning}.", source.name())));
                plan.notes().forEach(note -> send(sender, plain("  {letters_black}· {muted}" + Text.escape(note))));
                return;
            }
            switch (mode) {
                case CONFIRMED -> write(sender, source, plan);
                case DRY -> {
                    busy.set(false);
                    print(sender, source, plan);
                }
                case PREVIEW -> {
                    busy.set(false);
                    if (sender instanceof Player player) {
                        ImportMenu.preview(player, this, source, plan);
                    } else {
                        print(sender, source, plan);
                    }
                }
            }
        });
    }

    /** The admin confirmed on the preview screen. */
    void confirmed(@NotNull Player player, @NotNull ImportSource source, @NotNull ImportPlan plan) {
        if (!allowed(player)) return;
        if (!busy.compareAndSet(false, true)) {
            send(player, refusal(Phrases.tr("{error}Another import is running. Wait for it to finish.")));
            return;
        }
        write(player, source, plan);
    }

    ImportPlan read(ImportSource source) throws Exception {
        return source.reader().read(new ImportContext(plugin, folder(source), plugins()));
    }

    /** Writes the plan; {@code busy} is held by the caller and released here. */
    private void write(CommandSender sender, ImportSource source, ImportPlan plan) {
        send(sender, plain(Phrases.tr("{letters}Importing from {highlight}{0}{letters}…", source.name())));
        Run run = new Run(sender, LocalDateTime.now().format(STAMP));
        async(() -> {
            plan.writer().write(run);
            return null;
        }).whenComplete((nothing, failed) -> {
            busy.set(false);
            if (failed != null) {
                failure(sender, source, failed);
                report(source, plan, run);
                return;
            }
            done(source, sender);
            report(source, plan, run);
            send(sender, "[sound:ENTITY_EXPERIENCE_ORB_PICKUP|0.7|1.0]" + prefix()
                    + Phrases.tr("{success}Imported from {highlight}{0}{success}.", source.name()));
            run.written.forEach((label, count) -> send(sender,
                    "  {letters_black}· {letters}" + Text.escape(label) + "{letters_black}: {info}" + count));
            run.notes.forEach(note -> send(sender, "  {letters_black}· {muted}" + Text.escape(note)));
            if (Bukkit.getPluginManager().isPluginEnabled(source.folder())) {
                send(sender, plain(Phrases.tr("{letters_black}Once you are happy with it, remove {letters}{0} {letters_black}from the server.",
                        source.name())));
            }
            Logs.of(plugin).record(AUDIT, sender, source.name() + ": " + summary(run.written));
        });
    }

    private void print(CommandSender sender, ImportSource source, ImportPlan plan) {
        send(sender, plain(Phrases.tr("{highlight}{0} {letters_black}» {letters}what an import would bring:", source.name())));
        for (ImportPlan.Count count : plan.found()) {
            send(sender, "  {letters_black}· {letters}" + Text.escape(count.label()) + "{letters_black}: {info}" + count.count());
        }
        if (!plan.skipped().isEmpty()) {
            send(sender, plain(Phrases.tr("{warning}Left out{letters_black}: {warning}{0}", plan.skipped().size())));
            plan.skipped().stream().limit(PRINTED).forEach(line -> send(sender, "  {letters_black}· {muted}" + Text.escape(line)));
        }
        plan.notes().forEach(note -> send(sender, "  {letters_black}· {muted}" + Text.escape(note)));
        send(sender, plain(Phrases.tr("{letters_black}Full list: {letters}{0}", reportName(source))));
        long before = importedAt(source.id());
        if (before > 0) send(sender, plain(Phrases.tr("{warning}Imported here before; running it again keeps what is already here.")));
        send(sender, plain(Phrases.tr("{letters_black}Import it with {letters}/{0} import {1} -confirm", root(), source.id())));
    }

    private void failure(CommandSender sender, ImportSource source, Throwable failed) {
        Throwable cause = failed instanceof CompletionException && failed.getCause() != null ? failed.getCause() : failed;
        if (cause instanceof NoSuchFileException missing) {
            send(sender, refusal(Phrases.tr("{error}{0} was not found here: {letters}plugins/{1}",
                    source.name(), Text.escape(missing.getMessage()))));
            return;
        }
        send(sender, refusal(Phrases.tr("{error}The import from {0} failed: {letters}{1}",
                source.name(), Text.escape(String.valueOf(cause.getMessage())))));
        plugin.getLogger().log(Level.WARNING, "Import from " + source.name() + " failed", cause);
    }

    // ---------------------------------------------------------------- files

    /** {@code imports/<source>.txt}: everything found, left out and written. */
    private void report(ImportSource source, ImportPlan plan, @Nullable Run run) {
        List<String> lines = new ArrayList<>();
        lines.add("# Import from " + source.name() + " (plugins/" + source.folder() + "), " + LocalDateTime.now());
        lines.add("");
        lines.add("Found:");
        plan.found().forEach(count -> lines.add("  " + count.label() + ": " + count.count()));
        if (!plan.notes().isEmpty()) {
            lines.add("");
            lines.add("Notes:");
            plan.notes().forEach(note -> lines.add("  " + note));
        }
        lines.add("");
        lines.add("Left out (" + plan.skipped().size() + "):");
        plan.skipped().forEach(line -> lines.add("  " + line));
        if (run != null) {
            lines.add("");
            lines.add("Written:");
            run.written.forEach((label, count) -> lines.add("  " + label + ": " + count));
            run.notes.forEach(note -> lines.add("  " + note));
        }
        try {
            Files.createDirectories(imports());
            Files.write(imports().resolve(source.id() + ".txt"), lines, StandardCharsets.UTF_8);
        } catch (IOException failed) {
            plugin.getLogger().log(Level.WARNING, "Could not write the import report for " + source.name(), failed);
        }
    }

    String reportName(ImportSource source) {
        return "plugins/" + plugin.getName() + "/imports/" + source.id() + ".txt";
    }

    public long importedAt(@NotNull String source) {
        Path file = imports().resolve("done.yml");
        if (!Files.isRegularFile(file)) return -1;
        return YamlConfiguration.loadConfiguration(file.toFile()).getLong(source.toLowerCase(Locale.ROOT), -1);
    }

    private synchronized void done(ImportSource source, CommandSender sender) {
        Path file = imports().resolve("done.yml");
        try {
            Files.createDirectories(imports());
            YamlConfiguration yaml = Files.isRegularFile(file) ? YamlConfiguration.loadConfiguration(file.toFile()) : new YamlConfiguration();
            yaml.set(source.id(), System.currentTimeMillis());
            yaml.save(file.toFile());
        } catch (IOException failed) {
            plugin.getLogger().log(Level.WARNING, "Could not remember the import from " + source.name(), failed);
        }
    }

    private static String summary(Map<String, Long> written) {
        if (written.isEmpty()) return "nothing written";
        List<String> parts = new ArrayList<>();
        written.forEach((label, count) -> parts.add(label + " " + count));
        return String.join(", ", parts);
    }

    // ---------------------------------------------------------------- run

    /** The writer's handle. */
    private final class Run implements ImportRun {

        private final CommandSender sender;
        private final String stamp;
        final Map<String, Long> written = new LinkedHashMap<>();
        final List<String> notes = new ArrayList<>();
        private long lastProgress = System.currentTimeMillis();

        Run(CommandSender sender, String stamp) {
            this.sender = sender;
            this.stamp = stamp;
        }

        @Override
        public @NotNull Plugin plugin() {
            return plugin;
        }

        @Override
        public @NotNull CommandSender sender() {
            return sender;
        }

        @Override
        public synchronized void progress(long done, long total) {
            long now = System.currentTimeMillis();
            if (done < total && now - lastProgress < PROGRESS_EVERY_MS) return;
            lastProgress = now;
            send(sender, plain(Phrases.tr("{letters_black}Imported {info}{0}{letters_black}/{info}{1}", done, total)));
        }

        @Override
        public @Nullable Path backup(@NotNull Path file) throws IOException {
            if (!Files.exists(file)) return null;
            Path base = plugins();
            Path absolute = file.toAbsolutePath();
            Path relative = absolute.startsWith(base) ? base.relativize(absolute) : absolute.getFileName();
            Path copy = imports().resolve("backup").resolve(stamp).resolve(relative);
            Files.createDirectories(copy.getParent());
            Files.copy(absolute, copy, StandardCopyOption.REPLACE_EXISTING);
            return copy;
        }

        @Override
        public synchronized void wrote(@NotNull String label, long count) {
            written.merge(label, count, Long::sum);
        }

        @Override
        public synchronized void note(@NotNull String note) {
            notes.add(note);
        }

        @Override
        public void global(@NotNull Runnable work) throws Exception {
            global(() -> {
                work.run();
                return null;
            });
        }

        @Override
        public <T> T global(@NotNull Callable<T> work) throws Exception {
            if (Bukkit.isPrimaryThread() && !net.exylia.lib.platform.Platform.isFolia()) return work.call();
            CompletableFuture<T> answer = new CompletableFuture<>();
            Tasks.of(plugin).run(() -> {
                try {
                    answer.complete(work.call());
                } catch (Throwable failed) {
                    answer.completeExceptionally(failed);
                }
            });
            try {
                return answer.join();
            } catch (CompletionException failed) {
                Throwable cause = failed.getCause();
                if (cause instanceof Exception exception) throw exception;
                throw failed;
            }
        }
    }

    // ---------------------------------------------------------------- helpers

    @FunctionalInterface
    interface Blocking<T> {
        T get() throws Exception;
    }

    <T> CompletableFuture<T> async(Blocking<T> work) {
        CompletableFuture<T> done = new CompletableFuture<>();
        Tasks.of(plugin).runAsync(() -> {
            try {
                done.complete(work.get());
            } catch (Throwable failed) {
                done.completeExceptionally(failed);
            }
        });
        return done;
    }

    private String prefix() {
        return Prefixes.get(plugin) == null ? "" : "%prefix% ";
    }

    String plain(String line) {
        return prefix() + line;
    }

    String refusal(String line) {
        return "[sound:ENTITY_VILLAGER_NO|0.7|1.0]" + prefix() + line;
    }

    void send(CommandSender sender, String line) {
        if (sender instanceof Player player && !player.isOnline()) return;
        Text.from(plugin, line).send(sender);
    }
}
