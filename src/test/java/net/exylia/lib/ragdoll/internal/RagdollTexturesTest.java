package net.exylia.lib.ragdoll.internal;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RagdollTexturesTest {

    @Test
    @DisplayName("everybody who needs a texture while it is being looked up waits for the same lookup")
    void looksUpOnce() {
        AtomicInteger asked = new AtomicInteger();
        CompletableFuture<Void> database = new CompletableFuture<>();
        CompletableFuture<Void> first = RagdollTextures.once("a", () -> {
            asked.incrementAndGet();
            return database;
        });
        CompletableFuture<Void> second = RagdollTextures.once("a", () -> {
            asked.incrementAndGet();
            return database;
        });
        assertEquals(1, asked.get());
        assertFalse(second.isDone());
        database.complete(null);
        assertTrue(first.isDone() && second.isDone());

        // Answered: the next one asks again, and a refused lookup neither throws nor blocks the ones after it.
        assertTrue(RagdollTextures.once("a", () -> {
            asked.incrementAndGet();
            throw new IllegalStateException("queue full");
        }).isDone());
        RagdollTextures.once("a", () -> {
            asked.incrementAndGet();
            return CompletableFuture.completedFuture(null);
        });
        assertEquals(3, asked.get());
    }
}
