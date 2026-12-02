package net.exylia.lib.imports;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * What a read found and how to write it: the preview the admin confirms.
 *
 * <pre>{@code
 * return ImportPlan.builder()
 *         .found("Crates", crates.size())
 *         .found("Players with keys", keys.size())
 *         .skipped("vote.yml: animation 'roulette' has no match here")
 *         .note("Crate holograms are not imported; place them again with /crates.")
 *         .writes(run -> write(crates, keys, run))
 *         .build();
 * }</pre>
 *
 * <p>Labels are in the server's language: the plugin passes its own words.
 * Notes and skipped lines are shown as typed (no colours are read from them),
 * so a file name with an {@code &} in it cannot restyle the screen.
 *
 * @since 1.706.0
 */
public final class ImportPlan {

    /** One count of the preview or the result. */
    public record Count(@NotNull String label, long count) {
    }

    private final List<Count> found;
    private final List<String> notes;
    private final List<String> skipped;
    private final @Nullable ImportWriter writer;

    private ImportPlan(Builder builder) {
        this.found = builder.found.entrySet().stream().map(e -> new Count(e.getKey(), e.getValue())).toList();
        this.notes = List.copyOf(builder.notes);
        this.skipped = List.copyOf(builder.skipped);
        this.writer = builder.writer;
    }

    /** Starts a plan. */
    public static @NotNull Builder builder() {
        return new Builder();
    }

    /** What the source holds that will be imported, in the order it was added. */
    public @NotNull List<Count> found() {
        return found;
    }

    /** What the admin should know before confirming. */
    public @NotNull List<String> notes() {
        return notes;
    }

    /** Every entry that is not imported, one line each, such as {@code vote.yml: reward 'x' has no item}. */
    public @NotNull List<String> skipped() {
        return skipped;
    }

    /** What runs on confirm, or {@code null} when there is nothing to write. */
    public @Nullable ImportWriter writer() {
        return writer;
    }

    /** Whether there is nothing to import: no writer, or nothing counted above zero. */
    public boolean empty() {
        return writer == null || found.stream().allMatch(count -> count.count() <= 0);
    }

    /** Builds a plan; not thread-safe, build it on the reading thread. */
    public static final class Builder {

        private final Map<String, Long> found = new LinkedHashMap<>();
        private final List<String> notes = new ArrayList<>();
        private final List<String> skipped = new ArrayList<>();
        private @Nullable ImportWriter writer;

        private Builder() {
        }

        /**
         * A count the preview shows: {@code Crates: 12}. The same label twice adds up.
         *
         * @param label what was found, in the server's language
         * @param count how many
         * @return this builder
         */
        public @NotNull Builder found(@NotNull String label, long count) {
            found.merge(Objects.requireNonNull(label, "label"), count, Long::sum);
            return this;
        }

        /**
         * Something the admin should know before confirming.
         *
         * @param note one line, plain text
         * @return this builder
         */
        public @NotNull Builder note(@NotNull String note) {
            notes.add(Objects.requireNonNull(note, "note"));
            return this;
        }

        /**
         * One entry that is not imported, and why.
         *
         * @param line one line, plain text, such as {@code crates/vote.yml: reward 'x' has no item}
         * @return this builder
         */
        public @NotNull Builder skipped(@NotNull String line) {
            skipped.add(Objects.requireNonNull(line, "line"));
            return this;
        }

        /**
         * What runs after the admin confirms.
         *
         * @param writer the write
         * @return this builder
         */
        public @NotNull Builder writes(@NotNull ImportWriter writer) {
            this.writer = Objects.requireNonNull(writer, "writer");
            return this;
        }

        /** The plan. */
        public @NotNull ImportPlan build() {
            return new ImportPlan(this);
        }
    }
}
