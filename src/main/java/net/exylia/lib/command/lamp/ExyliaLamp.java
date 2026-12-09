package net.exylia.lib.command.lamp;

import com.mojang.brigadier.arguments.ArgumentType;
import net.exylia.lib.player.ExyliaPlayer;
import net.exylia.lib.player.ExyliaPlayers;
import net.exylia.lib.player.PlayerTarget;
import net.exylia.lib.text.LibraryMessages;
import net.exylia.lib.text.Text;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import revxrsal.commands.Lamp;
import revxrsal.commands.annotation.list.AnnotationList;
import revxrsal.commands.autocomplete.SuggestionProvider;
import revxrsal.commands.bukkit.BukkitLamp;
import revxrsal.commands.bukkit.BukkitLampConfig;
import revxrsal.commands.bukkit.actor.BukkitCommandActor;
import revxrsal.commands.command.CommandActor;
import revxrsal.commands.exception.SendableException;
import revxrsal.commands.node.ExecutionContext;
import revxrsal.commands.node.ParameterNode;
import revxrsal.commands.parameter.ParameterType;
import revxrsal.commands.stream.MutableStringStream;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
 *   <li>Every suggestion provider is filtered to what is typed ({@link Suggestions}).</li>
 * </ul>
 *
 * <h2>Lamp must be this library's</h2>
 * This class names Lamp types, so the plugin calling it must use the Lamp this library's {@code libraries:}
 * loads: <b>remove the {@code io.github.revxrsal} lines from the plugin's own {@code libraries:}</b> (its
 * {@code plugin.yml} and its loader's), keeping Lamp {@code compileOnly}. Paper then finds Lamp through
 * ExyliaLib, one copy for both. A plugin that still declares its own Lamp gets a {@code LinkageError} here; it keeps
 * {@code BukkitLamp.builder} and its {@code PlayerArguments} until it is migrated.
 *
 * @since 1.730.0
 */
public final class ExyliaLamp {

    /** Read to the next space, drawn by the client as a name: never red, never a selector list. */
    private static final ArgumentType<?> WORD = new TokenArgument();

    private final JavaPlugin plugin;
    private final Map<String, IdSet> sets = new LinkedHashMap<>();
    private final List<Consumer<Lamp.Builder<BukkitCommandActor>>> tweaks = new ArrayList<>();

    private ExyliaLamp(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Starts the plugin's Lamp.
     *
     * @param plugin the plugin the commands belong to (a Lukittu-loaded plugin passes the loader's)
     * @return a builder
     */
    public static @NotNull ExyliaLamp of(@NotNull JavaPlugin plugin) {
        return new ExyliaLamp(plugin);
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
        sets.put(name, new IdSet(ids, true));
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
        sets.put(name, new IdSet(values, false));
        return this;
    }

    /**
     * Anything else for Lamp's own builder: an exception handler, a dependency, a parameter type of the plugin's.
     *
     * @param tweak run on the builder before it is built
     * @return this
     */
    public @NotNull ExyliaLamp configure(@NotNull Consumer<Lamp.Builder<BukkitCommandActor>> tweak) {
        tweaks.add(tweak);
        return this;
    }

    /**
     * Lamp's builder with everything above installed, for a plugin that keeps building it itself.
     *
     * @return the builder
     */
    public @NotNull Lamp.Builder<BukkitCommandActor> builder() {
        BukkitLampConfig<BukkitCommandActor> config = BukkitLampConfig.<BukkitCommandActor>builder(plugin)
                // BukkitLamp.builder(plugin) answers completions asynchronously too.
                .enableAsyncCompletion()
                .argumentTypes(types -> types.addTypeFactory(ExyliaLamp::brigadierType))
                .build();
        Map<String, IdSet> ids = Map.copyOf(sets);
        Lamp.Builder<BukkitCommandActor> builder = BukkitLamp.builder(config)
                .parameterTypes(types -> types
                        .addParameterType(Player.class, new Online())
                        .addParameterType(OfflinePlayer.class, new Offline())
                        .addParameterType(ExyliaPlayer.class, new Known())
                        .addParameterType(PlayerTarget.class, new Target())
                        .addParameterTypeFactory(new IdsFactory(ids)))
                .suggestionProviders(providers -> providers.addProviderFactory(Suggestions.filtering()));
        tweaks.forEach(tweak -> tweak.accept(builder));
        return builder;
    }

    /**
     * Builds the plugin's Lamp.
     *
     * @return the Lamp to register commands on
     */
    public @NotNull Lamp<BukkitCommandActor> build() {
        return builder().build();
    }

    private static @Nullable ArgumentType<?> brigadierType(@NotNull ParameterNode<BukkitCommandActor, ?> parameter) {
        Class<?> type = parameter.type();
        if (type == Player.class || type == OfflinePlayer.class
                || type == ExyliaPlayer.class || type == PlayerTarget.class) {
            return WORD;
        }
        return type == String.class && !parameter.isGreedy() ? WORD : null;
    }

    private static CommandSender sender(ExecutionContext<BukkitCommandActor> context) {
        return context.actor().sender();
    }

    private static List<String> online(CommandSender viewer) {
        List<String> names = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (!(viewer instanceof Player looking) || looking.canSee(player)) {
                names.add(Choices.quoted(player.getName()));
            }
        }
        return names;
    }

    private static List<String> network() {
        return ExyliaPlayers.names().stream().map(Choices::quoted).toList();
    }

    /** A player online on this server. */
    private static final class Online implements ParameterType<BukkitCommandActor, Player> {

        @Override
        public Player parse(@NotNull MutableStringStream input, @NotNull ExecutionContext<BukkitCommandActor> context) {
            String typed = input.readString();
            Player found = Choices.player(typed, Bukkit::getPlayerExact, Bukkit::getPlayer);
            if (found != null) {
                return found;
            }
            boolean known = !typed.isBlank() && !Choices.isSelector(typed) && ExyliaPlayers.cached(typed) != null;
            throw new PlayerMissing(typed, known);
        }

        @Override
        public @NotNull SuggestionProvider<BukkitCommandActor> defaultSuggestions() {
            return context -> Suggestions.matching(context.input().source(), online(sender(context)));
        }
    }

    /** Somebody this server knows, online or not; never a lookup to Mojang. */
    private static final class Offline implements ParameterType<BukkitCommandActor, OfflinePlayer> {

        @Override
        public OfflinePlayer parse(@NotNull MutableStringStream input,
                                   @NotNull ExecutionContext<BukkitCommandActor> context) {
            return Bukkit.getOfflinePlayer(Known.find(input.readString()).id());
        }

        @Override
        public @NotNull SuggestionProvider<BukkitCommandActor> defaultSuggestions() {
            return context -> Suggestions.matching(context.input().source(), network());
        }
    }

    /** Somebody this server or the network knows, from memory. */
    private static final class Known implements ParameterType<BukkitCommandActor, ExyliaPlayer> {

        static ExyliaPlayer find(String typed) {
            ExyliaPlayer found = typed.isBlank() || Choices.isSelector(typed) ? null : ExyliaPlayers.cached(typed);
            if (found == null) {
                throw new PlayerMissing(typed, false);
            }
            return found;
        }

        @Override
        public ExyliaPlayer parse(@NotNull MutableStringStream input,
                                  @NotNull ExecutionContext<BukkitCommandActor> context) {
            return find(input.readString());
        }

        @Override
        public @NotNull SuggestionProvider<BukkitCommandActor> defaultSuggestions() {
            return context -> Suggestions.matching(context.input().source(), network());
        }
    }

    /** Anybody; resolved by the handler. */
    private static final class Target implements ParameterType<BukkitCommandActor, PlayerTarget> {

        @Override
        public PlayerTarget parse(@NotNull MutableStringStream input,
                                  @NotNull ExecutionContext<BukkitCommandActor> context) {
            String typed = input.readString();
            if (typed.isBlank() || Choices.isSelector(typed)) {
                throw new PlayerMissing(typed, false);
            }
            return new PlayerTarget(typed);
        }

        @Override
        public @NotNull SuggestionProvider<BukkitCommandActor> defaultSuggestions() {
            return context -> Suggestions.matching(context.input().source(), network());
        }
    }

    private record IdSet(Function<CommandSender, ? extends Collection<String>> values, boolean strict) {
    }

    private record IdsFactory(Map<String, IdSet> sets) implements ParameterType.Factory<BukkitCommandActor> {

        @Override
        @SuppressWarnings("unchecked")
        public <T> @Nullable ParameterType<BukkitCommandActor, T> create(@NotNull Type parameterType,
                                                                         @NotNull AnnotationList annotations,
                                                                         @NotNull Lamp<BukkitCommandActor> lamp) {
            Ids ids = annotations.get(Ids.class);
            if (ids == null || parameterType != String.class) {
                return null;
            }
            IdSet set = sets.get(ids.value());
            if (set == null) {
                throw new IllegalStateException("@Ids(\"" + ids.value() + "\") has no set: register it with "
                        + "ExyliaLamp.ids(\"" + ids.value() + "\", ...) before building");
            }
            return (ParameterType<BukkitCommandActor, T>) new IdType(set);
        }
    }

    private record IdType(IdSet set) implements ParameterType<BukkitCommandActor, String> {

        @Override
        public String parse(@NotNull MutableStringStream input, @NotNull ExecutionContext<BukkitCommandActor> context) {
            String typed = input.readString();
            if (!set.strict()) {
                return typed;
            }
            Collection<String> accepted = set.values().apply(sender(context));
            String found = Choices.canonical(typed, accepted);
            if (found == null) {
                throw new UnknownValue(typed, Choices.closest(typed, accepted, 5));
            }
            return found;
        }

        @Override
        public @NotNull SuggestionProvider<BukkitCommandActor> defaultSuggestions() {
            return context -> Suggestions.matching(context.input().source(),
                    set.values().apply(sender(context)).stream().map(Choices::quoted).toList());
        }
    }

    /** No player answers to what was typed; the library's line says so. */
    private static final class PlayerMissing extends SendableException {

        private final String name;
        private final boolean elsewhere;

        PlayerMissing(String name, boolean elsewhere) {
            super(name);
            this.name = name;
            this.elsewhere = elsewhere;
        }

        @Override
        public void sendTo(@NotNull CommandActor actor) {
            if (!(actor instanceof BukkitCommandActor bukkit)) {
                actor.reply("No player named " + name + " was found.");
            } else if (elsewhere) {
                Text.of(LibraryMessages.get().players().notHere()).with("%player%", name).send(bukkit.sender());
            } else {
                ExyliaPlayers.notFound(bukkit.sender(), name);
            }
        }
    }

    /** A value outside an {@code @Ids} set. */
    private static final class UnknownValue extends SendableException {

        private final String typed;
        private final List<String> close;

        UnknownValue(String typed, List<String> close) {
            super(typed);
            this.typed = typed;
            this.close = close;
        }

        @Override
        public void sendTo(@NotNull CommandActor actor) {
            if (!(actor instanceof BukkitCommandActor bukkit)) {
                actor.reply(typed + " is not a valid option.");
                return;
            }
            LibraryMessages.Arguments lines = LibraryMessages.get().arguments();
            Text.of(lines.unknown()).with("%value%", typed).send(bukkit.sender());
            if (!close.isEmpty()) {
                Text.of(lines.didYouMean()).with("%matches%", String.join(", ", close)).send(bukkit.sender());
            }
        }
    }
}
