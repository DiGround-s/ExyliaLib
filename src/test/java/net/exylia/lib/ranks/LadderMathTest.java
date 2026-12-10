package net.exylia.lib.ranks;

import net.exylia.lib.progression.Prestige;
import net.exylia.lib.ranks.RankResult.Status;
import net.exylia.lib.ranks.internal.TableStorage;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class LadderMathTest {

    private static final List<Rank> RANKS = List.of(
            Rank.of("a", "A"),
            Rank.of("b", "B").cost("", new BigDecimal("100")),
            Rank.of("c", "C").cost("", new BigDecimal("200")).cost("gems", BigDecimal.ONE),
            Rank.of("d", "D").cost("", new BigDecimal("400")));

    private static final List<RankLayer> LAYERS = List.of(
            RankLayer.of("prestige", "Prestige").costGrowth(1.5).max(3),
            RankLayer.of("rebirth", "Rebirth").climb(new Prestige.Layer(2, 1, 0, 0, 0.5)));

    private static BigDecimal money(Map<String, BigDecimal> cost) {
        return cost.getOrDefault("", BigDecimal.ZERO);
    }

    @Test
    void nextStartsAtTheFirstRankAndStopsAtTheTop() {
        assertEquals("a", Ladder.next(RANKS, RankState.EMPTY).id());
        assertEquals("c", Ladder.next(RANKS, RankState.EMPTY.withRank("b")).id());
        assertNull(Ladder.next(RANKS, RankState.EMPTY.withRank("d")));
        // A rank no longer on the ladder starts over from the first.
        assertEquals("a", Ladder.next(RANKS, RankState.EMPTY.withRank("gone")).id());
    }

    @Test
    void costsGrowOncePerLayerLevel() {
        Map<String, BigDecimal> base = RANKS.get(1).cost();
        assertSame(base, Ladder.scale(base, LAYERS, RankState.EMPTY));
        assertEquals(0, new BigDecimal("150").compareTo(
                money(Ladder.scale(base, LAYERS, RankState.EMPTY.withLevel("prestige", 1)))));
        assertEquals(0, new BigDecimal("225").compareTo(
                money(Ladder.scale(base, LAYERS, RankState.EMPTY.withLevel("prestige", 2)))));
        // A layer without growth changes nothing.
        assertSame(base, Ladder.scale(base, LAYERS, RankState.EMPTY.withLevel("rebirth", 4)));
    }

    @Test
    void maxRankUpTakesWhatTheMoneyCoversInOneTotal() {
        BigDecimal balance = new BigDecimal("350");
        Ladder.Plan plan = Ladder.plan(RANKS, RankState.EMPTY, Integer.MAX_VALUE, rank -> true,
                total -> money(total).compareTo(balance) <= 0, (from, to) -> true, Rank::cost);
        assertEquals(List.of("a", "b", "c"), plan.reached().stream().map(Rank::id).toList());
        assertEquals(0, new BigDecimal("300").compareTo(money(plan.cost())));
        assertEquals(BigDecimal.ONE, plan.cost().get("gems"));
        assertEquals(Status.CANNOT_AFFORD, plan.stop());
    }

    @Test
    void maxRankUpStopsAtTheTopAtARequirementAndAtTheGate() {
        Ladder.Plan all = Ladder.plan(RANKS, RankState.EMPTY, Integer.MAX_VALUE, rank -> true, total -> true,
                (from, to) -> true, Rank::cost);
        assertEquals(4, all.reached().size());
        assertEquals(Status.TOP, all.stop());

        Ladder.Plan unmet = Ladder.plan(RANKS, RankState.EMPTY, Integer.MAX_VALUE, rank -> !rank.id().equals("c"),
                total -> true, (from, to) -> true, Rank::cost);
        assertEquals(List.of("a", "b"), unmet.reached().stream().map(Rank::id).toList());
        assertEquals(Status.NOT_MET, unmet.stop());

        Ladder.Plan gated = Ladder.plan(RANKS, RankState.EMPTY.withRank("a"), Integer.MAX_VALUE, rank -> true,
                total -> true, (from, to) -> !to.id().equals("c"), Rank::cost);
        assertEquals(List.of("b"), gated.reached().stream().map(Rank::id).toList());
        assertEquals(Status.CANCELLED, gated.stop());
    }

    @Test
    void singleRankUpTakesOne() {
        Ladder.Plan one = Ladder.plan(RANKS, RankState.EMPTY, 1, rank -> true, total -> true, (from, to) -> true,
                Rank::cost);
        assertEquals(List.of("a"), one.reached().stream().map(Rank::id).toList());
        Ladder.Plan top = Ladder.plan(RANKS, RankState.EMPTY.withRank("d"), 1, rank -> true, total -> true,
                (from, to) -> true, Rank::cost);
        assertEquals(List.of(), top.reached());
        assertEquals(Status.TOP, top.stop());
    }

    @Test
    void theFirstLayerNeedsTheTopRankAndHasAMax() {
        assertEquals(Status.NOT_READY, Ladder.climbBlock(RANKS, LAYERS, RankState.EMPTY.withRank("c"), "prestige"));
        assertNull(Ladder.climbBlock(RANKS, LAYERS, RankState.EMPTY.withRank("d"), "prestige"));
        assertEquals(Status.MAXED, Ladder.climbBlock(RANKS, LAYERS,
                RankState.EMPTY.withRank("d").withLevel("prestige", 3), "prestige"));
        assertEquals(Status.UNKNOWN_LAYER, Ladder.climbBlock(RANKS, LAYERS, RankState.EMPTY, "nope"));
    }

    @Test
    void higherLayersNeedTheLayerBelowAndResetIt() {
        RankState two = RankState.EMPTY.withRank("b").withLevel("prestige", 2);
        assertNull(Ladder.climbBlock(RANKS, LAYERS, two, "rebirth"));
        assertEquals(Status.NOT_READY, Ladder.climbBlock(RANKS, LAYERS, two.withLevel("prestige", 1), "rebirth"));

        RankState reborn = Ladder.climbed(LAYERS, two, "rebirth");
        assertEquals(RankState.EMPTY.withLevel("rebirth", 1), reborn);
        // The second rebirth needs one more prestige.
        assertEquals(Status.NOT_READY, Ladder.climbBlock(RANKS, LAYERS, reborn.withLevel("prestige", 2), "rebirth"));
        assertNull(Ladder.climbBlock(RANKS, LAYERS, reborn.withLevel("prestige", 3), "rebirth"));

        RankState prestiged = Ladder.climbed(LAYERS, RankState.EMPTY.withRank("d").withLevel("rebirth", 1), "prestige");
        assertEquals(RankState.EMPTY.withLevel("prestige", 1).withLevel("rebirth", 1), prestiged);
    }

    @Test
    void multiplierIsTheProductOfTheLayers() {
        assertEquals(1.0, Ladder.multiplier(LAYERS, RankState.EMPTY));
        assertEquals(2.0, Ladder.multiplier(LAYERS, RankState.EMPTY.withLevel("rebirth", 2)));
    }

    @Test
    void stateRoundTripsThroughText() {
        RankState state = RankState.EMPTY.withRank("c").withLevel("rebirth", 2).withLevel("prestige", 1);
        assertEquals("prestige=1,rebirth=2", state.layersText());
        assertEquals(state, new RankState("c", RankState.parseLayers(state.layersText())));
        assertEquals(state, TableStorage.decode(TableStorage.encode(state)));
        assertEquals(RankState.EMPTY, TableStorage.decode(TableStorage.encode(RankState.EMPTY)));
        assertEquals(Map.of("a", 1L), RankState.parseLayers("a=1,broken,b=x"));
        // A level of 0 is the same state as none.
        assertEquals(RankState.EMPTY, RankState.EMPTY.withLevel("prestige", 0));
    }
}
