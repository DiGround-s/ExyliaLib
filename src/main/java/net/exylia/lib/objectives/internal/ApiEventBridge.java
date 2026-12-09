package net.exylia.lib.objectives.internal;

import net.exylia.lib.api.aimtrainer.event.AimMatchEndEvent;
import net.exylia.lib.api.aimtrainer.event.AimTrainingEndEvent;
import net.exylia.lib.api.capture.event.CaptureEndEvent;
import net.exylia.lib.api.capture.event.ZoneCaptureEvent;
import net.exylia.lib.api.classes.event.AbilityUseEvent;
import net.exylia.lib.api.classes.event.ClassEquipEvent;
import net.exylia.lib.api.clans.event.ClanClaimEvent;
import net.exylia.lib.api.clans.event.ClanCreateEvent;
import net.exylia.lib.api.clans.event.ClanMemberJoinEvent;
import net.exylia.lib.api.crates.event.CrateOpenEvent;
import net.exylia.lib.api.events.event.GameEndEvent;
import net.exylia.lib.api.events.event.GamePlayerJoinEvent;
import net.exylia.lib.api.ffa.event.FfaDeathEvent;
import net.exylia.lib.api.ffa.event.FfaJoinEvent;
import net.exylia.lib.api.ffa.event.FfaKillStreakEvent;
import net.exylia.lib.api.jobs.event.JobLevelUpEvent;
import net.exylia.lib.api.jobs.event.JobPrestigeEvent;
import net.exylia.lib.api.jobs.event.WorkOrderFilledEvent;
import net.exylia.lib.api.market.event.MarketDealEvent;
import net.exylia.lib.api.mines.event.MineBlockBreakEvent;
import net.exylia.lib.api.practice.event.PracticeMatchEndEvent;
import net.exylia.lib.api.practice.event.PracticeQueueJoinEvent;
import net.exylia.lib.api.practicebot.event.PracticeBotDeathEvent;
import net.exylia.lib.api.sandbox.event.SandboxJoinEvent;
import net.exylia.lib.api.specials.event.OneVsOneEndEvent;
import net.exylia.lib.api.specials.event.SpecialItemUseEvent;
import net.exylia.lib.api.survival.event.BountyClaimEvent;
import net.exylia.lib.api.survival.event.HomeSetEvent;
import net.exylia.lib.api.survival.event.KitClaimEvent;
import net.exylia.lib.api.survival.event.RankUpEvent;
import net.exylia.lib.api.survival.event.WarpTeleportEvent;
import net.exylia.lib.api.tabletop.event.TableMatchEndEvent;
import net.exylia.lib.api.totems.event.PlayerTotemSaveEvent;
import net.exylia.lib.api.totemtrainer.event.MatchEndEvent;
import net.exylia.lib.api.totemtrainer.event.TrainingEndEvent;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.ApiStatus;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Function;
import java.util.logging.Level;

/**
 * The public events of the other Exylia plugins, turned into {@code CUSTOM} objectives so every
 * subscriber (Journey steps, battle-pass and daily missions) can count them without each plugin
 * firing its own. A key names the plugin and what happened; the thing is what it happened to:
 * {@code exylia:mines:break} with thing {@code gold}. The events live in this library's API, so
 * listening costs nothing while their plugin is absent: they are simply never fired.
 */
@ApiStatus.Internal
final class ApiEventBridge implements Listener {

    private final Plugin host;

    private ApiEventBridge(Plugin host) {
        this.host = host;
    }

    static void register(Plugin host) {
        new ApiEventBridge(host).registerAll();
    }

    private void registerAll() {
        player(MineBlockBreakEvent.class, MineBlockBreakEvent::getPlayer, e -> "mines:break", MineBlockBreakEvent::getMineId);
        player(CrateOpenEvent.class, CrateOpenEvent::getPlayer, e -> "crates:open", CrateOpenEvent::getCrateId);
        player(ClanCreateEvent.class, ClanCreateEvent::getPlayer, e -> "clans:create", e -> "");
        player(ClanMemberJoinEvent.class, ClanMemberJoinEvent::getPlayer, e -> "clans:join", e -> "");
        player(ClanClaimEvent.class, ClanClaimEvent::getPlayer, e -> "clans:claim", e -> "");
        player(ClassEquipEvent.class, ClassEquipEvent::getPlayer, e -> "classes:equip", e -> e.getPlayerClass().id());
        player(AbilityUseEvent.class, AbilityUseEvent::getPlayer, e -> "classes:ability", e -> e.getPlayerClass().id());
        player(FfaJoinEvent.class, FfaJoinEvent::player, e -> e.spectating() ? null : "ffa:join", FfaJoinEvent::arenaId);
        player(FfaDeathEvent.class, FfaDeathEvent::killer, e -> "ffa:kill", FfaDeathEvent::arenaId);
        player(FfaKillStreakEvent.class, FfaKillStreakEvent::player, e -> "ffa:streak", e -> String.valueOf(e.streak()));
        player(GamePlayerJoinEvent.class, GamePlayerJoinEvent::getPlayer, e -> "events:join", e -> e.getEvent().configId());
        players(GameEndEvent.class, GameEndEvent::getWinners, e -> "events:win", e -> e.getEvent().configId());
        player(PracticeQueueJoinEvent.class, PracticeQueueJoinEvent::player,
                e -> "practice:queue:" + (e.ranked() ? "ranked" : "unranked"), PracticeQueueJoinEvent::kitId);
        players(PracticeMatchEndEvent.class, PracticeMatchEndEvent::winners, e -> "practice:win", e -> "");
        players(PracticeMatchEndEvent.class, e -> concat(e.winners(), e.losers()), e -> "practice:match", e -> "");
        player(PracticeBotDeathEvent.class, PracticeBotDeathEvent::lastTarget, e -> "practicebot:win",
                e -> e.bot().mode().name() + ":" + e.bot().difficulty().name());
        player(KitClaimEvent.class, KitClaimEvent::getPlayer, e -> "survival:kit", e -> e.getKit().id());
        player(RankUpEvent.class, RankUpEvent::getPlayer, e -> "survival:rankup", e -> e.getTo().id());
        player(HomeSetEvent.class, HomeSetEvent::getPlayer, e -> "survival:sethome", e -> "");
        player(WarpTeleportEvent.class, WarpTeleportEvent::getPlayer, e -> "survival:warp", e -> e.getWarp().id());
        player(BountyClaimEvent.class, BountyClaimEvent::getKiller, e -> "survival:bounty", e -> "");
        players(MarketDealEvent.class, e -> List.of(e.getBuyer()), e -> "market:buy", e -> String.valueOf(e.getSource()));
        players(MarketDealEvent.class, e -> List.of(e.getSeller()), e -> "market:sell", e -> String.valueOf(e.getSource()));
        player(SandboxJoinEvent.class, SandboxJoinEvent::getPlayer, e -> "sandbox:join", e -> "");
        player(SpecialItemUseEvent.class, SpecialItemUseEvent::player, e -> "specials:use", SpecialItemUseEvent::itemId);
        player(OneVsOneEndEvent.class, OneVsOneEndEvent::winner, e -> "specials:duel-win", e -> "");
        player(PlayerTotemSaveEvent.class, PlayerTotemSaveEvent::player, e -> "totems:save", e -> "");
        players(TableMatchEndEvent.class, e -> e.getWinner() == null ? List.of() : List.of(e.getWinner()),
                e -> "tabletop:win", e -> "");
        players(ZoneCaptureEvent.class, e -> e.getPlayer().map(List::of).orElse(List.of()), e -> "capture:zone", e -> "");
        players(CaptureEndEvent.class, e -> e.getWinner().map(List::of).orElse(List.of()),
                e -> "capture:win", e -> e.getEvent().id());
        player(AimTrainingEndEvent.class, AimTrainingEndEvent::player,
                e -> e.reason() == AimTrainingEndEvent.Reason.COMPLETED ? "aimtrainer:drill" : null, e -> e.rules().drillId());
        players(AimMatchEndEvent.class, e -> e.cancelled() || e.winner() == null ? List.of() : List.of(e.winner()),
                e -> "aimtrainer:duel-win", e -> e.match().drillId());
        players(AimMatchEndEvent.class, e -> e.cancelled() ? List.of() : List.of(e.match().playerA(), e.match().playerB()),
                e -> "aimtrainer:duel", e -> e.match().drillId());
        player(TrainingEndEvent.class, TrainingEndEvent::player,
                e -> e.reason() == TrainingEndEvent.Reason.COMPLETED ? "totemtrainer:training" : null, e -> e.rules().modeId());
        players(MatchEndEvent.class, e -> e.cancelled() || e.winner() == null ? List.of() : List.of(e.winner()),
                e -> "totemtrainer:duel-win", e -> e.match().modeId());
        player(JobLevelUpEvent.class, JobLevelUpEvent::getPlayer, e -> "jobs:levelup", JobLevelUpEvent::getJobId);
        player(JobPrestigeEvent.class, JobPrestigeEvent::getPlayer, e -> "jobs:prestige", JobPrestigeEvent::getJobId);
        player(WorkOrderFilledEvent.class, WorkOrderFilledEvent::getDeliverer, e -> "jobs:order", WorkOrderFilledEvent::getJobId);
    }

    private static List<UUID> concat(List<UUID> a, List<UUID> b) {
        List<UUID> all = new ArrayList<>(a);
        all.addAll(b);
        return all;
    }

    /** An event about one player. A {@code type} answering {@code null} fires nothing. */
    private <E extends Event> void player(Class<E> event, Function<E, Player> who, Function<E, String> type, Function<E, String> thing) {
        listen(event, e -> {
            Player player = who.apply(e);
            if (player != null) fire(player, type.apply(e), thing.apply(e));
        });
    }

    /** An event about several players, named by id; those offline are skipped. */
    private <E extends Event> void players(Class<E> event, Function<E, Collection<UUID>> who, Function<E, String> type, Function<E, String> thing) {
        listen(event, e -> {
            String fired = type.apply(e);
            if (fired == null) return;
            String about = thing.apply(e);
            for (UUID id : who.apply(e)) {
                Player player = Bukkit.getPlayer(id);
                if (player != null) fire(player, fired, about);
            }
        });
    }

    private <E extends Event> void listen(Class<E> type, java.util.function.Consumer<E> handler) {
        try {
            Bukkit.getPluginManager().registerEvent(type, this, EventPriority.MONITOR, (listener, event) -> {
                if (!type.isInstance(event)) return;
                if (event instanceof Cancellable cancellable && cancellable.isCancelled()) return;
                if (!ObjectiveRuntime.any(net.exylia.lib.objectives.ObjectiveType.CUSTOM)) return;
                try {
                    handler.accept(type.cast(event));
                } catch (RuntimeException failure) {
                    host.getLogger().log(Level.FINE, "A " + type.getSimpleName() + " could not be read as an objective", failure);
                }
            }, host, false);
        } catch (RuntimeException | LinkageError failure) {
            host.getLogger().log(Level.FINE, "Objective hook " + type.getSimpleName() + " is not available", failure);
        }
    }

    private static void fire(Player player, String type, String thing) {
        if (type == null) return;
        ObjectiveRuntime.fire(player, "exylia:" + type.toLowerCase(Locale.ROOT),
                thing == null ? "" : thing.toLowerCase(Locale.ROOT), 1);
    }
}
