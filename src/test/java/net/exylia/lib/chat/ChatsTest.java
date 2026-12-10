package net.exylia.lib.chat;

import net.exylia.lib.FakePlayer;
import net.exylia.lib.FakeServer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import net.exylia.lib.chat.internal.ChatRuntime;
import net.kyori.adventure.text.Component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** How rules combine, which is the whole contract of the module. */
class ChatsTest {

    private Plugin events;
    private Plugin ffa;
    private Player alice;
    private Player bob;

    @BeforeEach
    void setUp() {
        FakeServer.install();
        FakeServer.reset();
        Chats.releaseAll();
        events = FakeServer.newPlugin("ExyliaEvents");
        ffa = FakeServer.newPlugin("ExyliaFFA");
        alice = new FakePlayer("Alice").player();
        bob = new FakePlayer("Bob").player();
        FakeServer.online(alice, bob);
    }

    @AfterEach
    void tearDown() {
        Chats.releaseAll();
    }

    @Test
    @DisplayName("tags line up by plugin name, skip empty ones and go with their plugin")
    void tags() {
        assertNull(ChatRuntime.tags(alice));
        Chats.tag(ffa, player -> Component.text("[R12]"));
        Chats.tag(events, player -> player == alice ? Component.text("[E]") : null);
        assertEquals(Component.empty().append(Component.text("[E]")).append(Component.space())
                .append(Component.text("[R12]")).append(Component.space()), ChatRuntime.tags(alice));
        assertEquals(Component.empty().append(Component.text("[R12]")).append(Component.space()), ChatRuntime.tags(bob));
        Chats.tag(events, player -> { throw new IllegalStateException(); });
        assertEquals(Component.empty().append(Component.text("[R12]")).append(Component.space()), ChatRuntime.tags(alice));
        Chats.release(ffa.getName());
        Chats.untag(events);
        assertNull(ChatRuntime.tags(alice));
    }

    @Test
    @DisplayName("a speaker on another server is asked about through each rule's remote answer")
    void remoteSpeaker() {
        java.util.UUID remote = java.util.UUID.randomUUID();
        Chats.rule(events, (listener, speaker) -> false);
        assertTrue(Chats.canHear(alice, remote), "a rule without a remote answer has no say");
        assertFalse(Chats.canHear(alice, bob.getUniqueId()), "a speaker online here is asked about as a player");

        Chats.rule(ffa, new ChatRule() {
            @Override
            public boolean canHear(Player listener, Player speaker) {
                return true;
            }

            @Override
            public boolean canHearRemote(Player listener, java.util.UUID speaker) {
                return listener != alice;
            }
        });
        assertFalse(Chats.canHear(alice, remote));
        assertTrue(Chats.canHear(bob, remote));
        Chats.bypass(alice, true);
        assertTrue(Chats.canHear(alice, remote));
        Chats.bypass(alice, false);
    }

    @Test
    @DisplayName("with no rules everybody reads everybody")
    void openByDefault() {
        assertTrue(Chats.canHear(alice, bob));
    }

    @Test
    @DisplayName("one refusal is enough, and a rule only speaks for its plugin")
    void everyRuleHasToAgree() {
        Chats.rule(events, (listener, speaker) -> true);
        Chats.rule(ffa, (listener, speaker) -> false);
        assertFalse(Chats.canHear(alice, bob));

        Chats.clear(ffa);
        assertTrue(Chats.canHear(alice, bob));
    }

    @Test
    @DisplayName("the question is asymmetric: a spectator reads what does not read back")
    void asymmetry() {
        Chats.rule(events, (listener, speaker) -> listener == alice);
        assertTrue(Chats.canHear(alice, bob));
        assertFalse(Chats.canHear(bob, alice));
    }

    @Test
    @DisplayName("a speaker always reads themselves")
    void speakerReadsThemselves() {
        Chats.rule(events, (listener, speaker) -> false);
        assertTrue(Chats.canHear(alice, alice));
    }

    @Test
    @DisplayName("a rule that throws loses its say, and the rest still answer")
    void brokenRuleIsIgnored() {
        Chats.rule(events, (listener, speaker) -> {
            throw new IllegalStateException("boom");
        });
        assertTrue(Chats.canHear(alice, bob));

        Chats.rule(ffa, (listener, speaker) -> false);
        assertFalse(Chats.canHear(alice, bob));
    }

    @Test
    @DisplayName("a bypass reads past a no, in both directions")
    void bypassReadsPastEveryRule() {
        Chats.rule(events, (listener, speaker) -> false);
        Chats.rule(ffa, (listener, speaker) -> false);
        assertFalse(Chats.canHear(alice, bob));

        Chats.bypass(alice, true);
        assertTrue(Chats.bypassing(alice.getUniqueId()));
        assertTrue(Chats.canHear(alice, bob));
        assertTrue(Chats.canHear(bob, alice));

        Chats.bypass(alice, false);
        assertFalse(Chats.bypassing(alice.getUniqueId()));
        assertFalse(Chats.canHear(alice, bob));
        assertFalse(Chats.canHear(bob, alice));
    }

    @Test
    @DisplayName("a disabled plugin stops having a say")
    void releaseDropsTheRule() {
        Chats.rule(events, (listener, speaker) -> false);
        assertFalse(Chats.canHear(alice, bob));

        Chats.release("ExyliaEvents");
        assertTrue(Chats.canHear(alice, bob));
    }
}
