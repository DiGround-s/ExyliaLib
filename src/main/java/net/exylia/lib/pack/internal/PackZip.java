package net.exylia.lib.pack.internal;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import org.jetbrains.annotations.ApiStatus;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** The bytes of a resource pack: its {@code pack.mcmeta}, the zip and its SHA-1, the same for the same files. */
@ApiStatus.Internal
public final class PackZip {

    /** The namespace every Exylia asset lives under. */
    public static final String NAMESPACE = "exylia";
    /** 1.21.4, the oldest client the pack is for (item models). */
    public static final int PACK_FORMAT = 46;
    /** The newest format it says it supports: clients newer than it would call it outdated. */
    public static final int MAX_FORMAT = 99;
    private static final FileTime EPOCH = FileTime.fromMillis(315_532_800_000L);

    private PackZip() {
    }

    /** The {@code pack.mcmeta} of a pack for 1.21.4 and newer clients. */
    public static byte[] mcmeta(String description) {
        JsonObject range = new JsonObject();
        range.addProperty("min_inclusive", PACK_FORMAT);
        range.addProperty("max_inclusive", MAX_FORMAT);
        JsonObject pack = new JsonObject();
        pack.addProperty("pack_format", PACK_FORMAT);
        pack.add("supported_formats", range);
        // 1.21.9 and newer read these two instead.
        pack.addProperty("min_format", PACK_FORMAT);
        pack.addProperty("max_format", MAX_FORMAT);
        pack.addProperty("description", description);
        JsonObject root = new JsonObject();
        root.add("pack", pack);
        return json(root);
    }

    /** Pretty JSON without HTML escaping, as UTF-8. */
    public static byte[] json(JsonObject object) {
        return new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(object)
                .getBytes(StandardCharsets.UTF_8);
    }

    /**
     * The pack: every file sorted, every entry stamped with one time, so the same files always make the same bytes.
     * A {@code pack.mcmeta} among the files is kept; otherwise one is added.
     */
    public static byte[] zip(Map<String, byte[]> files, String description) {
        TreeMap<String, byte[]> sorted = new TreeMap<>(files);
        sorted.putIfAbsent("pack.mcmeta", mcmeta(description));
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
                for (Map.Entry<String, byte[]> file : sorted.entrySet()) {
                    ZipEntry entry = new ZipEntry(file.getKey());
                    entry.setLastModifiedTime(EPOCH);
                    entry.setCreationTime(EPOCH);
                    entry.setLastAccessTime(EPOCH);
                    zip.putNextEntry(entry);
                    zip.write(file.getValue());
                    zip.closeEntry();
                }
            }
            return bytes.toByteArray();
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
    }

    /** A SHA-1, as a resource pack is checked by. */
    public static byte[] sha1(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-1").digest(bytes);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
