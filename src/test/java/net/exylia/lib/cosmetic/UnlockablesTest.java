package net.exylia.lib.cosmetic;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UnlockablesTest {

    private static final UUID ID = UUID.randomUUID();
    private static final Player PLAYER = (Player) Proxy.newProxyInstance(UnlockablesTest.class.getClassLoader(),
            new Class<?>[]{Player.class}, (proxy, method, args) -> switch (method.getName()) {
                case "getUniqueId" -> ID;
                case "getName" -> "Tester";
                default -> null;
            });

    @AfterEach
    void clear() {
        Unlockables.releaseAll();
    }

    private Set<String> register(String owner) {
        Set<String> owned = new HashSet<>();
        Unlockables.kind(owner, "Pet")
                .name("Pet")
                .entries(() -> List.of(new Unlockable("pet", "ember_fox", "Ember Fox", "FOX_SPAWN_EGG")))
                .owns((player, id) -> owned.contains(id))
                .grant((player, id) -> owned.add(id))
                .revoke((player, id) -> owned.remove(id))
                .register();
        return owned;
    }

    @Test
    void referencesResolveWithoutRegardToCase() {
        register("ExyliaPets");
        assertEquals("Ember Fox", Unlockables.find("PET:Ember_Fox").orElseThrow().name());
        assertEquals("pet:ember_fox", Unlockables.find("pet:ember_fox").orElseThrow().reference());
        assertTrue(Unlockables.find("pet:nothing").isEmpty());
        assertTrue(Unlockables.find("killeffect:lightning").isEmpty());
        assertTrue(Unlockables.find("no-colon").isEmpty());
    }

    @Test
    void grantAndRevokeChangeOwnershipOnce() {
        Set<String> owned = register("ExyliaPets");
        assertTrue(Unlockables.grant(PLAYER, "pet:ember_fox"));
        assertFalse(Unlockables.grant(PLAYER, "pet:ember_fox"));
        assertTrue(Unlockables.owns(ID, "pet:EMBER_FOX"));
        assertTrue(Unlockables.revoke(PLAYER, "pet:ember_fox"));
        assertFalse(owned.contains("ember_fox"));
        assertFalse(Unlockables.grant(PLAYER, "pet:unknown"));
    }

    @Test
    void aDisabledPluginTakesItsKindsAway() {
        register("ExyliaPets");
        Unlockables.release("ExyliaPets");
        assertTrue(Unlockables.kinds().isEmpty());
        assertFalse(Unlockables.owns(ID, "pet:ember_fox"));
    }

    @Test
    void aThrowingPluginAnswersNothing() {
        Unlockables.kind("Broken", "trim").entries(() -> {
            throw new IllegalStateException("boom");
        }).register();
        assertTrue(Unlockables.find("trim:any").isEmpty());
    }
}
