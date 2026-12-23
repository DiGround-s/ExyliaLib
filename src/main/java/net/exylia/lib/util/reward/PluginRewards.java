package net.exylia.lib.util.reward;

import net.exylia.lib.debug.Debug;
import net.exylia.lib.session.Stays;
import net.exylia.lib.session.Transits;
import net.exylia.lib.task.TaskScheduler;
import net.exylia.lib.task.Tasks;
import net.exylia.lib.text.Text;
import net.exylia.lib.util.internal.Conditions;
import net.exylia.lib.util.reward.internal.ItemGiver;
import net.exylia.lib.util.reward.internal.Providers;
import net.exylia.lib.util.reward.internal.Rolls;
import net.exylia.lib.util.editor.Editors;
import net.exylia.lib.util.editor.ListEditor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * One plugin's view of the reward module.
 *
 * <pre>{@code
 * private PluginRewards rewards;
 *
 * public void onEnable() {
 *     rewards = Rewards.of(this);
 *     rewards.pending(myPendingRewardTable);
 * }
 *
 * // when somebody wins
 * rewards.give(winner, event.rewards());
 * }</pre>
 *
 * <h2>Per plugin, not static</h2>
 * The scheduler that puts a delivery on the right thread, the console that hears
 * about a broken reward, and the table that keeps what an offline player is owed
 * all belong to the plugin that asked. A shared static would hand one plugin's
 * pending rewards to another and would keep delivering after a classloader was
 * gone.
 *
 * <h2>Threading</h2>
 * {@link #give} hands the rewards over on the calling thread, which must be the
 * one that owns the player. From anywhere else &mdash; a database callback, a
 * web request, any async path &mdash; call {@link #giveOnPlayerThread}, which
 * moves the work there itself. That is what makes it correct on Folia.
 *
 * <p>{@link #claim} arranges both halves on its own: the store is read off the
 * main thread and the delivery comes back onto the player's.
 *
 * @since 1.34.0
 */
public final class PluginRewards {

    private final Plugin plugin;
    private final TaskScheduler tasks;
    private final Debug debug;

    private final AtomicLong given = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();

    /** Reported once per broken reward rather than once per delivery. */
    private final Set<String> reported = ConcurrentHashMap.newKeySet();

    private volatile OverflowPolicy overflow = OverflowPolicy.DROP;
    private volatile PendingRewards pending;
    private volatile boolean claimingOnJoin;

    /**
     * Players owed something while they were online, by when: a full inventory
     * under {@link OverflowPolicy#QUEUE}. Their join already happened, so
     * {@link #claimOnJoin} retries them on a timer instead of waiting for the next.
     */
    private final Map<UUID, Long> waiting = new ConcurrentHashMap<>();

    /** Deliveries waiting for their player's thread. */
    private final java.util.Set<Delivery> underway = ConcurrentHashMap.newKeySet();

    private static final long RETRY_TICKS = 20L * 30;
    /** Long enough for {@link PendingRewards#keep}'s scheduled write to land. */
    private static final long SETTLE_MILLIS = 5_000L;
    private volatile Rolls.Dice dice = Rolls.RANDOM;
    private volatile ItemGiver items = ItemGiver.BUKKIT;

    /**
     * Returns whether this view belongs to the given load of its plugin.
     *
     * <p>Identity, not {@code equals}: that one is final on {@code Plugin} and
     * compares names, which is what two loads of the same plugin share.
     */
    boolean ownedBy(@NotNull Plugin other) {
        return plugin == other;
    }

    PluginRewards(@NotNull Plugin plugin) {
        this.plugin = plugin;
        this.tasks = Tasks.of(plugin);
        this.debug = Debug.of(plugin);
    }

    /** The plugin these belong to. */
    public @NotNull Plugin plugin() {
        return plugin;
    }

    // --------------------------------------------------------------- settings

    /**
     * What happens to an item a player has no room for.
     *
     * <p>{@link OverflowPolicy#DROP} unless told otherwise.
     *
     * @param policy the policy
     * @return this
     */
    public @NotNull PluginRewards overflow(@NotNull OverflowPolicy policy) {
        this.overflow = policy;
        return this;
    }

    /**
     * What happens to an item a player has no room for, as
     * {@link #overflow(OverflowPolicy)} set it.
     *
     * @return the policy; {@link OverflowPolicy#DROP} unless told otherwise
     * @since 1.482.0
     */
    public @NotNull OverflowPolicy overflow() {
        return overflow;
    }

    /**
     * Where rewards wait for a player who is not here.
     *
     * <p>Required by {@link #giveLater} and by {@link OverflowPolicy#QUEUE};
     * without it both report a failure rather than losing the reward quietly.
     *
     * @param store the plugin's own table
     * @return this
     */
    public @NotNull PluginRewards pending(@NotNull PendingRewards store) {
        this.pending = store;
        return this;
    }

    /**
     * Where this plugin's rewards wait, as {@link #pending(PendingRewards)} set it.
     *
     * @return the store, or {@code null} when the plugin never set one
     * @since 1.220.0
     */
    public @Nullable PendingRewards pending() {
        return pending;
    }

    /**
     * Hands every player what they are owed as they join, and says nothing.
     *
     * <p>The listener a plugin would otherwise write, and the one it is easiest
     * to forget: a queue nobody drains is a table that only grows. Registered
     * once however many times this is called.
     *
     * @return this
     * @since 1.128.0
     */
    public @NotNull PluginRewards claimOnJoin() {
        return claimOnJoin((player, delivery) -> { });
    }

    /**
     * Hands every player what they are owed as they join.
     *
     * <p>Called only when something was actually owed, on the player's own
     * thread, which is where a message about it belongs:
     *
     * <pre>{@code
     * rewards.pending(PendingRewards.database(this))
     *        .claimOnJoin((player, delivery) -> messages.pending(player, delivery.given()));
     * }</pre>
     *
     * <p>Registered once however many times this is called, so a reload that
     * rebuilds the plugin's settings does not hand a reward over twice.
     *
     * <p>A player owed something while online, because their inventory was
     * full, is retried every 30 seconds once they have a free slot rather than
     * at their next join. {@code then} hears about those deliveries too.
     *
     * <p>A player a stay keeps, or is still giving their own things back to,
     * is retried the same way (since 1.807.0): the inventory they hold then is
     * replaced, and a reward put in it would go with it.
     *
     * @param then what to do with the delivery, on the player's thread
     * @return this
     * @since 1.128.0
     */
    public @NotNull PluginRewards claimOnJoin(
            @NotNull java.util.function.BiConsumer<Player, RewardDelivery> then) {
        synchronized (this) {
            if (claimingOnJoin) return this;
            claimingOnJoin = true;
        }
        org.bukkit.Bukkit.getPluginManager().registerEvents(new Listener() {
            // Last: whoever recovers a stay on this join has started by now.
            @EventHandler(priority = org.bukkit.event.EventPriority.MONITOR)
            public void onJoin(PlayerJoinEvent event) {
                Player player = event.getPlayer();
                if (borrowed(player.getUniqueId())) {
                    waiting.put(player.getUniqueId(), System.currentTimeMillis());
                    return;
                }
                waiting.remove(player.getUniqueId());
                claim(player, delivery -> then.accept(player, delivery));
            }
        }, plugin);
        tasks.runAsyncTimer(RETRY_TICKS, RETRY_TICKS, () -> retry(then));
        return this;
    }

    /** Whether what the player holds is about to be replaced by their own things, and a reward with it. */
    private static boolean borrowed(UUID player) {
        return Stays.isRecovering(player) || Stays.keeper(player).isPresent() || Transits.isHeld(player);
    }

    private void retry(java.util.function.BiConsumer<Player, RewardDelivery> then) {
        long settled = System.currentTimeMillis() - SETTLE_MILLIS;
        waiting.forEach((id, since) -> {
            if (since > settled) return;
            Player player = org.bukkit.Bukkit.getPlayer(id);
            if (player == null) {
                // Their next join claims it.
                waiting.remove(id);
                return;
            }
            tasks.runAtEntity(player, () -> {
                // Claiming into a full inventory would only queue it again.
                if (player.getInventory().firstEmpty() == -1 || borrowed(id)) return;
                if (waiting.remove(id) != null) {
                    claim(player, delivery -> then.accept(player, delivery));
                }
            });
        });
    }

    // ---------------------------------------------------------------- giving

    /**
     * Gives a player their rewards.
     *
     * <p>Each reward is checked, rolled and handed over on its own: one that
     * fails costs the player nothing else on the list.
     *
     * <p>Must be called on the thread that owns the player. From anywhere else,
     * use {@link #giveOnPlayerThread}.
     *
     * @param player  who gets them, on this thread
     * @param rewards what they get
     * @return what became of each
     */
    /**
     * A screen for editing a list of rewards.
     *
     * <pre>{@code
     * rewards.editor(zone.rewards())
     *        .title("{primary}&lPOWER-UP REWARDS")
     *        .onSave(edited -> manager.save(zone, edited))
     *        .onCancel(() -> setupMenu.open(player))
     *        .open(player);
     * }</pre>
     *
     * <p>Pagination, add, edit, delete, copy, paste, save and cancel, over the
     * one screen every list editor in the library shares. A reward copied here
     * pastes into any other reward editor, in this plugin or another.
     *
     * @param rewards what is being edited; copied, never held
     * @return the editor, ready to open
     * @since 1.56.0
     */
    public @NotNull ListEditor<RewardEntry> editor(@NotNull List<RewardEntry> rewards) {
        return Editors.of(plugin()).list(new RewardDescriptor(plugin()), RewardEntry.class, rewards);
    }

    /**
     * The same, for a list drawn by weight ({@link #roll}, {@link #pick}, a
     * crate) rather than one where every reward rolls on its own.
     *
     * <p>Each row's real share counts its weight, shift + left and shift + right
     * raise and lower the weight in place with every share redrawn, and a sort
     * button orders the list by weight.
     *
     * @param rewards what is being edited; copied, never held
     * @return the editor, ready to open
     * @since 1.275.0
     */
    public @NotNull ListEditor<RewardEntry> weightedEditor(@NotNull List<RewardEntry> rewards) {
        return weightedEditor(rewards, entry -> List.of());
    }

    /**
     * The same, with lines of the plugin's own under each row.
     *
     * <pre>{@code
     * rewards.weightedEditor(crate.rewards(), reward -> List.of(" {letters}Rarity "
     *         + "{letters_black}» " + tiers.of(reward).display()))
     * }</pre>
     *
     * @param rewards   what is being edited; copied, never held
     * @param extraLore asked again on every redraw, so a line that follows the
     *                  weight, like a rarity, moves with it
     * @return the editor, ready to open
     * @since 1.275.0
     */
    public @NotNull ListEditor<RewardEntry> weightedEditor(@NotNull List<RewardEntry> rewards,
                                                           @NotNull java.util.function.Function<RewardEntry, List<String>> extraLore) {
        return weightedEditor(rewards, (entry, siblings) -> extraLore.apply(entry));
    }

    /**
     * The same, with the plugin's lines also handed the list as it stands now,
     * so a line that depends on the whole draw (a rarity read from the real
     * share) moves as other rewards change.
     *
     * <p>A weighted editor does not ask for a chance: the weight already says
     * how often. A reward that still carries a chance below 100 shows and
     * asks for it, so it can be cleared.
     *
     * @param rewards   what is being edited; copied, never held
     * @param extraLore the row and every row in the editor, asked on every redraw
     * @return the editor, ready to open
     * @since 1.368.0
     */
    public @NotNull ListEditor<RewardEntry> weightedEditor(@NotNull List<RewardEntry> rewards,
                                                           @NotNull java.util.function.BiFunction<RewardEntry, List<RewardEntry>, List<String>> extraLore) {
        return Editors.of(plugin()).list(new RewardDescriptor(plugin(), true, extraLore), RewardEntry.class, rewards)
                .button(RewardDescriptor.sortByWeight());
    }

    /**
     * The same, also asking each reward's {@link RewardEntry#limit() total copies},
     * for a plugin that counts what it hands out (a crate with a reward that only
     * so many players may ever win).
     *
     * @param rewards   what is being edited; copied, never held
     * @param extraLore the row and every row in the editor, asked on every redraw
     * @return the editor, ready to open
     * @since 1.740.0
     */
    public @NotNull ListEditor<RewardEntry> limitedEditor(@NotNull List<RewardEntry> rewards,
                                                          @NotNull java.util.function.BiFunction<RewardEntry, List<RewardEntry>, List<String>> extraLore) {
        return Editors.of(plugin()).list(new RewardDescriptor(plugin(), true, extraLore, true), RewardEntry.class, rewards)
                .button(RewardDescriptor.sortByWeight());
    }

    public @NotNull RewardDelivery give(@NotNull Player player,
                                        @NotNull List<RewardEntry> rewards) {
        if (rewards.isEmpty()) {
            return RewardDelivery.EMPTY;
        }
        List<RewardResult> results = new ArrayList<>(rewards.size());
        for (RewardEntry entry : Rolls.ordered(rewards)) {
            results.add(deliver(entry, player));
        }
        return new RewardDelivery(results);
    }

    /**
     * Gives a player their rewards, with every item thrown out at a spot
     * instead of put in their inventory.
     *
     * <p>A pinata, a loot burst, a boss that spills its drops: the items land
     * on the ground for whoever grabs them, while money, experience, commands,
     * messages and potions still reach the player. Each reward is rolled,
     * checked and reported exactly as {@link #give(Player, List)} does, and the
     * overflow policy never applies, because nothing goes into an inventory.
     *
     * <p>Must be called on the thread that owns both the player and the spot.
     *
     * @param player  who earned them
     * @param rewards what they earned
     * @param at      where the items come out
     * @return what became of each reward
     * @since 1.191.0
     */
    public @NotNull RewardDelivery giveDropping(@NotNull Player player,
                                                @NotNull List<RewardEntry> rewards,
                                                @NotNull org.bukkit.Location at) {
        if (rewards.isEmpty()) {
            return RewardDelivery.EMPTY;
        }
        ItemGiver hands = items;
        ItemGiver scattering = new ItemGiver() {
            @Override
            public int give(@NotNull Player ignored, @NotNull String snapshot, int amount) {
                return hands.dropAt(at, snapshot, amount) ? 0 : UNREADABLE;
            }

            @Override
            public void drop(@NotNull Player ignored, @NotNull String snapshot, int amount) {
                hands.dropAt(at, snapshot, amount);
            }

            @Override
            public boolean dropAt(@NotNull org.bukkit.Location where, @NotNull String snapshot, int amount) {
                return hands.dropAt(where, snapshot, amount);
            }
        };
        List<RewardResult> results = new ArrayList<>(rewards.size());
        for (RewardEntry entry : Rolls.ordered(rewards)) {
            results.add(deliver(entry, player, scattering));
        }
        return new RewardDelivery(results);
    }

    /**
     * Gives a player their rewards, wherever the caller happens to be.
     *
     * <p>The work is moved onto the thread that owns the player, so this is the
     * one to call from a database callback or any other async path.
     *
     * @param player  who gets them
     * @param rewards what they get
     * @param then    told what became of them, on the player's thread
     */
    public void giveOnPlayerThread(@NotNull Player player,
                                   @NotNull List<RewardEntry> rewards,
                                   @NotNull java.util.function.Consumer<RewardDelivery> then) {
        tasks.runAtEntity(player, () -> then.accept(give(player, rewards)));
    }

    /**
     * Gives one reward.
     *
     * @param player who gets it
     * @param reward what they get
     * @return what became of it
     */
    public @NotNull RewardResult give(@NotNull Player player, @NotNull RewardEntry reward) {
        return deliver(reward, player);
    }

    /**
     * Gives a player one item, under the plugin's {@link #overflow(OverflowPolicy)
     * overflow policy}.
     *
     * <p>The line every plugin was writing by hand. {@code addItem} hands back
     * what would not fit, and a caller reading those leftovers still has to
     * decide what becomes of them &mdash; every one of them decided "drop it at
     * their feet", which is the one answer that loses the item to a mob, a
     * despawn or a hopper. Routed through a reward instead, a full inventory is
     * answered by the policy the plugin already chose: kept in the pending table
     * and handed over on their next join under {@link OverflowPolicy#QUEUE}.
     *
     * <p>The stack's own amount is what is given.
     *
     * @param player who gets it
     * @param item   what they get
     * @return what became of it
     * @since 1.129.0
     */
    public @NotNull RewardResult giveItem(@NotNull Player player, @NotNull ItemStack item) {
        return give(player, RewardEntry.item(Rewards.snapshot(item))
                .fixedAmount(item.getAmount())
                .build());
    }

    /**
     * Gives whichever of these the weights choose, and only that one.
     *
     * <p>A loot table: exactly one reward happens. Its own
     * {@link RewardEntry#chance()} still applies afterwards, so a rare winner can
     * still miss.
     *
     * @param player  who gets it
     * @param rewards the group to pick from
     * @return what became of the winner, or an empty delivery if there was none
     */
    public @NotNull RewardDelivery roll(@NotNull Player player,
                                        @NotNull List<RewardEntry> rewards) {
        RewardEntry winner = Rolls.pick(rewards, dice);
        if (winner == null) {
            return RewardDelivery.EMPTY;
        }
        return new RewardDelivery(List.of(deliver(winner, player)));
    }

    /**
     * Picks a winner without giving it.
     *
     * <p>For showing a player what they are about to win, or for a plugin that
     * wants to store the result and hand it over later.
     *
     * @param rewards the group to pick from
     * @return the winner, or {@code null} if every weight was zero
     */
    public @Nullable RewardEntry pick(@NotNull List<RewardEntry> rewards) {
        return Rolls.pick(rewards, dice);
    }

    /**
     * Whether a player may be handed a reward at all: its permission, then its
     * condition.
     *
     * <p>The half of {@link #give(Player, RewardEntry)} that does not depend on
     * chance, asked ahead of a draw so a reward the player could never receive
     * is never drawn for them. Call it on the player's thread: a condition reads
     * placeholders.
     *
     * @param player who would receive it
     * @param reward what they would receive
     * @return whether nothing but its chance stands between them
     * @since 1.273.0
     */
    public boolean eligible(@NotNull Player player, @NotNull RewardEntry reward) {
        String permission = reward.permission();
        if (permission != null && !permission.isBlank() && !player.hasPermission(permission)) {
            return false;
        }
        String condition = reward.condition();
        return condition == null || condition.isBlank()
                || Conditions.holds(condition, player, (subject, problem) -> report(reward, subject, problem));
    }

    /**
     * Rolls a reward's chance and amount now, and answers it decided.
     *
     * <p>For something shown before it is handed over &mdash; a crate that
     * spins, a card that turns &mdash; where what was shown must be what
     * arrives. The answer has a chance of 100, its amount pinned to the one
     * rolled and no permission or condition, so a later {@link #give} or
     * {@link #deliver(UUID, List)} hands it over exactly so, whenever and
     * wherever that happens. Ask {@link #eligible} first: nothing is asked
     * again. Safe from any thread.
     *
     * @param reward the reward as configured
     * @return the decided reward, or {@code null} when its chance missed
     * @since 1.273.0
     */
    public @Nullable RewardEntry settle(@NotNull RewardEntry reward) {
        if (!Rolls.rolled(reward, dice)) {
            return null;
        }
        int amount = Rolls.amount(reward, dice);
        RewardEntry.Builder decided = reward.toBuilder()
                .chance(RewardEntry.ALWAYS)
                .permission(null)
                .condition(null);
        // A range of one keeps the reward ranged, which is what tells an
        // experience or money reward to pay the rolled amount and not its value.
        return (reward.isRanged() ? decided.amountBetween(amount, amount) : decided).build();
    }

    /**
     * Keeps rewards for a player who is not here.
     *
     * <p>They are handed over by {@link #claim} the next time the player is
     * around. Needs a {@link #pending(PendingRewards) store}.
     *
     * <p>A store that will not hold any more hands them back rather than losing
     * them. A player who is here then gets them now, on their own thread, with
     * whatever does not fit dropped at their feet; one who is not is kept
     * anyway, as far as the store allows.
     *
     * @param player who is owed them
     * @param owed   what they are owed
     * @return whether they were handed to the store
     */
    public boolean giveLater(@NotNull UUID player, @NotNull List<RewardEntry> owed) {
        if (owed.isEmpty()) {
            return true;
        }
        PendingRewards store = pending;
        if (store == null) {
            debug.error("Rewards were owed to " + player
                    + " but this plugin has no pending-reward store; they are lost."
                    + " Call PluginRewards.pending(...) during onEnable.");
            return false;
        }
        try {
            store.keep(player, List.copyOf(owed), rest -> handBack(store, player, rest));
            if (claimingOnJoin && org.bukkit.Bukkit.getPlayer(player) != null) {
                waiting.put(player, System.currentTimeMillis());
            }
            return true;
        } catch (RuntimeException unwritable) {
            debug.error("Could not keep " + owed.size() + " reward(s) owed to " + player + ".",
                    unwritable);
            return false;
        }
    }

    /**
     * What a store refused. Never lost: given now to a player who is here, with
     * the overflow dropped, since queueing it again is what was just refused;
     * kept without a ceiling's refusal for one who is not.
     */
    private void handBack(PendingRewards store, UUID id, List<RewardEntry> rest) {
        Player online = org.bukkit.Bukkit.getPlayer(id);
        if (online == null || !online.isOnline()) {
            store.keep(id, rest);
        } else if (tasks.isOwnedBy(online)) {
            giveDroppingOverflow(online, rest);
        } else {
            tasks.runAtEntity(online, () -> giveDroppingOverflow(online, rest), () -> store.keep(id, rest));
        }
    }

    private void giveDroppingOverflow(Player player, List<RewardEntry> rewards) {
        for (RewardEntry entry : Rolls.ordered(rewards)) {
            deliver(entry, player, items, OverflowPolicy.DROP);
        }
    }

    /**
     * Throws rewards out at a spot for whoever grabs them, earned by nobody in
     * particular: a mob's loot, a burst from a broken crate.
     *
     * <p>Items land on the ground and experience comes out as orbs, each rolled
     * as {@link #give(Player, List)} rolls it. Everything else needs somebody to
     * receive it and is handed back unrolled, for the caller to give to a
     * player; so is a reward with a permission or a condition, since there is
     * nobody to ask.
     *
     * <p>Must be called on the thread that owns the spot.
     *
     * @param at      where they come out
     * @param rewards what comes out
     * @return what could not be thrown out, in the order given
     * @since 1.211.0
     */
    public @NotNull List<RewardEntry> scatter(@NotNull org.bukkit.Location at,
                                              @NotNull List<RewardEntry> rewards) {
        List<RewardEntry> personal = new ArrayList<>();
        for (RewardEntry entry : Rolls.ordered(rewards)) {
            boolean asks = (entry.permission() != null && !entry.permission().isBlank())
                    || (entry.condition() != null && !entry.condition().isBlank());
            RewardType type = entry.type();
            if (asks || (type != RewardType.ITEM && type != RewardType.EXPERIENCE)) {
                personal.add(entry);
                continue;
            }
            if (!Rolls.rolled(entry, dice)) {
                continue;
            }
            int amount = Rolls.amount(entry, dice);
            if (type == RewardType.ITEM) {
                if (items.dropAt(at, entry.itemSnapshot(), amount)) {
                    given.incrementAndGet();
                } else {
                    failed.incrementAndGet();
                    debug.warn("Reward \"" + entry.displayName() + "\" names no item; nothing was dropped.");
                }
                continue;
            }
            int points = entry.isRanged() ? amount : Rewards.integer(entry.value());
            if (points > 0) {
                at.getWorld().spawn(at, org.bukkit.entity.ExperienceOrb.class, orb -> orb.setExperience(points));
                given.incrementAndGet();
            }
        }
        return personal;
    }

    /**
     * Gives rewards to somebody, here or not.
     *
     * <p>Online on this server: given on their own thread, from any thread.
     * Dead, quitting, offline or on another server: kept through
     * {@link #giveLater} and claimed on their next join. A player who leaves
     * between the check and the delivery is caught on their thread and queued.
     *
     * @param player  who gets them
     * @param rewards what they get
     * @since 1.207.0
     */
    public void deliver(@NotNull UUID player, @NotNull List<RewardEntry> rewards) {
        if (rewards.isEmpty()) {
            return;
        }
        Player online = org.bukkit.Bukkit.getPlayer(player);
        if (online == null || !online.isOnline()) {
            giveLater(player, rewards);
            return;
        }
        Delivery delivery = new Delivery(player, rewards);
        underway.add(delivery);
        tasks.runAtEntity(online, () -> {
            if (!underway.remove(delivery)) return;
            if (online.isOnline()) {
                give(online, rewards);
            } else {
                giveLater(player, rewards);
            }
        }, () -> {
            if (underway.remove(delivery)) giveLater(player, rewards);
        });
    }

    /** Rewards on their way to the thread of the player who gets them. Compared by identity. */
    private static final class Delivery {
        private final UUID player;
        private final List<RewardEntry> rewards;

        private Delivery(UUID player, List<RewardEntry> rewards) {
            this.player = player;
            this.rewards = rewards;
        }
    }

    /**
     * Keeps what was still on its way for the next join. A disabled plugin's tasks are cancelled,
     * so a delivery asked for in its last tick would otherwise be lost.
     */
    void keepUnderway() {
        for (Delivery delivery : List.copyOf(underway)) {
            if (underway.remove(delivery)) giveLater(delivery.player, delivery.rewards);
        }
    }

    /**
     * Gives an item to somebody, here or not: {@link #deliver(UUID, List)} for
     * one stack, its own amount.
     *
     * @param player who gets it
     * @param item   what they get
     * @since 1.266.0
     */
    public void deliver(@NotNull UUID player, @NotNull ItemStack item) {
        deliver(player, item, item.getAmount());
    }

    /**
     * Gives {@code amount} copies of an item to somebody, here or not, split
     * into the stacks the item allows.
     *
     * <p>Split here rather than handed over as one oversized reward: whatever
     * does not fit is dropped or queued per stack, and a single entity or row
     * holding a thousand of something is not a stack the game knows how to
     * hand back.
     *
     * <pre>{@code
     * rewards.deliver(owner, coreItem);           // the stack as it is
     * rewards.deliver(buyer, template, 640);      // ten stacks of 64
     * }</pre>
     *
     * @param player   who gets them
     * @param template what they get; its own amount is ignored
     * @param amount   how many; zero or less gives nothing
     * @since 1.266.0
     */
    public void deliver(@NotNull UUID player, @NotNull ItemStack template, int amount) {
        deliver(player, stacks(template, amount));
    }

    /** One fixed-amount item reward per full stack, then the remainder. */
    private static @NotNull List<RewardEntry> stacks(@NotNull ItemStack template, int amount) {
        List<RewardEntry> entries = new ArrayList<>();
        for (int size : stackSizes(template.getMaxStackSize(), amount)) {
            ItemStack stack = template.clone();
            stack.setAmount(size);
            entries.add(RewardEntry.item(Rewards.snapshot(stack)).fixedAmount(size).build());
        }
        return entries;
    }

    /** {@code amount} split into stacks of at most {@code max}; a max below one counts as one. */
    static int @NotNull [] stackSizes(int max, int amount) {
        int stack = Math.max(1, max);
        int count = amount <= 0 ? 0 : (amount + stack - 1) / stack;
        int[] sizes = new int[count];
        for (int i = 0; i < count; i++) {
            sizes[i] = Math.min(stack, amount - i * stack);
        }
        return sizes;
    }

    /** How close a player must be for {@link #deliver(UUID, List, org.bukkit.Location)} to drop at the spot. */
    public static final int DROP_REACH = 32;

    /**
     * Gives rewards with the items thrown out at a spot when the player is
     * there to grab them, and through {@link #deliver(UUID, List)} otherwise.
     *
     * <p>They drop only when the player is online, they and the spot are owned
     * by the calling thread,
     * and they are within {@link #DROP_REACH} blocks of it in its world; far away,
     * on another thread or gone, nothing is left on the ground for nobody.
     * Call it on the spot's thread when it may drop.
     *
     * @param player  who earned them
     * @param rewards what they earned
     * @param dropAt  where items come out; {@code null} always delivers
     * @since 1.207.0
     */
    public void deliver(@NotNull UUID player, @NotNull List<RewardEntry> rewards,
                        @Nullable org.bukkit.Location dropAt) {
        if (rewards.isEmpty()) {
            return;
        }
        Player online = dropAt == null ? null : org.bukkit.Bukkit.getPlayer(player);
        if (online != null && online.isOnline() && tasks.isOwnedBy(online) && tasks.isOwnedBy(dropAt)
                && near(online, dropAt)) {
            giveDropping(online, rewards, dropAt);
        } else {
            deliver(player, rewards);
        }
    }

    private static boolean near(Player player, org.bukkit.Location at) {
        return player.getWorld().equals(at.getWorld())
                && player.getLocation().distanceSquared(at) < (double) DROP_REACH * DROP_REACH;
    }

    /**
     * Hands a player everything they were owed.
     *
     * <p>What a join listener calls. Reading the store is done off the main
     * thread and the delivery comes back onto the player's, so a plugin does not
     * arrange either.
     *
     * <p>An item that does not fit goes back to the store and is reported
     * {@link RewardOutcome#QUEUED}, whatever the {@link #overflow(OverflowPolicy)
     * overflow policy}: what was kept for a player is never dropped by claiming it.
     *
     * @param player who is claiming
     * @param then   told what became of them, on the player's thread; not called
     *               at all when nothing was owed, or when the store could not be
     *               read
     */
    public void claim(@NotNull Player player,
                      @NotNull java.util.function.Consumer<RewardDelivery> then) {
        claim(player, PendingRewards::claim, false, then);
    }

    /**
     * Hands a player one batch they were owed, leaving the rest waiting.
     *
     * <p>What a staff screen's "give now" does. Arranged like
     * {@link #claim(Player, java.util.function.Consumer)}: the store is read
     * off the main thread and the delivery comes back onto the player's.
     *
     * @param player who receives it
     * @param batch  its {@link PendingBatch#id()}
     * @param then   told what became of it, on the player's thread; told
     *               {@link RewardDelivery#EMPTY} when the batch was already
     *               gone, and not called when the store could not be read
     * @since 1.220.0
     */
    public void claim(@NotNull Player player, @NotNull String batch,
                      @NotNull java.util.function.Consumer<RewardDelivery> then) {
        claim(player, (store, id) -> store.take(id, batch), true, then);
    }

    private void claim(Player player,
                       java.util.function.BiFunction<PendingRewards, UUID, List<RewardEntry>> take,
                       boolean tellNothing, java.util.function.Consumer<RewardDelivery> then) {
        PendingRewards store = pending;
        if (store == null) {
            then.accept(RewardDelivery.EMPTY);
            return;
        }
        UUID id = player.getUniqueId();
        tasks.runAsync(() -> {
            List<RewardEntry> owed;
            try {
                owed = take.apply(store, id);
            } catch (RuntimeException unreadable) {
                debug.error("Could not read the rewards owed to " + id + ".", unreadable);
                return;
            }
            if (owed.isEmpty()) {
                if (tellNothing) {
                    tasks.runAtEntity(player, () -> then.accept(RewardDelivery.EMPTY));
                }
                return;
            }
            // The store has already let go of them, so the delivery is the only
            // copy there is. A player who died, quit or changed server while the
            // read was in flight has their entity task dropped, and the rewards
            // would go with it: they are owed them again instead, and claim them
            // on their next join.
            tasks.runAtEntity(player, () -> then.accept(giveOwed(player, owed)), () -> {
                debug.warn(id + " was gone before the rewards they claimed reached them;"
                        + " they are owed them again.");
                store.keep(id, owed);
            });
        });
    }

    // ------------------------------------------------------------------ inside

    /** What still does not fit goes back to the store it came from, whatever the plugin's overflow policy. */
    private RewardDelivery giveOwed(Player player, List<RewardEntry> owed) {
        List<RewardResult> results = new ArrayList<>(owed.size());
        for (RewardEntry entry : Rolls.ordered(owed)) {
            results.add(deliver(entry, player, items, OverflowPolicy.QUEUE));
        }
        return new RewardDelivery(results);
    }

    private RewardResult deliver(RewardEntry entry, Player player) {
        return deliver(entry, player, items);
    }

    private RewardResult deliver(RewardEntry entry, Player player, ItemGiver giver) {
        return deliver(entry, player, giver, overflow);
    }

    private RewardResult deliver(RewardEntry entry, Player player, ItemGiver giver, OverflowPolicy policy) {
        // Before the roll, unlike commons, which rolled first. Who may receive a
        // reward does not depend on chance, and asking in that order made a rare
        // reward report a lost roll when the real answer was a misspelled
        // permission or a broken condition — the two things a server owner has
        // to be told about, hidden behind the one thing they expect.
        String permission = entry.permission();
        if (permission != null && !permission.isBlank() && !player.hasPermission(permission)) {
            return RewardResult.skipped(entry, RewardOutcome.NO_PERMISSION);
        }
        String condition = entry.condition();
        if (condition != null && !condition.isBlank()
                && !Conditions.holds(condition, player,
                        (subject, problem) -> report(entry, subject, problem))) {
            return RewardResult.skipped(entry, RewardOutcome.CONDITION_FAILED);
        }
        if (!Rolls.rolled(entry, dice)) {
            return RewardResult.skipped(entry, RewardOutcome.NOT_ROLLED);
        }

        int amount = Rolls.amount(entry, dice);
        RewardResult result = Providers.give(entry, player, amount,
                (who, reward, remaining) -> leftOver(who, reward, remaining, policy), giver, tasks, plugin);
        record(entry, result, player);
        return result;
    }

    private RewardOutcome leftOver(Player player, RewardEntry entry, int remaining, OverflowPolicy policy) {
        String snapshot = entry.itemSnapshot();
        return switch (policy) {
            case DROP -> {
                items.drop(player, snapshot, remaining);
                yield RewardOutcome.GIVEN;
            }
            case QUEUE -> {
                // What is left over, not the original: a player who received
                // four of six is owed two, and owed them without rolling again,
                // because the roll that earned them already happened. Their
                // permission and condition are kept: a reward owed to somebody
                // who has since lost the rank it required is not owed any more.
                RewardEntry rest = entry.toBuilder()
                        .fixedAmount(remaining)
                        .chance(RewardEntry.ALWAYS)
                        .build();
                if (giveLater(player.getUniqueId(), List.of(rest))) {
                    yield RewardOutcome.QUEUED;
                }
                // The store would not take it. Dropping is the one thing left
                // that is not destroying it, which is the whole point of this
                // enum: a plugin asking to queue asked not to lose the item, and
                // an unreachable database does not change what they asked for.
                items.drop(player, snapshot, remaining);
                debug.warn("Reward \"" + entry.displayName() + "\" could not be kept for "
                        + player.getName() + "; it was dropped at their feet instead.");
                yield RewardOutcome.GIVEN;
            }
            case FAIL -> RewardOutcome.NO_ROOM;
        };
    }

    private void record(RewardEntry entry, RewardResult result, Player player) {
        if (result.isGiven()) {
            given.incrementAndGet();
            String message = entry.deliveryMessage();
            if (message != null && !message.isBlank()) {
                // The plugin's own: %prefix% in a reward's message is its prefix.
                Text.from(plugin, message).forPlayer(player).send(player);
            }
            return;
        }
        if (result.outcome().isFailure()) {
            failed.incrementAndGet();
            report(entry, result.outcome().name(),
                    result.detail() != null ? result.detail() : "could not be given");
            if (result.failure() != null) {
                debug.error("A reward failed for " + player.getName() + ".", result.failure());
            }
        }
    }

    /**
     * Says something about a reward once and then stops.
     *
     * <p>A broken reward on a busy event would otherwise print a line per player
     * per win, which is how a real problem becomes invisible.
     *
     * <p>What is remembered and what is printed are deliberately different. A
     * failure detail often carries the player's own resolved values &mdash;
     * {@code eco give Steve 500} &mdash; which is exactly what an operator needs
     * to see and exactly what must not go in the key: keyed on that, the same
     * broken reward reports once per player and the set grows without bound.
     *
     * @param entry   the reward
     * @param subject what makes this problem the same problem, across players
     * @param problem what to print
     */
    private void report(RewardEntry entry, String subject, String problem) {
        if (reported.add(entry.id() + "|" + subject)) {
            debug.warn("Reward \"" + entry.displayName() + "\" " + problem);
        }
    }

    // ------------------------------------------------------------- statistics

    /** How many rewards this plugin has handed over since it started. */
    public long givenCount() {
        return given.get();
    }

    /**
     * How many went wrong.
     *
     * <p>Rewards that lost a roll or failed a condition are not counted: they are
     * outcomes, not faults, and counting them made commons' success rate describe
     * the dice rather than the configuration.
     */
    public long failedCount() {
        return failed.get();
    }

    /** Forgets what has already been reported, so a reload complains afresh. */
    public void forgetProblems() {
        reported.clear();
    }

    /** Replaces the dice. Tests only. */
    void dice(@NotNull Rolls.Dice replacement) {
        this.dice = replacement;
    }

    /** Replaces how an item reaches a player. Tests only. */
    void items(@NotNull ItemGiver replacement) {
        this.items = replacement;
    }

    @Override
    public String toString() {
        return "PluginRewards[" + plugin.getName() + ", " + given.get() + " given]";
    }
}
