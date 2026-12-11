package net.exylia.lib.util.world.match;

import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * A finished world template: a folder with one sub-folder per dimension ({@code world/}, {@code nether/},
 * {@code the_end/}) and its metadata in {@code template.yml}. The library reads and writes the keys every template
 * has (id, kind, seed, format, uses, retired); everything else in the file belongs to the plugin that made it and is
 * read through {@link #data()}.
 *
 * <p>Only {@link #uses()} and {@link #retired()} change after it is made.
 *
 * @since 1.757.0
 */
public final class WorldTemplate {

    /** The metadata file in a template folder. */
    public static final String FILE = "template.yml";
    /** The prefix of each server's use count file in a template folder. */
    static final String USES = "uses-";
    /** The suffix of a use reserved across servers ({@code uses-<n>.claim}, one empty file per use). */
    static final String CLAIM = ".claim";

    private final YamlConfiguration yaml;
    private final String id;
    private final String kind;
    private final long seed;
    private final long created;
    private final int format;
    private final long bytes;
    private final int storedUses;
    private final Set<World.Environment> dimensions;
    volatile int uses;
    volatile boolean retired;
    volatile Path folder;

    private WorldTemplate(YamlConfiguration yaml, Path folder, Set<World.Environment> dimensions) {
        this.yaml = yaml;
        this.folder = folder;
        this.id = yaml.getString("id", folder.getFileName().toString());
        // ExyliaUhcCore wrote the kind as "size" before 1.757.0.
        this.kind = yaml.getString("kind", yaml.getString("size", ""));
        this.seed = yaml.getLong("seed");
        this.created = yaml.getLong("created");
        this.format = yaml.getInt("format", 1);
        this.bytes = yaml.getLong("bytes");
        this.storedUses = yaml.getInt("uses");
        this.retired = yaml.getBoolean("retired");
        this.dimensions = dimensions;
        this.uses = storedUses;
    }

    /** The folder a dimension is kept in inside a template: {@code world}, {@code nether} or {@code the_end}. */
    public static @NotNull String folderName(World.@NotNull Environment environment) {
        return switch (environment) {
            case NETHER -> "nether";
            case THE_END -> "the_end";
            default -> "world";
        };
    }

    /** Reads the template in {@code folder}. Blocking I/O. */
    public static @NotNull WorldTemplate load(@NotNull Path folder) throws IOException {
        YamlConfiguration yaml;
        try (Reader reader = Files.newBufferedReader(folder.resolve(FILE))) {
            yaml = YamlConfiguration.loadConfiguration(reader);
        }
        Set<World.Environment> dimensions = EnumSet.noneOf(World.Environment.class);
        for (World.Environment environment : new World.Environment[]{World.Environment.NORMAL, World.Environment.NETHER, World.Environment.THE_END}) {
            if (Files.isDirectory(folder.resolve(folderName(environment)))) dimensions.add(environment);
        }
        WorldTemplate template = new WorldTemplate(yaml, folder, dimensions);
        template.uses = template.storedUses + countedUses(folder);
        return template;
    }

    /**
     * A template being made: its common keys plus the plugin's own {@code data}, written into {@code folder} once
     * every dimension is in place.
     */
    static WorldTemplate create(Path folder, String id, String kind, long seed, int format, long bytes,
                                Set<World.Environment> dimensions, Map<String, Object> data) {
        YamlConfiguration yaml = new YamlConfiguration();
        data.forEach(yaml::set);
        yaml.set("format", format);
        yaml.set("id", id);
        yaml.set("kind", kind);
        yaml.set("seed", seed);
        yaml.set("created", System.currentTimeMillis());
        yaml.set("bytes", bytes);
        yaml.set("uses", 0);
        yaml.set("retired", false);
        return new WorldTemplate(yaml, folder, EnumSet.copyOf(dimensions));
    }

    public @NotNull String id() {
        return id;
    }

    /** What it was made for: the kind's id ({@code classic}, {@code 500}...). */
    public @NotNull String kind() {
        return kind;
    }

    public long seed() {
        return seed;
    }

    /** When it was made, in epoch ms. */
    public long created() {
        return created;
    }

    /** The kind's format when it was made; a kind retires templates older than its current format. */
    public int format() {
        return format;
    }

    /** Its size on disk when it was made, in bytes; 0 when not recorded. */
    public long bytes() {
        return bytes;
    }

    /** Matches played on it, every server together. */
    public int uses() {
        return uses;
    }

    public boolean retired() {
        return retired;
    }

    /** The dimensions it holds. */
    public @NotNull Set<World.Environment> dimensions() {
        return dimensions;
    }

    public boolean has(World.@NotNull Environment environment) {
        return dimensions.contains(environment);
    }

    /** Its folder. */
    public @NotNull Path folder() {
        return folder;
    }

    /** A dimension's world folder, or {@code null} when it does not hold that dimension. */
    public @Nullable Path folder(World.@NotNull Environment environment) {
        return has(environment) ? folder.resolve(folderName(environment)) : null;
    }

    /** The whole {@code template.yml}: the plugin's own keys sit beside the common ones. Do not change it. */
    public @NotNull ConfigurationSection data() {
        return yaml;
    }

    /** Writes {@code template.yml} into {@code into} through a temporary file, so a reader never sees half of it. */
    void save(Path into) throws IOException {
        yaml.set("retired", retired);
        Path tmp = into.resolve(FILE + ".tmp");
        Files.writeString(tmp, yaml.saveToString());
        Files.move(tmp, into.resolve(FILE), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    int storedUses() {
        return storedUses;
    }

    /** Every server's use count file added up, plus every reserved use. */
    static int countedUses(Path folder) {
        int total = 0;
        try (var files = Files.newDirectoryStream(folder, USES + "*")) {
            for (Path file : files) {
                String name = file.getFileName().toString();
                if (name.endsWith(".count")) total += readCount(file);
                else if (name.endsWith(CLAIM)) total++;
            }
        } catch (IOException unreadable) {
            // Not listable now: the next scan counts them.
        }
        return total;
    }

    static int readCount(Path file) {
        try {
            return Integer.parseInt(Files.readString(file).trim());
        } catch (IOException | NumberFormatException missing) {
            return 0;
        }
    }

    @Override
    public String toString() {
        return id + " (" + kind + ", seed " + seed + ", " + uses + " uses" + (retired ? ", retired" : "") + ")";
    }
}
