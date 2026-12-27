package net.exylia.lib.text.internal;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TextEngineCacheTest {

    @AfterEach
    void lookAsBefore() {
        TextEngine.smallText(false);
    }

    @Test
    @DisplayName("a parse that began before the look changed is not kept for the new look")
    void lateParses() throws Exception {
        late("late-template", TextEngine::parse);
        late("late-value", TextEngine::parseValue);
    }

    private static void late(String tag, Function<String, Component> parse) throws Exception {
        TextEngine.smallText(false);
        CountDownLatch parsing = new CountDownLatch(1);
        CountDownLatch changed = new CountDownLatch(1);
        TextEngine.addResolver(TagResolver.resolver(tag, (arguments, context) -> {
            parsing.countDown();
            try {
                changed.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            }
            return Tag.selfClosingInserting(Component.empty());
        }));
        String text = "<red>hello</red><" + tag + ">";
        Thread region = new Thread(() -> parse.apply(text));
        region.start();
        assertTrue(parsing.await(10, TimeUnit.SECONDS));
        TextEngine.smallText(true);
        changed.countDown();
        region.join(TimeUnit.SECONDS.toMillis(10));

        Component now = parse.apply(text);
        TextEngine.invalidate();
        assertEquals(parse.apply(text), now, tag);
    }
}
