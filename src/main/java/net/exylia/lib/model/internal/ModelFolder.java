package net.exylia.lib.model.internal;

import net.exylia.lib.model.Model;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * One plugin's {@code models} folder, read when it changes.
 *
 * <p>Every {@code .bbmodel} is a model named after its file. A Bedrock or
 * GeckoLib animation file beside it named after the model &mdash;
 * {@code golem.animation.json}, {@code golem.json} &mdash; adds its animations
 * to it. The folder is looked at again at most once a second, by its files'
 * names, sizes and times, so editing a model in Blockbench and saving it is
 * the whole reload.
 */
@ApiStatus.Internal
public final class ModelFolder {

    private static final long LOOK_EVERY_MS = 1_000;

    private final File folder;
    private final Consumer<String> problems;
    private volatile Map<String, Model> models = Map.of();
    private volatile long signature = Long.MIN_VALUE;
    private volatile long lookedAt;
    /** What each file gave, kept while neither it nor its animation files change: a reload reads only what is new. */
    private Map<String, Loaded> kept = Map.of();

    public ModelFolder(File folder, Consumer<String> problems) {
        this.folder = folder;
        this.problems = problems;
    }

    public File folder() {
        return folder;
    }

    /** Every model, reading the folder again when it changed. */
    public Map<String, Model> models() {
        refresh(false);
        return models;
    }

    public @Nullable Model model(String name) {
        return models().get(name.trim().toLowerCase(Locale.ROOT));
    }

    /**
     * Reads the folder again now.
     *
     * @param force whether to read it even when nothing seems to have changed
     * @return how many models it holds
     */
    public synchronized int refresh(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - lookedAt < LOOK_EVERY_MS) {
            return models.size();
        }
        lookedAt = now;
        long current = signature();
        if (!force && current == signature) {
            return models.size();
        }
        signature = current;
        models = Collections.unmodifiableMap(load());
        // The resource pack, when there is one, follows the files.
        PackRuntime.rebuildSoon();
        return models.size();
    }

    private File[] files() {
        File[] files = folder.listFiles((dir, name) -> {
            String lower = name.toLowerCase(Locale.ROOT);
            return lower.endsWith(".bbmodel") || lower.endsWith(".json");
        });
        if (files == null) {
            return new File[0];
        }
        Arrays.sort(files);
        return files;
    }

    private long signature() {
        long signature = 17;
        for (File file : files()) {
            signature = signature * 31 + file.getName().hashCode();
            signature = signature * 31 + file.lastModified();
            signature = signature * 31 + file.length();
        }
        return signature;
    }

    /**
     * Every model whose files changed read on all cores (a pet plugin ships hundreds) and the rest as they were,
     * kept and reported in the files' order.
     */
    private Map<String, Model> load() {
        File[] files = files();
        Map<Boolean, List<File>> kinds = Arrays.stream(files)
                .collect(Collectors.partitioningBy(file -> file.getName().toLowerCase(Locale.ROOT).endsWith(".bbmodel")));
        Map<String, Loaded> before = kept;
        List<Loaded> read = kinds.get(true).parallelStream()
                .map(file -> {
                    String name = name(file);
                    List<File> animations = kinds.get(false).stream().filter(json -> animates(json, name)).toList();
                    long stamp = stamp(file);
                    for (File json : animations) {
                        stamp = stamp * 31 + stamp(json);
                    }
                    Loaded old = before.get(name);
                    return old != null && old.stamp() == stamp ? old : load(name, stamp, file, animations);
                })
                .toList();
        Map<String, Loaded> now = new HashMap<>();
        Map<String, Model> loaded = new LinkedHashMap<>();
        for (Loaded one : read) {
            one.said().forEach(problems);
            now.put(one.name(), one);
            if (one.model() != null) {
                loaded.put(one.name(), one.model());
            }
        }
        kept = now;
        return loaded;
    }

    private static long stamp(File file) {
        return (file.getName().hashCode() * 31L + file.lastModified()) * 31 + file.length();
    }

    private static String name(File file) {
        String lower = file.getName().toLowerCase(Locale.ROOT);
        return lower.substring(0, lower.length() - ".bbmodel".length());
    }

    /** Whether an animation file belongs to the model called {@code name}. */
    private static boolean animates(File json, String name) {
        String lower = json.getName().toLowerCase(Locale.ROOT);
        return lower.startsWith(name + ".");
    }

    /** What came of one file: its model unless it could not be read, and what there was to say about it. */
    private record Loaded(String name, long stamp, @Nullable Model model, List<String> said) {
    }

    private static Loaded load(String name, long stamp, File file, List<File> animations) {
        List<String> said = new ArrayList<>();
        String text = text(file, said::add);
        BbModelReader.Read read = text == null ? null : BbModelReader.read(text, file.getName(), true, said::add);
        if (read == null) {
            // Not kept as final: a file caught half written is read again.
            return new Loaded(name, Long.MIN_VALUE, null, said);
        }
        Map<String, Clip> clips = new LinkedHashMap<>(read.clips());
        for (File other : animations) {
            String json = text(other, said::add);
            if (json != null) {
                clips.putAll(BbModelReader.animations(json, other.getName(), read.rig(), said::add));
            }
        }
        return new Loaded(name, stamp, new Model(name, read.rig(), clips, said), said);
    }

    private static @Nullable String text(File file, Consumer<String> report) {
        try {
            return Files.readString(file.toPath(), StandardCharsets.UTF_8);
        } catch (IOException unreadable) {
            report.accept(file.getName() + " could not be read: " + unreadable.getMessage());
            return null;
        }
    }
}
