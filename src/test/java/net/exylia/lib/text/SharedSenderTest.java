package net.exylia.lib.text;

import net.kyori.adventure.text.Component;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

/** An announcement is built once and the same message reaches everybody. */
class SharedSenderTest {

    private static CommandSender receiver(List<Component> got) {
        return (CommandSender) Proxy.newProxyInstance(CommandSender.class.getClassLoader(),
                new Class<?>[]{CommandSender.class}, (proxy, method, args) -> {
                    if (method.getName().equals("sendMessage") && args.length == 1 && args[0] instanceof Component c) {
                        got.add(c);
                    }
                    return null;
                });
    }

    @Test
    void everyReceiverGetsTheOneBuild() {
        Text line = Text.of("{letters}%player% won %reward%").with("%player%", "Steve").with("%reward%", "a beacon");
        // Each build is a new tree: what the shared sender saves.
        assertNotSame(line.build(), line.build());

        List<Component> got = new ArrayList<>();
        Consumer<CommandSender> sender = line.sharedSender();
        for (int i = 0; i < 5; i++) sender.accept(receiver(got));

        assertEquals(5, got.size());
        assertEquals(line.build(), got.get(0));
        for (Component each : got) assertSame(got.get(0), each);
    }
}
