package examples;

import net.exylia.lib.text.Palette;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Runs the two source-launched tools of {@code tools/}, so neither can rot unnoticed. */
class DeveloperToolsTest {

    private static String run(String... args) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx512m"));
        command.addAll(List.of(args));
        Result result = execute(command);
        assertEquals(0, result.exit(), result.output());
        return result.output();
    }

    private record Result(int exit, String output) {
    }

    private static Result execute(List<String> command) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes());
        return new Result(process.waitFor(), output);
    }

    private static Result check(Path library) throws IOException, InterruptedException {
        return execute(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx512m",
                "tools/catalog/Catalog.java", "--lib", library.toString(), "--check"));
    }

    private static void copy(Path from, Path to) throws IOException {
        try (Stream<Path> files = Files.walk(from)) {
            for (Path file : files.toList()) {
                Path target = to.resolve(from.relativize(file).toString());
                if (Files.isDirectory(file)) Files.createDirectories(target);
                else {
                    Files.createDirectories(target.getParent());
                    Files.copy(file, target);
                }
            }
        }
    }

    @Test
    @DisplayName("docs/index.md and tasks.md match the source")
    void catalogueIsCurrent() throws Exception {
        run("tools/catalog/Catalog.java", "--lib", ".", "--check");
    }

    @Test
    @DisplayName("the check survives a signature or Javadoc change and fails on a new entry point without docs")
    void checkIsAboutTheIndex(@TempDir Path library) throws Exception {
        for (String part : List.of("src/main/java", "docs", "tools", "src/test/java/examples")) {
            copy(Path.of(part), library.resolve(part));
        }
        Path teleports = library.resolve("src/main/java/net/exylia/lib/util/teleport/Teleports.java");
        String source = Files.readString(teleports).stripTrailing();
        Files.writeString(teleports, source.substring(0, source.length() - 1)
                + "\n    /** Changed wording. */\n    public static int probe(int added) { return added; }\n}\n");
        Result changed = check(library);
        assertEquals(0, changed.exit(), changed.output());

        Files.writeString(teleports.resolveSibling("Undocumented.java"), """
                package net.exylia.lib.util.teleport;

                public final class Undocumented {
                    private Undocumented() {
                    }

                    public static void go() {
                    }
                }
                """);
        Result added = check(library);
        assertEquals(1, added.exit(), added.output());
        assertTrue(added.output().contains("no-doc net.exylia.lib.util.teleport.Undocumented"), added.output());
        assertTrue(added.output().contains("no-since net.exylia.lib.util.teleport.Undocumented"), added.output());
    }

    @Test
    @DisplayName("no link in docs/ or AGENTS.md points at a missing file")
    void noDeadLinks() throws IOException {
        Pattern link = Pattern.compile("\\]\\(([^)\\s#:]+\\.md)(#[^)]*)?\\)");
        List<Path> files = new ArrayList<>(List.of(Path.of("AGENTS.md")));
        try (Stream<Path> docs = Files.walk(Path.of("docs"))) {
            docs.filter(file -> file.toString().endsWith(".md")).forEach(files::add);
        }
        List<String> dead = new ArrayList<>();
        for (Path file : files) {
            Matcher found = link.matcher(Files.readString(file));
            while (found.find()) {
                if (!Files.exists(file.resolveSibling(found.group(1)))) dead.add(file + " -> " + found.group(1));
            }
        }
        assertEquals(List.of(), dead);
    }

    @Test
    @DisplayName("every lint rule still finds its bad case and ignores its good one")
    void lintRules() throws Exception {
        run("tools/lint/LintLib.java", "--self-test");
    }

    @Test
    @DisplayName("every lint rule points at a module doc that exists")
    void lintDocsExist() throws IOException {
        for (String line : Files.readAllLines(Path.of("tools/lint/rules.tsv"))) {
            if (line.startsWith("#") || line.isBlank()) continue;
            assertTrue(Files.exists(Path.of(line.split("\t")[3])), line);
        }
    }

    @Test
    @DisplayName("the palette the lint knows is the library's")
    void lintPalette() throws Exception {
        Matcher entry = Pattern.compile("Map\\.entry\\(\"(#[0-9a-f]{6})\", \"(\\w+)\"\\)")
                .matcher(Files.readString(Path.of("tools/lint/LintLib.java")));
        int seen = 0;
        while (entry.find()) {
            seen++;
            String accessor = Pattern.compile("_(\\w)").matcher(entry.group(2)).replaceAll(m -> m.group(1).toUpperCase());
            assertEquals(entry.group(1), Palette.class.getMethod(accessor).invoke(new Palette()), entry.group(2));
        }
        assertEquals(17, seen);
    }
}
