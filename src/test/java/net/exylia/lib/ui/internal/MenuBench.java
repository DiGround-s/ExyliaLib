package net.exylia.lib.ui.internal;

import net.exylia.lib.FakePlayer;
import net.exylia.lib.FakeServer;
import net.exylia.lib.item.Item;
import net.exylia.lib.item.internal.ItemRenderer;
import net.exylia.lib.ui.UiDefinition;
import net.exylia.lib.ui.UiSounds;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** What a menu test stands on: windows in memory, a player who opens and closes them, and a renderer that counts. */
final class MenuBench {

    /** How many slots were rendered and written since {@link #reset}. */
    static int renders;
    static int writes;

    private MenuBench() {
    }

    static void reset() {
        renders = 0;
        writes = 0;
    }

    static UiDefinition menu(String id, String yaml) {
        YamlConfiguration config = new YamlConfiguration();
        try {
            config.loadFromString(yaml);
        } catch (Exception invalid) {
            throw new IllegalStateException("test yaml is not valid", invalid);
        }
        return MenuLoader.load(id, config, line -> null, UiSounds.DEFAULTS);
    }

    /** An item that is only what it looks like: a real one needs the server's registries. */
    static final class Look extends ItemStack {
        private final String look;

        Look(String look) {
            this.look = look;
        }

        @Override public String toString() { return look; }
        @Override public Look clone() { return this; }
        @Override public Material getType() { return Material.PAPER; }
        @Override public boolean equals(Object other) { return other instanceof Look that && look.equals(that.look); }
        @Override public int hashCode() { return look.hashCode(); }
    }

    /** Everything the real renderer decides from the values, through its own text code, as one string. */
    static ItemStack render(Item item, Player viewer, Map<String, String> values, Set<String> formatted, Set<String> verbatim) {
        renders++;
        StringBuilder look = new StringBuilder();
        for (String raw : Arrays.asList(item.source().raw(), item.amount(), item.appearance().glow(),
                String.valueOf(item.enchantments()), String.valueOf(item.traits()))) {
            look.append(raw == null ? "" : call("value", new Class<?>[] {String.class, Player.class, Map.class}, raw, viewer, values)).append(';');
        }
        Class<?>[] text = {Object.class, Player.class, Map.class, Set.class, Set.class};
        if (item.name() != null) {
            text[0] = String.class;
            look.append(call("text", text, item.name(), viewer, values, formatted, verbatim));
        }
        text[0] = List.class;
        look.append(call("lore", text, item.lore(), viewer, values, formatted, verbatim));
        return new Look(look.toString());
    }

    private static Object call(String method, Class<?>[] types, Object... args) {
        try {
            Method real = ItemRenderer.class.getDeclaredMethod(method, types);
            real.setAccessible(true);
            return real.invoke(null, args);
        } catch (InvocationTargetException failure) {
            throw new IllegalStateException(failure.getCause());
        } catch (ReflectiveOperationException moved) {
            throw new IllegalStateException(moved);
        }
    }

    static Inventory window(InventoryHolder holder, String type, ItemStack[] contents) {
        return (Inventory) Proxy.newProxyInstance(MenuBench.class.getClassLoader(), new Class<?>[] {Inventory.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getSize" -> contents.length;
                    case "getHolder" -> holder;
                    case "getLocation" -> null;
                    case "getItem" -> contents[(int) args[0]];
                    case "setItem" -> {
                        writes++;
                        contents[(int) args[0]] = (ItemStack) args[1];
                        yield null;
                    }
                    case "clear" -> {
                        Arrays.fill(contents, null);
                        yield null;
                    }
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> "Window[" + type + "]";
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    static Inventory window(ItemStack[] contents) {
        return window(null, "chest", contents);
    }

    /** The fake server, able to create a chest window. Undone by {@link #uninstall}. */
    static void install() {
        MenuRuntime.noWindow = top -> top.toString().equals("Window[own]");
        FakeServer.install();
        FakeServer.reset();
        Server real = Bukkit.getServer();
        server((Server) Proxy.newProxyInstance(MenuBench.class.getClassLoader(), new Class<?>[] {Server.class}, (proxy, method, args) -> {
            if (method.getName().equals("createInventory")) {
                return window((InventoryHolder) args[0], "chest", new ItemStack[(int) args[1]]);
            }
            return method.invoke(real, args);
        }));
        installed = real;
    }

    static void uninstall() {
        server(installed);
        FakeServer.reset();
    }

    private static Server installed;

    private static void server(Server server) {
        try {
            Field field = Bukkit.class.getDeclaredField("server");
            field.setAccessible(true);
            field.set(null, server);
        } catch (ReflectiveOperationException moved) {
            throw new IllegalStateException(moved);
        }
    }

    @SuppressWarnings("unchecked")
    static Map<UUID, Session> open() {
        return (Map<UUID, Session>) field(MenuRuntime.class, "OPEN");
    }

    static Map<UUID, ?> shown() {
        return (Map<UUID, ?>) field(MenuScreens.class, "SHOWN");
    }

    private static Object field(Class<?> owner, String name) {
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(null);
        } catch (ReflectiveOperationException moved) {
            throw new IllegalStateException(moved);
        }
    }

    /**
     * A player whose windows open and close in the server's order (Paper 1.21.4): the one on screen closes first,
     * and only then is the opening offered to the plugins that may cancel it.
     */
    static final class Guest {

        final FakePlayer fake;
        final Player player;
        final MenuListener listener = new MenuListener();
        final Inventory own = window(null, "own", new ItemStack[5]);
        Inventory top = own;
        boolean refusesWindows;
        int closePackets;

        Guest(String name) {
            fake = new FakePlayer(name);
            Player real = fake.player();
            player = (Player) Proxy.newProxyInstance(MenuBench.class.getClassLoader(), new Class<?>[] {Player.class}, (proxy, method, args) -> {
                switch (method.getName()) {
                    case "openInventory" -> {
                        close(InventoryCloseEvent.Reason.OPEN_NEW);
                        if (!refusesWindows) top = (Inventory) args[0];
                        return view();
                    }
                    case "closeInventory" -> {
                        closePackets++;
                        close(InventoryCloseEvent.Reason.PLUGIN);
                        return null;
                    }
                    case "getOpenInventory" -> {
                        return view();
                    }
                    case "hashCode" -> {
                        return System.identityHashCode(proxy);
                    }
                    case "equals" -> {
                        return proxy == args[0];
                    }
                    default -> {
                        return method.invoke(real, args);
                    }
                }
            });
        }

        void close(InventoryCloseEvent.Reason reason) {
            if (top == own) return;
            InventoryView closing = view();
            top = own;
            listener.onClose(new InventoryCloseEvent(closing, reason));
        }

        private InventoryView view() {
            Inventory shown = top;
            return (InventoryView) Proxy.newProxyInstance(MenuBench.class.getClassLoader(), new Class<?>[] {InventoryView.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "getTopInventory" -> shown;
                        case "getPlayer" -> player;
                        default -> throw new UnsupportedOperationException(method.getName());
                    });
        }
    }
}
