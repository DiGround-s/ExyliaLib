package net.exylia.lib.config;

import net.exylia.lib.config.internal.DefaultsMerge;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.JarURLConnection;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;

/**
 * What a plugin's test asserts about a catalogue's language files, so a translation can never drift from the base:
 *
 * <pre>{@code
 * assertEquals(List.of(), CatalogueCheck.problems(MyPlugin.class, "effects.yml", List.of("es", "fr", "pt", "ru", "tr"),
 *         Pattern.compile("(^|\\.)(name|description)$"), 40));
 * }</pre>
 *
 * <p>For {@code lang/<code>/<resource>} against {@code <resource>} in the jar: every key matching {@code text} is
 * translated and not blank, every key is one the base has, every token of the base line is still there and none
 * was added ({@code %placeholder%}, {@code {token}}, {@code <tag>}, {@code &x}, {@code [sound:...]}), and no line of
 * a description or lore is wider than {@code maxLine} visible characters.
 *
 * <p>Needs no server, only {@code paper-api} and this library on the test classpath.
 *
 * @since 1.534.0
 */
public final class CatalogueCheck {

    private static final Pattern TOKEN =
            Pattern.compile("%[^%\\s]+%|\\{[^{}\\s]+}|&[0-9a-fk-or]|</?[^<>\\s][^<>]*>|\\[sound:[^]]*]");
    private static final String BREAK = "<nl>";
    /** Text in every file of the ecosystem; {@code to} is where a back button leads. */
    private static final Set<String> TEXT_KEYS = Set.of("name", "title", "lore", "description", "to");

    private CatalogueCheck() {
    }

    /**
     * Every problem of a catalogue's language files, each naming language, file and key.
     *
     * @param anchor    a class packaged with the resources
     * @param resource  the base file in the jar, such as {@code effects.yml}
     * @param languages the language codes that must be packaged
     * @param text      which dotted keys hold text a player reads
     * @param maxLine   the widest line of a {@code description} or {@code lore}, in visible characters
     * @return the problems, empty when everything holds
     */
    public static @NotNull List<String> problems(@NotNull Class<?> anchor, @NotNull String resource,
                                                 @NotNull List<String> languages, @NotNull Pattern text, int maxLine) {
        return against(anchor, resource, resource, languages, text, maxLine);
    }

    /**
     * The same for a file that only lives per language: {@code lang/<code>/<resource>} against
     * {@code lang/en/<resource>}.
     *
     * @param anchor    a class packaged with the resources
     * @param resource  the path inside a language folder, such as {@code menus/hub.yml}
     * @param languages the language codes that must be packaged
     * @param text      which dotted keys hold text a player reads
     * @param maxLine   the widest line of a {@code description} or {@code lore}, in visible characters
     * @return the problems, empty when everything holds
     */
    public static @NotNull List<String> againstEnglish(@NotNull Class<?> anchor, @NotNull String resource,
                                                       @NotNull List<String> languages, @NotNull Pattern text, int maxLine) {
        return against(anchor, "lang/" + Languages.ENGLISH + "/" + resource, resource, languages, text, maxLine);
    }

    private static List<String> against(Class<?> anchor, String baseFile, String resource, List<String> languages,
                                        Pattern text, int maxLine) {
        List<String> problems = new ArrayList<>();
        YamlConfiguration base = packaged(anchor, baseFile);
        if (base == null) {
            return List.of(baseFile + " is not packaged");
        }
        for (String code : languages) {
            String where = code + "/" + resource + " ";
            YamlConfiguration language = packaged(anchor, "lang/" + code + "/" + resource);
            if (language == null) {
                problems.add(where + "is not packaged");
                continue;
            }
            for (String key : base.getKeys(true)) {
                if (base.isConfigurationSection(key) || !text.matcher(key).find() || !hasWords(base.get(key))) {
                    continue;
                }
                if (!language.contains(key)) {
                    problems.add(where + key + " is not translated");
                }
            }
            for (String key : language.getKeys(true)) {
                if (language.isConfigurationSection(key)) {
                    continue;
                }
                if (!base.contains(key)) {
                    problems.add(where + key + " is not in the base");
                    continue;
                }
                check(where + key, base.get(key), language.get(key), key, maxLine, problems);
            }
        }
        return problems;
    }

    /**
     * Every key of {@code lang/<code>/<resource>} that is not text. A language file holds words only; the slots,
     * materials, actions and {@code menu-version} live once, in {@code lang/en}, and reach the server because
     * {@link Languages#refresh} and {@link Languages#replace} lay the language over it.
     *
     * <pre>{@code
     * assertEquals(List.of(), CatalogueCheck.textOnly(MyPlugin.class, "menus", List.of("es", "fr"), "subtitle"));
     * }</pre>
     *
     * <p>Text is a key named {@code name}, {@code title}, {@code lore}, {@code description} or {@code to} (where a
     * back button leads), and whatever {@code alsoText} names: that key itself and everything under it.
     *
     * @param anchor    a class packaged with the resources
     * @param resource  a file or a directory inside a language folder, such as {@code menus}
     * @param languages the language codes that must be packaged, without {@code en}
     * @param alsoText  other key names this plugin translates, such as {@code subtitle} or {@code labels}
     * @return one line per key, per file that cannot be read and per language not packaged, empty when all is text
     * @since 1.811.0
     */
    public static @NotNull List<String> textOnly(@NotNull Class<?> anchor, @NotNull String resource,
                                                 @NotNull List<String> languages, @NotNull String @NotNull ... alsoText) {
        Set<String> declared = Set.of(alsoText);
        List<String> problems = new ArrayList<>();
        for (String code : languages) {
            String folder = "lang/" + code + "/";
            List<String> files = yamlUnder(anchor, folder + resource);
            if (files.isEmpty()) {
                problems.add(code + "/" + resource + " is not packaged");
            }
            for (String file : files) {
                String where = code + "/" + file.substring(folder.length()) + " ";
                YamlConfiguration language = DefaultsMerge.yaml();
                try (InputStream in = anchor.getClassLoader().getResourceAsStream(file)) {
                    language.loadFromString(new String(in.readAllBytes(), StandardCharsets.UTF_8));
                } catch (IOException | InvalidConfigurationException broken) {
                    problems.add(where + "cannot be read: " + String.valueOf(broken.getMessage()).lines().findFirst().orElse(""));
                    continue;
                }
                for (String key : language.getKeys(true)) {
                    List<String> path = List.of(key.split(Pattern.quote(String.valueOf(DefaultsMerge.SEPARATOR))));
                    if (!language.isConfigurationSection(key) && !TEXT_KEYS.contains(path.get(path.size() - 1))
                            && path.stream().noneMatch(declared::contains)) {
                        problems.add(where + String.join(".", path) + " is not text, it belongs in lang/en only");
                    }
                }
            }
        }
        return problems;
    }

    /**
     * What a server whose language is {@code code} gets for a file: {@code <resource>}, {@code lang/en/<resource>}
     * and {@code lang/<code>/<resource>} laid over one another, skipping the ones not packaged. A test that looks
     * at a translated menu's slots or actions reads it with this, never the language file on its own.
     *
     * @param anchor   a class packaged with the resources
     * @param resource the path inside a language folder, such as {@code menus/hub.yml}
     * @param code     the language code
     * @return the file as installed, empty when nothing is packaged
     * @throws IllegalStateException when a layer is not valid YAML
     * @since 1.811.0
     */
    public static @NotNull YamlConfiguration installed(@NotNull Class<?> anchor, @NotNull String resource, @NotNull String code) {
        YamlConfiguration merged = new YamlConfiguration();
        for (String layer : new LinkedHashSet<>(List.of(resource, "lang/" + Languages.ENGLISH + "/" + resource,
                "lang/" + code + "/" + resource))) {
            try (InputStream in = anchor.getClassLoader().getResourceAsStream(layer)) {
                if (in != null) {
                    YamlConfiguration yaml = new YamlConfiguration();
                    yaml.loadFromString(new String(in.readAllBytes(), StandardCharsets.UTF_8));
                    Languages.layOver(yaml, merged);
                }
            } catch (IOException | InvalidConfigurationException broken) {
                throw new IllegalStateException(layer + " cannot be read", broken);
            }
        }
        return merged;
    }

    /** The packaged YAML at a path: the file itself, or every one under the directory, as resource names in order. */
    private static List<String> yamlUnder(Class<?> anchor, String path) {
        if (path.endsWith(".yml")) {
            return anchor.getClassLoader().getResource(path) == null ? List.of() : List.of(path);
        }
        Set<String> names = new TreeSet<>();
        CodeSource source = anchor.getProtectionDomain().getCodeSource();
        URL own = source == null ? null : source.getLocation();
        try {
            for (URL url : Collections.list(anchor.getClassLoader().getResources(path))) {
                if (url.openConnection() instanceof JarURLConnection jar) {
                    // Another jar on the test classpath, this library's own menus among them, is not the plugin's.
                    if (!jar.getJarFileURL().equals(own)) {
                        continue;
                    }
                    jar.getJarFile().stream().map(ZipEntry::getName).filter(name -> name.startsWith(path + "/")).forEach(names::add);
                } else {
                    Path root = Path.of(url.toURI());
                    try (Stream<Path> files = Files.walk(root)) {
                        files.forEach(file -> names.add(path + "/" + root.relativize(file).toString().replace('\\', '/')));
                    }
                }
            }
        } catch (IOException | URISyntaxException unreadable) {
            throw new IllegalStateException(path + " cannot be listed", unreadable);
        }
        return names.stream().filter(name -> name.endsWith(".yml")).toList();
    }

    private static void check(String where, Object english, Object translated, String key, int maxLine, List<String> problems) {
        if (String.valueOf(translated).isBlank() || "[]".equals(String.valueOf(translated))) {
            problems.add(where + " is empty");
        }
        Set<String> theirs = tokens(translated);
        Set<String> ours = tokens(english);
        for (String token : ours) {
            // A plural's forms are the language's own, and a language with one form has none at all.
            if (!theirs.contains(token) && !token.contains(":")) {
                problems.add(where + " lost " + token);
            }
        }
        for (String token : theirs) {
            if (!ours.contains(token) && !token.contains(":")) {
                problems.add(where + " added " + token);
            }
        }
        if (key.endsWith("description") || key.endsWith("lore")) {
            for (String line : String.valueOf(translated instanceof List<?> list ? String.join(BREAK, list.stream().map(String::valueOf).toList()) : translated)
                    .split(BREAK)) {
                if (visible(line) > maxLine) {
                    problems.add(where + " is too wide: " + line);
                }
            }
        }
    }

    private static boolean hasWords(Object value) {
        String plain = TOKEN.matcher(String.valueOf(value)).replaceAll("");
        return plain.codePoints().filter(Character::isLetter).count() > 1;
    }

    private static int visible(String line) {
        return TOKEN.matcher(line).replaceAll("").length();
    }

    private static Set<String> tokens(Object value) {
        Set<String> tokens = new HashSet<>();
        Matcher matcher = TOKEN.matcher(String.valueOf(value));
        while (matcher.find()) {
            if (!matcher.group().equals(BREAK)) {
                // A plural's words are the language's; only its count is shared.
                int forms = matcher.group().startsWith("%") ? matcher.group().indexOf(':') : -1;
                tokens.add(forms < 0 ? matcher.group() : matcher.group().substring(0, forms) + ":");
            }
        }
        return tokens;
    }

    private static YamlConfiguration packaged(Class<?> anchor, String name) {
        try (InputStream in = anchor.getClassLoader().getResourceAsStream(name)) {
            if (in == null) {
                return null;
            }
            try (InputStreamReader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                return YamlConfiguration.loadConfiguration(reader);
            }
        } catch (IOException unreadable) {
            return null;
        }
    }
}
