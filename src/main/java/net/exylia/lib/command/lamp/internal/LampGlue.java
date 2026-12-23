package net.exylia.lib.command.lamp.internal;

import com.mojang.brigadier.arguments.ArgumentType;
import net.exylia.lib.command.lamp.Choices;
import net.exylia.lib.command.lamp.Ids;
import net.exylia.lib.command.lamp.Suggestions;
import net.exylia.lib.command.lamp.TokenArgument;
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
import org.jetbrains.annotations.ApiStatus;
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

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Everything of {@code ExyliaLamp} that names a Lamp type.
 *
 * <p>Every class in this package is defined again, per plugin, by a loader that reads {@code revxrsal.*} from the
 * plugin's own class loader, so the Lamp built here is the plugin's copy, whichever that is (a Lukittu loader
 * installed before 1.730.0 still lists Lamp in its {@code libraries:}). It therefore uses only public library API,
 * and nothing outside this package may name a type from it.
 */
@ApiStatus.Internal
public final class LampGlue {

    /** Read to the next space, drawn by the client as a name: never red, never a selector list. */
    private static final ArgumentType<?> WORD = new TokenArgument();

    /**
     * Paper before 1.21.4 registers a lifecycle command's plain label ({@code /acadmin}) as a Brigadier redirect to
     * {@code /<plugin>:acadmin} instead of a copy, and Lamp's Brigadier bridge then fails every subcommand with
     * "Expected acadmin, found status". There Lamp registers plain Bukkit commands instead (tab completion and
     * argument parsing still work; only the client-side argument colouring is lost). The class carrying those
     * redirects is the probe: it is gone from servers that copy the label.
     */
    private static final boolean LABELS_REDIRECT = hasClass("io.papermc.paper.command.brigadier.PluginCommandNode");

    /**
     * Whether Lamp's vanilla Brigadier argument types resolve on this server. Lamp builds them by reflection when
     * {@code BukkitArgumentTypes} initialises, and a server newer than the Lamp release (Minecraft 26.4 with Lamp
     * 4.0.0-rc.17: "argument type 'entity' is not available") fails that initialiser, which would otherwise throw out of
     * every {@link #builder} call and stop the plugin from enabling. Without them Lamp registers plain Bukkit
     * commands, the same fallback {@link #LABELS_REDIRECT} uses.
     */
    private static final boolean VANILLA_TYPES = initialises("revxrsal.commands.bukkit.brigadier.BukkitArgumentTypes");

    private static boolean initialises(String name) {
        try {
            Class.forName(name, true, LampGlue.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException | LinkageError broken) {
            org.bukkit.Bukkit.getLogger().warning("[ExyliaLib] Lamp's Brigadier argument types are not available on"
                    + " this server version; commands run as plain Bukkit commands (no client-side argument"
                    + " colouring). Cause: " + (broken.getCause() != null ? broken.getCause() : broken));
            return false;
        }
    }

    private static boolean hasClass(String name) {
        try {
            Class.forName(name, false, LampGlue.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException | LinkageError absent) {
            return false;
        }
    }

    private LampGlue() {
    }

    /**
     * Lamp's builder with every Exylia argument installed; the arguments are library types so the call links from
     * any loader.
     *
     * @return a {@code Lamp.Builder<BukkitCommandActor>} of the Lamp this class was linked against
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static Object builder(JavaPlugin plugin,
                                 Map<String, Function<CommandSender, ? extends Collection<String>>> sets,
                                 Set<String> loose,
                                 List<Consumer<Object>> tweaks) {
        BukkitLampConfig.Builder<BukkitCommandActor> configBuilder = BukkitLampConfig.<BukkitCommandActor>builder(plugin)
                // BukkitLamp.builder(plugin) answers completions asynchronously too.
                .enableAsyncCompletion()
                .disableBrigadier(LABELS_REDIRECT || !VANILLA_TYPES);
        if (VANILLA_TYPES) {
            // Touching the argument types initialises BukkitArgumentTypes, so only where that is known to work.
            configBuilder.argumentTypes(types -> types.addTypeFactory(LampGlue::brigadierType));
        }
        BukkitLampConfig<BukkitCommandActor> config = configBuilder.build();
        Lamp.Builder<BukkitCommandActor> builder = BukkitLamp.builder(config)
                .parameterTypes(types -> types
                        .addParameterType(Player.class, new Online())
                        .addParameterType(OfflinePlayer.class, new Offline())
                        .addParameterType(ExyliaPlayer.class, new Known())
                        .addParameterType(PlayerTarget.class, new Target())
                        .addParameterTypeFactory(new IdsFactory(Map.copyOf(sets), Set.copyOf(loose)))
                        .addParameterTypeFactory(new PlayersFactory()))
                .suggestionProviders(providers -> providers.addProviderFactory(new Filtering()));
        tweaks.forEach(tweak -> tweak.accept(builder));
        return builder;
    }

    private static @Nullable ArgumentType<?> brigadierType(@NotNull ParameterNode<BukkitCommandActor, ?> parameter) {
        Class<?> type = parameter.type();
        if (listOf(parameter.fullType(), Player.class) || parameter.annotations().get(Ids.class) != null) {
            return WORD;
        }
        if (type == Player.class || type == OfflinePlayer.class
                || type == ExyliaPlayer.class || type == PlayerTarget.class) {
            return WORD;
        }
        return type == String.class && !parameter.isGreedy() ? WORD : null;
    }

    /** Whether {@code type} is {@code List<element>}. */
    private static boolean listOf(Type type, Class<?> element) {
        return type instanceof ParameterizedType list && list.getRawType() == List.class
                && list.getActualTypeArguments()[0] == element;
    }

    private static List<String> withAll(List<String> values) {
        List<String> all = new ArrayList<>(Choices.ALL);
        all.addAll(values);
        return all;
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
            return find(input.readString());
        }

        static Player find(String typed) {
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

    /** {@code List<Player>}: one player online here, or {@code all}/{@code *} for everyone the sender can see. */
    private static final class PlayersFactory implements ParameterType.Factory<BukkitCommandActor> {

        @Override
        @SuppressWarnings("unchecked")
        public <T> @Nullable ParameterType<BukkitCommandActor, T> create(@NotNull Type parameterType,
                                                                         @NotNull AnnotationList annotations,
                                                                         @NotNull Lamp<BukkitCommandActor> lamp) {
            return listOf(parameterType, Player.class) ? (ParameterType<BukkitCommandActor, T>) new Everyone() : null;
        }
    }

    private static final class Everyone implements ParameterType<BukkitCommandActor, List<Player>> {

        @Override
        public List<Player> parse(@NotNull MutableStringStream input,
                                  @NotNull ExecutionContext<BukkitCommandActor> context) {
            String typed = input.readString();
            if (!Choices.isAll(typed)) {
                return List.of(Online.find(typed));
            }
            CommandSender viewer = sender(context);
            List<Player> all = new ArrayList<>();
            for (Player player : Bukkit.getOnlinePlayers()) {
                if (!(viewer instanceof Player looking) || looking.canSee(player)) {
                    all.add(player);
                }
            }
            if (all.isEmpty()) {
                throw new Line(LibraryMessages.get().arguments().nobodyOnline());
            }
            return List.copyOf(all);
        }

        @Override
        public @NotNull SuggestionProvider<BukkitCommandActor> defaultSuggestions() {
            return context -> Suggestions.matching(context.input().source(), withAll(online(sender(context))));
        }
    }

    private record IdSet(Function<CommandSender, ? extends Collection<String>> values, boolean strict) {
    }

    private record IdsFactory(Map<String, Function<CommandSender, ? extends Collection<String>>> sets,
                              Set<String> loose) implements ParameterType.Factory<BukkitCommandActor> {

        @Override
        @SuppressWarnings("unchecked")
        public <T> @Nullable ParameterType<BukkitCommandActor, T> create(@NotNull Type parameterType,
                                                                         @NotNull AnnotationList annotations,
                                                                         @NotNull Lamp<BukkitCommandActor> lamp) {
            Ids ids = annotations.get(Ids.class);
            boolean list = listOf(parameterType, String.class);
            if (ids == null || (parameterType != String.class && !list)) {
                return null;
            }
            Function<CommandSender, ? extends Collection<String>> values = sets.get(ids.value());
            if (values == null) {
                throw new IllegalStateException("@Ids(\"" + ids.value() + "\") has no set: register it with "
                        + "ExyliaLamp.ids(\"" + ids.value() + "\", ...) before building");
            }
            IdSet set = new IdSet(values, !loose.contains(ids.value()));
            return (ParameterType<BukkitCommandActor, T>) (list ? new IdListType(set) : new IdType(set));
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

    /** {@code @Ids List<String>}: one member, or {@code all}/{@code *} for the whole set as the sender sees it. */
    private record IdListType(IdSet set) implements ParameterType<BukkitCommandActor, List<String>> {

        @Override
        public List<String> parse(@NotNull MutableStringStream input,
                                  @NotNull ExecutionContext<BukkitCommandActor> context) {
            String typed = input.readString();
            Collection<String> accepted = set.values().apply(sender(context));
            // A member called "all" is still itself.
            String found = Choices.canonical(typed, accepted);
            if (found != null) {
                return List.of(found);
            }
            if (Choices.isAll(typed) && !accepted.isEmpty()) {
                return List.copyOf(accepted);
            }
            if (!set.strict() && !Choices.isAll(typed)) {
                return List.of(typed);
            }
            throw new UnknownValue(typed, Choices.closest(typed, accepted, 5));
        }

        @Override
        public @NotNull SuggestionProvider<BukkitCommandActor> defaultSuggestions() {
            return context -> Suggestions.matching(context.input().source(),
                    withAll(set.values().apply(sender(context)).stream().map(Choices::quoted).toList()));
        }
    }

    /** One library line, sent as it is. */
    private static final class Line extends SendableException {

        private final String line;

        Line(String line) {
            super(line);
            this.line = line;
        }

        @Override
        public void sendTo(@NotNull CommandActor actor) {
            if (actor instanceof BukkitCommandActor bukkit) {
                Text.of(line).send(bukkit.sender());
            } else {
                actor.reply(line);
            }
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
