package net.exylia.lib.input.internal;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.injector.ChannelInjector;
import com.github.retrooper.packetevents.manager.player.PlayerManager;
import com.github.retrooper.packetevents.manager.protocol.ProtocolManager;
import com.github.retrooper.packetevents.manager.server.ServerManager;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.netty.NettyManager;
import com.github.retrooper.packetevents.netty.buffer.ByteBufAllocationOperator;
import com.github.retrooper.packetevents.netty.buffer.ByteBufOperator;
import com.github.retrooper.packetevents.protocol.ConnectionState;
import com.github.retrooper.packetevents.protocol.dialog.ConfirmationDialog;
import com.github.retrooper.packetevents.protocol.dialog.Dialog;
import com.github.retrooper.packetevents.protocol.dialog.action.DynamicCustomAction;
import com.github.retrooper.packetevents.protocol.dialog.button.ActionButton;
import com.github.retrooper.packetevents.protocol.nbt.NBT;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.player.UserProfile;
import com.github.retrooper.packetevents.resources.ResourceLocation;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerShowDialog;
import net.exylia.lib.FakePlayer;
import net.exylia.lib.FakeServer;
import net.exylia.lib.input.ConfirmInput;
import net.exylia.lib.input.InputOutcome;
import net.exylia.lib.input.InputResult;
import net.exylia.lib.input.Inputs;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A confirmation as a native dialog: the two labels the plugin wrote, a dangerous yes in the error colour, and
 * one ending whichever way the player leaves it.
 */
class ConfirmDialogTest {

    private PacketEventsAPI<?> previous;
    private Plugin plugin;
    private Player player;
    private ServerVersion server = ServerVersion.V_1_21_11;
    private ClientVersion client = ClientVersion.V_1_21_11;
    private final List<Dialog> sent = new ArrayList<>();
    private final InputSessionTest.FakeTransport next = new InputSessionTest.FakeTransport(TransportKind.MENU);
    private final List<InputResult<Boolean>> endings = new ArrayList<>();

    /** {@link DialogTransport} without its check for the PacketEvents plugin, which no test server has. */
    private final Transport dialogs = new Transport() {
        @Override
        public boolean show(@NotNull InputSession session) {
            return DialogPackets.show(plugin, session);
        }

        @Override
        public void close(@NotNull InputSession session) {
            DialogPackets.close(session);
        }

        @Override
        public @NotNull TransportKind kind() {
            return TransportKind.DIALOG;
        }
    };

    @BeforeEach
    void setUp() {
        previous = PacketEvents.getAPI();
        PacketEvents.setAPI(new FakeApi());
        FakeServer.install();
        FakeServer.reset();
        plugin = FakeServer.newPlugin("Kits");
        join(new FakePlayer("Steve").player());
        InputRuntime.clearForTests();
        InputRuntime.installTransports(List.of(dialogs, next));
        InputRuntime.init(plugin);
    }

    @AfterEach
    void tearDown() {
        InputRuntime.clearForTests();
        FakeServer.reset();
        PacketEvents.setAPI(previous);
    }

    private void join(Player joined) {
        player = joined;
        FakeServer.online(joined);
    }

    private ConfirmInput request() {
        return Inputs.of(plugin).confirm(player, "Delete Boxing?").confirmLabel("Delete it").denyLabel("Keep it");
    }

    private void ask(ConfirmInput request) {
        request.open().thenAccept(endings::add);
        FakeServer.tick(1);
    }

    private ConfirmationDialog shown() {
        assertEquals(1, sent.size(), "one dialog should have been sent");
        return assertInstanceOf(ConfirmationDialog.class, sent.getFirst());
    }

    private static String plain(Component text) {
        return PlainTextComponentSerializer.plainText().serialize(text);
    }

    private static ResourceLocation action(ActionButton button) {
        return ((DynamicCustomAction) button.getAction()).getId();
    }

    /** What the packet listener does with a click the client sent. */
    private void press(ResourceLocation action, UUID sender) {
        try {
            Method receive = DialogPackets.class.getDeclaredMethod("receive", ResourceLocation.class, NBT.class, UUID.class);
            receive.setAccessible(true);
            receive.invoke(null, action, null, sender);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
        FakeServer.tick(1);
    }

    private void endedOnce(InputOutcome outcome, Boolean value) {
        assertEquals(1, endings.size(), "the request must end exactly once");
        assertEquals(outcome, endings.getFirst().outcome());
        assertEquals(value, endings.getFirst().orElse(null));
    }

    @Test
    @DisplayName("the dialog carries both labels and no box to tick")
    void bothLabels() {
        ask(request());

        ConfirmationDialog dialog = shown();
        assertEquals("Delete Boxing?", plain(dialog.getCommon().getTitle()));
        assertTrue(dialog.getCommon().getInputs().isEmpty(), "a confirmation asks for nothing but the button");
        assertEquals("Delete it", plain(dialog.getYesButton().getButton().getLabel()));
        assertEquals("Keep it", plain(dialog.getNoButton().getButton().getLabel()));
    }

    @Test
    @DisplayName("a dangerous yes is in the error colour, a plain one is not")
    void dangerTone() {
        ask(request().dangerous());
        String dangerous = LegacyComponentSerializer.legacySection().serialize(shown().getYesButton().getButton().getLabel());
        String no = LegacyComponentSerializer.legacySection().serialize(shown().getNoButton().getButton().getLabel());
        sent.clear();
        ask(request());
        String harmless = LegacyComponentSerializer.legacySection().serialize(shown().getYesButton().getButton().getLabel());

        assertNotEquals(harmless, dangerous);
        assertEquals("Keep it", no);
        assertEquals("Delete it", harmless);
    }

    @Test
    @DisplayName("yes answers true, once, however many clicks arrive")
    void yes() {
        ask(request());
        ConfirmationDialog dialog = shown();

        press(action(dialog.getYesButton()), player.getUniqueId());
        press(action(dialog.getYesButton()), player.getUniqueId());
        press(action(dialog.getNoButton()), player.getUniqueId());

        endedOnce(InputOutcome.COMPLETED, true);
    }

    @Test
    @DisplayName("no answers false, which is also what Escape sends")
    void no() {
        ask(request());

        press(action(shown().getNoButton()), player.getUniqueId());

        endedOnce(InputOutcome.COMPLETED, false);
        assertTrue(shown().getCommon().isCanCloseWithEscape());
    }

    @Test
    @DisplayName("another player's click answers nothing")
    void somebodyElse() {
        ask(request());

        press(action(shown().getYesButton()), UUID.randomUUID());

        assertTrue(endings.isEmpty());
    }

    @Test
    @DisplayName("a dialog covered by another ends by its timeout, and a late click changes nothing")
    void covered() {
        ask(request().timeout(Duration.ofSeconds(1)));
        ConfirmationDialog dialog = shown();

        FakeServer.tick(25);
        press(action(dialog.getYesButton()), player.getUniqueId());

        endedOnce(InputOutcome.TIMED_OUT, null);
    }

    @Test
    @DisplayName("a newer question, a disconnect and a disabled plugin each end it once")
    void otherEndings() {
        ask(request());
        ConfirmationDialog first = shown();
        ask(request());
        press(action(first.getYesButton()), player.getUniqueId());
        endedOnce(InputOutcome.REPLACED, null);

        endings.clear();
        InputRuntime.forget(player.getUniqueId());
        FakeServer.tick(1);
        endedOnce(InputOutcome.DISCONNECTED, null);

        endings.clear();
        ask(request());
        InputRuntime.releasePlugin("Kits");
        FakeServer.tick(1);
        endedOnce(InputOutcome.SHUT_DOWN, null);
    }

    @Test
    @DisplayName("an older client or an older server gets the next transport")
    void tooOld() {
        client = ClientVersion.V_1_21_5;
        ask(request());
        client = ClientVersion.V_1_21_11;
        server = ServerVersion.V_1_21_4;
        ask(request());

        assertTrue(sent.isEmpty());
        assertEquals(2, next.shown.size());
    }

    @Test
    @DisplayName("a Bedrock player's confirmation is left to their own form")
    void bedrock() {
        Player java = player;
        UUID xuid = new UUID(0L, 42L);
        join(proxy(Player.class, (proxy, method, args) ->
                method.getName().equals("getUniqueId") ? xuid : method.invoke(java, args)));
        ask(request());

        assertTrue(sent.isEmpty());
        assertEquals(1, next.shown.size());
    }

    /** A growable byte buffer with Netty's two indices: PacketEvents reads its dimension registry through one. */
    private static final class Buf {
        ByteBuffer data = ByteBuffer.allocate(1 << 16);
        int reader;
        int writer;
        int mark;
    }

    private static Object operate(Object proxy, Method method, Object[] args) throws Throwable {
        Buf b = (Buf) args[0];
        switch (method.getName()) {
            case "readableBytes": return b.writer - b.reader;
            case "isReadable": return b.writer > b.reader;
            case "readerIndex": return b.reader;
            case "writerIndex": return b.writer;
            case "markReaderIndex": b.mark = b.reader; return b;
            case "resetReaderIndex": b.reader = b.mark; return b;
            case "skipBytes": b.reader += (int) args[1]; return b;
            case "getUnsignedByte": return (short) (b.data.get((int) args[1]) & 0xFF);
            case "release": return true;
            case "readByte": return b.data.get(b.reader++);
            case "readShort": b.reader += 2; return b.data.getShort(b.reader - 2);
            case "readInt": b.reader += 4; return b.data.getInt(b.reader - 4);
            case "readLong": b.reader += 8; return b.data.getLong(b.reader - 8);
            case "readBytes": {
                if (!(args[1] instanceof byte[] into)) break;
                int length = args.length > 2 ? (int) args[3] : into.length;
                b.data.get(b.reader, into, args.length > 2 ? (int) args[2] : 0, length);
                b.reader += length;
                return method.getReturnType() == void.class ? null : b;
            }
            case "writeByte": b.data.put(b.writer++, (byte) (int) args[1]); return null;
            case "writeShort": b.data.putShort(b.writer, (short) (int) args[1]); b.writer += 2; return null;
            case "writeInt": b.data.putInt(b.writer, (int) args[1]); b.writer += 4; return null;
            case "writeLong": b.data.putLong(b.writer, (long) args[1]); b.writer += 8; return null;
            case "writeBytes": {
                if (!(args[1] instanceof byte[] from)) break;
                int length = args.length > 2 ? (int) args[3] : from.length;
                b.data.put(b.writer, from, args.length > 2 ? (int) args[2] : 0, length);
                b.writer += length;
                return b;
            }
            default:
                if (method.isDefault()) return InvocationHandler.invokeDefault(proxy, method, args);
        }
        throw new UnsupportedOperationException(method.toString());
    }

    private static <T> T proxy(Class<T> type, InvocationHandler answers) {
        return type.cast(Proxy.newProxyInstance(ConfirmDialogTest.class.getClassLoader(), new Class<?>[]{type}, answers));
    }

    private final class FakeApi extends PacketEventsAPI<Object> {

        private final ByteBufOperator operator = proxy(ByteBufOperator.class, ConfirmDialogTest::operate);
        private final ByteBufAllocationOperator allocator = proxy(ByteBufAllocationOperator.class, (proxy, method, args) -> new Buf());
        private final NettyManager netty = proxy(NettyManager.class, (proxy, method, args) ->
                method.getName().equals("getByteBufOperator") ? operator
                        : method.getName().equals("getByteBufAllocationOperator") ? allocator : null);
        private final PlayerManager players = proxy(PlayerManager.class, (proxy, method, args) ->
                method.getName().equals("getUser") ? new FakeUser((Player) args[0]) : null);

        @Override public boolean isLoaded() { return true; }
        @Override public void init() { }
        @Override public boolean isInitialized() { return true; }
        @Override public boolean isTerminated() { return false; }
        @Override public Object getPlugin() { return null; }
        @Override public ServerManager getServerManager() { return () -> server; }
        @Override public ProtocolManager getProtocolManager() { return null; }
        @Override public PlayerManager getPlayerManager() { return players; }
        @Override public NettyManager getNettyManager() { return netty; }
        @Override public ChannelInjector getInjector() { return null; }
    }

    private final class FakeUser extends User {

        FakeUser(Player of) {
            super(null, ConnectionState.PLAY, client, new UserProfile(of.getUniqueId(), of.getName()));
        }

        @Override
        public void sendPacket(PacketWrapper<?> packet) {
            if (packet instanceof WrapperPlayServerShowDialog show) {
                sent.add(show.getDialog());
            }
        }
    }
}
