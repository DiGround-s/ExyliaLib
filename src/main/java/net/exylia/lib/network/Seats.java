package net.exylia.lib.network;

import net.exylia.lib.task.TaskScheduler;
import net.exylia.lib.task.Tasks;
import net.exylia.lib.text.PluginMessages;
import net.exylia.lib.text.Values;
import net.exylia.lib.util.teleport.Teleports;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Lobby to game server with held seats: a lobby sends a joining group to the game server whose match
 * of the mode is forming, after that server promised to keep their seats.
 *
 * <pre>{@code
 * PluginInstances pool = Instances.of(plugin, "skywars").publish(this::status);
 * Seats seats = Seats.of(plugin, pool, this::seatSettings, () -> messages.get().network())
 *         .onReserve(reservation -> {
 *             Match held = matches.reserve(reservation.mode(), reservation.players().size());
 *             if (held == null) return null;                    // refused
 *             return here -> {                                  // when the wait ends, global thread
 *                 matches.unreserve(held, reservation.players().size());
 *                 if (!here.isEmpty()) matches.place(here, reservation.mode(), held);
 *             };
 *         });
 *
 * // status(): per mode, the forming queue (queued plus held seats) against the mode's max
 * parts.put(Seats.queue(mode.id()), new Instance.Load(matches.queued(mode.id()), mode.maxPlayers()));
 *
 * // /skywars join on a lobby
 * if (seats.route(leader, mode.id(), mode.name(), group, null)) return;  // handled: sent or told why
 * matches.join(group, mode);                                             // plays here
 * }</pre>
 *
 * <h2>The protocol</h2>
 * The lobby picks a server ({@link #pick}), sends it a {@link Reservation} and waits up to five
 * seconds for the answer. The game server asks the plugin to hold the seats ({@link #onReserve}),
 * answers, then waits for the group ({@link PluginNetwork#awaitArrival}) and hands the plugin
 * whoever arrived. On a yes the lobby moves every member through the proxy. Without Redis the pool
 * is this server alone and {@link #route} says to play here.
 *
 * <p>Generalised from SkyWarsCore, UhcCore and ManhuntCore, which kept the same protocol in their
 * own {@code network/} packages (guide: {@code docs/network.md}, "Seats").
 *
 * @since 1.785.0
 */
public final class Seats {

    private static final String RESERVE = "seats:reserve";
    private static final String RESERVED = "seats:reserved";
    private static final long REPLY_SECONDS = 5;

    /** What a game server does with a reservation. */
    @FunctionalInterface
    public interface Reserver {
        /**
         * Holds seats for a group on its way here. Runs on the global thread.
         *
         * @param reservation who is coming, for which mode
         * @return what to do once the wait ends, with whoever arrived (possibly nobody), on the
         *         global thread; {@code null} refuses, and the lobby tells the group
         */
        @Nullable Consumer<List<Player>> reserve(@NotNull Reservation reservation);
    }

    private final Plugin plugin;
    private final PluginNetwork network;
    private final PluginInstances pool;
    private final TaskScheduler tasks;
    private final PluginMessages messages;
    private final Supplier<SeatSettings> settings;
    private final Supplier<SeatMessages> text;
    private volatile Reserver reserver = reservation -> null;
    /** Answers a lobby is waiting for, by request id. */
    private final Map<String, CompletableFuture<Boolean>> replies = new ConcurrentHashMap<>();
    /** Leaders whose group is being placed, so a second click does not send them twice. */
    private final Set<UUID> routing = ConcurrentHashMap.newKeySet();
    /** On a game server: the lobby each player came from. */
    private final Map<UUID, String> homes = new ConcurrentHashMap<>();
    /** On a game server: players a lobby is sending here, until they arrive or the wait ends. */
    private final Set<UUID> expected = ConcurrentHashMap.newKeySet();

    private Seats(Plugin plugin, PluginInstances pool, Supplier<SeatSettings> settings, Supplier<SeatMessages> text) {
        this.plugin = plugin;
        this.pool = pool;
        this.settings = settings;
        this.text = text;
        this.network = Network.of(plugin);
        this.tasks = Tasks.of(plugin);
        this.messages = PluginMessages.of(plugin);
        network.on(RESERVE, message -> tasks.run(() -> reserve(message.sender(), message.payload())));
        network.on(RESERVED, message -> answered(message.payload()));
        Bukkit.getPluginManager().registerEvents(new QuitListener(), plugin);
    }

    /**
     * Seats for a plugin's pool. Create once, from {@code onEnable}.
     *
     * @param plugin   whose network channels, tasks and {@code %prefix%} it uses
     * @param pool     the heartbeat pool the plugin publishes its queues in
     * @param settings this server's role, read each time
     * @param messages what a lobby tells the group, read each time
     * @return the seats
     */
    public static @NotNull Seats of(@NotNull Plugin plugin, @NotNull PluginInstances pool,
                                    @NotNull Supplier<SeatSettings> settings, @NotNull Supplier<SeatMessages> messages) {
        return new Seats(Objects.requireNonNull(plugin, "plugin"), Objects.requireNonNull(pool, "pool"),
                Objects.requireNonNull(settings, "settings"), Objects.requireNonNull(messages, "messages"));
    }

    /** What this server does when a lobby asks it to hold seats; refuses everything until set. */
    public @NotNull Seats onReserve(@NotNull Reserver reserver) {
        this.reserver = Objects.requireNonNull(reserver, "reserver");
        return this;
    }

    /** The heartbeat part a mode's forming queue is published under: queued players plus held seats, against the max. */
    public static @NotNull String queue(@NotNull String mode) {
        return "queue:" + mode;
    }

    /**
     * The server for a group, pure: the one whose forming queue of the mode is fullest and still has
     * room for all of them; when none is forming, the accepting server with the fewest players that
     * has room. Ties: higher TPS, then the name.
     *
     * @param instances what the pool knows
     * @param mode      the mode
     * @param seats     the group's size
     * @return the server, or empty when none takes the group
     */
    public static @NotNull Optional<Instance> pick(@NotNull Collection<Instance> instances, @NotNull String mode,
                                                   int seats) {
        String part = queue(mode);
        List<Instance> open = instances.stream()
                .filter(i -> i.accepting() && i.parts().containsKey(part) && fits(i.total(), seats)
                        && fits(i.parts().get(part), seats))
                .toList();
        Comparator<Instance> ties = Comparator.comparingDouble(Instance::tps).reversed().thenComparing(Instance::server);
        Optional<Instance> forming = open.stream()
                .filter(i -> i.parts().get(part).players() > 0)
                .min(Comparator.comparingInt((Instance i) -> -i.parts().get(part).players()).thenComparing(ties));
        if (forming.isPresent()) return forming;
        return open.stream().min(Comparator.comparingInt((Instance i) -> i.total().players()).thenComparing(ties));
    }

    private static boolean fits(Instance.Load load, int seats) {
        return load.capacity() <= 0 || load.players() + seats <= load.capacity();
    }

    // ------------------------------------------------------------------ lobby side

    /**
     * On a lobby: sends the group to the game server that should take them.
     *
     * @param leader whoever asked; told when it cannot be done
     * @param mode   the mode's id, as published in {@link #queue}
     * @param name   what {@code %mode%} reads in the messages
     * @param group  everyone going, leader included
     * @param note   passed to the game server's {@link Reservation#note()}, or {@code null}; no {@code |}
     * @return {@code true} when handled here (being sent, or told why not); {@code false} when they play
     *         on this server: it is not a lobby, it is the best choice, or no network is set up
     */
    public boolean route(@NotNull Player leader, @NotNull String mode, @NotNull String name,
                         @NotNull List<Player> group, @Nullable String note) {
        SeatSettings role = settings.get();
        if (!role.lobby()) return false;
        List<Instance> all = pool.instances();
        Optional<Instance> best = pick(all, mode, group.size());
        SeatMessages lines = text.get();
        if (best.isEmpty()) {
            boolean alone = all.stream().allMatch(instance -> pool.isThisServer(instance.server()));
            if (role.game() || alone) return false;
            messages.send(leader, lines.noServer(), Values.of().putText("mode", name));
            return true;
        }
        String server = best.get().server();
        if (pool.isThisServer(server)) return false;
        UUID leaderId = leader.getUniqueId();
        if (!routing.add(leaderId)) {
            messages.send(leader, lines.busy(), null);
            return true;
        }
        String request = UUID.randomUUID().toString();
        CompletableFuture<Boolean> reply = new CompletableFuture<>();
        replies.put(request, reply);
        Reservation reservation = new Reservation(request, "", mode, note,
                group.stream().map(Player::getUniqueId).toList());
        tasks.runAsync(() -> {
            if (network.send(server, RESERVE, reservation.encode()) != Delivery.SENT) reply.complete(false);
        });
        reply.completeOnTimeout(false, REPLY_SECONDS, TimeUnit.SECONDS).whenComplete((held, failure) -> {
            replies.remove(request);
            routing.remove(leaderId);
            SeatMessages now = text.get();
            Values values = Values.of().putText("mode", name).putText("server", server);
            if (!Boolean.TRUE.equals(held)) {
                messages.send(leader, now.failed(), values);
                return;
            }
            for (Player member : group) {
                if (!member.isOnline()) continue;
                messages.send(member, now.sending(), values);
                Teleports.of(plugin).toServer(member, server).thenAccept(result -> {
                    if (!result.isSuccess()) messages.send(member, text.get().failed(), values);
                });
            }
        });
        return true;
    }

    private void answered(String payload) {
        int split = payload.indexOf('|');
        if (split <= 0) return;
        CompletableFuture<Boolean> reply = replies.get(payload.substring(0, split));
        if (reply != null) reply.complete("1".equals(payload.substring(split + 1)));
    }

    // ------------------------------------------------------------------ game side

    /** A lobby asks for seats: held by the plugin, answered, then the group is handed over as it arrives. Global thread. */
    void reserve(String lobby, String payload) {
        Reservation reservation = Reservation.parse(lobby, payload);
        if (reservation == null) return;
        SeatSettings role = settings.get();
        Consumer<List<Player>> held = null;
        if (role.game()) {
            try {
                held = reserver.reserve(reservation);
            } catch (RuntimeException failure) {
                plugin.getLogger().warning("Holding seats for " + reservation.players() + " failed: " + failure);
            }
        }
        boolean ok = held != null;
        tasks.runAsync(() -> network.send(lobby, RESERVED, reservation.request() + "|" + (ok ? 1 : 0)));
        if (!ok) return;
        Consumer<List<Player>> then = held;
        if (role.returnHome()) reservation.players().forEach(player -> homes.put(player, lobby));
        expected.addAll(reservation.players());
        network.awaitArrival(reservation.players(), role.arrivalWait()).thenAccept(arrival -> tasks.run(() -> {
            reservation.players().forEach(expected::remove);
            then.accept(arrival.arrived().stream().map(Bukkit::getPlayer).filter(Objects::nonNull).toList());
        }));
    }

    /** Whether a lobby is sending this player here to play: their join must not move them anywhere else. */
    public boolean expecting(@NotNull UUID player) {
        return expected.contains(player);
    }

    /** Back to the lobby that sent them, once their match is over or they left it; nothing for anyone else. */
    public void sendHome(@NotNull Player player) {
        String home = homes.remove(player.getUniqueId());
        if (home == null || !player.isOnline()) return;
        Teleports.of(plugin).toServer(player, home);
    }

    private final class QuitListener implements Listener {
        @EventHandler
        public void onQuit(PlayerQuitEvent event) {
            homes.remove(event.getPlayer().getUniqueId());
            routing.remove(event.getPlayer().getUniqueId());
        }
    }
}
