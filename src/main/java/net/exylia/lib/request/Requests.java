package net.exylia.lib.request;

import net.exylia.lib.effect.Ticks;
import net.exylia.lib.task.TaskHandle;
import net.exylia.lib.task.TaskScheduler;
import net.exylia.lib.task.Tasks;
import net.exylia.lib.text.PluginMessages;
import net.exylia.lib.text.Values;
import net.exylia.lib.util.TimeFormats;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pending requests between two players: sent, answered with clickable buttons, withdrawn or
 * expired. Teleport requests, duel requests, party and clan invitations all have this shape.
 *
 * <pre>{@code
 * private Requests<Direction> tpa;
 *
 * @Override
 * public void onEnable() {
 *     tpa = Requests.of(this, "/tpa", Duration.ofSeconds(60), () -> messages.get().tpa());
 * }
 *
 * // /tpa <player>
 * tpa.send(sender, target, Direction.TO_THEM);
 * // /tpa accept [player]   (the buttons run "/tpa accept <sender>")
 * tpa.accept(target, name).ifPresent(request -> teleport(request));
 * // /tpa deny [player], /tpa cancel [player]
 * tpa.decline(target, name);
 * tpa.cancel(sender, name);
 * }</pre>
 *
 * <h2>What it takes care of</h2>
 * <ul>
 *   <li>The centred request block with {@code [✔ ACCEPT]} and {@code [✘ DECLINE]} buttons, which run
 *       {@code <command> accept <sender>} and {@code <command> deny <sender>}.</li>
 *   <li>One request per sender and receiver: a second one while the first waits is refused.</li>
 *   <li>Expiry, telling both sides.</li>
 *   <li>A player who quits takes every request they sent or received with them, silently.</li>
 *   <li>Answering without a name answers the newest request; {@link #pendingFor} feeds suggestions.</li>
 * </ul>
 *
 * <p>What a request is about, and what accepting it does, stays the plugin's: {@link #accept}
 * hands the request back and the plugin acts on it. A plugin that refuses some requests (the
 * receiver is busy, blocks requests, is in another world) checks that before {@link #send}.
 *
 * <h2>Threads</h2>
 * Every method is safe from any thread. Messages are sent on each player's own thread; expiry
 * timers are the plugin's tasks, cancelled when it is disabled.
 *
 * @param <T> what the plugin attaches to a request
 * @since 1.785.0
 */
public final class Requests<T> {

    private final PluginMessages messages;
    private final TaskScheduler tasks;
    private final String command;
    private final Duration expiry;
    private final java.util.function.Supplier<RequestMessages> text;
    /** Every pending request, by sender then receiver. */
    private final Map<Pair, Pending<T>> pending = new ConcurrentHashMap<>();

    private Requests(Plugin plugin, String command, Duration expiry,
                     java.util.function.Supplier<RequestMessages> text) {
        this.command = command;
        this.expiry = expiry;
        this.text = text;
        this.messages = PluginMessages.of(plugin);
        this.tasks = Tasks.of(plugin);
        Bukkit.getPluginManager().registerEvents(new QuitListener(), plugin);
    }

    /**
     * Requests of one kind for a plugin.
     *
     * @param plugin   whose tasks and {@code %prefix%} it uses
     * @param command  the root command the buttons run, with its slash ({@code "/tpa"})
     * @param expiry   how long a request waits
     * @param messages its lines, read each time one is sent, so a reload applies at once
     * @return a new set of requests; hold one per kind
     */
    public static <T> @NotNull Requests<T> of(@NotNull Plugin plugin, @NotNull String command,
                                              @NotNull Duration expiry,
                                              @NotNull java.util.function.Supplier<RequestMessages> messages) {
        if (expiry.isNegative() || expiry.isZero()) throw new IllegalArgumentException("expiry must be positive");
        return new Requests<>(Objects.requireNonNull(plugin, "plugin"), Objects.requireNonNull(command, "command"),
                expiry, Objects.requireNonNull(messages, "messages"));
    }

    // ── Reading ───────────────────────────────────────────────────────────

    /** The names of the players with a request waiting for this one, newest first: for suggestions. */
    public @NotNull List<String> pendingFor(@NotNull UUID to) {
        return to(to).stream().map(Request::fromName).toList();
    }

    /** The requests waiting for a player, newest first. */
    public @NotNull List<Request<T>> to(@NotNull UUID to) {
        return pending.values().stream().map(Pending::request)
                .filter(request -> request.to().equals(to))
                .sorted(Comparator.comparingLong(Request<T>::sentAt).reversed())
                .toList();
    }

    /** The requests a player sent that still wait, newest first. */
    public @NotNull List<Request<T>> from(@NotNull UUID from) {
        return pending.values().stream().map(Pending::request)
                .filter(request -> request.from().equals(from))
                .sorted(Comparator.comparingLong(Request<T>::sentAt).reversed())
                .toList();
    }

    // ── Sending ───────────────────────────────────────────────────────────

    /** As {@link #send(Player, Player, Object, Values)} with no extra values. */
    public @NotNull Optional<Request<T>> send(@NotNull Player from, @NotNull Player to, @NotNull T payload) {
        return send(from, to, payload, null);
    }

    /**
     * Sends a request and shows the receiver the request block.
     *
     * @param values extra placeholders for every line of this request (a kit, a price), or {@code null}
     * @return the request; empty when it was refused (to oneself, or one already waits)
     */
    public @NotNull Optional<Request<T>> send(@NotNull Player from, @NotNull Player to, @NotNull T payload,
                                              @Nullable Values values) {
        RequestMessages lines = text.get();
        if (from.getUniqueId().equals(to.getUniqueId())) {
            send(from, lines.self(), values(null, values));
            return Optional.empty();
        }
        long now = System.currentTimeMillis();
        Request<T> request = new Request<>(from.getUniqueId(), from.getName(), to.getUniqueId(), to.getName(),
                Objects.requireNonNull(payload, "payload"), now, now + expiry.toMillis());
        Pending<T> entry = new Pending<>(request, values);
        Pair key = new Pair(request.from(), request.to());
        if (pending.putIfAbsent(key, entry) != null) {
            send(from, lines.alreadySent(), values(to.getName(), values));
            return Optional.empty();
        }
        entry.timer = tasks.runLater(Math.max(1L, Ticks.fromMillis(expiry.toMillis())), () -> expire(key, entry));
        send(from, lines.sent(), values(to.getName(), values));
        Values block = values(from.getName(), values)
                .put("time", TimeFormats.render(expiry, TimeFormats.Style.AUTO))
                .put("accept", button(command + " accept " + from.getName(), lines.acceptHover(), lines.acceptButton()))
                .put("decline", button(command + " deny " + from.getName(), lines.declineHover(), lines.declineButton()));
        onPlayer(to, () -> messages.send(to, lines.request(), block));
        return Optional.of(request);
    }

    // ── Answering ─────────────────────────────────────────────────────────

    /**
     * Accepts a request; the plugin then does what it was about.
     *
     * @param from the sender's name as typed; {@code null} for the newest request
     * @return the request, no longer pending; empty when none matched (the player was told)
     */
    public @NotNull Optional<Request<T>> accept(@NotNull Player to, @Nullable String from) {
        RequestMessages lines = text.get();
        Optional<Pending<T>> taken = take(to, from);
        if (taken.isEmpty()) return Optional.empty();
        Request<T> request = taken.get().request;
        send(to, lines.youAccepted(), values(request.fromName(), taken.get().values));
        send(Bukkit.getPlayer(request.from()), lines.accepted(), values(request.toName(), taken.get().values));
        return Optional.of(request);
    }

    /**
     * Declines a request, telling its sender.
     *
     * @param from the sender's name as typed; {@code null} for the newest request
     * @return the request; empty when none matched (the player was told)
     */
    public @NotNull Optional<Request<T>> decline(@NotNull Player to, @Nullable String from) {
        RequestMessages lines = text.get();
        Optional<Pending<T>> taken = take(to, from);
        if (taken.isEmpty()) return Optional.empty();
        Request<T> request = taken.get().request;
        send(to, lines.youDeclined(), values(request.fromName(), taken.get().values));
        send(Bukkit.getPlayer(request.from()), lines.declined(), values(request.toName(), taken.get().values));
        return Optional.of(request);
    }

    /**
     * The sender withdraws a request, telling its receiver.
     *
     * @param to the receiver's name as typed; {@code null} for the newest request sent
     * @return the request; empty when none matched (the player was told)
     */
    public @NotNull Optional<Request<T>> cancel(@NotNull Player from, @Nullable String to) {
        RequestMessages lines = text.get();
        Optional<Request<T>> match = from(from.getUniqueId()).stream()
                .filter(request -> to == null || request.toName().equalsIgnoreCase(to))
                .findFirst();
        Pending<T> entry = match.map(request -> remove(new Pair(request.from(), request.to()))).orElse(null);
        if (entry == null) {
            send(from, lines.nothingSent(), values(to == null ? "" : to, null));
            return Optional.empty();
        }
        send(from, lines.youCancelled(), values(entry.request.toName(), entry.values));
        send(Bukkit.getPlayer(entry.request.to()), lines.cancelled(), values(entry.request.fromName(), entry.values));
        return Optional.of(entry.request);
    }

    /** Drops every request a player sent or received, without telling anyone. Runs on quit by itself. */
    public void forget(@NotNull UUID player) {
        for (Pair key : List.copyOf(pending.keySet())) {
            if (key.from().equals(player) || key.to().equals(player)) remove(key);
        }
    }

    /** Drops every request, for a reload or shutdown. */
    public void clear() {
        List.copyOf(pending.keySet()).forEach(this::remove);
    }

    // ── Steps ─────────────────────────────────────────────────────────────

    private Optional<Pending<T>> take(Player to, @Nullable String from) {
        Optional<Request<T>> match = to(to.getUniqueId()).stream()
                .filter(request -> from == null || request.fromName().equalsIgnoreCase(from))
                .findFirst();
        Pending<T> entry = match.map(request -> remove(new Pair(request.from(), request.to()))).orElse(null);
        if (entry == null) {
            send(to, text.get().none(), values(from == null ? "" : from, null));
            return Optional.empty();
        }
        return Optional.of(entry);
    }

    /** Takes a request out, once: whoever removes it answers it. */
    private @Nullable Pending<T> remove(Pair key) {
        Pending<T> entry = pending.remove(key);
        if (entry != null && entry.timer != null) entry.timer.cancel();
        return entry;
    }

    private void expire(Pair key, Pending<T> entry) {
        if (!pending.remove(key, entry)) return;
        RequestMessages lines = text.get();
        send(Bukkit.getPlayer(entry.request.from()), lines.expired(), values(entry.request.toName(), entry.values));
        send(Bukkit.getPlayer(entry.request.to()), lines.expiredTarget(), values(entry.request.fromName(), entry.values));
    }

    private Values values(@Nullable String player, @Nullable Values extra) {
        Values values = Values.of();
        if (extra != null) values.map().putAll(extra.map());
        if (player != null) values.putText("player", player);
        return values.put("command", command);
    }

    /**
     * A clickable button that runs a command, as the request block draws it.
     *
     * @param command what clicking runs, with its slash
     * @param hover   what hovering says
     * @param label   what the button reads
     * @return the MiniMessage markup
     */
    public static @NotNull String button(@NotNull String command, @NotNull String hover, @NotNull String label) {
        return "<click:run_command:'" + command + "'><hover:show_text:'" + hover + "'>" + label + "</hover></click>";
    }

    private void send(@Nullable Player player, @Nullable String line, @Nullable Values values) {
        if (player == null || line == null || line.isBlank()) return;
        onPlayer(player, () -> messages.send(player, line, values));
    }

    private void onPlayer(Player player, Runnable work) {
        if (tasks.isOwnedBy(player)) work.run();
        else tasks.runAtEntity(player, work);
    }

    private record Pair(UUID from, UUID to) {
    }

    private static final class Pending<T> {
        private final Request<T> request;
        private final @Nullable Values values;
        private volatile TaskHandle timer;

        private Pending(Request<T> request, @Nullable Values values) {
            this.request = request;
            this.values = values;
        }

        private Request<T> request() {
            return request;
        }
    }

    private final class QuitListener implements Listener {
        @EventHandler(priority = EventPriority.MONITOR)
        public void onQuit(PlayerQuitEvent event) {
            forget(event.getPlayer().getUniqueId());
        }
    }
}
