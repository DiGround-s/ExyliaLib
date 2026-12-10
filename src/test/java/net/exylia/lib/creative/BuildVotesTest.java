package net.exylia.lib.creative;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class BuildVotesTest {

    @Test
    void normalisingEvensOutHarshAndKindVoters() {
        UUID harsh = UUID.randomUUID(), kind = UUID.randomUUID();
        BuildVotes<String> votes = BuildVotes.upTo(5);
        assertFalse(votes.vote(harsh, "a", 6));
        votes.vote(harsh, "a", 2);
        votes.vote(harsh, "b", 1);
        votes.vote(kind, "a", 5);
        votes.vote(kind, "b", 4);
        assertEquals(3.5, votes.results(false).get(0).score(), 1e-9);
        List<BuildVotes.Result<String>> normalised = votes.results(true);
        assertEquals("a", normalised.get(0).entry());
        assertEquals(3.5, normalised.get(0).score(), 1e-9);
        assertEquals(2.5, normalised.get(1).score(), 1e-9);
    }

    @Test
    void forgettingAVoterRemovesTheirVotes() {
        UUID voter = UUID.randomUUID();
        BuildVotes<String> votes = BuildVotes.upTo(5);
        votes.vote(voter, "a", 3);
        votes.forget(voter);
        assertFalse(votes.hasVoted(voter, "a"));
        assertEquals(List.of(), votes.results(true));
    }

    @Test
    void eachVoterKeepsTheirOwnOrder() {
        UUID voter = UUID.randomUUID();
        List<String> entries = List.of("p", "q", "r", "s", "t", "u");
        BuildVotes<String> votes = BuildVotes.upTo(5);
        assertEquals(votes.order(entries, voter), votes.order(entries, voter));
    }
}
