package net.exylia.lib.command.lamp;

import net.exylia.lib.player.ExyliaPlayer;
import net.exylia.lib.player.PlayerTarget;
import net.exylia.lib.text.LibraryMessages;
import net.exylia.lib.text.Text;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import revxrsal.commands.Lamp;
import revxrsal.commands.bukkit.actor.BukkitCommandActor;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The Lamp every Exylia plugin builds its commands with: players read the way a server names them, ids suggested
 * and checked, every suggestion cut down to what is typed.
 *
 * <pre>{@code
 * Lamp<BukkitCommandActor> lamp = ExyliaLamp.of(plugin)
 *         .ids("species", () -> catalogue.ids())          // @Ids("species") String species
 *         .ids("pet", sender -> ownedPets(sender))        // per sender
 *         .build();
 * lamp.register(new PetsCommand(this));
 * }</pre>
 *
 * <h2>What it changes over {@code BukkitLamp.builder(plugin)}</h2>
 * <ul>
 *   <li>{@code Player}, {@code OfflinePlayer}, {@link ExyliaPlayer} and {@link PlayerTarget} suggest player names
 *       (online here, or the network's for the last two), never {@code @a @e @p}; they read any name the server
 *       has, Floodgate's {@code *} and {@code .} prefixes included; they resolve the exact name in any casing or an
 *       id, and refuse with the library's {@code players} messages.</li>
 *   <li>Every one-word {@code String} reads up to the next space, as Lamp itself reads it, so the client no longer
 *       draws {@code *Steve}, {@code tag:heart} or {@code %placeholder%} in red and Paper no longer refuses them.</li>
 *   <li>{@link Ids @Ids} arguments, registered here by name.</li>
 *   <li>{@code List<Player>} and {@code @Ids List<String>} take one value, or {@code all}/{@code *} for every
 *       player online or the whole set; {@link #summary} reports such a run in one line.</li>
 *   <li>Every suggestion provider is filtered to what is typed ({@link Suggestions}).</li>
 * </ul>
 *
 * <h2>Any copy of Lamp</h2>
 * No method here names a Lamp type in its compiled signature ({@link #build()} and {@link #builder()} are generic),
 * and the code that builds Lamp is defined again for each plugin against the Lamp that plugin's class loader sees.
 * So it works whether the plugin finds Lamp through this library or still lists it in its own {@code libraries:}
 * (a Lukittu loader jar a server installed before 1.730.0 keeps doing so), and no {@code LinkageError} can follow.
 *
 * @since 1.730.0
 */
public final class ExyliaLamp {

    private static final String GLUE = "net.exylia.lib.command.lamp.internal.";
    private static final StackWalker STACK = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);

    private final JavaPlugin plugin;
    /** Where the calling plugin's code finds Lamp. */
    private final ClassLoader lampLoader;
    private final Map<String, Function<CommandSender, ? extends Collection<String>>> sets = new LinkedHashMap<>();
    private final Set<String> loose = new HashSet<>();
    private final List<Consumer<Object>> tweaks = new ArrayList<>();

    private ExyliaLamp(JavaPlugin plugin, ClassLoader lampLoader) {
        this.plugin = plugin;
        this.lampLoader = lampLoader;
    }

    /**
     * Starts the plugin's Lamp.
     *
     * @param plugin the plugin the commands belong to (a Lukittu-loaded plugin passes the loader's)
     * @return a builder
     */
    public static @NotNull ExyliaLamp of(@NotNull JavaPlugin plugin) {
        return new ExyliaLamp(plugin, STACK.getCallerClass().getClassLoader());
    }

    /** For tests: as if called from code whose Lamp comes from {@code lampLoader}. */
    static @NotNull ExyliaLamp of(@NotNull JavaPlugin plugin, @NotNull ClassLoader lampLoader) {
        return new ExyliaLamp(plugin, lampLoader);
    }

    /**
     * Registers a set for {@code @Ids(name)}: suggested, and nothing outside it accepted.
     *
     * @param name the name {@link Ids} refers to
     * @param ids  the accepted values, read on every keystroke and run
     * @return this
     */
    public @NotNull ExyliaLamp ids(@NotNull String name, @NotNull Supplier<? extends Collection<String>> ids) {
        return ids(name, sender -> ids.get());
    }

    /**
     * Registers a set that depends on who types: the pets this player owns, the homes they have.
     *
     * @param name the name {@link Ids} refers to
     * @param ids  the values accepted from this sender
     * @return this
     */
    public @NotNull ExyliaLamp ids(@NotNull String name,
                                   @NotNull Function<CommandSender, ? extends Collection<String>> ids) {
        sets.put(name, ids);
        loose.remove(name);
        return this;
    }

    /**
     * Registers values that are only suggested: anything typed is still handed to the command, which judges it
     * (a free name, a source the plugin parses itself).
     *
     * @param name   the name {@link Ids} refers to
     * @param values the values to offer this sender
     * @return this
     */
    public @NotNull ExyliaLamp suggest(@NotNull String name,
                                       @NotNull Function<CommandSender, ? extends Collection<String>> values) {
        sets.put(name, values);
        loose.add(name);
        return this;
    }

    /**
     * Anything else for Lamp's own builder: an exception handler, a dependency, a parameter type of the plugin's.
     *
     * @param tweak run on the builder before it is built
     * @return this
     */
    @SuppressWarnings("unchecked")
    public @NotNull ExyliaLamp configure(@NotNull Consumer<Lamp.Builder<BukkitCommandActor>> tweak) {
        tweaks.add((Consumer<Object>) (Consumer<?>) tweak);
        return this;
    }

    /**
     * Lamp's builder with everything above installed, for a plugin that keeps building it itself:
     * {@code Lamp.Builder<BukkitCommandActor> builder = ExyliaLamp.of(plugin).builder();}
     *
     * @param <B> {@code Lamp.Builder<BukkitCommandActor>}
     * @return the builder
     */
    @SuppressWarnings("unchecked")
    public <B> @NotNull B builder() {
        try {
            return (B) glue().getMethod("builder", JavaPlugin.class, Map.class, Set.class, List.class)
                    .invoke(null, plugin, sets, loose, tweaks);
        } catch (InvocationTargetException failed) {
            throw rethrow(failed);
        } catch (ReflectiveOperationException broken) {
            throw new IllegalStateException("ExyliaLamp could not reach its Lamp glue", broken);
        }
    }

    /**
     * Builds the plugin's Lamp: {@code Lamp<BukkitCommandActor> lamp = ExyliaLamp.of(plugin).build();}
     *
     * @param <L> {@code Lamp<BukkitCommandActor>}
     * @return the Lamp to register commands on
     */
    public <L> @NotNull L build() {
        return call(builder(), "build", new Class<?>[0]);
    }

    /**
     * Builds the plugin's Lamp and registers these command handlers on it, for a plugin that needs no more of it.
     *
     * @param handlers what {@code Lamp#register} takes
     * @param <L>      {@code Lamp<BukkitCommandActor>}
     * @return the Lamp
     */
    public <L> @NotNull L register(@NotNull Object... handlers) {
        L lamp = build();
        call(lamp, "register", new Class<?>[]{Object[].class}, (Object) handlers);
        return lamp;
    }

    /**
     * The one line a bulk run sends its sender instead of one per player or value: {@code arguments.done-players}
     * when it ran for several players, else {@code arguments.done-all} when it ran for several values, else nothing
     * (a single run keeps the command's own message).
     *
     * <pre>{@code
     * public void give(CommandSender sender, List<Player> targets, @Ids("species") List<String> species) {
     *     boolean bulk = targets.size() > 1 || species.size() > 1;
     *     for (Player target : targets) for (String id : species) core.give(sender, target, id, bulk);
     *     ExyliaLamp.summary(sender, targets.size(), species.size());
     * }
     * }</pre>
     *
     * @param sender  who ran the command
     * @param players how many players it ran for
     * @param values  how many values it ran with
     * @since 1.733.0
     */
    public static void summary(@NotNull CommandSender sender, int players, int values) {
        LibraryMessages.Arguments lines = LibraryMessages.get().arguments();
        if (players > 1) {
            Text.of(lines.donePlayers()).with("%count%", String.valueOf(players)).send(sender);
        } else if (values > 1) {
            Text.of(lines.doneAll()).with("%count%", String.valueOf(values)).send(sender);
        }
    }

    /** The glue class linked against the caller's Lamp: this library's own when the caller shares it. */
    private Class<?> glue() throws ClassNotFoundException {
        if (Class.forName("revxrsal.commands.Lamp", false, lampLoader) == Lamp.class) {
            return Class.forName(GLUE + "LampGlue", true, ExyliaLamp.class.getClassLoader());
        }
        return new GlueLoader(ExyliaLamp.class.getClassLoader(), lampLoader).loadClass(GLUE + "LampGlue");
    }

    @SuppressWarnings("unchecked")
    private static <T> T call(Object target, String method, Class<?>[] types, Object... args) {
        try {
            return (T) target.getClass().getMethod(method, types).invoke(target, args);
        } catch (InvocationTargetException failed) {
            throw rethrow(failed);
        } catch (ReflectiveOperationException broken) {
            throw new IllegalStateException("Lamp has no " + method + " here", broken);
        }
    }

    private static RuntimeException rethrow(InvocationTargetException failed) {
        Throwable cause = failed.getCause();
        if (cause instanceof RuntimeException runtime) {
            throw runtime;
        }
        if (cause instanceof Error error) {
            throw error;
        }
        throw new IllegalStateException(cause);
    }

    /**
     * Defines the glue classes again, resolving {@code revxrsal.*} through the plugin and everything else through
     * this library, so the glue and the plugin agree on which Lamp they mean.
     */
    private static final class GlueLoader extends ClassLoader {

        static {
            registerAsParallelCapable();
        }

        private final ClassLoader lamp;

        GlueLoader(ClassLoader library, ClassLoader lamp) {
            super("ExyliaLamp-glue", library);
            this.lamp = lamp;
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (name.startsWith("revxrsal.")) {
                return lamp.loadClass(name);
            }
            if (!name.startsWith(GLUE)) {
                return super.loadClass(name, resolve);
            }
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                return loaded != null ? loaded : define(name);
            }
        }

        private Class<?> define(String name) throws ClassNotFoundException {
            try (InputStream in = getParent().getResourceAsStream(name.replace('.', '/') + ".class")) {
                if (in == null) {
                    throw new ClassNotFoundException(name);
                }
                byte[] bytes = in.readAllBytes();
                return defineClass(name, bytes, 0, bytes.length, ExyliaLamp.class.getProtectionDomain());
            } catch (IOException unreadable) {
                throw new ClassNotFoundException(name, unreadable);
            }
        }
    }
}
