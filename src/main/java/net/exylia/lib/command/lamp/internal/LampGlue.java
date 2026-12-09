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
        BukkitLampConfig<BukkitCommandActor> config = BukkitLampConfig.<BukkitCommandActor>builder(plugin)
                // BukkitLamp.builder(plugin) answers completions asynchronously too.
                .enableAsyncCompletion()
                .argumentTypes(types -> types.addTypeFactory(LampGlue::brigadierType))
                .build();
        Lamp.Builder<BukkitCommandActor> builder = BukkitLamp.builder(config)
                .parameterTypes(types -> types
                        .addParameterType(Player.class, new Online())
                        .addParameterType(OfflinePlayer.class, new Offline())
                        .addParameterType(ExyliaPlayer.class, new Known())
                        .addParameterType(PlayerTarget.class, new Target())
                        .addParameterTypeFactory(new IdsFactory(Map.copyOf(sets), Set.copyOf(loose))))
                .suggestionProviders(providers -> providers.addProviderFactory(new Filtering()));
        tweaks.forEach(tweak -> tweak.accept(builder));
        return builder;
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

    private record IdsFactory(Map<String, Function<CommandSender, ? extends Collection<String>>> sets,
                              Set<String> loose) implements ParameterType.Factory<BukkitCommandActor> {

        @Override
        @SuppressWarnings("unchecked")
        public <T> @Nullable ParameterType<BukkitCommandActor, T> create(@NotNull Type parameterType,
                                                                         @NotNull AnnotationList annotations,
                                                                         @NotNull Lamp<BukkitCommandActor> lamp) {
            Ids ids = annotations.get(Ids.class);
            if (ids == null || parameterType != String.class) {
                return null;
            }
            Function<CommandSender, ? extends Collection<String>> values = sets.get(ids.value());
            if (values == null) {
                throw new IllegalStateException("@Ids(\"" + ids.value() + "\") has no set: register it with "
                        + "ExyliaLamp.ids(\"" + ids.value() + "\", ...) before building");
            }
            return (ParameterType<BukkitCommandActor, T>) new IdType(new IdSet(values, !loose.contains(ids.value())));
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
