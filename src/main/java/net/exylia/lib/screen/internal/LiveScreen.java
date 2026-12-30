package net.exylia.lib.screen.internal;

import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import net.exylia.lib.packet.Packets;
import net.exylia.lib.screen.Motion;
import net.exylia.lib.screen.Node;
import net.exylia.lib.screen.ScreenScene;
import net.exylia.lib.screen.Screen;
import net.exylia.lib.screen.ScreenCost;
import net.exylia.lib.screen.ScreenEvent;
import net.exylia.lib.screen.ScreenSession;
import net.exylia.lib.screen.ScreenSettings;
import net.exylia.lib.task.TaskHandle;
import net.exylia.lib.task.TaskScheduler;
import net.exylia.lib.task.Tasks;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import java.util.logging.Level;

/**
 * One open screen: lays the tree out, sends only what changed, and turns the player's rotation, clicks, wheel
 * and Shift into a cursor and events.
 *
 * <p>Input arrives on the netty thread, which only moves the cursor (guarded by {@link #input}) and hit-tests the
 * last published {@link View}; rendering, hover and handlers run on the viewer's thread under {@code this}. Lock
 * order: {@code this}, then {@code input}, then the wire.
 *
 * <p>Internal: free to change without notice.
 */
final class LiveScreen implements ScreenSession {

    /** The layout is written as if the screen stood this far from the eyes, in blocks. */
    private static final double DISTANCE = 2.0;
    /** How far behind the eyes the third-person notice stands, and its size: nearer than F5's view, which is 4 back. */
    private static final double NOTICE_BEHIND = 1.3, NOTICE_SCALE = 0.55;
    /** Raised over the screen, which draws through everything and would hide the notice's middle from a third-person view. */
    private static final double NOTICE_ABOVE = 0.5;
    /**
     * How far it really stands. A player's eyes are 0.3 from a wall and 0.18 under a ceiling, and every corner of the view
     * at this depth stays closer than that up to FOV 110 ({@code DepthTest}), so nothing a player can stand next to cuts
     * through it, and no particle draws over it unless it spawns inside the panel.
     */
    static final double DEPTH = 0.09;
    private static final double K = DEPTH / DISTANCE;
    /**
     * Depth between layers, so stacked rects never fight. The cursor's layer stands in front of the client's near
     * plane ({@link #NEAR}) at this share of {@link #DEPTH}.
     */
    static final double LAYER = DEPTH / 600;
    /** Where the client stops drawing, in blocks from the eye. */
    static final double NEAR = 0.05;
    /** The default layout area spans this many units across at {@link #DISTANCE}: about three quarters of a 16:9 view at FOV 70. */
    private static final double SPAN = 5.6;
    /**
     * What a camera view draws the layout at, against {@link #SPAN}: with the field of view left to the player's FOV
     * slider alone (see {@link net.exylia.lib.packet.internal.PacketRuntime#sliderFov}), 400 pixels are three quarters
     * of a 16:9 window at FOV 70.
     */
    private static final double CAMERA_VIEW_SCALE = 0.674;
    /** Layout pixels the cursor crosses per degree the mouse turns, at speed 1: the same however large the screen is drawn. */
    private static final double DEGREE = DISTANCE * Math.PI / 180 / (SPAN * 1.255 / Screen.WIDTH);
    /** How far past the layout's edges the cursor goes, in layout pixels: far enough for the settings button. */
    private static final double GUTTER_X = 24, GUTTER_Y = 6;
    /** Sprint and jump together open the settings from anywhere, whatever the screen binds its keys to. */
    static final String SETTINGS_KEYS = "sprint + jump";
    /** The most of the window a screen is drawn across, however large its viewer chose. */
    private static final double WINDOW_SHARE = 0.96;
    /** How far into a fitted window the cursor's tip may go: the whole of it, short of the arrow leaving view. */
    private static final double CURSOR_REACH = 0.98;
    /** The settings button's side, in layout pixels. */
    private static final double GEAR = 16;
    /** The backdrop, in units: past the edge of any view. */
    private static final double BACKDROP_WIDE = 16, BACKDROP_TALL = 10;
    /** Past this pitch the client's rotation is turned back silently; the view does not move. */
    private static final float RECENTRE_PITCH = 60f;
    /** How high over the feet a client's vehicle stands for it to ride with its feet where they are. */
    private static final double RIDE_HEIGHT = 0.6;
    /** How far the camera may turn from where the screen opened while a 3D item is on screen, in degrees. */
    private static final float CONE = 8f;
    /** As {@link #CONE} while a window is on screen: the world moves behind the hole with the camera, so it barely may. */
    private static final float WINDOW_CONE = 1f;
    /** How long the mouse rests before the camera is put back exactly, while a window is on screen. */
    private static final long SETTLE_MILLIS = 120L;
    /** The pointer, a pixel per character: {@code #} outline, {@code o} fill, {@code .} clear. */
    private static final String[] ARROW = {
            "#..........",
            "##.........",
            "#o#........",
            "#oo#.......",
            "#ooo#......",
            "#oooo#.....",
            "#ooooo#....",
            "#oooooo#...",
            "#ooooooo#..",
            "#oooooooo#.",
            "#ooooo#####",
            "#oo#oo#....",
            "#o#.#oo#...",
            "##..#oo#...",
            "#....#oo#..",
            ".....#oo#..",
            "......##...",
    };
    /** One pointer pixel, in layout units at the designed size. */
    private static final double ARROW_PIXEL = 0.0072;
    private static final int[] ARROW_ARGB = arrowPixels();
    static final int CURSOR_LAYER = 250;
    /** How long a toast stays, in milliseconds. */
    private static final long TOAST_MILLIS = 3000;
    /** A toast with links stays long enough to reach and click. */
    private static final long LINK_TOAST_MILLIS = 8000;
    /** What one screen may draw; past it the rest is left out and reported once. */
    static final int BUDGET = 400;
    /**
     * What a screen and the stage in its window may draw together. Measured on a 1.21.4 client (RTX 3050, 1080p): a
     * screen alone (about 195 displays) runs at about 100 fps, and at 71-83 with the heaviest shipped kill effect at
     * its peak (520 in all: 316 on top of about 205). This holds every shipped effect whole and stops only an author's
     * own effect that wants far more.
     */
    static final int WINDOW_BUDGET = 560;

    private final Plugin plugin;
    /** The library's lines in the plugin's language, read once for this screen. */
    private java.util.function.UnaryOperator<String> phrases;
    private final Player player;
    private final Screen screen;
    /** Picture glyphs the frame being computed draws, for {@link ScreenCosts}. */
    private int glyphs;
    private final TaskScheduler tasks;
    private final Map<String, Object> state = new ConcurrentHashMap<>();
    private Vector3d origin;
    private org.bukkit.World world;
    /** Blocks a layout pixel stands for; read everywhere, written under {@code this} and {@link #input}. */
    private volatile double unit;
    /** {@link #unit} at 100%. */
    private final double fullUnit;
    /** What scenes and backdrops are measured in: they have to reach the view's edges however small the screen is. */
    private volatile double viewUnit;
    // Given out again on every show, after the world is sealed: only ids newer than the seal are the screen's.
    private volatile int hitboxId;
    private final CursorLead lead = new CursorLead();
    private final java.util.concurrent.atomic.AtomicBoolean leadWatched = new java.util.concurrent.atomic.AtomicBoolean();
    private volatile int[] backdropIds = new int[0];
    /** The scene's four copies, and how it is drawn (guarded by {@link #input}); {@code sceneText} null for none. */
    private final int[] sceneIds = new int[4];
    private Component sceneText;
    private int sceneRows;
    private double sceneCell;
    private final int[] cursorIds = new int[4];
    private final int serverSlot;
    private final ScreenPackets.Wire wire;
    private final java.util.function.IntSupplier ids;
    /** Guards the cursor and the keys: what the netty thread writes. Never held while taking {@code this}. */
    private final Object input = new Object();

    /** What the pointer can reach, as last laid out: read by the netty thread without a lock. */
    private record View(List<Layout.Placed> placed, int overlayFrom, List<Layout.Placed> barred,
                        Map<String, HoverHighlight.Lit> lits) {
        static final View EMPTY = new View(List.of(), -1, false);

        /**
         * The boxes marked to keep assist away, and with {@code lights} the ones a copy can light ahead of the hover,
         * found once a layout rather than on every move.
         */
        View(List<Layout.Placed> placed, int overlayFrom, boolean lights) {
            this(placed, overlayFrom, placed.stream().filter(box -> !box.node().assist()).toList(),
                    lights ? HoverHighlight.eligible(placed, overlayFrom) : Map.of());
        }

        List<Layout.Placed> targets() {
            return overlayFrom < 0 ? placed : placed.subList(overlayFrom, placed.size());
        }
    }

    private volatile View view = View.EMPTY;
    /** A render is queued: set() and redraw() within one tick render once. */
    private final java.util.concurrent.atomic.AtomicBoolean dirty = new java.util.concurrent.atomic.AtomicBoolean();
    /** A tooltip's panel colour, opaque, and its depth: over everything, a dialog included. */
    private static final String TIP_BACKGROUND = "#120e1a";
    /** A toast's panel: the primary colour over the black it is mixed on (toasts stand over everything). */
    private static final String TOAST_BACKGROUND = "{primary}30";
    /** A toast with links under the cursor: it can be clicked. */
    private static final String TOAST_HOVER = "{primary}60";
    private static final int TIP_DEPTH = Layout.OVERLAY + 8;
    /** A tooltip's widest line, in layout pixels, and its text sizes: the name, then the lines under it. */
    static final double TIP_WIDTH = 150;
    static final double TIP_NAME = 0.8;
    static final double TIP_LORE = 0.7;
    /** A hint tooltip (1.672.0): one small line above the box, no outline. */
    static final double HINT_WIDTH = 90;
    static final double HINT_SCALE = 0.6;

    /** A hover change is queued for the viewer's thread. */
    private final java.util.concurrent.atomic.AtomicBoolean hoverQueued = new java.util.concurrent.atomic.AtomicBoolean();
    /** The last render's tree, laid out without the toast, and what it drew: an unchanged one skips layout and diff. */
    private List<Layout.Placed> lastLaid;
    private long lastPrint;
    /** Whether the last frame drew a turning body, which must move every second. */
    private boolean turning;

    /** What is on the client now, by key. */
    private final Map<String, Drawn> drawn = new HashMap<>();
    private List<Layout.Placed> placed = List.of();
    private volatile boolean open = true;
    /** False while an airborne viewer is brought down to the floor, before anything is sent. */
    private volatile boolean standing;
    /** Stepped aside for an input: nothing drawn, nothing taken, until it ends. */
    private volatile boolean away;
    private boolean overBudget;
    /** Whether the first frame went out: the screen opens with a zoom, later arrivals slide in. */
    private boolean shown;
    /** Ticks a turning item takes to its next angle, and a new box to settle in. */
    private static final int GLIDE = 2;
    /** Ticks a hover or a moved box takes when no transition says otherwise: what the mouse did should show soon. */
    private static final int BOX_GLIDE = 1;
    private static final int SETTLE = 4;
    /** Blocks around the eyes where another player could stand in front of the screen. */
    private static final double HIDE_RADIUS = 4;
    /** How far around the viewer the world is emptied while a screen is up: past any view distance's entities. */
    private static final double SEAL_REACH = 192;
    private TaskHandle ticker;
    /** A hovered box keeps its hover this many pixels past its edges. */
    private static final double HYSTERESIS = 3;
    /** The furthest prediction draws the arrow from the pointer, in layout units. */
    private static final double LEAD_BOUND = 10;
    /** How long without a move means the mouse stopped: a moving client sends one every 50. */
    private static final long LEAD_REST_MILLIS = 70;
    /** How often the viewer's cursor preferences are read again: a change in the settings shows this soon. */
    private static final long PREFS_MILLIS = 250;
    /** The shortest move a polled arrow is placed for, in layout pixels: anything less is not seen. */
    private static final double PLACE_STEP = 0.2;
    /** How often a polled cursor drifts the scene, nanoseconds: four large pictures, gliding a tick each. */
    private static final long SCENE_NANOS = 50_000_000L;
    /** A polled yaw past this many degrees is put back too, so the float keeps its precision. */
    private static final float POLL_YAW_LIMIT = 3600f;
    /** How long a clicked box shows pressed. */
    private static final int ACTIVE_TICKS = 3;
    /** How long Shift is held to close a screen, unless a tap closes it ({@code close-with-shift}). */
    private static final int CLOSE_HOLD_TICKS = 12;
    private static final int MAX_TOASTS = 1;
    /** How large a toast's words are, and how far it sits from the bottom edge. */
    private static final double TOAST_SCALE = 0.7;
    private static final double TOAST_MARGIN = 6;
    /** Toasts on screen, oldest first; guarded by {@code this}. */
    private final List<Toast> toasts = new ArrayList<>();
    /** A chat line this soon after a click is the answer to it. */
    private static final long ANSWER_MILLIS = 1000;
    private volatile long lastPress;
    /** Caps the clicks, scrolls and key presses acted on (see {@link InputBudget}). */
    private final InputBudget inputs = new InputBudget();
    /** When the last render ran (nanos): a handler right after one leaves its render to the coalesced redraw. */
    private volatile long renderedAt;
    private int toastSeq;
    private int toastVersion;
    private int lastToastVersion = -1;
    /** {@code links}: the line carries links, so clicking the toast offers them in a dialog. */
    private record Toast(Component text, String tone, long until, int seq, boolean links) {
    }
    /** Whether the settings panel is open. */
    private volatile boolean settingsOpen;
    /** The step of fitting the view shown, 1 height and 2 width, or 0. */
    private volatile int fitStep;
    /** The FOV and shape from before this fitting's measure, until it is kept with Done; null with none measured. */
    private volatile double[] fitBefore;
    /** The size changed: the next frame sends every look again, though each may compare equal. Guarded by {@code this}. */
    private boolean rescaled;
    /** The in-screen confirm waiting for an answer, or {@code null}. */
    private volatile Confirm confirm;
    private record Confirm(Component question, boolean dangerous, String yes, String no, Consumer<ScreenSession> then) {
    }
    /** The box just clicked, drawn {@code :active} for a moment; guarded by {@code this}. */
    private String activeKey;
    private int activeGen;
    /** A render must draw even when the tree and the hover are the same (a press began). */
    private boolean resync;
    /** Per display, bumped when it gets a new target: queued steps of an older glide are dropped. */
    private final Map<Integer, Integer> generation = new HashMap<>();
    /** Displays gliding away before they are removed. */
    private final Set<Integer> leaving = new HashSet<>();
    /** The last frame's boxes, by key: where departures are measured from. */
    private Map<String, Box> lastBoxes = Map.of();
    /** When each animating box started, on the animation clock. */
    private final Map<String, Long> animStart = new HashMap<>();
    /** Animations an action started on a box ({@link #animate(String, Motion.Keyframes)}), by box key. */
    private final Map<String, Played> played = new HashMap<>();
    private record Played(Motion.Keyframes keyframes, long start) {
    }
    /** Words typing themselves out, by look key: the whole words, and when they began on the animation clock. */
    private final Map<String, Typed> typed = new HashMap<>();
    private record Typed(Component text, long start) {
    }
    /** The longest a staggered box waits for its turn, ticks: a long list fills in, it does not trickle. */
    private static final int STAGGER_CAP = 40;
    /** The most texts on one screen whose gradient slides; past it they hold still. */
    private static final int SHIMMERS = 6;
    private long animClock;
    private int animStep = 2;
    private TaskHandle animator;
    /** What the motion ceiling's seconds are read from: a test holds it still, so a slow machine cannot change what is counted. */
    private java.util.function.LongSupplier clock = System::currentTimeMillis;
    private long motionSecond;
    private int motionPackets;
    private int refreshPeriod = 20;
    /** Whether items are drawn as one sprite glyph for this viewer. */
    private final boolean spriteGlyphs;
    /** What this viewer's client cannot draw of the {@code {icon:...}} sprites in screen text; {@code null} when it draws them all. */
    private final net.exylia.lib.packet.internal.IconDowngrade.Limits iconLimits;
    // The cursor, the recentre and the keys below are guarded by input.
    private double cursorX, cursorY;
    private float lastYaw, lastPitch;
    private int recentreId;
    private float recentreBy;
    private float recentreYaw;
    /**
     * Whether the client is polled for its rotation and the arrow moved by its position, every frame: a held camera on
     * a 1.21.9+ client and server (see {@link CursorPoll}). Read by the netty thread.
     */
    private volatile boolean polled;
    private final CursorPoll poll = new CursorPoll();
    private java.util.concurrent.ScheduledExecutorService pollLoop;
    private java.util.concurrent.Future<?> pollTask;
    /** The held camera's right, {x, z}: what a polled arrow's position moves along across. */
    private double rightX, rightZ;
    /** Where the polled arrow stands, and the unit its look was sent at (NaN for not yet). */
    private double placedX = Double.NaN, placedY = Double.NaN;
    private double arrowUnit = Double.NaN;
    /** When the mouse last turned, and when the scene last drifted, in nanoseconds. */
    private long turnNanos;
    private long sceneNanos;
    private boolean sceneBehind;
    /** The viewer's cursor preferences, read again every {@link #PREFS_MILLIS}: a move reads them many times a frame. */
    private long prefsAt;
    private double prefSpeed;
    /** Half a fitted window, where the cursor stops; 0 for a window nobody measured. Set with {@link #unit}. */
    private volatile double windowHalfW, windowHalfH;
    private CursorLead.Mode prefMode = CursorLead.Mode.NORMAL;
    private boolean prefAssist;
    /**
     * Whether boxes light up the frame the polled arrow reaches them, by copies moved over them ahead of the hover
     * (see {@link HoverHighlight}). Read by the netty thread.
     */
    private volatile boolean instant;
    /** The copies, guarded by {@link #input}. */
    private final HoverHighlight.Pool lights = new HoverHighlight.Pool();
    /** When each box that moved stops, in nanoseconds: no copy goes over a box still gliding. Guarded by {@link #input}. */
    private final Map<String, Long> settling = new HashMap<>();
    /** {@link #hovered} for the netty thread: the box the renders draw lit. */
    private volatile String drawnHover;
    /** How far behind the held camera a copy waits, in blocks. */
    private static final double PARK_BEHIND = 4;
    /** Where the camera faced when the screen opened: with a 3D item on screen the camera is kept near it. */
    private float homeYaw;
    /** The stage a window looks at. On the viewer's thread, under this lock. */
    private @Nullable PreviewStage stage;
    /** The window the last frame cut, or {@code null}, and whether the camera is held for it. */
    private @Nullable RectLook lastHole;
    private volatile boolean windowed;
    /** When the mouse last turned the camera. */
    private volatile long lastTurn;
    /** The pitch the camera is held at while a window is on screen. */
    private volatile float homePitch;
    /**
     * The still entity the client looks out of and the one it rides, or 0 when it keeps its own camera (a client before
     * 1.21.2, a player really riding something). Read by the netty thread.
     */
    private volatile int cameraId;
    /** The text behind the held camera that only a third-person view sees, 0 for none. */
    private volatile int noticeId;
    private int vehicleId;
    /** Where the held camera faces: a spawn packet carries a turn in 256 steps. */
    private float cameraYaw;
    /** Where the eyes looked when the screen opened: a window tips them, and closing gives that back. */
    private float openPitch;
    private volatile boolean tipped;
    /** How many displays the screen itself has drawn: what a window's stage has left of the budget. */
    private volatile int drawnCount;
    /** Whether a 3D item is on screen, which keeps the camera within {@link #CONE} of {@link #homeYaw}. */
    private volatile boolean cone;
    private int heldSlot;
    private boolean shifting;
    /** The Shift hold closing the screen now, 0 for none; a click or letting go ends it. Guarded by {@link #input}. */
    private long closing;
    private long closingGen;
    private boolean sprinting;
    private String hovered;
    /** What the netty thread last saw under the pointer. Guarded by {@link #input}. */
    private String pointed;
    private Layout.Placed pointedBox;
    /** The clickable box the pointer just left and when, for cursor assist's click tolerance. Guarded by {@link #input}. */
    private String leftKey;
    private long leftAt;
    /** Where the open overlay's boxes start in {@link #placed}, or -1. */
    private int overlayFrom = -1;
    private Layout.Placed hoveredBox;
    /** Players this screen hid from the viewer, shown again when it closes. */
    private final Set<java.util.UUID> hidden = ConcurrentHashMap.newKeySet();

    // ------------------------------------------------------------------
    // In the world (see BoardSeat): the same screen on a panel in front of the player, the crosshair its cursor
    // ------------------------------------------------------------------

    /** Blocks between two layers of a board, and between its panel and a slab behind it. */
    static final double BOARD_LAYER = 0.001;
    /** How many layers a button under the crosshair stands out by, and how many while it is pressed. */
    static final int LIFT = 60, PRESSED = 20;
    /** Slices drawn between the panel and a raised button: seen from the side, its thickness. */
    private static final int SLICES = 3;
    private static final String SLICE = "#sl";
    /** How a button comes out and goes back: every piece of it at the same pace, so none passes through another. */
    private static final Motion.Transition RISE = new Motion.Transition(2, Motion.Ease.LINEAR, false);
    /** Layout pixels off a button the crosshair may be and still be on it: a crosshair has no assist to pull it there. */
    static final double SNAP = 4;
    /** The side of the close and settings buttons beside a board: at its edge, seen at a slant. */
    private static final double BOARD_GEAR = 24;
    /** How far the panel reaches past the layout, in layout pixels. */
    private static final double BOARD_MARGIN = 4;
    /** Whether the screen stands in the world rather than at the eyes. Changed only while nothing of it is shown. */
    private volatile boolean board;
    /** Whether its plugin asked for a board itself, and so expects any closeInventory() of a click to close it. */
    volatile boolean asked;
    /** Where it stands; {@code null} at the eyes. Written under {@link #input}. */
    private volatile @Nullable BoardSeat seat;
    /** Where the eyes were, and their yaw, when it last sat down. On the viewer's thread. */
    private Location seatFrom;
    /** The eyes as the client last said, feet up. Guarded by {@link #input}. */
    private double eyeX, eyeY, eyeZ;
    private volatile double eyeHeight = 1.62;
    /** Where the click catcher was last put. Guarded by {@link #input}. */
    private Vector3d catcherAt;
    private TaskHandle follower;
    /** Held still for the keys it binds, and the entity the client rides meanwhile. On the viewer's thread. */
    private boolean pinned;
    private int pinId;
    /** A click came while Shift was down: letting go of it does not close the board. Guarded by {@link #input}. */
    private boolean sneakClicked;
    /** The style the viewer had when the settings opened: closing them shows the screen in the one they picked. */
    private net.exylia.lib.ui.MenuStyle styleBefore;
    /** It is about to be shown again somewhere else than it was. */
    private boolean moving;

    /** Whether it stands in the world rather than at the eyes. Any thread. */
    boolean board() {
        return board;
    }

    private static net.exylia.lib.screen.ScreenSettings.Board boardSettings() {
        return ScreenSettings.get().boardOrDefault();
    }

    /** A layout pixel in blocks on a board at the distance asked for. */
    private double boardUnit() {
        return Math.max(0.5, Math.min(12, boardSettings().width())) / screen.width();
    }

    /** On the viewer's thread: sits the board down in front of their eyes, on what stands clear there. */
    private void sit(Location eyes) {
        double pixel = boardUnit();
        BoardSeat next = BoardSeat.clear(eyes, Math.max(1, Math.min(8, boardSettings().distance())),
                (screen.width() + 2 * (BOARD_GEAR + BOARD_MARGIN + 4)) * pixel, (screen.height() + 2 * BOARD_MARGIN) * pixel);
        seatFrom = eyes;
        synchronized (input) {
            seat = next;
            eyeHeight = player.getEyeHeight();
            eyeX = eyes.getX();
            eyeY = eyes.getY();
            eyeZ = eyes.getZ();
        }
    }

    /** On the viewer's thread, every two ticks: the board comes back in front of a player who walked or turned away. */
    private void follow() {
        if (!open || !board || away) return;
        if (ScreenRuntime.cameraHeld(player) || player.getWorld() != world) {
            close();
            return;
        }
        if (!shifting) eyeHeight = player.getEyeHeight();
        Location eyes = player.getEyeLocation();
        double moved = eyes.distanceSquared(seatFrom);
        if (!BoardSeat.strayed(moved, eyes.getYaw() - seatFrom.getYaw())) return;
        if (moved > BoardSeat.JUMP * BoardSeat.JUMP) {
            stand(true);
            return;
        }
        sit(eyes);
        revealFar();
        wire.move(seat);
        rescale();
        reaim();
    }

    /**
     * On the viewer's thread: shows the open screen in the world ({@code true}) or at the eyes, with its state and page,
     * or once more in the world where the player is now.
     */
    void stand(boolean inWorld) {
        synchronized (this) {
            if (!open || away || !standing || !inWorld && !board) return;
            moving = true;
        }
        aside(() -> {
            letGo();
            board = inWorld;
            gearNode = closeNode = null;
            return java.util.concurrent.CompletableFuture.completedFuture(null);
        });
    }

    /** It turned out to need what only a screen at the eyes has: from its next frame it is one. Any thread. */
    private void toEyes() {
        if (board && open) tasks.runAtEntityLater(player, 1, () -> {
            if (board) stand(false);
        });
    }

    /** On the netty thread: the viewer's feet are at {@code x, y, z}. */
    void walked(double x, double y, double z) {
        synchronized (input) {
            eyeX = x;
            eyeY = y + eyeHeight;
            eyeZ = z;
            if (!away && standing && (catcherAt == null || Math.abs(catcherAt.getX() - x) + Math.abs(catcherAt.getY() - eyeY)
                    + Math.abs(catcherAt.getZ() - z) > 0.4)) {
                catcherAt = new Vector3d(x, eyeY, z);
                wire.raw(List.of(ScreenPackets.moveHitbox(hitboxId, catcherAt)));
            }
        }
        reaim();
    }

    /** Puts the pointer where the crosshair meets the board. */
    private void reaim() {
        boolean moved;
        synchronized (input) {
            moved = !away && crosshair();
        }
        if (moved && hoverQueued.compareAndSet(false, true)) tasks.runAtEntity(player, this::hoverMoved);
    }

    /** Whether the box under the crosshair changed. Holds {@link #input}. */
    private boolean crosshair() {
        BoardSeat at = seat;
        if (at == null) return false;
        // What is pointed at stands a little in front of the panel, a dialog more: met there, not behind it.
        double near = (view.overlayFrom() < 0 ? 12 : 3 * Layout.OVERLAY) * BOARD_LAYER * at.scale();
        double[] hit = at.aim(eyeX, eyeY, eyeZ, lastYaw, lastPitch, near);
        cursorX = hit == null ? 1e6 : hit[0];
        cursorY = hit == null ? 1e6 : hit[1];
        return pointerMoved();
    }

    /** A use of what is in the hand: a right-click, when no click on the catcher said so just before. */
    void used() {
        if (System.nanoTime() - entityClickAt >= SWING_PAIR_NANOS) {
            entityClickAt = System.nanoTime();
            click(true);
        }
    }

    /** As {@link #pick}; on a board, a crosshair on nothing takes the button just beside it. */
    private Layout.Placed aimed(List<Layout.Placed> targets, double x, double y, Layout.Placed current) {
        Layout.Placed under = pick(targets, x, y, current);
        // Around a dialog's buttons there is always its dimmer: that is nothing to be on.
        if (!board || under != null && !under.key().equals("~dim")) return under;
        View now = view;
        double best = SNAP;
        for (Layout.Placed box : targets) {
            double dx = Math.max(0, Math.max(box.x() - x, x - box.x() - box.w()));
            double dy = Math.max(0, Math.max(box.y() - y, y - box.y() - box.h()));
            double off = Math.hypot(dx, dy);
            if (off < best && helped(now, box)) {
                best = off;
                under = box;
            }
        }
        return under;
    }

    /** Whether a layout binds a key or a hold: walking would press them, so the player is held still meanwhile. */
    private boolean wantsKeys(List<Layout.Placed> laid) {
        if (screen.navigate()) return true;
        for (Layout.Placed box : laid) {
            if (box.node().onClick() != null && (box.node().key() != null || box.node().holdTicks() > 0)) return true;
        }
        return false;
    }

    /** On the viewer's thread: holds them still while the board has keys, and lets them walk when it has none. */
    private void pin(boolean hold) {
        if (hold == pinned || hold && (player.isInsideVehicle() || !ScreenPackets.canHoldCamera(player))) return;
        pinned = hold;
        if (!hold) {
            Packets.of(plugin).movement().unfreeze(player);
            int id = pinId;
            pinId = 0;
            if (id != 0 && player.isOnline()) {
                wire.raw(List.of(ScreenPackets.riders(id), ScreenPackets.destroy(new int[]{id})));
            }
            return;
        }
        // In the air they would hang there: brought down first, as for a screen at the eyes.
        net.exylia.lib.stage.Footing.ground(plugin, player).thenRun(() -> {
            if (!pinned || pinId != 0 || !open || away) return;
            Packets.of(plugin).movement().freeze(player);
            Location feet = player.getLocation();
            pinId = ids.getAsInt();
            // Riding something still, the client sends its keys and does not walk against the freeze.
            wire.raw(List.of(ScreenPackets.spawnStill(pinId, new Vector3d(feet.getX(), feet.getY() + RIDE_HEIGHT, feet.getZ()), 0f, 0f),
                    ScreenPackets.riders(pinId, player.getEntityId()), ScreenPackets.blankBar()));
        });
    }

    /** What one box has under it to stand on: slices of its edge between the panel and it, darker than it. */
    private void slices(Map<String, Object> wanted, List<String> mine, String key, RectLook face, int from) {
        int edge = ScreenMath.over(0x8C000000, face.argb());
        for (int i = 0; i < SLICES; i++) {
            String slice = key + SLICE + i;
            wanted.put(slice, new RectLook(face.x(), face.y(), face.w(), face.h(),
                    from + (face.layer() - from) * i / SLICES, edge));
            mine.add(slice);
        }
    }

    private static Object raised(Object look, int by) {
        return switch (look) {
            case RectLook r -> new RectLook(r.x(), r.y(), r.w(), r.h(), r.layer() + by, r.argb());
            case ItemLook it when it.solid() -> it;
            case ItemLook it -> new ItemLook(it.x(), it.y(), it.size(), it.layer() + by, it.item(), it.solid(), it.angle(),
                    it.leans(), it.squeeze());
            case ImageLook im -> new ImageLook(im.x(), im.y(), im.cell(), im.layer() + by, im.text(), im.rows(), im.dx(),
                    im.dy(), im.squeeze(), im.packed());
            case TurnLook t -> t;
            default -> {
                TextLook t = (TextLook) look;
                yield new TextLook(t.x(), t.y(), t.scale(), t.layer() + by, t.text(), t.lines(), t.flags(), t.squeeze());
            }
        };
    }

    /** The button that stands out under the crosshair, {@code null} for none: never a background that takes clicks. */
    private Layout.Placed raisedBox() {
        Layout.Placed box = hoveredBox;
        return board && box != null && box.node().onClick() != null && !box.key().equals("~dim")
                && box.w() * box.h() <= screen.width() * screen.height() * CursorAssist.LARGEST_SHARE ? box : null;
    }

    /** One display on the client: its entity and the last thing sent to it. */
    private record Drawn(int id, Object look, String box) {
    }

    private record RectLook(double x, double y, double w, double h, int layer, int argb) {
    }

    /**
     * One of a picture's four copies: x, y its centre, cell one picture pixel, dx and dy the copy's nudge. With
     * {@code packed} above 0 it is the whole picture as one character of the resource pack (1.764.0), that many
     * pixels tall, and there are no copies.
     */
    private record ImageLook(double x, double y, double cell, int layer, Component text, int rows, int dx, int dy,
                             double squeeze, int packed) {
        ImageLook(double x, double y, double cell, int layer, Component text, int rows, int dx, int dy) {
            this(x, y, cell, layer, text, rows, dx, dy, 1, 0);
        }
    }

    /**
     * One side of a turning body: the body's centre ({@code x}, {@code y}), a skin pixel's size, where the side
     * stands from the centre in skin pixels, the way it faces, the body's turn and the side's own scale.
     */
    private record TurnLook(double x, double y, double cell, int layer, Component text, int rows, double lx,
                            double ly, double lz, double yaw, double turn, int dx, int dy, double size) {
    }

    /** How fast a body turns, degrees a second, and how long each glide to the next angle lasts. */
    private static final double TURN_SPEED = 36;
    private static final int TURN_TICKS = 20;
    /** How far a body reaches from its centre as it turns, in skin pixels. */
    private static final double BODY_RADIUS = 8;

    /**
     * The layer a turning model stands on: far enough out of {@code layer} that the half swinging away, {@code radius}
     * layout units at most and flattened by {@link ScreenPackets#TURN_DEPTH}, never goes behind the box holding it.
     * On a nearer layer {@link #drawn} keeps its place and size on screen.
     */
    private int turnLayer(int layer, double radius) {
        // Always as far out as a raised button: a model glides for as long as its turns take, so it could not rise with one.
        if (board) return layer + LIFT + 1 + (int) Math.ceil(radius * ScreenPackets.TURN_DEPTH / BOARD_LAYER);
        return layer + 1 + (int) Math.ceil(radius * K * ScreenPackets.TURN_DEPTH / LAYER);
    }

    /** How far a flat item swings either way, degrees: its face always shows, never a sliver of its edge. */
    private static final double SWING = 40;

    /**
     * A 3D item's angle at {@code millis}: {@code spin} degrees a second round and round, or for a flat item the same
     * speed at most, swinging {@value #SWING} degrees either way.
     */
    static double turnAngle(double spin, boolean flat, long millis) {
        if (spin == 0) return 0;
        double seconds = millis / 1000.0;
        return flat ? SWING * Math.sin(seconds * spin / SWING) : seconds * spin;
    }

    /** Words: {@code lines} of them joined by newlines, {@code flags} the display's text flags (shadow, alignment). */
    private record TextLook(double x, double y, double scale, int layer, Component text, int lines, int flags,
                            double squeeze) {
        TextLook(double x, double y, double scale, int layer, Component text, int lines, int flags) {
            this(x, y, scale, layer, text, lines, flags, 1);
        }
    }

    /**
     * An item: flat ({@code solid} false), or a 3D model turned {@code angle} degrees about the upright; a block
     * leans towards the viewer so its top shows, what is drawn from a sprite ({@code leans} false) stands upright.
     */
    private record ItemLook(double x, double y, double size, int layer, org.bukkit.inventory.ItemStack item,
                            boolean solid, double angle, boolean leans, double squeeze) {
        ItemLook(double x, double y, double size, int layer, org.bukkit.inventory.ItemStack item) {
            this(x, y, size, layer, item, false, 0, false, 1);
        }

        ItemLook(double x, double y, double size, int layer, org.bukkit.inventory.ItemStack item,
                 boolean solid, double angle, boolean leans) {
            this(x, y, size, layer, item, solid, angle, leans, 1);
        }
    }

    LiveScreen(Plugin plugin, Player player, Screen screen, boolean board) {
        this(plugin, player, screen, ScreenPackets.Wire.to(player), ScreenPackets::newId, board);
    }

    /** With the wire and entity ids given, so a test can count what is sent without a server. */
    LiveScreen(Plugin plugin, Player player, Screen screen, ScreenPackets.Wire wire, java.util.function.IntSupplier ids) {
        this(plugin, player, screen, wire, ids, false);
    }

    /** @param board whether it stands in the world, in front of the player, rather than at their eyes */
    LiveScreen(Plugin plugin, Player player, Screen screen, ScreenPackets.Wire wire, java.util.function.IntSupplier ids,
               boolean board) {
        this.board = board;
        this.plugin = plugin;
        this.player = player;
        this.screen = screen;
        this.tasks = Tasks.of(plugin);
        this.wire = wire;
        this.ids = ids;
        this.fullUnit = (screen.wheel() ? SPAN : SPAN * CAMERA_VIEW_SCALE) / Screen.WIDTH;
        // A board is as large as the server says, whatever the window: nobody is asked to fit one.
        this.fitStep = !board && !screen.wheel() && screen.fit() && (FitPanel.SCREEN.equals(screen.name()) || ScreenPreferences.askFit(player)) ? 1 : 0;
        this.unit = targetUnit();
        this.viewUnit = Math.max(unit, fullUnit);
        this.serverSlot = player.getInventory().getHeldItemSlot();
        this.heldSlot = serverSlot;
        aim();
        state.putAll(Persisted.load(player, screen));
        state.putAll(screen.state());
        this.spriteGlyphs = spritesFor(player);
        this.iconLimits = iconLimitsOf(player);
    }

    /** The icons in text this client misses: a sprite becomes its glyph, as it does in lore and on the sidebar. */
    private static net.exylia.lib.packet.internal.IconDowngrade.Limits iconLimitsOf(Player player) {
        try {
            return net.exylia.lib.packet.internal.IconDowngrade.limitsOf(player);
        } catch (RuntimeException | LinkageError noClient) {
            return null;
        }
    }

    /** Sprite glyphs need a 1.21.11+ server that draws them, a 1.21.11+ client, and the server's leave. */
    private static boolean spritesFor(Player player) {
        try {
            return ScreenSettings.get().spriteObjects() && net.exylia.lib.text.internal.Icons.sprites()
                    && net.exylia.lib.text.internal.Icons.itemsAtlas()
                    && net.exylia.lib.packet.ClientVersions.atLeast(player,
                    com.github.retrooper.packetevents.protocol.player.ClientVersion.V_1_21_11);
        } catch (RuntimeException | LinkageError noClient) {
            return false;
        }
    }

    Plugin plugin() {
        return plugin;
    }

    @Override
    public String phrase(String english) {
        if (phrases == null) phrases = net.exylia.lib.text.Phrases.of(plugin);
        return phrases.apply(english);
    }

    int hitboxId() {
        return hitboxId;
    }

    /** How long after a click on an entity its own swing still arrives: one client tick, with room for jitter. */
    private static final long SWING_PAIR_NANOS = 100_000_000L;
    private volatile long entityClickAt;

    /** A click the client sent on an entity: the hitbox, or whatever stood in its ray. */
    void entityClick(net.exylia.lib.packet.internal.EntityClicks.Press press) {
        entityClickAt = System.nanoTime();
        if (press.counts()) click(!press.attack());
    }

    /**
     * A swing. Every left-click sends one after its click; one with no click before it is a left-click the client
     * aimed at nothing it could pick, and still the screen's. In wheel mode the player holds a real hand that also
     * swings at blocks, so only the fake spectator view reads it.
     */
    void swung() {
        if (screen.wheel() && !board || System.nanoTime() - entityClickAt < SWING_PAIR_NANOS) return;
        click(false);
    }

    // ------------------------------------------------------------------
    // Lifecycle
    // ------------------------------------------------------------------

    /** Stands the screen at the viewer's eyes as they are now: again when they were brought down before it shows. */
    void aim() {
        Location eyes = player.getEyeLocation();
        if (board) {
            sit(eyes);
            BoardSeat at = seat;
            origin = new Vector3d(at.x(), at.y(), at.z());
            world = eyes.getWorld();
            lastYaw = homeYaw = eyes.getYaw();
            lastPitch = openPitch = eyes.getPitch();
            unit = targetUnit();
            wire.seat(at);
            return;
        }
        // A camera-view client stands up as it turns spectator, so a sneaking or swimming viewer's eyes rise.
        double eyeY = screen.wheel() ? eyes.getY() : eyes.getY() - player.getEyeHeight() + player.getEyeHeight(true);
        this.origin = new Vector3d(eyes.getX(), eyeY, eyes.getZ());
        this.world = eyes.getWorld();
        this.lastYaw = eyes.getYaw();
        this.homeYaw = lastYaw;
        this.lastPitch = eyes.getPitch();
        this.openPitch = lastPitch;
    }

    /** Whether the screen started: until then nothing of it is on the client. */
    boolean standing() {
        return standing;
    }

    /** On the viewer's thread. */
    void show() {
        try {
            raise();
        } catch (RuntimeException | LinkageError failure) {
            // Whatever was held (view, movement, sight) before it failed is given back by closing.
            standing = true;
            broken(failure);
        }
    }

    private void raise() {
        if (board) {
            shutInventory();
            // The world stays: only who stands where the board does steps out of sight, for this viewer.
            for (Player other : player.getWorld().getNearbyPlayers(player.getEyeLocation(), HIDE_RADIUS)) hide(other);
            start();
            return;
        }
        ScreenRuntime.quietBegin(player);
        if (!screen.wheel()) {
            Packets.of(plugin).fakeGameMode().cameraView(player, true);
            net.exylia.lib.packet.internal.PacketRuntime.sliderFov(player, true);
        }
        Packets.of(plugin).movement().freeze(player);
        // A player standing at the viewer's eyes would be drawn in front of the screen and take its clicks;
        // in a lobby everyone stands at spawn. Hidden for this plugin only, so other plugins' rules stay.
        for (Player other : player.getWorld().getNearbyPlayers(player.getEyeLocation(), HIDE_RADIUS)) hide(other);
        // Everything else in the world, for this viewer only, while the screen is up: nametags draw through
        // anything, and mobs, holograms and players far behind the screen would show through or at its edges.
        // The screen's own pieces are spawned after this, so they stay.
        Packets.of(plugin).visibility().seal(player, new net.exylia.lib.packet.Volume(origin.x, origin.z,
                0f, SEAL_REACH, origin.y - SEAL_REACH, origin.y + SEAL_REACH));
        start();
    }

    /** The pings that say when a client has put its inventory away: a base of our own, as {@code ClientView}'s. */
    private static final int SHUT_PING = 0x45590000;
    private static final java.util.concurrent.atomic.AtomicInteger SHUTS = new java.util.concurrent.atomic.AtomicInteger();
    /** After this long with no answer (something on the way ate it) the inventory counts as put away. */
    private static final long SHUT_NANOS = 5_000_000_000L;
    /** The ping whose answer says the inventory is put away; 0 for none on its way. */
    private volatile int shutPing;
    private volatile long shutAt;

    /**
     * On the viewer's thread, as a board goes up: their own inventory, which may be open (this board can come from a click
     * in it), is put away on their client, or they would not see the board and closing it would read as leaving.
     */
    private void shutInventory() {
        if (!ownInventory()) return;
        shutAt = System.nanoTime();
        shutPing = SHUT_PING | SHUTS.incrementAndGet() & 0xFFFF;
        ScreenPackets.shutInventory(player, shutPing);
        // What was on their cursor or in the crafting grid goes back to them, as when they close it themselves. A tick
        // later: a click that is opening this board has yet to finish, and may put something there.
        tasks.runAtEntityLater(player, 1L, () -> {
            if (!open() || away() || !ownInventory()) return;
            boolean left = !player.getItemOnCursor().isEmpty();
            for (org.bukkit.inventory.ItemStack item : player.getOpenInventory().getTopInventory().getContents()) {
                left |= item != null && !item.isEmpty();
            }
            // Not PLUGIN, which a chest click reads as a wish to close the screen.
            if (left) player.closeInventory(org.bukkit.event.inventory.InventoryCloseEvent.Reason.OPEN_NEW);
        });
    }

    /** Whether the server has no window open for them: only their own inventory can be on their client. */
    private boolean ownInventory() {
        org.bukkit.event.inventory.InventoryType type = player.getOpenInventory().getTopInventory().getType();
        return type == org.bukkit.event.inventory.InventoryType.CRAFTING
                || type == org.bukkit.event.inventory.InventoryType.CREATIVE;
    }

    /** On the netty thread: the client answered a ping, after everything sent before it. */
    void answered(int ping) {
        if (ping == shutPing) shutPing = 0;
    }

    /** On the viewer's thread, once the world is sealed: the screen's own entities, then its first render. */
    void start() {
        standing = true;
        hitboxId = ids.getAsInt();
        // A board has no arrow: the client's own crosshair points at it.
        for (int i = 0; i < cursorIds.length; i++) cursorIds[i] = board ? 0 : ids.getAsInt();
        Vector3d eyes = origin;
        if (board) synchronized (input) {
            eyes = catcherAt = new Vector3d(eyeX, eyeY, eyeZ);
        }
        List<PacketWrapper<?>> out = new ArrayList<>(ScreenPackets.spawnHitbox(hitboxId, eyes));
        List<RectLook> back = backdropLooks();
        int[] backIds = new int[back.size()];
        for (int i = 0; i < backIds.length; i++) {
            backIds[i] = ids.getAsInt();
            out.add(ScreenPackets.spawnDisplay(backIds[i], origin));
            out.add(rect(backIds[i], back.get(i), 0));
        }
        backdropIds = backIds;
        Node scene = screen.scene();
        if (scene != null) {
            for (int i = 0; i < sceneIds.length; i++) {
                sceneIds[i] = ids.getAsInt();
                out.add(ScreenPackets.spawnDisplay(sceneIds[i], origin));
            }
        }
        if (!board) for (int id : cursorIds) out.add(ScreenPackets.spawnDisplay(id, origin));
        boolean holds = !board && !player.isInsideVehicle() && ScreenPackets.canHoldCamera(player);
        if (holds) {
            cameraYaw = Math.round(homeYaw * 256 / 360) * 360f / 256;
            vehicleId = ids.getAsInt();
            cameraId = ids.getAsInt();
            out.add(ScreenPackets.spawnStill(cameraId, origin, cameraYaw, 0f));
            out.add(ScreenPackets.spawnStill(vehicleId, new Vector3d(origin.x, player.getLocation().getY() + RIDE_HEIGHT, origin.z), 0f, 0f));
            out.add(ScreenPackets.riders(vehicleId, player.getEntityId()));
            out.add(ScreenPackets.blankBar());
            // F5 backs the view away from the camera, through this: the screen there is a speck far off, so it says why.
            noticeId = ids.getAsInt();
            double yaw = Math.toRadians(cameraYaw);
            out.add(ScreenPackets.spawnDisplay(noticeId, new Vector3d(origin.x + Math.sin(yaw) * NOTICE_BEHIND, origin.y + NOTICE_ABOVE,
                    origin.z - Math.cos(yaw) * NOTICE_BEHIND)));
            out.add(ScreenPackets.notice(noticeId, net.exylia.lib.text.Text.of(net.exylia.lib.text.Phrases.tr(
                    "{letters}Switch to {highlight}first person {letters}with {highlight}F5")
                    + "\n" + net.exylia.lib.text.Phrases.tr("{letters_black}Menus are drawn for your own eyes.")).build(), 2, NOTICE_SCALE));
        }
        java.util.concurrent.ScheduledExecutorService loop = holds && ScreenSettings.get().cursorPolls()
                && ScreenPackets.canPoll(player) ? ScreenPackets.connectionLoop(player) : null;
        synchronized (this) {
            // Drawn afresh: nothing on the client is the last render's any more.
            lastLaid = null;
            lastHole = null;
            lastBoxes = Map.of();
            refreshPeriod = 20;
            synchronized (input) {
                if (loop != null) {
                    double[] right = ScreenMath.right(cameraYaw);
                    rightX = right[0];
                    rightZ = right[1];
                    placedX = Double.NaN;
                    arrowUnit = Double.NaN;
                    polled = true;
                    instant = ScreenSettings.get().hoverHighlights();
                }
                if (scene != null) sceneSetup(scene);
                cursor(out, 0);
                if (scene != null && (board || screen.parallax() <= 0)) scene(out, 0);
            }
        }
        wire.send(out);
        if (holds) ScreenPackets.look(player, cameraId);
        if (loop != null) startPolling(loop);
        redraw();
        ticker = tasks.runAtEntityTimer(player, 20L, 20L, this::tick);
        if (board) {
            ScreenPackets.bareHands(player, true);
            follower = tasks.runAtEntityTimer(player, 2L, 2L, this::follow);
            reaim();
        }
    }

    /** The player's hand and what it holds, as the server has them. Any thread. */
    private void handsBack() {
        if (!player.isOnline()) return;
        ScreenPackets.bareHands(player, false);
        if (org.bukkit.Bukkit.isOwnedByCurrentRegion(player)) player.updateInventory();
        else if (plugin.isEnabled()) tasks.runAtEntity(player, player::updateInventory);
    }

    /** Gives back what showing it took: the player's steps, the world, who was hidden, their view. */
    private void letGo() {
        if (follower != null) follower.cancel();
        follower = null;
        if (board) handsBack();
        Packets.of(plugin).movement().unfreeze(player);
        if (!board) Packets.of(plugin).visibility().seal(player, null);
        if (!hidden.isEmpty() && player.isOnline()) {
            // Now when we can, so a screen opened right after this one finds everyone visible to hide again.
            if (org.bukkit.Bukkit.isOwnedByCurrentRegion(player)) reveal();
            else if (plugin.isEnabled()) tasks.runAtEntity(player, this::reveal);
        }
        if (!screen.wheel() && !board) {
            net.exylia.lib.packet.internal.PacketRuntime.sliderFov(player, false);
            Packets.of(plugin).fakeGameMode().cameraView(player, false);
        }
        wire.seat(null);
    }

    @Override
    public void close() {
        List<Integer> ids = new ArrayList<>();
        synchronized (this) {
            if (!open) return;
            open = false;
            for (Drawn d : drawn.values()) ids.add(d.id());
            drawn.clear();
            ids.addAll(leaving);
            leaving.clear();
            generation.clear();
            ids.addAll(dropLights());
            if (animator != null) animator.cancel();
            animator = null;
        }
        ScreenRuntime.closed(this);
        unfit();
        if (!standing) {
            // Closed while the viewer was still being brought down: nothing was sent, nothing to take back.
            runOnClose();
            return;
        }
        if (ticker != null) ticker.cancel();
        closeStage();
        ids.add(hitboxId);
        for (int id : backdropIds) ids.add(id);
        if (screen.scene() != null) for (int id : sceneIds) ids.add(id);
        for (int id : cursorIds) if (id != 0) ids.add(id);
        pin(false);
        if (player.isOnline()) {
            giveBackView(ids);
            wire.send(List.of(
                    ScreenPackets.destroy(ids.stream().mapToInt(Integer::intValue).toArray()),
                    ScreenPackets.heldSlot(player.getInventory().getHeldItemSlot())));
            giveBackPitch();
        }
        letGo();
        if (player.isOnline()) ScreenRuntime.quietEndSoon(player);
        runOnClose();
    }

    private void runOnClose() {
        Consumer<ScreenSession> onClose = screen.onClose();
        if (onClose != null && player.isOnline() && plugin.isEnabled()) {
            tasks.runAtEntity(player, () -> guarded(() -> onClose.accept(this)));
        }
    }

    @Override
    public <T> @NotNull java.util.concurrent.CompletionStage<T> aside(
            @NotNull java.util.function.Supplier<? extends java.util.concurrent.CompletionStage<T>> input) {
        List<Integer> ids = new ArrayList<>();
        synchronized (this) {
            if (!open || away || !standing) return input.get();
            away = true;
            hold = null;
            for (Drawn d : drawn.values()) ids.add(d.id());
            drawn.clear();
            ids.addAll(leaving);
            leaving.clear();
            generation.clear();
            ids.addAll(dropLights());
            lastBoxes = Map.of();
            if (animator != null) animator.cancel();
            animator = null;
        }
        if (ticker != null) ticker.cancel();
        closeStage();
        ids.add(hitboxId);
        for (int id : backdropIds) ids.add(id);
        if (screen.scene() != null) for (int id : sceneIds) ids.add(id);
        for (int id : cursorIds) if (id != 0) ids.add(id);
        pin(false);
        giveBackView(ids);
        wire.send(List.of(ScreenPackets.destroy(ids.stream().mapToInt(Integer::intValue).toArray())));
        giveBackPitch();
        if (board) {
            handsBack();
        } else {
            Packets.of(plugin).visibility().seal(player, null);
            ScreenRuntime.quietEnd(player);
        }
        java.util.concurrent.CompletionStage<T> future;
        try {
            future = input.get();
        } catch (RuntimeException failure) {
            returned();
            throw failure;
        }
        future.whenComplete((done, failure) -> {
            if (plugin.isEnabled() && player.isOnline()) tasks.runAtEntity(player, this::returned);
        });
        return future;
    }

    /** On the viewer's thread: the screen returns from {@link #aside}, drawn afresh. */
    private void returned() {
        synchronized (this) {
            if (!open || !away) return;
            away = false;
        }
        boolean elsewhere = moving;
        moving = false;
        // What the input led to may be a window (a chest menu opened from its answer): that covers the screen.
        if (!elsewhere && !board && left() || player.getOpenInventory().getTopInventory().getType() != org.bukkit.event.inventory.InventoryType.CRAFTING) {
            close();
            return;
        }
        if (!elsewhere || board) {
            // A board sits down where the player is by now: they may have walked while it was away.
            if (board) {
                if (follower != null) follower.cancel();
                aim();
            }
            show();
            return;
        }
        // From the world to the eyes: standing on the floor, as any screen opens.
        synchronized (this) {
            standing = false;
        }
        net.exylia.lib.stage.Footing.ground(plugin, player).thenRun(() -> {
            if (!open || standing) return;
            aim();
            synchronized (input) {
                unit = targetUnit();
                viewUnit = Math.max(unit, fullUnit);
                cursorX = cursorY = 0;
            }
            show();
        });
    }

    /**
     * On the viewer's thread. Another player's position is theirs to read: on Folia one in another region is read
     * on their own thread and handed back here.
     */
    private void hide(Player other) {
        if (other.equals(player) || !other.isOnline()) return;
        if (org.bukkit.Bukkit.isOwnedByCurrentRegion(other)) {
            hideIfNear(other, other.getLocation());
            return;
        }
        tasks.runAtEntity(other, () -> {
            if (!other.isOnline()) return;
            Location at = other.getLocation();
            tasks.runAtEntity(player, () -> {
                if (open()) hideIfNear(other, at);
            });
        });
    }

    /** On the viewer's thread, with where {@code other} stood. */
    private void hideIfNear(Player other, Location at) {
        if (!player.canSee(other) || !java.util.Objects.equals(at.getWorld(), player.getWorld())
                || at.distanceSquared(player.getEyeLocation()) > HIDE_RADIUS * HIDE_RADIUS) return;
        player.hidePlayer(plugin, other);
        hidden.add(other.getUniqueId());
    }

    boolean hides(Player other) {
        return hidden.contains(other.getUniqueId());
    }

    /** Hides a player who arrived while the screen is open. */
    void hideLater(Player other) {
        tasks.runAtEntity(player, () -> {
            if (open()) hide(other);
        });
    }

    /** On the viewer's thread: shows again only those this screen hid. */
    private void reveal() {
        for (java.util.UUID id : hidden) {
            Player other = org.bukkit.Bukkit.getPlayer(id);
            // The server remembers a hidden player by id even after they quit: shown again when they return.
            if (other != null) player.showPlayer(plugin, other);
            else ScreenRuntime.revealOnJoin(player, id, plugin);
        }
        hidden.clear();
    }

    /** On the viewer's thread: a board walked away from the players it hid, who show again. */
    private void revealFar() {
        for (java.util.UUID id : hidden) {
            Player other = org.bukkit.Bukkit.getPlayer(id);
            // Anyone this near is in the same region: one who is not is far.
            if (other == null || org.bukkit.Bukkit.isOwnedByCurrentRegion(other) && other.getWorld() == player.getWorld()
                    && other.getLocation().distanceSquared(player.getEyeLocation()) <= HIDE_RADIUS * HIDE_RADIUS) continue;
            player.showPlayer(plugin, other);
            hidden.remove(id);
        }
    }

    // ------------------------------------------------------------------
    // ScreenSession
    // ------------------------------------------------------------------

    @Override
    public @NotNull Player viewer() {
        return player;
    }

    @Override
    public @NotNull Screen screen() {
        return screen;
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> @NotNull T state(@NotNull String key, @NotNull T fallback) {
        Object value = state.get(key);
        return value == null ? fallback : (T) value;
    }

    @Override
    public void set(@NotNull String key, @Nullable Object value) {
        if (value == null) state.remove(key);
        else state.put(key, value);
        if (screen.persisted().contains(key)) Persisted.save(plugin, player, screen, key, value);
        redraw();
    }

    @Override
    public boolean open() {
        return open;
    }

    /**
     * Runs the render function and sends the difference. Safe from any thread; renders on the viewer's, once
     * however many calls arrive before it runs.
     */
    @Override
    public void redraw() {
        if (!open() || !standing) return;
        if (dirty.compareAndSet(false, true)) tasks.runAtEntity(player, this::renderIfDirty);
    }

    @Override
    public void animate(@NotNull String id, net.exylia.lib.screen.Motion.@NotNull Keyframes keyframes) {
        if (!open()) return;
        synchronized (this) {
            played.put("#" + id, new Played(keyframes, animClock));
            resync = true;
        }
        redraw();
    }

    private void renderIfDirty() {
        if (dirty.compareAndSet(true, false)) render();
    }

    /** On the viewer's thread: renders now, taking any queued redraw with it. */
    private void renderNow() {
        dirty.set(false);
        render();
    }

    // ------------------------------------------------------------------
    // Rendering
    // ------------------------------------------------------------------

    /** On the viewer's thread. */
    private void render() {
        try {
            draw();
        } catch (RuntimeException | LinkageError | StackOverflowError failure) {
            broken(failure);
        }
    }

    /** A frame could not be drawn, and the next would fail the same way: said once, and the screen closes. */
    private void broken(Throwable failure) {
        if (!open()) return;
        plugin.getLogger().log(Level.WARNING, "A screen failed to render for " + player.getName(), failure);
        close();
    }

    private void draw() {
        synchronized (this) {
            if (!open || away) return;
        }
        renderedAt = System.nanoTime();
        Node root = Objects.requireNonNull(screen.render().apply(this), "render returned null");
        root = withEffects(root);
        if (fitStep > 0) root = over(root, FitPanel.of(this));
        else if (settingsOpen) root = over(root, SettingsPanel.of(this));
        Confirm ask = confirm;
        if (ask != null) root = withConfirm(root, ask);
        Hold held = hold;
        if (held != null) holdLabel(root, held.key(), screen.width(), screen.height());
        // The tree's fingerprint covers everything layout and drawing read from it, and a sprite arriving changes
        // what an unchanged tree draws: same print, same toasts, nothing turning, and the last frame still holds.
        long print = Layout.fingerprint(root) * 31 + VanillaSprites.generation();
        synchronized (this) {
            if (!open || away) return;
            int seen = lightsSeen();
            pruneToasts();
            List<Layout.Placed> core = lastLaid != null && print == lastPrint && toastVersion == lastToastVersion
                    && !turning ? Layout.relink(lastLaid, root) : null;
            boolean same = core != null;
            // The handlers are this render's either way: a click acts on what it shows now.
            if (core == null) core = Layout.lay(root, screen.width(), screen.height());
            if (board) {
                // A window looks at a stage through the eyes' own camera: only a screen there can show one.
                for (Layout.Placed box : core) {
                    if (box.node().preview() != null) {
                        toEyes();
                        return;
                    }
                }
                pin(wantsKeys(core));
            }
            lastLaid = core;
            changes(core);
            if (!board) stage(core);
            lastPrint = print;
            lastToastVersion = toastVersion;
            List<Layout.Placed> laid = new ArrayList<>(core);
            Coach tour = coach;
            boolean touring = tour != null && ask == null && !settingsOpen && fitStep <= 0;
            if (held != null && hold == held) {
                if (touring || holdMoved(core, held)) {
                    hold = null;
                    resync = true;
                    // The label is in this frame already: the next one has the box's own words back.
                    redraw();
                } else {
                    addHoldBar(laid, held);
                    holdDrawn = held.gen();
                }
            }
            addToasts(laid);
            if (touring) addCoach(laid, core, tour);
            overlayFrom = Layout.overlayStart(laid);
            // Outside the layout, and gone under a dialog: a dialog takes every click.
            if (overlayFrom < 0) {
                double side = board ? BOARD_GEAR : GEAR;
                double beside = screen.width() + (board ? BOARD_MARGIN + 4 : 3);
                laid.add(new Layout.Placed(closer(), "~close", beside, 0, side, side, 0));
                laid.add(new Layout.Placed(gear(), "~gear", beside, screen.height() - side, side, side, 0));
            }
            if (closingHeld()) {
                Node bar = Node.box().background("{error}").enter(Motion.Tween.NONE)
                        .animation(holdGrowth(screen.width(), CLOSE_HOLD_TICKS));
                laid.add(new Layout.Placed(bar, "~closing", 0, screen.height() - 2, screen.width(), 2, Layout.OVERLAY + 1));
            }
            placed = laid;
            view = new View(laid, overlayFrom, instant);
            retime(core);
            Layout.Placed under = underPointer();
            String now = under == null ? null : under.key();
            if (same && Objects.equals(now, hovered) && !resync) {
                decideLights(seen);
                return;
            }
            resync = false;
            entered(under, hovered);
            hovered = now;
            hoveredBox = under;
            drawnHover = now;
            sync(false);
            decideLights(seen);
        }
    }

    /** What each on-change box showed on the last frame, by box key. */
    private final Map<String, Object> changeSeen = new HashMap<>();

    /** Plays a box's on-change keyframes when its value moved since the last frame (1.671.0). Holds the lock. */
    private void changes(List<Layout.Placed> laid) {
        if (changeSeen.isEmpty() && laid.stream().noneMatch(b -> b.node().changeKeyframes() != null)) return;
        Set<String> here = new HashSet<>();
        for (Layout.Placed box : laid) {
            Node node = box.node();
            if (node.changeKeyframes() == null) continue;
            here.add(box.key());
            Object before = changeSeen.put(box.key(), node.changeValue());
            if (before != null && !before.equals(node.changeValue()) && !reduced()) {
                played.put(box.key(), new Played(node.changeKeyframes(), animClock));
                resync = true;
            }
        }
        changeSeen.keySet().retainAll(here);
    }

    private Node gearNode;
    private Node closeNode;

    /** The close button at the top right, as Shift does. Holds the lock. */
    private Node closer() {
        if (closeNode == null) closeNode = SettingsPanel.closeButton(this);
        return closeNode;
    }

    /** The settings button, one node for the whole screen. Holds the lock. */
    private Node gear() {
        if (gearNode == null) gearNode = SettingsPanel.button(this);
        return gearNode;
    }

    /** On the viewer's thread: opens or closes the settings panel. */
    void settings(boolean open) {
        net.exylia.lib.ui.MenuStyle style = net.exylia.lib.ui.MenuStyles.of(plugin).drawn(player);
        if (open) styleBefore = style;
        settingsOpen = open;
        if (!open && styleBefore != null && style != styleBefore) {
            // Another look picked in the settings: this screen changes to it, rather than only the next one.
            boolean inWorld = style == net.exylia.lib.ui.MenuStyle.BOARD && !ScreenRuntime.eyesOnly(plugin, screen);
            styleBefore = null;
            if (style != net.exylia.lib.ui.MenuStyle.CLASSIC && inWorld != board) {
                stand(inWorld);
                return;
            }
        }
        renderNow();
    }

    /**
     * On the viewer's thread: the click that put the arrow on the window's corner, {@code x}, {@code y} where it was.
     * The camera looks through the screen's middle, so the corner's distance from it, over {@link #DISTANCE}, is the
     * tangent of half the window's width and height: the FOV and the shape at once. A click nowhere near a corner is
     * refused with a sound.
     */
    private void fitMeasured(double x, double y) {
        if (!open() || fitStep != 1) return;
        double[] view = FitPanel.measured(x / DISTANCE, y / DISTANCE);
        if (view == null) {
            sound("entity.villager.no", 0.4f, 1.2f);
            return;
        }
        sound("entity.experience_orb.pickup", 0.35f, 1.4f);
        UUID id = player.getUniqueId();
        // Shown at once, kept only on Done: what was there before comes back on any other way out.
        if (fitBefore == null) fitBefore = new double[]{ScreenPreferences.fov(id), ScreenPreferences.aspect(id)};
        ScreenPreferences.view(player, view[0], view[1], false);
        List<PacketWrapper<?>> out = new ArrayList<>();
        synchronized (input) {
            // Back by the result's buttons, inside every window.
            cursorX = 0;
            cursorY = 0;
            cursor(out, 0);
        }
        wire.send(out);
        fit(2);
    }

    /**
     * On the viewer's thread: shows a step of fitting the view ({@link FitPanel}), 1 pointing at the window's corner
     * and 2 the result, or ends it with 0, closing a screen opened only to fit.
     */
    void fit(int step) {
        if (step > 0 && !canFit()) return;
        if (step == 0) unfit();
        fitStep = step;
        if (step == 0 && FitPanel.SCREEN.equals(screen.name())) {
            close();
            return;
        }
        rescale();
        renderNow();
    }

    /** On the viewer's thread: keeps the measured view, marks the player fitted, and ends fitting. */
    void fitDone() {
        if (fitBefore != null) {
            UUID id = player.getUniqueId();
            ScreenPreferences.view(player, ScreenPreferences.fov(id), ScreenPreferences.aspect(id), true);
            fitBefore = null;
        }
        fit(0);
    }

    /** Puts back the view from before a measure that was never kept with Done. */
    private void unfit() {
        double[] before = fitBefore;
        fitBefore = null;
        if (before != null) ScreenPreferences.view(player, before[0], before[1], false);
    }

    int fitStep() {
        return fitStep;
    }

    /** Whether this screen can show the fitting: a camera view only, as a wheel screen keeps the FOV effects. */
    boolean canFit() {
        return !screen.wheel() && !board;
    }

    double layoutWidth() {
        return screen.width();
    }

    double layoutHeight() {
        return screen.height();
    }

    /** Half a window's height at FOV 70, in layout pixels at the size fitting draws at. */
    double fitHalfHeight() {
        return DISTANCE * Math.tan(Math.toRadians(ScreenPreferences.DEFAULT_FOV / 2.0)) / fullUnit;
    }

    /**
     * What a layout pixel is drawn at for this viewer: their size, grown with their field of view so a screen fills
     * the same share of any window, and narrowed for a window narrower than 16:9. While fitting, the FOV alone.
     */
    private double targetUnit() {
        windowHalfW = windowHalfH = 0;
        BoardSeat at = seat;
        if (board) return boardUnit() * (at == null ? 1 : at.scale());
        UUID id = player.getUniqueId();
        double fov = ScreenPreferences.fovScale(id);
        if (fitStep > 0) return fullUnit * fov;
        double aspect = ScreenPreferences.aspect(id);
        double narrow = Math.min(1, aspect / (16.0 / 9));
        double unit = fullUnit * ScreenPreferences.size(id) / 100.0 * fov * narrow;
        if (screen.wheel()) return unit;
        // Never past the window, whatever size was chosen: the layout and the settings button stay in view.
        double half = DISTANCE * Math.tan(Math.toRadians(ScreenPreferences.fov(id) / 2));
        double most = Math.min(half / (screen.height() / 2 + GUTTER_Y), half * aspect / (screen.width() / 2 + GEAR + 4));
        if (!ScreenPreferences.fitted(id)) return Math.min(unit, most * WINDOW_SHARE);
        // A fitted window is known to the pixel: the screen fills it (screen-size 100 = all of it) and the cursor
        // reaches its edges, instead of the three quarters kept for a window nobody measured.
        windowHalfH = half * CURSOR_REACH;
        windowHalfW = half * aspect * CURSOR_REACH;
        return most * WINDOW_SHARE * Math.min(1, ScreenPreferences.size(id) / 100.0);
    }

    /**
     * Applies the viewer's size, on an open screen too: every look is measured in {@link #unit}, so a full redraw
     * covers the boxes, the items and the cursor; the backdrop and the scene are sent here.
     */
    void rescale() {
        double next = targetUnit();
        List<PacketWrapper<?>> out = new ArrayList<>();
        synchronized (this) {
            if (!open || next == unit) return;
            synchronized (input) {
                double by = next / unit;
                cursorX *= by;
                cursorY *= by;
                unit = next;
                viewUnit = Math.max(next, fullUnit);
                Node scene = screen.scene();
                if (scene != null) sceneSetup(scene);
                if (!away) {
                    cursor(out, 0);
                    if (scene != null && (board || screen.parallax() <= 0)) scene(out, 0);
                }
            }
            if (!away) {
                sendBackdrop(out);
            }
            rescaled = true;
            resync = true;
        }
        wire.send(out);
        redraw();
    }

    /**
     * The hovered box's {@link Node#tooltip}, laid out beside it as an item tooltip is: the first line its name, the
     * rest one left-aligned block in small text (one text display, so every line starts at the same x on every
     * client), at most {@value #TIP_WIDTH} pixels wide. To the box's right, or its left when that is out of the
     * layout area, kept inside it top to bottom. Above every page and dialog. Holds the lock.
     */
    private List<Layout.Placed> tooltip() {
        Layout.Placed box = hoveredBox;
        if (box == null || box.node().tooltip() == null || box.node().tooltip().isEmpty()) return List.of();
        boolean hint = box.node().tooltipStyle() == Node.TooltipStyle.HINT;
        Node panel = hint ? hintPanel(box.node().tooltip()) : tipPanel(box.node().tooltip());
        double[] size = Layout.measure(panel);
        double x;
        double y;
        if (hint) {
            // Centred above the box, or under it when there is no room above.
            x = box.x() + (box.w() - size[0]) / 2;
            y = box.y() - 3 - size[1];
            if (y < 2) y = box.y() + box.h() + 3;
        } else {
            x = box.x() + box.w() + 4;
            if (x + size[0] > screen.width()) x = box.x() - 4 - size[0];
            y = box.y();
        }
        x = Math.max(2, Math.min(x, screen.width() - size[0] - 2));
        y = Math.max(2, Math.min(y, screen.height() - size[1] - 2));
        List<Layout.Placed> out = new ArrayList<>();
        for (Layout.Placed part : Layout.lay(panel, size[0], size[1])) {
            out.add(part.moved("~tip" + part.key(), x, y, TIP_DEPTH, 0));
        }
        return out;
    }

    /** A hint tooltip's panel: the first line alone, small, on the tooltip fill without an outline. */
    static Node hintPanel(List<net.kyori.adventure.text.Component> lines) {
        return Node.column().padding(2, 3).background(TIP_BACKGROUND)
                .enter(Motion.Tween.of(Motion.Transform.scale(0.96), 2, Motion.Ease.OUT))
                .add(Node.text(lines.get(0)).scale(HINT_SCALE).wrap(HINT_WIDTH));
    }

    /** A tooltip's panel: the name, then the rest as one block, blank lines at its ends left out. */
    static Node tipPanel(List<net.kyori.adventure.text.Component> lines) {
        Node panel = Node.column().align(Node.Align.START).padding(4, 5).gap(2).background(TIP_BACKGROUND)
                .outline("{primary}", 1).enter(Motion.Tween.of(Motion.Transform.scale(0.96), 2, Motion.Ease.OUT));
        panel.add(Node.text(lines.get(0)).scale(TIP_NAME).wrap(TIP_WIDTH));
        int from = 1;
        int to = lines.size();
        while (from < to && blank(lines.get(from))) from++;
        while (to > from && blank(lines.get(to - 1))) to--;
        if (from < to) {
            panel.add(Node.text(net.kyori.adventure.text.Component.join(
                    net.kyori.adventure.text.JoinConfiguration.newlines(), lines.subList(from, to)))
                    .scale(TIP_LORE).wrap(TIP_WIDTH));
        }
        return panel;
    }

    private static boolean blank(net.kyori.adventure.text.Component line) {
        return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(line).isBlank();
    }

    /** Whether the screen stepped aside for an input. */
    synchronized boolean away() {
        return away;
    }

    /** The pointable box under the cursor now, keeping the hovered one a little past its edges. Holds the lock. */
    private Layout.Placed underPointer() {
        double x, y;
        synchronized (input) {
            x = px();
            y = py();
        }
        return aimed(targets(), x, y, hoveredBox);
    }

    /**
     * The pointable box under a point. The one already hovered keeps the hover {@value #HYSTERESIS} pixels past
     * its edges unless the point is inside a box nested in it, so the hover never flickers on a border.
     */
    private static Layout.Placed pick(List<Layout.Placed> targets, double x, double y, Layout.Placed current) {
        Layout.Placed under = Layout.under(targets, x, y, Node::pointable);
        if (current == null || under != null && under.key().equals(current.key())) return under;
        if (under != null && under.depth() > current.depth()) return under;
        for (int i = targets.size() - 1; i >= 0; i--) {
            Layout.Placed box = targets.get(i);
            if (box.key().equals(current.key())) {
                return box.node().pointable() && box.holds(x, y, HYSTERESIS) ? box : under;
            }
        }
        return under;
    }

    /** On the viewer's thread: the box under the pointer changed since the last frame. */
    private void hoverMoved() {
        hoverQueued.set(false);
        synchronized (this) {
            if (!open || away) return;
            int seen = lightsSeen();
            Layout.Placed under = underPointer();
            String now = under == null ? null : under.key();
            if (Objects.equals(now, hovered)) {
                decideLights(seen);
                return;
            }
            entered(under, hovered);
            hovered = now;
            hoveredBox = under;
            drawnHover = now;
            sync(false);
            decideLights(seen);
        }
    }

    private final Map<String, net.exylia.lib.screen.ScreenScene> scenes = new java.util.concurrent.ConcurrentHashMap<>();
    private final net.exylia.lib.screen.ScreenScene.Host sceneHost = new net.exylia.lib.screen.ScreenScene.Host() {
        @Override
        public void redraw() {
            LiveScreen.this.redraw();
        }

        @Override
        public void later(int ticks, Runnable step) {
            tasks.runAtEntityLater(player, Math.max(1, ticks), () -> {
                if (open()) guarded(step);
            });
        }

        @Override
        public boolean reduced() {
            return LiveScreen.this.reduced();
        }

        @Override
        public boolean spare() {
            synchronized (LiveScreen.this) {
                return motionAllowed();
            }
        }
    };

    /** Where {@link #burst} draws: a scene of its own over the page, never one a {@code <canvas>} shows (1.673.0). */
    private final net.exylia.lib.screen.ScreenScene effects = new net.exylia.lib.screen.ScreenScene("~effects", sceneHost);
    /** How far a burst flies past its box's edge, and for how long. */
    private static final double BURST_REACH = 10;
    private static final int BURST_TICKS = 10;

    @Override
    public void burst(@NotNull String id, int count, @NotNull String... colours) {
        if (!open() || count <= 0 || colours.length == 0) return;
        for (Layout.Placed box : view.placed()) {
            if (!id.equals(box.node().id())) continue;
            double reach = Math.min(40, Math.max(box.w(), box.h()) / 2 + BURST_REACH);
            effects.burst(box.x() + box.w() / 2, box.y() + box.h() / 2, Math.min(12, count), reach, BURST_TICKS, colours);
            return;
        }
    }

    /** The burst layer over the page while something flies on it: no box at all otherwise. */
    private Node withEffects(Node root) {
        Node layer = effects.node(screen.width(), screen.height());
        if (layer.children().isEmpty()) return root;
        // The squares are decoration: cursor assist keeps working under them.
        return over(root, layer.assist(true).absolute(0, Double.NaN, Double.NaN, 0).layer(8));
    }

    @Override
    public double @Nullable [] pointer(@NotNull String id) {
        if (board) {
            // It reads the cursor as it moves: a crosshair on a far panel is no cursor, so it is played at the eyes.
            ScreenRuntime.needsEyes(plugin, screen);
            toEyes();
        }
        for (Layout.Placed box : placed) {
            if (id.equals(box.node().id())) return new double[]{px() - box.x(), py() - box.y(), box.w(), box.h()};
        }
        return null;
    }

    @Override
    public net.exylia.lib.screen.@NotNull ScreenScene scene(@NotNull String id) {
        return scenes.computeIfAbsent(id, name -> new net.exylia.lib.screen.ScreenScene(name, sceneHost));
    }

    /**
     * Runs the {@link Node#onLeave} of the box the cursor has just left, then the {@link Node#onHover} of the one it
     * has come onto, on the viewer's thread and in that order.
     */
    private void entered(Layout.Placed under, String before) {
        String now = under == null ? null : under.key();
        if (hoveredBox != null && hoveredBox.key().equals(before) && !Objects.equals(now, before)
                && hoveredBox.node().onLeave() != null) {
            handle(hoveredBox.node().onLeave(), new ScreenEvent(this, ScreenEvent.Kind.LEFT, 0, hoveredBox.node().id()));
        }
        if (under == null || under.key().equals(before) || under.node().onHover() == null) return;
        handle(under.node().onHover(), new ScreenEvent(this, ScreenEvent.Kind.LEFT, 0, under.node().id()));
    }

    // ------------------------------------------------------------------
    // Toasts, confirms, refresh
    // ------------------------------------------------------------------

    /** Drops the toasts whose time is up. Holds the lock. */
    private void pruneToasts() {
        long now = System.currentTimeMillis();
        if (toasts.removeIf(t -> t.until() <= now)) toastVersion++;
    }

    /** The toast, small at the bottom centre over everything, so it never hides the screen's title or cards. Holds the lock. */
    private void addToasts(List<Layout.Placed> laid) {
        for (Toast t : toasts) {
            Node note = Node.text(t.text()).scale(TOAST_SCALE).wrap(screen.width() - 80).padding(3, 8).background(TOAST_BACKGROUND).outline(tone(t.tone()), 1)
                    .enter(Motion.Tween.of(Motion.Transform.translate(0, 6), 5, Motion.Ease.OUT))
                    .leave(Motion.Tween.of(new Motion.Transform(0, 4, 0.96), 3, Motion.Ease.IN));
            if (t.links()) {
                // The chat cannot be clicked while a screen is up: the toast offers the line's links instead.
                Component line = t.text();
                note.hover(TOAST_HOVER).tooltip(net.exylia.lib.text.Phrases.tr("{letters}Click to open its links"))
                        .onClick(event -> net.exylia.lib.input.Links.show(player, line));
            }
            double[] size = Layout.measure(note);
            laid.add(new Layout.Placed(note, "~toast" + t.seq(), (screen.width() - size[0]) / 2, screen.height() - size[1] - TOAST_MARGIN, size[0], size[1],
                    Layout.OVERLAY + 20));
        }
    }

    /** The four sides of a frame {@code w} by {@code h} around {@code x, y}, each {@code [x, y, w, h]}. */
    static double[][] edges(double x, double y, double w, double h, double thick) {
        double across = (w - thick) / 2, up = (h - thick) / 2, inner = h - 2 * thick;
        return new double[][]{{x, y + up, w, thick}, {x, y - up, w, thick}, {x - across, y, thick, inner}, {x + across, y, thick, inner}};
    }

    /**
     * A gradient over a rect centred on {@code x}, {@code y}, {@code w} by {@code h} units: bands one each five
     * pixels of {@code length}, each mixed over {@code base}; neighbours of the same colour are one band.
     */
    static List<RectLook> bands(ScreenMath.Gradient gradient, int base, double x, double y, double w, double h,
                                int layer, double length) {
        int n = ScreenMath.bands(length);
        List<RectLook> out = new ArrayList<>(n);
        int start = 0;
        for (int i = 1; i <= n; i++) {
            int colour = ScreenMath.over(gradient.at((start + 0.5) / n), base);
            if (i < n && ScreenMath.over(gradient.at((i + 0.5) / n), base) == colour) continue;
            // Bands [start, i) of n, along the gradient's axis (y up in units, so the top band has the larger y).
            // Each band reaches a little into the next: edge to edge, the client leaves a hairline crack between them.
            double from = (double) start / n, to = Math.min(1, (i + 0.2) / n);
            if (gradient.vertical()) {
                out.add(new RectLook(x, y + h / 2 - h * (from + to) / 2, w, h * (to - from), layer, colour));
            } else {
                out.add(new RectLook(x - w / 2 + w * (from + to) / 2, y, w * (to - from), h, layer, colour));
            }
            start = i;
        }
        return out;
    }

    private static String tone(String tone) {
        return switch (tone == null ? "" : tone) {
            case "success" -> "{success}";
            case "error" -> "{error}";
            case "info" -> "{info}";
            case "warning" -> "{warning}";
            default -> "{primary}";
        };
    }

    /** The tree with a dialog over it: the last overlay is the one drawn. */
    private static Node over(Node root, Node dialog) {
        if (root.kind() == Node.Kind.ROW || root.kind() == Node.Kind.COLUMN) return root.add(dialog);
        return Node.column(root).add(dialog);
    }

    /** The tree with the open confirm dialog over it, the last overlay, so it is the one drawn. */
    private Node withConfirm(Node root, Confirm ask) {
        String fill = ask.dangerous() ? "{error}" : "{primary}";
        Node yes = Node.text(net.exylia.lib.text.Text.of("{letters}" + (ask.yes() == null ? phrase("Confirm") : ask.yes())).build())
                .padding(4, 12).background(fill).hover(ask.dangerous() ? "{error_light}" : "{secondary}")
                .active(null, Motion.Transform.scale(0.95)).id("~confirm.yes").assist(!ask.dangerous()).onClick(event -> answer(true));
        Node no = Node.text(net.exylia.lib.text.Text.of("{letters}" + (ask.no() == null ? phrase("Cancel") : ask.no())).build())
                .padding(4, 12).background("{letters_black}20").hover("{primary}50")
                .active(null, Motion.Transform.scale(0.95)).id("~confirm.no").onClick(event -> answer(false));
        Node dialog = Node.column(Node.text(ask.question()).wrap(200).textAlign(Node.Align.CENTER),
                        Node.row(no, yes).gap(6))
                .id("~confirm").padding(12, 16).gap(10).align(Node.Align.CENTER).background("{primary}20")
                .outline(ask.dangerous() ? "{error}80" : "{primary}60", 1).overlay(true).onDismiss(session -> answer(false))
                .enter(Motion.Tween.of(Motion.Transform.scale(0.9), 5, Motion.Ease.BACK))
                .leave(Motion.Tween.of(Motion.Transform.scale(0.94), 3, Motion.Ease.IN));
        return over(root, dialog);
    }

    // ------------------------------------------------------------------
    // Coach marks
    // ------------------------------------------------------------------

    /** The tour walking the viewer through the screen, or {@code null}. */
    private volatile Coach coach;
    private record Coach(List<Mark> marks, int at, Consumer<ScreenSession> done) {
    }

    @Override
    public void coach(@NotNull List<Mark> marks, @Nullable Consumer<ScreenSession> done) {
        if (marks.isEmpty()) {
            coach = null;
            if (done != null) guarded(() -> done.accept(this));
        } else {
            coach = new Coach(List.copyOf(marks), 0, done);
        }
        resync = true;
        redraw();
    }

    @Override
    public boolean coaching() {
        return coach != null;
    }

    /** On the viewer's thread, from a click anywhere while the tour shows. */
    private void nextMark() {
        Coach tour = coach;
        if (tour == null) return;
        if (tour.at() + 1 < tour.marks().size()) {
            coach = new Coach(tour.marks(), tour.at() + 1, tour.done());
        } else {
            coach = null;
            if (tour.done() != null) guarded(() -> tour.done().accept(this));
        }
        resync = true;
        redraw();
    }

    /**
     * Lays the tour's stop over {@code laid}: the screen dimmed around the marked box (found in {@code core}), a ring
     * on it and the words beside it, all one overlay that takes every click. Holds the lock.
     */
    private void addCoach(List<Layout.Placed> laid, List<Layout.Placed> core, Coach tour) {
        Mark mark = tour.marks().get(tour.at());
        double width = screen.width();
        double height = screen.height();
        Layout.Placed target = null;
        if (!mark.node().isBlank()) {
            for (Layout.Placed box : core) {
                if (mark.node().equals(box.node().id())) {
                    target = box;
                    break;
                }
            }
        }
        Node root = Node.box().onClick(event -> nextMark());
        String step = tour.marks().size() > 1 ? (tour.at() + 1) + "/" + tour.marks().size() + " · " : "";
        Node bubble = Node.column(
                        Node.text(net.exylia.lib.text.Text.of(mark.text()).build()).wrap(180),
                        Node.text(net.exylia.lib.text.Text.of("{letters_black}" + step + phrase("Click to continue")).build())
                                .scale(0.75))
                .padding(8, 10).gap(5).background(TIP_BACKGROUND).outline("{primary}80", 1)
                .enter(Motion.Tween.of(Motion.Transform.scale(0.92), 4, Motion.Ease.BACK));
        double[] size = Layout.measure(bubble);
        double bw = Math.min(size[0], width - 8);
        double bh = Math.min(size[1], height - 8);
        double bx;
        double by;
        java.util.Set<Node> panes = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        if (target == null) {
            panes.add(dim(root, 0, 0, width, height));
            bx = (width - bw) / 2;
            by = (height - bh) / 2;
        } else {
            double pad = 3;
            double x0 = Math.max(0, target.x() - pad);
            double y0 = Math.max(0, target.y() - pad);
            double x1 = Math.min(width, target.x() + target.w() + pad);
            double y1 = Math.min(height, target.y() + target.h() + pad);
            // Four panes around the lit box, so it shows through untouched.
            panes.add(dim(root, 0, 0, width, y0));
            panes.add(dim(root, 0, y1, width, height - y1));
            panes.add(dim(root, 0, y0, x0, y1 - y0));
            panes.add(dim(root, x1, y0, width - x1, y1 - y0));
            panes.remove(null);
            root.add(Node.box().outline("{highlight}", 2).absolute(y0, Double.NaN, Double.NaN, x0).size(x1 - x0, y1 - y0));
            double gap = 14;
            String glyph;
            if (y1 + gap + bh <= height) {
                by = y1 + gap;
                bx = (x0 + x1 - bw) / 2;
                glyph = "▲";
            } else if (y0 - gap - bh >= 0) {
                by = y0 - gap - bh;
                bx = (x0 + x1 - bw) / 2;
                glyph = "▼";
            } else {
                by = (y0 + y1 - bh) / 2;
                boolean right = x1 + gap + bw <= width;
                bx = right ? x1 + gap : x0 - gap - bw;
                glyph = right ? "◀" : "▶";
            }
            bx = Math.max(4, Math.min(width - bw - 4, bx));
            by = Math.max(4, Math.min(height - bh - 4, by));
            // An arrow in the gap, pointing at the lit box and nudging toward it.
            boolean across = glyph.equals("◀") || glyph.equals("▶");
            double sign = glyph.equals("▲") || glyph.equals("◀") ? -1 : 1;
            Node arrow = Node.text(net.exylia.lib.text.Text.of("{highlight}" + glyph).build()).scale(1.25)
                    .animation(new Motion.Keyframes(List.of(new Motion.Frame(0, Motion.Transform.NONE),
                            new Motion.Frame(1, across ? Motion.Transform.translate(sign * 2, 0)
                                    : Motion.Transform.translate(0, sign * 2))),
                            8, Motion.Ease.IN_OUT, true, 0, 1, true));
            double[] as = Layout.measure(arrow);
            double ax = across ? (glyph.equals("◀") ? x1 + (gap - as[0]) / 2 : x0 - (gap + as[0]) / 2)
                    : (x0 + x1 - as[0]) / 2;
            double ay = across ? (y0 + y1 - as[1]) / 2
                    : glyph.equals("▲") ? y1 + (gap - as[1]) / 2 : y0 - (gap + as[1]) / 2;
            root.add(arrow.absolute(ay, Double.NaN, Double.NaN, ax).size(as[0], as[1]));
        }
        root.add(bubble.absolute(by, Double.NaN, Double.NaN, bx).size(bw, bh));
        List<Layout.Placed> boxes = Layout.lay(root, width, height);
        int shift = laid.size();
        for (Layout.Placed box : boxes) {
            // The root at the dimmer's depth starts the overlay, the one thing a click can reach. The panes join it
            // there as see-through rects (keyed ~dim so they are re-sent after any new box behind them); the ring,
            // arrow and words sit above, solid.
            boolean pane = panes.contains(box.node());
            laid.add(box.moved((pane ? "~dim" : "~coach") + tour.at() + ":" + box.key(), 0, 0,
                    pane ? Layout.OVERLAY - 1 - box.depth() : Layout.OVERLAY - 1, shift));
        }
    }

    /** The coach's shade: light enough that the menu behind still reads. */
    private static final String COACH_DIM = "#05030970";

    private static Node dim(Node root, double x, double y, double w, double h) {
        if (w <= 0 || h <= 0) return null;
        Node pane = Node.box().background(COACH_DIM).absolute(y, Double.NaN, Double.NaN, x).size(w, h);
        root.add(pane);
        return pane;
    }

    /** On the viewer's thread, from a confirm's buttons or its dismissal. */
    private void answer(boolean yes) {
        Confirm asked = confirm;
        confirm = null;
        if (yes && asked != null) guarded(() -> asked.then().accept(this));
    }

    @Override
    public void confirm(@NotNull String question, boolean dangerous, @Nullable String yesLabel, @Nullable String noLabel,
                        @NotNull Consumer<ScreenSession> yes) {
        confirm = new Confirm(net.exylia.lib.text.Text.of(question).build(), dangerous, yesLabel, noLabel, yes);
        redraw();
    }

    @Override
    public @NotNull java.util.concurrent.CompletionStage<String> ask(@NotNull String prompt, @Nullable String hint,
                                                                      int max, @NotNull String current) {
        java.util.concurrent.CompletableFuture<String> answer = new java.util.concurrent.CompletableFuture<>();
        try {
            aside(() -> {
                var text = net.exylia.lib.input.Inputs.of(plugin).text(player, prompt).maxLength(Math.max(1, max));
                if (hint != null && !hint.isBlank()) text.hint(hint);
                if (!current.isEmpty()) text.defaultValue(current);
                return text.open();
            }).whenComplete((result, failure) -> {
                if (failure != null || result == null) {
                    answer.complete(null);
                    return;
                }
                String[] got = {null};
                result.ifCompleted(value -> got[0] = value);
                // Handed back on the viewer's thread, once the screen is back.
                tasks.runAtEntityLater(player, 1, () -> answer.complete(got[0]));
            });
        } catch (RuntimeException failure) {
            plugin.getLogger().log(Level.WARNING, "A screen input failed for " + player.getName(), failure);
            answer.complete(null);
        }
        return answer;
    }

    /** A timed redraw, after following a size changed from {@code /settings} or another server. */
    private void tick() {
        if (left()) {
            close();
            return;
        }
        rescale();
        renderNow();
    }

    /**
     * Whether the viewer is no longer where the screen stands. The events that say so close it on Paper; Folia fires no
     * world change and not every teleport, so it is looked at there.
     */
    private boolean left() {
        if (board) return player.getWorld() != world;
        if (!net.exylia.lib.platform.Platform.isFolia() || player.isInsideVehicle()) return false;
        Location at = player.getLocation();
        return at.getWorld() != world || Math.hypot(at.getX() - origin.x, at.getZ() - origin.z) > 1;
    }

    /** Renders as often as the fastest {@link Node#refresh} on screen asks, a second otherwise. Holds the lock. */
    private void retime(List<Layout.Placed> core) {
        int period = 20;
        for (Layout.Placed box : core) if (box.node().refresh() > 0) period = Math.min(period, Math.max(2, box.node().refresh()));
        if (period == refreshPeriod || ticker == null) return;
        refreshPeriod = period;
        ticker.cancel();
        ticker = tasks.runAtEntityTimer(player, period, period, this::tick);
    }

    // ------------------------------------------------------------------
    // Drawing
    // ------------------------------------------------------------------

    /**
     * A transform after layout, applied to a look: its own about a box's centre, then each enclosing one, in look
     * units (x right, y up from the screen's centre).
     */
    private record Xf(double ox, double oy, double tx, double ty, double s, double sq, Xf outer) {
        Xf(double ox, double oy, double tx, double ty, double s, Xf outer) {
            this(ox, oy, tx, ty, s, 1, outer);
        }

        double ax(double x) {
            double v = ox + (x - ox) * s * sq + tx;
            return outer == null ? v : outer.ax(v);
        }

        double ay(double y) {
            double v = oy + (y - oy) * s + ty;
            return outer == null ? v : outer.ay(v);
        }

        double as() {
            return outer == null ? s : s * outer.as();
        }

        /** How narrowed across, on top of {@link #as}. */
        double asq() {
            return outer == null ? sq : sq * outer.asq();
        }
    }

    /** What a box draws with: its transform chain, its transition, whether it animates, whether it is decoration. */
    private record Cx(Xf xf, Motion.Transition transition, boolean animated, boolean low) {
    }

    /**
     * One box of a frame, kept to the next: where its arrivals and departures are measured from. {@code delay} is how
     * many ticks its arrival and animation wait for a staggering box above it; {@code staggered} marks the box that
     * takes a turn of its own (its arrival starts with it, never with the boxes above).
     */
    private record Box(String parent, Node node, double cx, double cy, int depth, int delay, boolean staggered) {
        Box(String parent, Node node, double cx, double cy, int depth) {
            this(parent, node, cx, cy, depth, 0, false);
        }
    }

    /** A box that only lays out others: no colour, no outline, no click, no words or item of its own. */
    private static boolean plain(Node node) {
        return (node.kind() == Node.Kind.ROW || node.kind() == Node.Kind.COLUMN) && node.background() == null
                && node.outline() == null && node.onClick() == null && node.stagger() == 0;
    }

    /** What one frame wants on the client. */
    private record Frame(@Nullable RectLook hole, Map<String, Object> wanted, List<String> order, Map<String, String> boxOf,
                         Map<String, Box> boxes, Map<String, Motion.Transition> transitions, Set<String> animated,
                         boolean turns, boolean animates) {
    }

    private double centreX(Layout.Placed box) {
        return (box.x() + box.w() / 2 - screen.width() / 2) * unit;
    }

    private double centreY(Layout.Placed box) {
        return (screen.height() / 2 - box.y() - box.h() / 2) * unit;
    }

    /** Each box's draw context, parents first (their index is below their children's). Holds the lock. */
    private IdentityHashMap<Layout.Placed, Cx> contexts(List<Layout.Placed> list, long phaseAt, Map<String, Box> boxes) {
        IdentityHashMap<Layout.Placed, Cx> out = new IdentityHashMap<>();
        Cx[] at = new Cx[list.size()];
        int[] delay = new int[list.size()];
        int[] turns = new int[list.size()];
        boolean reduced = reduced();
        for (int i = 0; i < list.size(); i++) {
            Layout.Placed b = list.get(i);
            Cx parent = b.parent() >= 0 && b.parent() < i ? at[b.parent()] : null;
            Node n = b.node();
            // A new box below a staggering one, with only plain boxes between (a grid's rows), takes the next turn;
            // everything inside it waits with it. Boxes already on screen take no turn, so a page that keeps most of
            // its rows (tracked ids) brings in the new ones at once rather than after every row above them.
            int up = b.parent() >= 0 && b.parent() < i ? b.parent() : -1;
            delay[i] = up >= 0 ? delay[up] : 0;
            boolean staggered = false;
            if (!plain(n) && !lastBoxes.containsKey(b.key())) {
                int q = up;
                while (q >= 0 && plain(list.get(q).node())) q = list.get(q).parent() >= 0 && list.get(q).parent() < q ? list.get(q).parent() : -1;
                if (q >= 0 && list.get(q).node().stagger() > 0) {
                    delay[i] = delay[q] + Math.min(STAGGER_CAP, turns[q]++ * list.get(q).node().stagger());
                    staggered = true;
                }
            }
            Motion.Transform own = n.transform();
            if (b.key().equals(hovered) && n.hoverTransform() != null) own = own.with(n.hoverTransform());
            if (b.key().equals(activeKey) && n.activeTransform() != null) own = own.with(n.activeTransform());
            boolean animated = parent != null && parent.animated();
            if (n.animation() != null && !reduced) {
                Long start = animStart.get(b.key());
                own = own.with(n.animation().at(start == null ? 0 : Math.max(0, phaseAt - start)));
                animated = true;
            }
            Played play = reduced ? null : played.get(b.key());
            if (play != null) {
                own = own.with(play.keyframes().at(Math.max(0, phaseAt - play.start())));
                animated = true;
            }
            Xf xf = parent == null ? null : parent.xf();
            if (!own.none()) xf = new Xf(centreX(b), centreY(b), own.x() * unit, -own.y() * unit, own.scale(), own.squeeze(), xf);
            Motion.Transition transition = n.transition() != null ? n.transition() : parent == null ? null : parent.transition();
            at[i] = new Cx(xf, transition, animated, n.decoration() || parent != null && parent.low());
            out.put(b, at[i]);
            String parentKey = b.parent() >= 0 && b.parent() < i ? list.get(b.parent()).key() : null;
            // Two boxes may share a key (the same id written twice); the first placed keeps it, so a walk up the
            // parents always reaches an earlier box and ends.
            boxes.putIfAbsent(b.key(), new Box(parentKey, n, centreX(b), centreY(b), b.depth(), delay[i], staggered));
        }
        return out;
    }

    /** Whether this viewer gets reduced motion. */
    private boolean reduced() {
        return ScreenPreferences.reducedMotion(player.getUniqueId());
    }

    /**
     * The looks of every box at a level of detail: 1 leaves out decoration, 2 stops bodies turning, 3 draws item
     * sprites as the 3D item (one display rather than four). Holds the lock.
     */
    private Frame compute(int lod, boolean animating) {
        glyphs = 0;
        Map<String, Object> wanted = new LinkedHashMap<>();
        Map<String, String> boxOf = new HashMap<>();
        Map<String, Box> boxes = new HashMap<>();
        Map<String, Motion.Transition> transitions = new HashMap<>();
        Set<String> animatedLooks = new HashSet<>();
        // The client sorts see-through displays by entity position, and every display here stands at the eyes,
        // so overlapping see-through rects blend in no fixed order. Each colour is mixed over the solid colour
        // of what holds it instead, and only opaque rects are sent. Boxes come parents first, depth by depth.
        int[] beneath = new int[64];
        int backdrop = backdropBase();
        long phaseAt = animating ? animClock + animStep : animClock;
        IdentityHashMap<Layout.Placed, Cx> cx = contexts(placed, phaseAt, boxes);
        List<Layout.Placed> tip = tooltip();
        cx.putAll(contexts(tip, phaseAt, boxes));
        // A dialog is drawn first, so a screen over the display budget loses its page, never the dialog that
        // takes every click.
        List<Layout.Placed> drawing = placed;
        boolean turns = false;
        boolean animates = false;
        int shimmers = 0;
        RectLook hole = null;
        // Under the coach's light shade the menu's items stay in view, as its words do.
        boolean coached = overlayFrom >= 0 && placed.get(overlayFrom).key().startsWith("~coach");
        if (overlayFrom > 0) {
            drawing = new ArrayList<>(placed.subList(overlayFrom, placed.size()));
            drawing.addAll(placed.subList(0, overlayFrom));
        }
        if (!tip.isEmpty()) {
            drawing = new ArrayList<>(drawing);
            drawing.addAll(tip);
        }
        Layout.Placed up = raisedBox();
        boolean past = false;
        for (Layout.Placed box : drawing) {
            Node node = box.node();
            boolean lifts = up != null && box.key().equals(up.key());
            past |= lifts;
            Cx here = cx.get(box);
            if (lod >= 1 && here != null && here.low()) continue;
            animates |= node.animation() != null || played.containsKey(box.key());
            boolean over = box.key().equals(hovered);
            boolean pressed = box.key().equals(activeKey);
            // A clickable box under the pointer rises a little, as a button does, unless its style moves it itself.
            boolean rises = over && node.onClick() != null && node.hoverTransform() == null && node.activeTransform() == null;
            Xf xf = here == null ? null : here.xf();
            List<String> mine = new ArrayList<>();
            if (box.depth() == Layout.OVERLAY - 1 && !box.key().equals("~dim")) {
                // The coach's root and panes: no fill but the panes' own see-through shade, the menu shows through.
                beneath[box.depth()] = ScreenMath.over(ScreenMath.argb(COACH_DIM, 0), backdrop);
                int shade = ScreenMath.argb(node.background(), 0);
                if (shade != 0 && box.w() > 0 && box.h() > 0) {
                    String key = box.key() + "#bg";
                    wanted.put(key, new RectLook(centreX(box), centreY(box), box.w() * unit, box.h() * unit,
                            2 + box.depth() * 3, shade));
                    mine.add(key);
                }
            } else if (box.depth() == Layout.OVERLAY - 1) {
                // The dimmer: the one see-through rect, over opaque ones only, so it blends in a fixed order.
                int dim = ScreenMath.argb(Layout.DIMMER, 0);
                beneath[box.depth()] = ScreenMath.over(dim, backdrop);
                String key = box.key() + "#bg";
                wanted.put(key, board ? new RectLook(0, 0, panelWide(), panelTall(), 2 + box.depth() * 3, dim)
                        : new RectLook(0, 0, BACKDROP_WIDE, BACKDROP_TALL, 2 + box.depth() * 3, dim));
                mine.add(key);
            } else {
                String colour = pressed && node.activeBackground() != null ? node.activeBackground()
                        : over && node.hover() != null ? node.hover() : node.background();
                int depth = Math.min(Math.max(0, box.depth()), beneath.length - 1);
                int base = depth == 0 ? backdrop : beneath[depth - 1];
                // A gradient is drawn as bands; what it holds is mixed over its middle colour.
                ScreenMath.Gradient gradient = ScreenMath.gradient(colour);
                int argb = gradient != null ? gradient.at(0.5) : ScreenMath.argb(colour, 0);
                argb = argb == 0 ? 0 : ScreenMath.over(argb, base);
                beneath[depth] = argb == 0 ? base : argb;
                double cxu = centreX(box);
                double cyu = centreY(box);
                // Outline, fill, text: three layers a box, deeper boxes nearer the eye.
                int layer = 2 + box.depth() * 3;
                int line = ScreenMath.argb(over && node.hoverOutline() != null ? node.hoverOutline() : node.outline(), 0);
                double lineWidth = node.outlineWidth();
                if (lifts && node.hoverOutline() == null) {
                    // Raised, its rim is lit as well: what the crosshair is on is told from anywhere on the board.
                    line = ScreenMath.argb("{highlight}", 0);
                    lineWidth = Math.max(1, lineWidth);
                }
                line = line == 0 ? 0 : ScreenMath.over(line, base);
                if (line != 0 && lineWidth > 0) {
                    double grow = lineWidth * 2 + (rises ? 2 : 0);
                    String key = box.key() + "#ol";
                    double wide = (box.w() + grow) * unit, tall = (box.h() + grow) * unit;
                    // Four edges for a raised button too: a rect at its height would cover the fill until that has risen.
                    if (lifts || argb == 0 && node.preview() == null && node.backgroundImage() == null) {
                        // The outline is a rect behind the fill: with no fill to cover its middle, four edges instead.
                        double[][] edges = edges(cxu, cyu, wide, tall, lineWidth * unit);
                        for (int i = 0; i < edges.length; i++) {
                            double[] e = edges[i];
                            wanted.put(key + i, xf(new RectLook(e[0], e[1], e[2], e[3], layer - 1, line), xf));
                            mine.add(key + i);
                        }
                    } else {
                        wanted.put(key, xf(new RectLook(cxu, cyu, wide, tall, layer - 1, line), xf));
                        mine.add(key);
                    }
                }
                if (node.preview() != null) {
                    // A window: no fill of its own, its colour is the stage's back wall.
                    hole = (RectLook) xf(new RectLook(cxu, cyu, box.w() * unit, box.h() * unit, layer, argb), xf);
                } else if (argb != 0 && box.w() > 0 && box.h() > 0) {
                    String key = box.key() + "#bg";
                    double rise = rises ? 2 * unit : 0;
                    if (gradient != null) {
                        for (RectLook band : bands(gradient, base, cxu, cyu, box.w() * unit + rise, box.h() * unit + rise,
                                layer, gradient.vertical() ? box.h() : box.w())) {
                            String bandKey = mine.contains(key) ? key + mine.size() : key;
                            wanted.put(bandKey, xf(band, xf));
                            mine.add(bandKey);
                        }
                    } else {
                        wanted.put(key, xf(new RectLook(cxu, cyu, box.w() * unit + rise, box.h() * unit + rise, layer, argb), xf));
                        mine.add(key);
                    }
                }
                // A background picture sits over the fill; the box's own content then goes a layer nearer.
                Node backImage = node.backgroundImage();
                int top = backImage == null ? layer + 1 : layer + 2;
                if (backImage != null && box.w() > 0 && box.h() > 0) {
                    int pw = backImage.pixelWidth(), ph = backImage.pixelHeight();
                    double cell = Math.max(box.w() / pw, box.h() / ph);
                    int cols = Math.max(1, Math.min(pw, (int) Math.floor(box.w() / cell + 1e-6)));
                    int rows = Math.max(1, Math.min(ph, (int) Math.floor(box.h() / cell + 1e-6)));
                    int x0 = (pw - cols) / 2, y0 = (ph - rows) / 2;
                    int[] all = backImage.pixels(), cut = new int[cols * rows];
                    for (int y = 0; y < rows; y++) System.arraycopy(all, (y0 + y) * pw + x0, cut, y * cols, cols);
                    mine.addAll(pictureLooks(box.key() + "#bi", cxu, cyu, cell, layer + 1,
                            Pictures.glyphs(cut, cols, rows, beneath[depth]), rows, wanted, xf));
                }
                // An item is a solid model the dimmer cannot shade, so under an open overlay it is left out.
                if (node.item() != null && (overlayFrom < 0 || coached || box.depth() >= Layout.OVERLAY - 1)) {
                    double side = Math.min(box.w() - node.padLeft() - node.padRight(), box.h() - node.padTop() - node.padBottom());
                    double ix = (box.x() + node.padLeft() + (box.w() - node.padLeft() - node.padRight()) / 2
                            - screen.width() / 2) * unit;
                    double iy = (screen.height() / 2 - box.y() - node.padTop()
                            - (box.h() - node.padTop() - node.padBottom()) / 2) * unit;
                    String key = box.key() + "#it";
                    // A hovered item grows a little, as a slot under the cursor would.
                    boolean lifted = over || hoveredBox != null && !hoveredBox.key().equals("~dim")
                            && hoveredBox.depth() < box.depth()
                            && hoveredBox.holds(box.x() + box.w() / 2, box.y() + box.h() / 2);
                    double grow = lifted && node.hoverTransform() == null ? 1.15 : 1;
                    // Read from disk off this thread the first time; drawn on the redraw its arrival asks for.
                    Pictures.Picture sprite = node.solid() ? null : VanillaSprites.of(node.item(), tasks, this::redraw);
                    net.kyori.adventure.text.Component glyph = sprite != null && sprite != VanillaSprites.LOADING
                            ? spriteGlyph(node.item(), node.tint()) : null;
                    if (node.solid()) {
                        // <item3d>: the model itself, turning a step every second like a body.
                        boolean flat = VanillaSprites.flat(node.item().getType());
                        double angle = turnAngle(node.spin(), flat, System.currentTimeMillis());
                        turns |= node.spin() != 0;
                        double size = side * unit * grow;
                        wanted.put(key, xf(new ItemLook(ix, iy, size, turnLayer(top, size * (flat ? 0.5 : 0.71)),
                                node.item(), true, angle, !flat), xf));
                        mine.add(key);
                    } else if (sprite == VanillaSprites.LOADING) {
                        // Nothing yet, rather than the 3D item for a moment.
                    } else if (glyph != null) {
                        // A 1.21.11+ client draws the sprite itself: one display.
                        wanted.put(key, xf(new TextLook(ix, iy, side * grow / 8, top, glyph, 1, 0), xf));
                        mine.add(key);
                    } else if (sprite == null || (lod >= 3 || VanillaSprites.tinted(node.item())) && node.tint() == null) {
                        // A tinted item (dyed leather, a potion) is shown as the item itself: its dye and trim in one display.
                        wanted.put(key, xf(new ItemLook(ix, iy, side * unit * grow, top, node.item()), xf));
                        mine.add(key);
                    } else {
                        double cell = side * grow / Math.max(sprite.width(), sprite.height());
                        // A tint is kept at every detail level: the dark shape is the point, not a decoration.
                        int[] pixels = node.tint() == null ? sprite.argb() : Pictures.tinted(sprite.argb(), node.tint());
                        mine.addAll(pictureLooks(key, ix, iy, cell, top, Pictures.glyphs(pixels, sprite.width(),
                                sprite.height(), beneath[depth]), sprite.height(), wanted, xf));
                    }
                }
                if (node.item() != null && node.count() > 1 && !node.solid() && (overlayFrom < 0 || coached || box.depth() >= Layout.OVERLAY - 1)) {
                    // The stack number (1.678.0): white, shadowed, at the item's bottom right like a slot's.
                    double side = Math.min(box.w() - node.padLeft() - node.padRight(), box.h() - node.padTop() - node.padBottom());
                    Component number = Component.text(Integer.toString(node.count()), net.kyori.adventure.text.format.NamedTextColor.WHITE);
                    double scale = Math.max(0.5, Math.min(1, side / 16));
                    double wide = net.exylia.lib.text.Centering.pixelWidth(number) * scale;
                    double numX = (box.x() + node.padLeft() + (box.w() - node.padLeft() - node.padRight()) / 2 + side / 2 - wide / 2
                            - screen.width() / 2) * unit;
                    double numY = (screen.height() / 2 - box.y() - node.padTop()
                            - (box.h() - node.padTop() - node.padBottom()) / 2 - side / 2 + 5 * scale) * unit;
                    String countKey = box.key() + "#ct";
                    wanted.put(countKey, xf(new TextLook(numX, numY, scale, top + 1, number, 1, 1), xf));
                    mine.add(countKey);
                }
                // A body turns every second, and one whose skin is on its way must be looked for again: never skipped.
                boolean turnable = node.turntable() != null && lod < 2;
                turns |= turnable;
                List<Pictures.Face> model = turnable ? Pictures.model(node.turntable(), node.wearing()) : null;
                if (model != null) {
                    double innerW = box.w() - node.padLeft() - node.padRight();
                    double innerH = box.h() - node.padTop() - node.padBottom();
                    double cell = Math.min(innerW / 16, innerH / 32);
                    double mx = (box.x() + node.padLeft() + innerW / 2 - screen.width() / 2) * unit;
                    double my = (screen.height() / 2 - box.y() - node.padTop() - innerH / 2) * unit;
                    double turn = (System.currentTimeMillis() / 1000.0 * TURN_SPEED) % 360;
                    int bodyLayer = turnLayer(top, BODY_RADIUS * cell * unit);
                    int gapX = ScreenPackets.IMAGE_ADVANCE - ScreenPackets.IMAGE_GLYPH;
                    int gapY = ScreenPackets.IMAGE_LINE - ScreenPackets.IMAGE_GLYPH;
                    for (int f = 0; f < model.size(); f++) {
                        Pictures.Face face = model.get(f);
                        Component text = Pictures.glyphs(face.picture().argb(), face.picture().width(),
                                face.picture().height(), 0);
                        for (int copy = 0; copy < 4; copy++) {
                            String key = box.key() + "#tt" + f + "." + copy;
                            wanted.put(key, xf(new TurnLook(mx, my, cell * unit, bodyLayer, text, face.picture().height(),
                                    face.x(), face.y(), face.z(), face.yaw(), turn, (copy & 1) * gapX, (copy >> 1) * gapY,
                                    face.scale()), xf));
                            mine.add(key);
                        }
                    }
                } else if (node.pixels() != null) {
                    double innerW = box.w() - node.padLeft() - node.padRight();
                    double innerH = box.h() - node.padTop() - node.padBottom();
                    double cell = Math.min(innerW / node.pixelWidth(), innerH / node.pixelHeight());
                    if (cell > 0) {
                        double ix = (box.x() + node.padLeft() + innerW / 2 - screen.width() / 2) * unit;
                        double iy = (screen.height() / 2 - box.y() - node.padTop() - innerH / 2) * unit;
                        net.exylia.lib.pack.PackGlyph packed = PackPictures.glyph(player, node.pixels(),
                                node.pixelWidth(), node.pixelHeight());
                        if (packed != null) {
                            // One character of the resource pack draws the whole picture (1.764.0).
                            glyphs++;
                            wanted.put(box.key() + "#im0", xf(new ImageLook(ix, iy, cell * unit, top, packed.component(),
                                    1, 0, 0, 1, node.pixelHeight()), xf));
                            mine.add(box.key() + "#im0");
                        } else {
                            mine.addAll(pictureLooks(box.key() + "#im", ix, iy, cell, top,
                                    Pictures.glyphs(node.pixels(), node.pixelWidth(), node.pixelHeight(), beneath[depth]),
                                    node.pixelHeight(), wanted, xf));
                        }
                    }
                }
                if (node.text() != null) {
                    Layout.Wrapped wrapped = box.wrapped();
                    Component words = wrapped != null ? wrapped.text() : node.text();
                    int lines = wrapped != null ? wrapped.lines() : 1;
                    // Text sits in its padding box: centred on what is left inside it.
                    double inner = box.w() - node.padLeft() - node.padRight();
                    double wide = wrapped != null ? wrapped.width() * node.scale() : Layout.textWidth(node);
                    // Words wider than their box (a long name in an equal-width chip) are drawn smaller to fit,
                    // never past its edges.
                    double fit = wide > inner && inner > 0 ? inner / wide : 1;
                    double spare = Math.max(0, inner - wide * fit);
                    double shift = switch (node.textAlign()) {
                        case START, STRETCH -> -spare / 2;
                        case END -> spare / 2;
                        case CENTER -> 0;
                    };
                    double tx = (box.x() + node.padLeft() + inner / 2 + shift - screen.width() / 2) * unit;
                    double ty = (screen.height() / 2 - box.y() - node.padTop()
                            - (box.h() - node.padTop() - node.padBottom()) / 2) * unit;
                    int flags = (node.shadow() ? 1 : 0) | (lines > 1 ? switch (node.textAlign()) {
                        case CENTER -> 0;
                        case END -> 0x10;
                        default -> 0x08;
                    } : 0);
                    String key = box.key() + "#t";
                    boolean typing = false;
                    if (node.reveal() > 0 && !reduced()) {
                        // Typing out: the words so far, kept where the whole words start (or end, for right-aligned).
                        Typed was = typed.get(key);
                        if (was == null || !was.text().equals(words)) {
                            Box self = boxes.get(box.key());
                            long wait = self == null ? 0 : self.delay();
                            Motion.Tween in = lastBoxes.containsKey(box.key()) ? null : arrival(box.key(), boxes);
                            was = new Typed(words, phaseAt + wait + (in == null ? 0 : in.ticks()));
                            typed.put(key, was);
                        }
                        int shown = (int) Math.max(0, (phaseAt - was.start()) / node.reveal());
                        if (shown < Reveal.length(words)) {
                            Component part = Reveal.take(words, shown);
                            double partWide = net.exylia.lib.text.Centering.pixelWidth(part) * node.scale();
                            double moved = (partWide - wide) * fit / 2;
                            if (node.textAlign() == Node.Align.START || node.textAlign() == Node.Align.STRETCH) tx += moved * unit;
                            else if (node.textAlign() == Node.Align.END) tx -= moved * unit;
                            words = part;
                            typing = true;
                            animates = true;
                        }
                    }
                    Motion.TextGradient paint = node.textGradient();
                    if (paint != null) {
                        // A shimmer moves only while there is room for it: not under reduced motion or a lowered
                        // detail, and on at most SHIMMERS texts a screen; the others hold their gradient still.
                        boolean slides = paint.moving() && lod == 0 && !reduced() && shimmers < SHIMMERS;
                        words = TextPaint.paint(words, paint, slides ? paint.phase(phaseAt) : 0);
                        if (slides) {
                            shimmers++;
                            typing = true;
                            animates = true;
                        }
                    }
                    wanted.put(key, xf(new TextLook(tx, ty, node.scale() * fit, top, words, lines, flags), xf));
                    if (typing) animatedLooks.add(key);
                    mine.add(key);
                }
            }
            // What is drawn over a raised button (its own words and icon, a badge on its corner) comes up with it.
            if (past && !mine.isEmpty() && (lifts || box.depth() >= up.depth() && box.depth() < TIP_DEPTH
                    && up.holds(box.x() + box.w() / 2, box.y() + box.h() / 2))) {
                int by = up.key().equals(activeKey) ? PRESSED : LIFT;
                for (String key : mine) wanted.computeIfPresent(key, (k, look) -> raised(look, by));
                if (lifts && lod < 3 && ScreenMath.gradient(node.hover() != null ? node.hover() : node.background()) == null
                        && wanted.get(box.key() + "#bg") instanceof RectLook face) {
                    slices(wanted, mine, box.key(), face, face.layer() - by);
                }
            }
            for (String key : mine) {
                boxOf.put(key, box.key());
                if (here != null && here.transition() != null) transitions.put(key, here.transition());
                if (here != null && here.animated()) animatedLooks.add(key);
            }
        }
        if (hole != null) wanted = cut(wanted, hole, boxOf, transitions, animatedLooks);
        return new Frame(hole, wanted, new ArrayList<>(wanted.keySet()), boxOf, boxes, transitions, animatedLooks, turns, animates);
    }

    /**
     * Every rect behind the window, in pieces around it, and the backdrop's. A dialog or a tooltip over the window
     * stands nearer the eye than it, and stays whole.
     */
    private Map<String, Object> cut(Map<String, Object> wanted, RectLook hole, Map<String, String> boxOf,
                                    Map<String, Motion.Transition> transitions, Set<String> animated) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : wanted.entrySet()) {
            String key = entry.getKey();
            if (!(entry.getValue() instanceof RectLook rect) || rect.layer() >= hole.layer() || !overlaps(rect, hole)) {
                out.put(key, entry.getValue());
                continue;
            }
            List<RectLook> pieces = around(rect, hole);
            for (int i = 0; i < pieces.size(); i++) {
                String piece = key + "^" + i;
                out.put(piece, pieces.get(i));
                if (boxOf.containsKey(key)) boxOf.put(piece, boxOf.get(key));
                if (transitions.containsKey(key)) transitions.put(piece, transitions.get(key));
                if (animated.contains(key)) animated.add(piece);
            }
        }
        List<RectLook> back = backdropLooks();
        for (int b = 0; b < back.size(); b++) {
            if (!overlaps(back.get(b), hole)) continue;
            List<RectLook> pieces = around(back.get(b), hole);
            for (int i = 0; i < pieces.size(); i++) out.put("~back" + b + "^" + i, pieces.get(i));
        }
        return out;
    }

    private static boolean overlaps(RectLook a, RectLook b) {
        return Math.abs(a.x() - b.x()) * 2 < a.w() + b.w() && Math.abs(a.y() - b.y()) * 2 < a.h() + b.h();
    }

    /** What is left of {@code rect} with {@code hole} taken out. */
    private static List<RectLook> around(RectLook rect, RectLook hole) {
        List<RectLook> out = new ArrayList<>(4);
        for (double[] piece : ScreenMath.around(rect.x(), rect.y(), rect.w(), rect.h(), hole.x(), hole.y(), hole.w(), hole.h())) {
            out.add(new RectLook(piece[0], piece[1], piece[2], piece[3], rect.layer(), rect.argb()));
        }
        return out;
    }

    /** The backdrop's displays: a band a window cuts is drawn by its pieces instead, so it shrinks away. Holds the lock. */
    private void sendBackdrop(List<PacketWrapper<?>> out) {
        List<RectLook> back = backdropLooks();
        int[] backIds = backdropIds;
        for (int i = 0; i < Math.min(backIds.length, back.size()); i++) {
            RectLook band = back.get(i);
            if (lastHole != null && overlaps(band, lastHole)) band = new RectLook(band.x(), band.y(), 1e-3, 1e-3, band.layer(), band.argb());
            out.add(rect(backIds[i], band, 0));
        }
    }

    /** Opens, moves or closes the stage the laid-out window looks at, and hands it what to play. Holds the lock. */
    private void stage(List<Layout.Placed> core) {
        Layout.Placed window = null;
        for (Layout.Placed box : core) {
            if (box.node().preview() != null) {
                window = box;
                break;
            }
        }
        if (window == null) {
            if (stage != null) {
                stage.close();
                stage = null;
            }
            return;
        }
        double x = centreX(window), y = centreY(window), w = window.w() * unit, h = window.h() * unit;
        if (stage != null && !stage.framedBy(x, y, w, h)) {
            stage.close();
            stage = null;
        }
        if (stage == null) {
            int wall = ScreenMath.argb(window.node().background(), 0);
            wall = wall == 0 ? backdropBase() : ScreenMath.over(wall, backdropBase());
            homePitch = PreviewStage.PITCH;
            boolean held = cameraId != 0;
            tipped = !held;
            stage = new PreviewStage(plugin, player, tasks, wire, ids.getAsInt(), origin, held ? cameraYaw : homeYaw, homePitch, DISTANCE, x, y, w, h,
                    wall, window.node().vanish(), () -> WINDOW_BUDGET - drawnCount, this::settle);
        }
        stage.want(window.node().preview());
    }

    /** Takes the stage down, on the viewer's thread when it can be reached. Safe from any thread. */
    private void closeStage() {
        PreviewStage going;
        synchronized (this) {
            going = stage;
            stage = null;
            windowed = false;
        }
        if (going == null) return;
        if (!player.isOnline() || !plugin.isEnabled() || org.bukkit.Bukkit.isOwnedByCurrentRegion(player)) going.close();
        else tasks.runAtEntity(player, going::close);
    }

    /**
     * Off the vehicle, the rotation the mouse left back to where the eyes looked when the screen opened, and the view back
     * in the client's own eyes, unless a cinematic has taken it since. A client must be told before the entity it looks
     * out of goes: it would go on drawing from where that stood. {@code ids} takes both entities to destroy.
     */
    private void giveBackView(List<Integer> ids) {
        int camera = cameraId;
        if (camera == 0) return;
        cameraId = 0;
        ids.add(camera);
        if (noticeId != 0) ids.add(noticeId);
        noticeId = 0;
        ids.add(vehicleId);
        if (stopPolling()) {
            // The server never heard the polled turns, so it still has the look of the open: the client is put back
            // on it exactly, where every listener sees it, and from then on its own rotation reaches the server again.
            wire.send(List.of(ScreenPackets.riders(vehicleId)));
            ScreenPackets.drain(player.getUniqueId(), homeYaw, openPitch);
            ScreenPackets.sendSeen(player, ScreenPackets.rotate(homeYaw, openPitch));
        } else {
            wire.send(List.of(ScreenPackets.riders(vehicleId),
                    ScreenPackets.recentre(ThreadLocalRandom.current().nextInt(1, Integer.MAX_VALUE),
                            (float) ScreenMath.turn(homeYaw, lastYaw), lastPitch - openPitch)));
        }
        if (!net.exylia.lib.packet.internal.PacketRuntime.cameraHeld(player.getUniqueId())) {
            ScreenPackets.look(player, player.getEntityId());
        }
    }

    /** The eyes back where they looked when the screen opened, if a window tipped them. */
    private void giveBackPitch() {
        if (!tipped) return;
        tipped = false;
        wire.send(List.of(ScreenPackets.recentre(ThreadLocalRandom.current().nextInt(1, Integer.MAX_VALUE),
                (float) ScreenMath.turn(homeYaw, lastYaw), lastPitch - openPitch)));
    }

    /** Whether a window is on screen. Safe from any thread. */
    boolean windowed() {
        return windowed;
    }

    /** Brings a camera the mouse has left at rest back to where the stage was placed from. */
    private void settle() {
        synchronized (input) {
            if (cameraId != 0 || away || recentreId != 0 || !windowed || System.currentTimeMillis() - lastTurn < SETTLE_MILLIS) return;
            float off = (float) ScreenMath.turn(homeYaw, lastYaw);
            float down = lastPitch - homePitch;
            if (Math.abs(off) < 0.02f && Math.abs(down) < 0.02f) return;
            recentreId = ThreadLocalRandom.current().nextInt(1, Integer.MAX_VALUE);
            recentreBy = down;
            recentreYaw = off;
            wire.send(List.of(ScreenPackets.recentre(recentreId, recentreYaw, recentreBy)));
        }
    }

    /** The item as one sprite glyph, for a client and server that draw sprites; {@code null} otherwise. */
    private Component spriteGlyph(org.bukkit.inventory.ItemStack item, @Nullable String tint) {
        if (!spriteGlyphs || item.getType().isBlock()) return null;
        String sprite = "{icon:items:item/" + item.getType().getKey().getKey();
        // tint="#rrggbb" (1.677.0): the glyph drawn in that colour multiplies the sprite.
        if (tint != null) return net.exylia.lib.text.Text.of("<color:" + tint + ">" + sprite + "|◆|tint}").build();
        // A dyed item is shown as itself: the atlas glyph would be the grey, undyed texture.
        if (VanillaSprites.tinted(item)) return null;
        return net.exylia.lib.text.Text.of("<white>" + sprite + "|◆}").build();
    }

    /** Sends what the layout wants and the client does not have. Holds the lock. */
    private void sync(boolean animating) {
        // A player who asked for lighter screens starts at the lowest detail: fewer displays, fewer picture glyphs.
        int lod = ScreenPreferences.light(player.getUniqueId()) ? 3 : 0;
        Frame detailed = compute(lod, animating);
        boolean lightened = false;
        while (detailed.wanted().size() > BUDGET && lod < 3) {
            detailed = compute(++lod, animating);
            lightened = true;
        }
        Frame frame = detailed;
        ScreenCosts.record(plugin, screen.name(), new ScreenCost(Math.min(frame.wanted().size(), BUDGET), glyphs, lightened));
        Map<String, Object> wanted = frame.wanted();
        List<String> order = frame.order();
        drawnCount = Math.min(wanted.size(), BUDGET);
        if (wanted.size() > BUDGET) {
            // Past every level of detail: the tail is left out (the dialog is drawn first, so it stays).
            if (!overBudget) {
                overBudget = true;
                plugin.getLogger().warning("A screen drew more than " + BUDGET + " displays at its lowest detail; the rest are left out.");
            }
            for (String key : new ArrayList<>(order.subList(BUDGET, order.size()))) wanted.remove(key);
            order = new ArrayList<>(order.subList(0, BUDGET));
        }
        if (!Objects.equals(frame.hole(), lastHole)) {
            lastHole = frame.hole();
            windowed = lastHole != null;
            List<PacketWrapper<?>> back = new ArrayList<>();
            sendBackdrop(back);
            // The scene picture stands in front of the stage as well: it is drawn again with the window left clear.
            Node scene = screen.scene();
            if (scene != null) {
                synchronized (input) {
                    sceneSetup(scene);
                    if (!away) scene(back, 0);
                }
            }
            wire.send(back);
        }
        boolean reduced = reduced();
        boolean resend = rescaled;
        rescaled = false;
        // Animations start where a box first shows, after it has arrived.
        for (Map.Entry<String, Box> box : frame.boxes().entrySet()) {
            if (box.getValue().node().animation() != null && !animStart.containsKey(box.getKey())) {
                Motion.Tween in = lastBoxes.containsKey(box.getKey()) ? null : arrival(box.getKey(), frame.boxes());
                animStart.put(box.getKey(), animClock + (in == null ? 0 : in.ticks()) + box.getValue().delay());
            }
        }
        animStart.keySet().retainAll(frame.boxes().keySet());
        // A played animation that reached its end in this frame has sent its last place: it is done.
        long sentAt = animating ? animClock + animStep : animClock;
        played.entrySet().removeIf(p -> !frame.boxes().containsKey(p.getKey())
                || p.getValue().keyframes().finished(sentAt - p.getValue().start()));
        typed.keySet().retainAll(wanted.keySet());
        List<PacketWrapper<?>> out = new ArrayList<>();
        Map<Integer, List<Seg>> later = new HashMap<>();
        Set<String> gone = new HashSet<>(drawn.keySet());
        gone.removeAll(wanted.keySet());
        if (!gone.isEmpty()) {
            List<Integer> now = new ArrayList<>();
            int dimHold = 0;
            for (String key : gone) {
                Drawn d = drawn.get(key);
                Motion.Tween away = reduced ? null : departure(d.box(), frame.boxes());
                if (away != null && away.ticks() > 0 && d.box() != null) {
                    Box root = departureRoot(d.box(), frame.boxes());
                    if (root.depth() == Layout.OVERLAY) dimHold = Math.max(dimHold, away.ticks());
                }
            }
            for (String key : gone) {
                Drawn d = drawn.remove(key);
                bump(d.id());
                Motion.Tween away = reduced || d.box() == null ? null : departure(d.box(), frame.boxes());
                if (away != null && away.ticks() > 0 && !(d.look() instanceof TurnLook)) {
                    Box root = departureRoot(d.box(), frame.boxes());
                    Xf to = new Xf(root.cx(), root.cy(), away.transform().x() * unit, -away.transform().y() * unit,
                            away.transform().scale(), away.transform().squeeze(), null);
                    glide(d.id(), d.look(), xf(d.look(), to), new Motion.Transition(away.ticks(), away.ease(), false),
                            0, out, later);
                    leave(d.id(), away.ticks() + 1);
                } else if (dimHold > 0 && key.startsWith("~dim")) {
                    // The dimmer stays while the dialog over it leaves.
                    leave(d.id(), dimHold + 1);
                } else {
                    now.add(d.id());
                }
            }
            if (!now.isEmpty()) out.add(ScreenPackets.destroy(now.stream().mapToInt(Integer::intValue).toArray()));
        }
        if (overlayFrom > 0) {
            // The client draws displays in the order they arrive, and the see-through dimmer hides whatever
            // arrives after it behind it: new boxes go back to front, and the dimmer comes again after any new
            // box behind it.
            order = new ArrayList<>(order);
            order.sort(java.util.Comparator.comparingInt(key -> layerOf(wanted.get(key))));
            List<String> dims = new ArrayList<>();
            for (String key : order) if (key.startsWith("~dim") && drawn.containsKey(key)) dims.add(key);
            if (!dims.isEmpty()) {
                int dimLayer = layerOf(wanted.get(dims.get(0)));
                for (String key : order) {
                    if (!drawn.containsKey(key) && layerOf(wanted.get(key)) < dimLayer) {
                        for (String dim : dims) {
                            Drawn d = drawn.remove(dim);
                            bump(d.id());
                            out.add(ScreenPackets.destroy(new int[]{d.id()}));
                        }
                        break;
                    }
                }
            }
        }
        boolean eased = !reduced && motionAllowed();
        Map<String, Arrival> arrivals = new HashMap<>();
        // The fills that move this frame, and for how many ticks: no copy lights them until they stand still.
        Map<String, HoverHighlight.Lit> lits = instant ? view.lits() : Map.of();
        Map<String, Integer> moving = new HashMap<>();
        for (String key : order) {
            Object look = wanted.get(key);
            Drawn current = drawn.get(key);
            if (current != null && !resend && current.look().equals(look)) continue;
            HoverHighlight.Lit lit = lits.isEmpty() || !key.endsWith("#bg") ? null
                    : lits.get(key.substring(0, key.length() - 3));
            if (lit != null && (current == null || !hoverOnly(lit, current.look(), look))) {
                Arrival in = current != null || reduced ? null : arrivalOf(lit.box().key(), frame.boxes());
                Motion.Transition transition = frame.transitions().get(key);
                int ticks = in != null ? in.delay() + (in.tween() == null ? 0 : in.tween().ticks())
                        : animating && frame.animated().contains(key) ? animStep
                        : transition == null ? BOX_GLIDE : transition.ticks();
                moving.put(lit.box().key(), Math.max(BOX_GLIDE, ticks));
            }
            int id = current != null ? current.id() : ids.getAsInt();
            if (current != null && current.look().getClass() != look.getClass()) {
                out.add(ScreenPackets.destroy(new int[]{id}));
                bump(id);
                current = null;
                id = ids.getAsInt();
            }
            String box = frame.boxOf().get(key);
            if (current == null) {
                out.add(look instanceof ItemLook ? ScreenPackets.spawnItem(id, origin) : ScreenPackets.spawnDisplay(id, origin));
                // A burst's shard: its spawn, first look and removal are motion too (its flight counts as a glide).
                if (key.contains(ScreenScene.SHARD)) motionPackets += 3;
                Arrival in = key.startsWith("~dim") || reduced || box == null ? null
                        : arrivals.computeIfAbsent(box, b -> arrivalOf(b, frame.boxes()));
                if (board && key.contains(SLICE)) {
                    // Under the panel until the fill is all the way out, then behind it: never seen ahead of it.
                    out.add(look(id, raised(look, -LIFT), 0));
                    later.computeIfAbsent(RISE.ticks() + 1, k -> new ArrayList<>()).add(new Seg(id, bump(id), look, 0));
                } else if (in != null && in.delay() > 0) {
                    // Waiting for its turn in a stagger: drawn shrunk to nothing, then arriving as any new box.
                    out.add(look(id, xf(look, in.hidden()), 0));
                    if (in.tween() != null && in.tween().ticks() > 0) {
                        Object first = xf(look, in.xf());
                        glide(id, first, look, new Motion.Transition(in.tween().ticks(), eased ? in.tween().ease()
                                : Motion.Ease.LINEAR, false), in.delay() + 1, out, later);
                        later.computeIfAbsent(in.delay(), k -> new ArrayList<>()).add(new Seg(id, generation.get(id), first, 0));
                    } else {
                        later.computeIfAbsent(in.delay(), k -> new ArrayList<>()).add(new Seg(id, bump(id), look, 0));
                    }
                } else if (in != null && in.tween().ticks() > 0) {
                    // A new box starts where its arrival begins and glides into place once the client has that
                    // start: a transform only glides from one it already shows.
                    Object first = xf(look, in.xf());
                    out.add(look(id, first, 0));
                    glide(id, first, look, new Motion.Transition(in.tween().ticks(), eased ? in.tween().ease()
                            : Motion.Ease.LINEAR, false), 1, out, later);
                } else {
                    out.add(look(id, look, 0));
                }
            } else if (look instanceof TurnLook || look instanceof ItemLook it && it.solid()
                    && it.angle() != ((ItemLook) current.look()).angle() && sameGeometry(look, current.look())) {
                out.add(look(id, look, GLIDE));
            } else if (animating && frame.animated().contains(key)) {
                out.add(look(id, look, animStep));
                motionPackets++;
            } else {
                Motion.Transition transition = frame.transitions().get(key);
                if (board && Math.abs(layerOf(look) - layerOf(current.look())) >= PRESSED) {
                    transition = RISE;
                } else if (transition == null || reduced) {
                    transition = new Motion.Transition(Math.min(BOX_GLIDE, transition == null ? BOX_GLIDE : transition.ticks()),
                            Motion.Ease.LINEAR, false);
                } else if (!eased) {
                    transition = new Motion.Transition(transition.ticks(), Motion.Ease.LINEAR, transition.colours());
                }
                glide(id, current.look(), look, transition, 0, out, later);
                motionPackets++;
            }
            drawn.put(key, new Drawn(id, look, box));
        }
        shown = true;
        turning = frame.turns();
        boolean holds = false;
        for (Object look : wanted.values()) holds |= look instanceof ItemLook it && it.solid();
        cone = holds || windowed;
        lastBoxes = frame.boxes();
        if (!out.isEmpty()) wire.send(out);
        if (instant) lightsAfter(frame, moving, resend);
        later.forEach((delay, segments) -> tasks.runAtEntityLater(player, delay, () -> segments(segments)));
        animate(frame.animates() && !reduced, placed);
    }

    /** One step of a glide still to send: a display, the target it was given, where to go and for how long. */
    private record Seg(int id, int generation, Object look, int ticks) {
    }

    /**
     * How a new box arrives: the tween and the transform it starts from ({@code null} for neither), and the ticks it
     * waits for its turn in a stagger, drawn as {@code hidden} meanwhile.
     */
    private record Arrival(Motion.Tween tween, Xf xf, int delay, Xf hidden) {
        Arrival(Motion.Tween tween, Xf xf) {
            this(tween, xf, 0, null);
        }
    }

    /** Gives a display a new target, so the queued steps of its last glide are dropped. Holds the lock. */
    private int bump(int id) {
        return generation.merge(id, 1, Integer::sum);
    }

    /**
     * Glides a display from {@code from} to {@code to}: one straight glide, or for an eased transition two to four
     * that follow the curve, the first sent with {@code out} (after {@code delay} ticks when it is not 0), the rest
     * queued. Colours step at each glide when the transition says so, and change at the first otherwise.
     */
    private void glide(int id, Object from, Object to, Motion.Transition transition, int delay,
                       List<PacketWrapper<?>> out, Map<Integer, List<Seg>> later) {
        int gen = bump(id);
        int ticks = Math.max(0, transition.ticks());
        int steps = transition.ease() == Motion.Ease.LINEAR || ticks < 2 || sameGeometry(from, to) ? 1
                : Math.max(2, Math.min(transition.ease().springy() ? 8 : 4, ticks / 2));
        int sent = 0;
        for (int i = 1; i <= steps; i++) {
            int end = ticks * i / steps;
            int dur = end - sent;
            Object at = i == steps ? to : lerp(from, to, transition.ease().at(i / (double) steps), transition.colours());
            int when = delay + sent;
            if (when == 0) out.add(look(id, at, dur));
            else later.computeIfAbsent(when, k -> new ArrayList<>()).add(new Seg(id, gen, at, dur));
            if (i > 1) motionPackets++;
            sent = end;
        }
    }

    /** On the viewer's thread: queued glide steps whose display has had no newer target. */
    private void segments(List<Seg> segments) {
        synchronized (this) {
            if (!open || away) return;
            List<PacketWrapper<?>> out = new ArrayList<>();
            for (Seg seg : segments) {
                if (generation.getOrDefault(seg.id(), 0) == seg.generation()) out.add(look(seg.id(), seg.look(), seg.ticks()));
            }
            if (!out.isEmpty()) wire.send(out);
        }
    }

    /** Removes a leaving display once its departure has played. Holds the lock. */
    private void leave(int id, int ticks) {
        leaving.add(id);
        tasks.runAtEntityLater(player, ticks, () -> {
            synchronized (this) {
                if (!leaving.remove(id) || !open) return;
                generation.remove(id);
                wire.send(List.of(ScreenPackets.destroy(new int[]{id})));
            }
        });
    }

    /**
     * How a new box arrives: the topmost new box above it (its arrival root) arrives with its own {@code enter},
     * or the nearest enclosing one's; without any, the screen zooms in on its first frame, a dialog pops from the
     * centre and anything else rises into place. About the arrival root's centre.
     */
    private Arrival arrivalOf(String box, Map<String, Box> boxes) {
        if (lastBoxes.containsKey(box)) return null;
        String root = box;
        while (true) {
            Box b = boxes.get(root);
            // A box taking its turn in a stagger arrives on its own, not with the new boxes above it.
            if (b == null || b.staggered() || b.parent() == null || lastBoxes.containsKey(b.parent())) break;
            root = b.parent();
        }
        Box top = boxes.get(root);
        if (top == null) return null;
        Motion.Tween tween = arrival(root, boxes);
        boolean moves = tween != null && tween.ticks() > 0 && !tween.transform().none();
        Xf from = moves ? new Xf(top.cx(), top.cy(), tween.transform().x() * unit, -tween.transform().y() * unit,
                tween.transform().scale(), tween.transform().squeeze(), null) : null;
        if (top.delay() > 0) {
            return new Arrival(moves ? tween : null, from, top.delay(), new Xf(top.cx(), top.cy(), 0, 0, 0.001, 1, null));
        }
        if (!moves) return null;
        return new Arrival(tween, from);
    }

    /** The tween a box arriving as a root takes: its own, the nearest enclosing box's, or the built-in one. */
    private Motion.Tween arrival(String root, Map<String, Box> boxes) {
        Box top = boxes.get(root);
        for (Box b = top; b != null; b = b.parent() == null ? null : boxes.get(b.parent())) {
            if (b.node().enter() != null) return b.node().enter();
        }
        if (top == null) return null;
        if (!shown) return Motion.Tween.of(Motion.Transform.scale(0.96), SETTLE, Motion.Ease.LINEAR);
        if (top.depth() >= Layout.OVERLAY - 1) return Motion.Tween.of(Motion.Transform.scale(0.9), SETTLE, Motion.Ease.LINEAR);
        return Motion.Tween.of(Motion.Transform.translate(0, 4), SETTLE, Motion.Ease.LINEAR);
    }

    /** The topmost box of the last frame above {@code box} that this frame no longer has. */
    private Box departureRoot(String box, Map<String, Box> now) {
        String root = box;
        while (true) {
            Box b = lastBoxes.get(root);
            if (b == null || b.parent() == null || now.containsKey(b.parent())) break;
            root = b.parent();
        }
        Box top = lastBoxes.get(root);
        return top != null ? top : new Box(null, Node.box(), 0, 0, 0);
    }

    /** How a box of the last frame leaves: its departure root's {@code leave}, or the nearest enclosing one's; else none. */
    private Motion.Tween departure(String box, Map<String, Box> now) {
        if (box == null || now.containsKey(box)) return null;
        Box top = departureRoot(box, now);
        for (Box b = top; b != null; b = b.parent() == null ? null : lastBoxes.get(b.parent())) {
            if (b.node().leave() != null) return b.node().leave() == Motion.Tween.NONE ? null : b.node().leave();
        }
        return null;
    }

    void clock(java.util.function.LongSupplier clock) {
        this.clock = clock;
    }

    /** Whether motion may still spend packets this second: past the ceiling, eased glides go straight. */
    private boolean motionAllowed() {
        long second = clock.getAsLong() / 1000;
        if (second != motionSecond) {
            motionSecond = second;
            motionPackets = 0;
        }
        return motionPackets < ScreenSettings.get().motionCeiling();
    }

    /**
     * Keeps the animation clock running while a box on screen animates, one step (2 to 10 ticks, from the
     * shortest animation) at a time; each step sends the animating boxes to where they will be at the next.
     * Holds the lock.
     */
    private void animate(boolean any, List<Layout.Placed> boxes) {
        if (!any) {
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
            return;
        }
        int shortest = Integer.MAX_VALUE;
        for (Layout.Placed box : boxes) {
            if (box.node().animation() != null) shortest = Math.min(shortest, box.node().animation().ticks());
            // Words typing out move every step: the finest one.
            if (box.node().reveal() > 0) shortest = 16;
            // A shimmer repaints every TextGradient.STEP ticks at the most: steps of 4.
            if (box.node().textGradient() != null && box.node().textGradient().moving()) shortest = Math.min(shortest, 32);
        }
        for (Played p : played.values()) shortest = Math.min(shortest, p.keyframes().ticks());
        int step = Math.max(2, Math.min(10, shortest / 8));
        if (animator != null && step == animStep) return;
        if (animator != null) animator.cancel();
        animStep = step;
        animator = tasks.runAtEntityTimer(player, step, step, () -> {
            synchronized (this) {
                if (!open || away) return;
                // Past the ceiling the animations wait where they are.
                if (!motionAllowed()) return;
                animClock += animStep;
                try {
                    sync(true);
                } catch (RuntimeException | LinkageError failure) {
                    broken(failure);
                }
            }
        });
    }

    /** A look moved by a transform chain. */
    private static Object xf(Object look, Xf f) {
        if (f == null) return look;
        double s = f.as();
        double sq = f.asq();
        return switch (look) {
            case RectLook r -> new RectLook(f.ax(r.x()), f.ay(r.y()), r.w() * s * sq, r.h() * s, r.layer(), r.argb());
            case ItemLook it -> new ItemLook(f.ax(it.x()), f.ay(it.y()), it.size() * s, it.layer(), it.item(), it.solid(),
                    it.angle(), it.leans(), it.squeeze() * sq);
            case ImageLook im -> new ImageLook(f.ax(im.x()), f.ay(im.y()), im.cell() * s, im.layer(), im.text(), im.rows(),
                    im.dx(), im.dy(), im.squeeze() * sq, im.packed());
            case TurnLook t -> new TurnLook(f.ax(t.x()), f.ay(t.y()), t.cell() * s, t.layer(), t.text(), t.rows(), t.lx(),
                    t.ly(), t.lz(), t.yaw(), t.turn(), t.dx(), t.dy(), t.size());
            default -> {
                TextLook t = (TextLook) look;
                yield new TextLook(f.ax(t.x()), f.ay(t.y()), t.scale() * s, t.layer(), t.text(), t.lines(), t.flags(),
                        t.squeeze() * sq);
            }
        };
    }

    /** Part of the way from one look to another of the same kind; the colour steps along when {@code colours}. */
    static Object lerp(Object a, Object b, double f, boolean colours) {
        if (a.getClass() != b.getClass()) return b;
        return switch (b) {
            case RectLook r -> {
                RectLook q = (RectLook) a;
                yield new RectLook(mix(q.x(), r.x(), f), mix(q.y(), r.y(), f), mix(q.w(), r.w(), f), mix(q.h(), r.h(), f),
                        r.layer(), colours ? ScreenMath.blend(q.argb(), r.argb(), Math.max(0, Math.min(1, f))) : r.argb());
            }
            case ItemLook it -> {
                ItemLook q = (ItemLook) a;
                yield new ItemLook(mix(q.x(), it.x(), f), mix(q.y(), it.y(), f), mix(q.size(), it.size(), f), it.layer(), it.item(),
                        it.solid(), it.angle(), it.leans(), mix(q.squeeze(), it.squeeze(), f));
            }
            case ImageLook im -> {
                ImageLook q = (ImageLook) a;
                yield new ImageLook(mix(q.x(), im.x(), f), mix(q.y(), im.y(), f), mix(q.cell(), im.cell(), f), im.layer(),
                        im.text(), im.rows(), im.dx(), im.dy(), mix(q.squeeze(), im.squeeze(), f), im.packed());
            }
            case TextLook t -> {
                TextLook q = (TextLook) a;
                yield new TextLook(mix(q.x(), t.x(), f), mix(q.y(), t.y(), f), mix(q.scale(), t.scale(), f), t.layer(),
                        t.text(), t.lines(), t.flags(), mix(q.squeeze(), t.squeeze(), f));
            }
            default -> b;
        };
    }

    private static double mix(double a, double b, double f) {
        return a + (b - a) * f;
    }

    /** Whether two looks stand at the same place and size: a change of colour or text only. */
    private static boolean sameGeometry(Object a, Object b) {
        if (a.getClass() != b.getClass()) return false;
        return switch (a) {
            case RectLook r -> {
                RectLook q = (RectLook) b;
                yield r.x() == q.x() && r.y() == q.y() && r.w() == q.w() && r.h() == q.h();
            }
            case ItemLook it -> {
                ItemLook q = (ItemLook) b;
                yield it.x() == q.x() && it.y() == q.y() && it.size() == q.size() && it.squeeze() == q.squeeze();
            }
            case ImageLook im -> {
                ImageLook q = (ImageLook) b;
                yield im.x() == q.x() && im.y() == q.y() && im.cell() == q.cell() && im.squeeze() == q.squeeze();
            }
            case TextLook t -> {
                TextLook q = (TextLook) b;
                yield t.x() == q.x() && t.y() == q.y() && t.scale() == q.scale() && t.squeeze() == q.squeeze();
            }
            default -> true;
        };
    }

    /**
     * Layout units to drawn blocks at a layer. A layer nearer the eye is drawn that much smaller, so every
     * layer projects to the same place and size and nested boxes line up exactly.
     */
    private static double drawn(int layer) {
        return K * (DEPTH - layer * LAYER) / DEPTH;
    }

    /** As {@link #drawn(int)}, or 1 on a board, whose layout units are blocks already and whose layers do stand out. */
    private double k(int layer) {
        return board ? 1 : drawn(layer);
    }

    /** How far towards the viewer a layer stands. */
    private double z(int layer) {
        BoardSeat at = seat;
        return board ? layer * BOARD_LAYER * (at == null ? 1 : at.scale()) : -DEPTH + layer * LAYER;
    }

    private PacketWrapper<?> look(int id, Object look, int glide) {
        return switch (look) {
            case RectLook r -> rect(id, r, glide);
            case ItemLook it -> item(id, it, glide);
            case ImageLook im -> image(id, im, glide);
            case TurnLook tl -> turn(id, tl, glide);
            default -> text(id, (TextLook) look, glide);
        };
    }

    private static int layerOf(Object look) {
        return switch (look) {
            case RectLook r -> r.layer();
            case ItemLook it -> it.layer();
            case ImageLook im -> im.layer();
            case TurnLook tl -> tl.layer();
            default -> ((TextLook) look).layer();
        };
    }

    private PacketWrapper<?> rect(int id, RectLook r, int glide) {
        double k = k(r.layer());
        return ScreenPackets.rect(id, r.x() * k, r.y() * k, z(r.layer()), r.w() * k, r.h() * k,
                r.argb(), glide);
    }

    private PacketWrapper<?> item(int id, ItemLook look, int glide) {
        double k = k(look.layer());
        if (look.solid()) {
            return ScreenPackets.item3d(id, look.x() * k, look.y() * k, z(look.layer()), look.size() * k,
                    look.item(), glide == 0 ? 0 : TURN_TICKS, look.angle(), look.leans());
        }
        return ScreenPackets.item(id, look.x() * k, look.y() * k, z(look.layer()), look.size() * k,
                look.squeeze(), look.item(), glide);
    }

    private PacketWrapper<?> image(int id, ImageLook im, int glide) {
        double k = k(im.layer());
        if (im.packed() > 0) {
            return ScreenPackets.glyph(id, im.x() * k, im.y() * k, z(im.layer()), im.cell() * im.squeeze() * k,
                    im.cell() * k, im.packed(), im.text(), glide);
        }
        double fx = im.cell() * im.squeeze() * k / ScreenPackets.IMAGE_ADVANCE;
        double fy = im.cell() * k / ScreenPackets.IMAGE_LINE;
        return ScreenPackets.image(id, im.x() * k + im.dx() * fx, im.y() * k - im.dy() * fy,
                z(im.layer()), fx, fy, im.rows(), im.text(), glide);
    }

    /** A side of a turning body: once there, it glides a whole turn step to the next angle. */
    private PacketWrapper<?> turn(int id, TurnLook t, int glide) {
        double k = k(t.layer());
        double a = Math.toRadians(t.turn());
        double fx = t.cell() * t.size() * k / ScreenPackets.IMAGE_ADVANCE;
        double fy = t.cell() * t.size() * k / ScreenPackets.IMAGE_LINE;
        // About the vertical: x across, z towards the viewer.
        double rx = t.lx() * Math.cos(a) + t.lz() * Math.sin(a);
        double rz = -t.lx() * Math.sin(a) + t.lz() * Math.cos(a);
        return ScreenPackets.image(id, (t.x() + rx * t.cell()) * k, (t.y() + t.ly() * t.cell()) * k - t.dy() * fy,
                z(t.layer()) + rz * ScreenPackets.TURN_DEPTH * t.cell() * k, fx, fy, t.rows(), t.text(),
                glide == 0 ? 0 : TURN_TICKS, t.yaw() + t.turn(), t.dx());
    }

    /**
     * A picture's four copies: a full block is narrower and shorter than the cell it stands in, and the copies,
     * nudged by the gaps, cover every cell edge to edge. {@code cell} is one picture pixel in layout units.
     */
    private List<String> pictureLooks(String key, double x, double y, double cell, int layer, Component picture, int rows,
                                      Map<String, Object> wanted, Xf xf) {
        glyphs += 4 * Reveal.length(picture);
        int gapX = ScreenPackets.IMAGE_ADVANCE - ScreenPackets.IMAGE_GLYPH;
        int gapY = ScreenPackets.IMAGE_LINE - ScreenPackets.IMAGE_GLYPH;
        List<String> keys = new ArrayList<>(4);
        for (int copy = 0; copy < 4; copy++) {
            wanted.put(key + copy, xf(new ImageLook(x, y, cell * unit, layer, picture, rows, (copy & 1) * gapX,
                    (copy >> 1) * gapY), xf));
            keys.add(key + copy);
        }
        return keys;
    }

    private PacketWrapper<?> text(int id, TextLook t, int glide) {
        double k = k(t.layer());
        double scale = t.scale() * unit * k / ScreenPackets.fontPixel();
        return ScreenPackets.text(id, t.x() * k, t.y() * k, z(t.layer()), scale, t.squeeze(),
                iconLimits == null ? t.text() : net.exylia.lib.packet.internal.IconDowngrade.swap(t.text(), iconLimits), glide,
                t.lines(), (byte) t.flags());
    }

    /** How much of the layout area a 16:9 window shows around it, each way: where scenes and backdrops are drawn. */
    private static final double VIEW = 1.35;
    private static final int BACK_LAYER = -2, SCENE_LAYER = -1;

    /**
     * How wide the view is where the screen is drawn: a fitted window as measured (a layout larger than 400 × 225
     * draws at a smaller unit, so the unit alone would leave a dark frame around the scene), else what a 16:9 window
     * shows around the default layout.
     */
    private double viewWide() {
        if (board) return panelWide();
        return windowHalfW > 0 ? 2 * windowHalfW / CURSOR_REACH * VIEW_OVERSCAN : Screen.WIDTH * VIEW * viewUnit;
    }

    private double panelWide() {
        return (screen.width() + 2 * BOARD_MARGIN) * unit;
    }

    private double panelTall() {
        return (screen.height() + 2 * BOARD_MARGIN) * unit;
    }

    private double viewTall() {
        if (board) return panelTall();
        return windowHalfH > 0 ? 2 * windowHalfH / CURSOR_REACH * VIEW_OVERSCAN : Screen.HEIGHT * VIEW * viewUnit;
    }

    /** A little past a fitted window's edges, so rounding never shows a seam. */
    private static final double VIEW_OVERSCAN = 1.04;

    /** The backdrop's solid colour, or its gradient's middle: what the root box is mixed over. */
    private int backdropBase() {
        ScreenMath.Gradient gradient = ScreenMath.gradient(screen.backdrop());
        return ScreenMath.over(gradient != null ? gradient.at(0.5) : ScreenMath.argb(screen.backdrop(), 0xFF0B0912),
                0xFF000000);
    }

    /** The backdrop: one rect past every edge of the view, or a gradient's bands over the view, the outer two stretched. */
    private List<RectLook> backdropLooks() {
        ScreenMath.Gradient gradient = ScreenMath.gradient(screen.backdrop());
        // A clear backdrop (a dialogue over the world) draws nothing: mixed over black it would hide the world.
        if (gradient == null && (ScreenMath.argb(screen.backdrop(), 0xFF0B0912) >>> 24) == 0) return List.of();
        if (board) {
            // A slab: the backdrop as its face, a lit rim behind it and a darker plate further back for its thickness.
            double pw = panelWide(), ph = panelTall(), rim = 2 * unit;
            int base = backdropBase();
            List<RectLook> slab = new ArrayList<>();
            slab.add(new RectLook(0, 0, pw + rim, ph + rim, BACK_LAYER - 24, ScreenMath.over(0x99000000, base)));
            slab.add(new RectLook(0, 0, pw + rim, ph + rim, BACK_LAYER - 2, ScreenMath.over(ScreenMath.argb("{primary}70", 0), base)));
            if (gradient == null) slab.add(new RectLook(0, 0, pw, ph, BACK_LAYER, base));
            else slab.addAll(bands(gradient, 0xFF000000, 0, 0, pw, ph, BACK_LAYER, gradient.vertical() ? screen.height() : screen.width()));
            return slab;
        }
        if (gradient == null) return List.of(new RectLook(0, 0, BACKDROP_WIDE, BACKDROP_TALL, BACK_LAYER, backdropBase()));
        double vw = viewWide(), vh = viewTall();
        List<RectLook> bands = new ArrayList<>(bands(gradient, 0xFF000000, 0, 0, vw, vh, BACK_LAYER,
                (gradient.vertical() ? Screen.HEIGHT : Screen.WIDTH) * VIEW));
        for (int i = 0; i < bands.size(); i++) {
            RectLook b = bands.get(i);
            if (gradient.vertical()) {
                double top = i == 0 ? BACKDROP_TALL / 2 : b.y() + b.h() / 2;
                double bottom = i == bands.size() - 1 ? -BACKDROP_TALL / 2 : b.y() - b.h() / 2;
                bands.set(i, new RectLook(0, (top + bottom) / 2, BACKDROP_WIDE, top - bottom, BACK_LAYER, b.argb()));
            } else {
                double left = i == 0 ? -BACKDROP_WIDE / 2 : b.x() - b.w() / 2;
                double right = i == bands.size() - 1 ? BACKDROP_WIDE / 2 : b.x() + b.w() / 2;
                bands.set(i, new RectLook((left + right) / 2, 0, right - left, BACKDROP_TALL, BACK_LAYER, b.argb()));
            }
        }
        return bands;
    }

    /** The scene cut to cover the view (and its parallax drift) with square pixels, centred. Holds {@link #input}. */
    private void sceneSetup(Node scene) {
        int pw = scene.pixelWidth(), ph = scene.pixelHeight();
        double drift = board ? 0 : 2 * screen.parallax() * unit;
        double vw = viewWide() + drift, vh = viewTall() + drift;
        double cell = Math.max(vw / pw, vh / ph);
        int cols = Math.min(pw, (int) Math.ceil(vw / cell)), rows = Math.min(ph, (int) Math.ceil(vh / cell));
        if (board) {
            // No view's edge hides what reaches past a board: only whole pixels inside it.
            cols = Math.max(1, Math.min(pw, (int) Math.floor(vw / cell + 1e-6)));
            rows = Math.max(1, Math.min(ph, (int) Math.floor(vh / cell + 1e-6)));
        }
        int x0 = (pw - cols) / 2, y0 = (ph - rows) / 2;
        int[] all = scene.pixels(), cut = new int[cols * rows];
        for (int y = 0; y < rows; y++) System.arraycopy(all, (y0 + y) * pw + x0, cut, y * cols, cols);
        RectLook hole = lastHole;
        if (hole != null) clearHole(cut, cols, rows, cell, hole.x(), hole.y(), hole.w(), hole.h(), drift / 2);
        sceneText = Pictures.glyphs(cut, cols, rows, backdropBase());
        sceneRows = rows;
        sceneCell = cell;
    }

    /**
     * Clears every pixel of a scene picture ({@code cols} x {@code rows}, {@code cell} units each, centred on the
     * view) that reaches into the window at ({@code x}, {@code y}) sized {@code w} x {@code h}, widened by how far the
     * scene drifts: the stage behind shows through it, and the opaque backdrop under the cleared rim around it.
     */
    static void clearHole(int[] pixels, int cols, int rows, double cell, double x, double y, double w, double h, double drift) {
        double left = x - w / 2 - drift, right = x + w / 2 + drift, bottom = y - h / 2 - drift, top = y + h / 2 + drift;
        for (int r = 0; r < rows; r++) {
            double high = (rows / 2.0 - r) * cell, low = high - cell;
            if (low >= top || high <= bottom) continue;
            for (int c = 0; c < cols; c++) {
                double from = (c - cols / 2.0) * cell;
                if (from < right && from + cell > left) pixels[r * cols + c] = 0;
            }
        }
    }

    /** The scene where the cursor puts it: drifting against it by up to the screen's parallax. Holds {@link #input}. */
    private void scene(List<PacketWrapper<?>> out, int glide) {
        if (sceneText == null) return;
        double halfW = screen.width() / 2 * unit, halfH = screen.height() / 2 * unit;
        double drift = board ? 0 : screen.parallax() * unit;
        double x = halfW == 0 ? 0 : -cursorX / halfW * drift;
        double y = halfH == 0 ? 0 : -cursorY / halfH * drift;
        int gapX = ScreenPackets.IMAGE_ADVANCE - ScreenPackets.IMAGE_GLYPH;
        int gapY = ScreenPackets.IMAGE_LINE - ScreenPackets.IMAGE_GLYPH;
        for (int copy = 0; copy < sceneIds.length; copy++) {
            out.add(image(sceneIds[copy], new ImageLook(x, y, sceneCell, SCENE_LAYER, sceneText, sceneRows,
                    (copy & 1) * gapX, (copy >> 1) * gapY), glide));
        }
    }

    /**
     * The arrow, gliding one tick to where the cursor is: smooth, and never more than a packet behind. The same
     * picture every time, so the wire sends only its move. Holds {@link #input}.
     */
    private void cursor(List<PacketWrapper<?>> out, int glide) {
        if (board) return;
        arrow(out, cursorX, cursorY, glide);
        if (screen.parallax() > 0) scene(out, glide);
    }

    /** The arrow drawn at {@code x}, {@code y}, which is not where the pointer is in prediction mode. Holds {@link #input}. */
    private void arrow(List<PacketWrapper<?>> out, double x, double y, int glide) {
        if (polled) {
            placeArrow(out, x, y, glide == 0);
            return;
        }
        arrowLook(out, x, y, glide);
    }

    /**
     * The polled arrow: its look stands at the eyes, sent again only when the size changes, and its position carries
     * it where the pointer is. A position is drawn the frame it arrives, a look only on the client's next tick.
     * {@code force} places it even for a move too small to see. Holds {@link #input}.
     */
    private void placeArrow(List<PacketWrapper<?>> out, double x, double y, boolean force) {
        if (unit != arrowUnit) {
            arrowLook(out, 0, 0, 0);
            arrowUnit = unit;
            force = true;
        }
        if (!force && Math.abs(x - placedX) < PLACE_STEP * unit && Math.abs(y - placedY) < PLACE_STEP * unit) return;
        placedX = x;
        placedY = y;
        double k = drawn(CURSOR_LAYER);
        Vector3d at = new Vector3d(origin.x + rightX * x * k, origin.y + y * k, origin.z + rightZ * x * k);
        for (int id : cursorIds) out.add(ScreenPackets.place(id, at));
    }

    private void arrowLook(List<PacketWrapper<?>> out, double x, double y, int glide) {
        double pixel = ARROW_PIXEL * unit / (SPAN / Screen.WIDTH);
        int w = ARROW[0].length(), h = ARROW.length;
        Component arrow = Pictures.glyphs(ARROW_ARGB, w, h, 0);
        // The tip is the pointer's top-left pixel, where the cursor is.
        double cx = x + w * pixel / 2, cy = y - h * pixel / 2;
        int gapX = ScreenPackets.IMAGE_ADVANCE - ScreenPackets.IMAGE_GLYPH;
        int gapY = ScreenPackets.IMAGE_LINE - ScreenPackets.IMAGE_GLYPH;
        for (int copy = 0; copy < cursorIds.length; copy++) {
            out.add(image(cursorIds[copy], new ImageLook(cx, cy, pixel, CURSOR_LAYER, arrow, h,
                    (copy & 1) * gapX, (copy >> 1) * gapY), glide));
        }
    }

    /** The cursor's arrow as a picture, for a screen that shows where to point it. */
    static Node arrowImage() {
        return Node.image(ARROW[0].length(), ARROW.length, ARROW_ARGB);
    }

    private static int[] arrowPixels() {
        int w = ARROW[0].length();
        int[] argb = new int[w * ARROW.length];
        for (int y = 0; y < ARROW.length; y++) {
            for (int x = 0; x < w; x++) {
                argb[y * w + x] = switch (ARROW[y].charAt(x)) {
                    case '#' -> 0xFF15111D;
                    case 'o' -> 0xFFFFFFFF;
                    default -> 0;
                };
            }
        }
        return argb;
    }

    /** The cursor in layout pixels. */
    private double px() {
        return cursorX / unit + screen.width() / 2;
    }

    private double py() {
        return screen.height() / 2 - cursorY / unit;
    }

    // ------------------------------------------------------------------
    // Input (netty thread)
    // ------------------------------------------------------------------

    void turned(float yaw, float pitch) {
        if (!open) return;
        if (board) {
            synchronized (input) {
                // A client that rides repeats its rotation every tick: only a turn moves what the keys focused.
                if (yaw == lastYaw && pitch == lastPitch) return;
                lastYaw = yaw;
                lastPitch = pitch;
            }
            reaim();
            return;
        }
        boolean moved = false;
        synchronized (input) {
            if (away) {
                // The cursor stays where it was: the turn made while typing is not a pointer move.
                lastYaw = yaw;
                lastPitch = pitch;
                return;
            }
            boolean polls = polled;
            long nanos = System.nanoTime();
            if (polls && poll.landed(yaw, pitch)) {
                // The reset's own answer: the reckoning starts again from the sentinel, with no move in it.
                lastYaw = yaw;
                lastPitch = pitch;
                return;
            }
            // A client that rides something repeats its rotation every tick; a polled one, every ask of a frame.
            if (yaw == lastYaw && pitch == lastPitch) {
                // Polled, the stop is told by time, on the poller. A client that repeats itself once a tick says at once
                // that the mouse stopped; any other leaves it to leadRest.
                if (!polls && leadWatched.get()) {
                    lead.rest();
                    List<PacketWrapper<?>> back = new ArrayList<>();
                    cursor(back, 1);
                    wire.send(back);
                }
                return;
            }
            if (polls) poll.answered(nanos, true);
            // What the strengths below were tuned on: a move a tick. A polled move covers a frame and is judged by its speed.
            double millis = polls ? ScreenMath.clamp((nanos - turnNanos) / 1e6, 1, CursorAssist.TICK_MILLIS)
                    : CursorAssist.TICK_MILLIS;
            turnNanos = nanos;
            double dx = ScreenMath.turn(lastYaw, yaw);
            double dy = pitch - lastPitch;
            prefs();
            // A fast move carries further: precise when slow, quick across the screen.
            double accel = ScreenSettings.get().cursorAcceleration();
            double boost = accel <= 0 ? 1
                    : Math.min(3, 1 + accel * Math.hypot(dx, dy) * (CursorAssist.TICK_MILLIS / millis) / 4);
            double perDegree = DEGREE * unit * (screen.wheel() ? 1.255 : 1) * prefSpeed * boost;
            double halfW = (screen.width() / 2 + GUTTER_X) * unit;
            double halfH = (screen.height() / 2 + GUTTER_Y) * unit;
            if (windowHalfH > 0) {
                halfW = windowHalfW;
                halfH = windowHalfH;
            }
            if (fitStep == 1) {
                // Pointing at the window's corner, which may lie far past the layout: as far as any window reaches.
                halfH = FitPanel.REACH * DISTANCE;
                halfW = halfH * FitPanel.REACH_ASPECT;
            }
            double moveX = dx * perDegree, moveY = dy * perDegree;
            if (prefAssist) {
                double[] assisted = assisted(moveX / unit, moveY / unit, millis);
                moveX = assisted[0] * unit;
                moveY = assisted[1] * unit;
            }
            cursorX = ScreenMath.clamp(cursorX + moveX, -halfW, halfW);
            cursorY = ScreenMath.clamp(cursorY - moveY, -halfH, halfH);
            lastYaw = yaw;
            lastPitch = pitch;
            lastTurn = System.currentTimeMillis();
            List<PacketWrapper<?>> out = new ArrayList<>();
            if (polls) {
                polledCursor(out, nanos, halfW, halfH);
            } else {
                switch (prefMode) {
                    case RAW -> cursor(out, 0);
                    case PREDICTION -> {
                        double[] ahead = lead.moved(cursorX, cursorY, lastTurn, LEAD_BOUND * unit);
                        arrow(out, ScreenMath.clamp(ahead[0], -halfW, halfW), ScreenMath.clamp(ahead[1], -halfH, halfH), 1);
                        if (screen.parallax() > 0) scene(out, 1);
                        if (leadWatched.compareAndSet(false, true)) tasks.runAtEntityLater(player, 2, this::leadRest);
                    }
                    default -> cursor(out, 1);
                }
            }
            Layout.Placed before = pointedBox;
            moved = pointerMoved();
            if (polls && moved && instant) light(out, before, pointedBox, nanos);
            if (polls) {
                // The pitch stops at 90, so it is put back well before; the camera is held, so nothing on screen moves.
                if (!poll.pending() && (Math.abs(pitch) > RECENTRE_PITCH || Math.abs(yaw) > POLL_YAW_LIMIT)) {
                    poll.reset(nanos);
                    ScreenPackets.rotateSilently(player, CursorPoll.SENTINEL_YAW, CursorPoll.SENTINEL_PITCH);
                }
                if (!out.isEmpty()) wire.send(out);
            } else {
                // The client turns the camera, the server turns it back: past RECENTRE_PITCH always, and with a 3D item on
                // screen past CONE either way, so the world's fixed lights shade the item the same. The screen faces the
                // eye whatever it looks at, so the snap is not seen.
                float off = (float) ScreenMath.turn(homeYaw, yaw);
                int camera = cameraId;
                boolean held = cone && camera == 0;
                float limit = windowed && camera == 0 ? WINDOW_CONE : CONE;
                float down = windowed && camera == 0 ? pitch - homePitch : pitch;
                if (recentreId == 0 && (Math.abs(down) > (held ? limit : RECENTRE_PITCH) || held && Math.abs(off) > limit)) {
                    recentreId = ThreadLocalRandom.current().nextInt(1, Integer.MAX_VALUE);
                    recentreBy = down;
                    recentreYaw = held ? off : 0;
                    // A client on a vehicle ignores a turn: off it and back on within the bundle, its view elsewhere.
                    if (camera != 0) out.add(ScreenPackets.riders(vehicleId));
                    out.add(ScreenPackets.recentre(recentreId, recentreYaw, down));
                    if (camera != 0) {
                        out.add(ScreenPackets.riders(vehicleId, player.getEntityId()));
                        out.add(ScreenPackets.blankBar());
                    }
                }
                wire.send(out);
            }
        }
        // The hover is drawn on the viewer's thread, which owns the frame; a burst of moves asks once.
        if (moved && hoverQueued.compareAndSet(false, true)) tasks.runAtEntity(player, this::hoverMoved);
    }

    /**
     * The polled arrow after a move: on the pointer, or in prediction mode ahead of it by what this client lags (half
     * its ping and a frame). The scene drifts at most a tick at a time, gliding, and catches up when the mouse stops.
     * Holds {@link #input}.
     */
    private void polledCursor(List<PacketWrapper<?>> out, long nanos, double halfW, double halfH) {
        if (prefMode == CursorLead.Mode.PREDICTION) {
            double ahead = Math.min(CursorLead.LEAD_MILLIS, player.getPing() / 2.0 + poll.frameMillis());
            double[] at = lead.moved(cursorX, cursorY, nanos / 1e6, LEAD_BOUND * unit, ahead);
            placeArrow(out, ScreenMath.clamp(at[0], -halfW, halfW), ScreenMath.clamp(at[1], -halfH, halfH), false);
        } else {
            placeArrow(out, cursorX, cursorY, false);
        }
        if (screen.parallax() <= 0) return;
        if (nanos - sceneNanos >= SCENE_NANOS) {
            scene(out, 1);
            sceneNanos = nanos;
            sceneBehind = false;
        } else {
            sceneBehind = true;
        }
    }

    // ------------------------------------------------------------------
    // Instant hover (see HoverHighlight)
    // ------------------------------------------------------------------

    /**
     * The fill a copy draws over {@code lit}: lit (risen when the box rises, as the hover draws it) or plain. A plain
     * copy over a box that rose keeps the risen size, so the lit edge left is covered until the render shrinks it.
     */
    private RectLook lightFill(HoverHighlight.Lit lit, boolean on, boolean risen) {
        Layout.Placed box = lit.box();
        double rise = risen && lit.rises() ? 2 * unit : 0;
        return new RectLook(centreX(box), centreY(box), box.w() * unit + rise, box.h() * unit + rise, lit.layer(),
                on ? lit.lit() : lit.normal());
    }

    private static HoverHighlight.Look lookOf(RectLook fill) {
        return new HoverHighlight.Look(fill.w(), fill.h(), fill.layer(), fill.argb());
    }

    /** Whether a fill changed only between {@code lit}'s plain and lit looks: the hover, which copies cover. */
    private boolean hoverOnly(HoverHighlight.Lit lit, Object from, Object to) {
        RectLook plain = lightFill(lit, false, false), lighted = lightFill(lit, true, true);
        return (from.equals(plain) || from.equals(lighted)) && (to.equals(plain) || to.equals(lighted));
    }

    /** Half a layer over a fill, under the words and pictures of its box: what a copy is drawn at. */
    private static double lightK(int layer) {
        return K * (DEPTH - (layer + 0.5) * LAYER) / DEPTH;
    }

    /** A copy's look, standing at its own position: sent while it waits out of sight. */
    private static PacketWrapper<?> lightLook(HoverHighlight.Slot slot) {
        double layer = slot.look.layer() + 0.5;
        double k = lightK(slot.look.layer());
        return ScreenPackets.rect(slot.id, 0, 0, -DEPTH + layer * LAYER, slot.look.w() * k, slot.look.h() * k,
                slot.look.argb(), 0);
    }

    /** Where copies wait: behind the held camera, which never turns. */
    private Vector3d parkSpot() {
        return new Vector3d(origin.x - rightZ * PARK_BEHIND, origin.y, origin.z + rightX * PARK_BEHIND);
    }

    private void park(List<PacketWrapper<?>> out, HoverHighlight.Slot slot) {
        out.add(ScreenPackets.place(slot.id, parkSpot()));
        HoverHighlight.Pool.park(slot);
    }

    /**
     * On the netty thread, the pointer gone from {@code from} to {@code to}: the copy over either goes, a plain one
     * covers the box left if the renders drew it lit, and a lit one the box entered, in the bundle that moves the
     * arrow. Holds {@link #input}.
     */
    private void light(List<PacketWrapper<?>> out, Layout.Placed from, Layout.Placed to, long now) {
        View seen = view;
        if (windowed || away) return;
        if (from != null) {
            HoverHighlight.Slot on = lights.on(from.key());
            if (on != null) park(out, on);
            HoverHighlight.Lit lit = seen.lits().get(from.key());
            if (lit != null && from.key().equals(drawnHover)) cover(out, lit, false, now);
        }
        if (to != null) {
            HoverHighlight.Slot on = lights.on(to.key());
            if (on != null) park(out, on);
            HoverHighlight.Lit lit = seen.lits().get(to.key());
            if (lit != null) cover(out, lit, true, now);
        }
    }

    /** Moves a ready copy over {@code lit}, lit or plain; nothing when none is ready or the box still moves. Holds {@link #input}. */
    private void cover(List<PacketWrapper<?>> out, HoverHighlight.Lit lit, boolean on, long now) {
        Long still = settling.get(lit.box().key());
        if (still != null && now - still < 0) return;
        RectLook fill = lightFill(lit, on, true);
        HoverHighlight.Slot slot = lights.take(lookOf(fill), now);
        if (slot == null) return;
        // The render the copy waits for draws the plain fill unrisen.
        lights.place(slot, lit.box().key(), on, on ? fill : lightFill(lit, false, false), lit.settle(), now);
        double k = lightK(fill.layer());
        out.add(ScreenPackets.place(slot.id, new Vector3d(origin.x + rightX * fill.x() * k, origin.y + fill.y() * k,
                origin.z + rightZ * fill.x() * k)));
    }

    /** The copies placed so far: a hover decided after this covers them. */
    private int lightsSeen() {
        synchronized (input) {
            return lights.seq;
        }
    }

    /** What fill the renders gave a box, as {@link #drawn} holds it. Holds the lock. */
    private Object drawnFill(String box) {
        Drawn d = drawn.get(box + "#bg");
        return d == null ? null : d.look();
    }

    /**
     * On the viewer's thread, the hover decided by a render that knew the copies up to {@code seen}: each goes once
     * the client has drawn that render, or at once when the render draws its box otherwise. Holds the lock.
     */
    private void decideLights(int seen) {
        if (!instant) return;
        synchronized (input) {
            List<HoverHighlight.Slot> wrong = lights.decide(seen, this::drawnFill, System.nanoTime());
            if (wrong.isEmpty()) return;
            List<PacketWrapper<?>> out = new ArrayList<>();
            for (HoverHighlight.Slot slot : wrong) park(out, slot);
            wire.send(out);
        }
    }

    /**
     * After a frame went out: boxes that move take no copy until they stand still, and the copy over one goes; the
     * copies get the looks of the boxes nearest the pointer, in what the budget leaves. Holds the lock.
     */
    private void lightsAfter(Frame frame, Map<String, Integer> moving, boolean resend) {
        synchronized (input) {
            List<PacketWrapper<?>> out = new ArrayList<>();
            long now = System.nanoTime();
            settling.values().removeIf(until -> now - until >= 0);
            settling.keySet().retainAll(frame.boxes().keySet());
            moving.forEach((box, ticks) -> settling.put(box, now + (ticks + 1) * HoverHighlight.TICK_NANOS));
            Map<String, HoverHighlight.Lit> lits = view.lits();
            for (HoverHighlight.Slot slot : lights.slots) {
                if (!slot.free() && (resend || windowed || moving.containsKey(slot.box) || !lits.containsKey(slot.box))) {
                    park(out, slot);
                }
            }
            for (HoverHighlight.Slot slot : lights.decide(Integer.MIN_VALUE, this::drawnFill, now)) park(out, slot);
            double x = px(), y = py();
            List<HoverHighlight.Lit> near = new ArrayList<>(lits.values());
            near.sort(java.util.Comparator.comparingDouble(lit -> Math.hypot(lit.box().x() + lit.box().w() / 2 - x,
                    lit.box().y() + lit.box().h() / 2 - y)));
            List<HoverHighlight.Look> wanted = new ArrayList<>();
            for (HoverHighlight.Lit lit : near) {
                if (wanted.size() >= 2 * HoverHighlight.CAP) break;
                wanted.add(lookOf(lightFill(lit, true, true)));
                wanted.add(lookOf(lightFill(lit, false, true)));
            }
            HoverHighlight.Pool.Changes changes = lights.prepare(wanted, BUDGET - drawnCount, now, ids);
            for (HoverHighlight.Slot slot : changes.spawned()) {
                out.add(ScreenPackets.spawnDisplay(slot.id, parkSpot()));
                out.add(lightLook(slot));
            }
            for (HoverHighlight.Slot slot : changes.relooked()) out.add(lightLook(slot));
            if (!changes.removed().isEmpty()) {
                out.add(ScreenPackets.destroy(changes.removed().stream().mapToInt(Integer::intValue).toArray()));
            }
            drawnCount += lights.slots.size();
            // Sent under the input lock: a copy the netty thread moves next goes out after this.
            if (!out.isEmpty()) wire.send(out);
        }
    }

    /** On the connection's loop: the copies whose box the client has drawn as they look go out of sight. Holds {@link #input}. */
    private void parkDue(long now) {
        List<HoverHighlight.Slot> due = lights.due(now);
        if (due.isEmpty()) return;
        List<PacketWrapper<?>> out = new ArrayList<>();
        for (HoverHighlight.Slot slot : due) park(out, slot);
        wire.send(out);
    }

    /** Every copy's display, for a screen that closes or steps aside; holds the lock. */
    private List<Integer> dropLights() {
        synchronized (input) {
            settling.clear();
            return lights.clear();
        }
    }

    /** Reads the viewer's cursor preferences again when the last read is old. Holds {@link #input}. */
    private void prefs() {
        long now = System.currentTimeMillis();
        if (now - prefsAt < PREFS_MILLIS) return;
        prefsAt = now;
        UUID id = player.getUniqueId();
        prefSpeed = ScreenPreferences.sensitivity(id);
        prefMode = ScreenPreferences.cursorMode(id);
        prefAssist = ScreenPreferences.cursorAssist(id);
    }

    /** Whether the client is being polled for its rotation now: its rotation packets are the screen's alone. */
    boolean polled() {
        return polled;
    }

    /** Begins asking the client where it looks, on its connection's loop. */
    private void startPolling(java.util.concurrent.ScheduledExecutorService loop) {
        synchronized (input) {
            if (!polled) return;
            lead.timed(true);
            pollLoop = loop;
            try {
                pollTask = loop.schedule(this::pollTick, 0, java.util.concurrent.TimeUnit.NANOSECONDS);
            } catch (RuntimeException closing) {
                // The connection is going: the screen closes with it.
                pollTask = null;
            }
        }
    }

    /** Stops asking; whether it was asking. Safe from any thread. */
    private boolean stopPolling() {
        synchronized (input) {
            if (!polled) return false;
            polled = false;
            instant = false;
            lead.timed(false);
            lead.rest();
            if (pollTask != null) pollTask.cancel(false);
            pollTask = null;
            pollLoop = null;
            return true;
        }
    }

    /**
     * On the connection's loop: asks the client where it looks, sends a reset it never answered again, and puts the
     * arrow back on the pointer once the mouse rests (prediction draws ahead, and a small move may not be placed).
     */
    private void pollTick() {
        synchronized (input) {
            if (!polled || !open || pollLoop == null) return;
            long now = System.nanoTime();
            ScreenPackets.poll(player);
            if (poll.stale(now)) {
                poll.reset(now);
                ScreenPackets.rotateSilently(player, CursorPoll.SENTINEL_YAW, CursorPoll.SENTINEL_PITCH);
            }
            long rest = Math.max(20_000_000L, (long) (3 * poll.frameMillis() * 1e6));
            if (!away && now - turnNanos > rest && (placedX != cursorX || placedY != cursorY || sceneBehind)) {
                lead.rest();
                List<PacketWrapper<?>> out = new ArrayList<>();
                placeArrow(out, cursorX, cursorY, true);
                if (sceneBehind) {
                    scene(out, 1);
                    sceneBehind = false;
                    sceneNanos = now;
                }
                wire.send(out);
            }
            if (instant) parkDue(now);
            try {
                pollTask = pollLoop.schedule(this::pollTick, poll.period(now), java.util.concurrent.TimeUnit.NANOSECONDS);
            } catch (RuntimeException closing) {
                pollTask = null;
            }
        }
    }

    /**
     * On the viewer's thread, while prediction draws ahead: a client sends nothing once the mouse stops, so this puts
     * the arrow back on the pointer when no move came for a while.
     */
    private void leadRest() {
        synchronized (input) {
            if (open && !away && System.currentTimeMillis() - lastTurn < LEAD_REST_MILLIS) {
                tasks.runAtEntityLater(player, 1, this::leadRest);
                return;
            }
            leadWatched.set(false);
            lead.rest();
            if (!open || away) return;
            List<PacketWrapper<?>> out = new ArrayList<>();
            cursor(out, 1);
            wire.send(out);
        }
    }

    /** The move cursor assist makes of the mouse's, in layout pixels. Holds {@link #input}. */
    private double[] assisted(double dx, double dy, double millis) {
        View now = view;
        double x = px(), y = py();
        double[] raw = {dx, dy};
        if (assistBarred(now, x, y)) return raw;
        Layout.Placed over = pick(now.targets(), x, y, pointedBox);
        if (over != null && !helped(now, over)) over = null;
        List<Layout.Placed> near = new ArrayList<>();
        if (over == null) {
            for (Layout.Placed box : now.targets()) {
                if (box.holds(x, y, CursorAssist.MAGNET_RANGE) && helped(now, box)) near.add(box);
            }
        }
        double[] move = CursorAssist.move(x, y, dx, dy, over, near, millis);
        // A bend never lands the pointer on what assist must stay off.
        return over == null && assistBarred(now, x + move[0], y + move[1]) ? raw : move;
    }

    /** Whether the point lies on a box marked to keep assist away, a dialog over one included. */
    private static boolean assistBarred(View view, double x, double y) {
        for (Layout.Placed box : view.barred()) {
            if (box.holds(x, y)) return true;
        }
        return false;
    }

    /** Whether assist may act for this box: a button, not a background, away from anything marked to keep it off. */
    private boolean helped(View view, Layout.Placed box) {
        return box.node().onClick() != null && !box.key().equals("~dim")
                && box.w() * box.h() <= screen.width() * screen.height() * CursorAssist.LARGEST_SHARE
                && !assistBarred(view, box.x() + box.w() / 2, box.y() + box.h() / 2);
    }

    /** The box a click with nothing clickable under it goes to by cursor assist's tolerance, {@code null} for none. */
    private Layout.Placed forgiven(List<Layout.Placed> targets, double x, double y) {
        String key;
        long at;
        synchronized (input) {
            key = leftKey;
            at = leftAt;
        }
        if (key == null || !ScreenPreferences.cursorAssist(player.getUniqueId())) return null;
        View now = view;
        for (Layout.Placed box : targets) {
            if (!box.key().equals(key)) continue;
            return helped(now, box) && CursorAssist.forgives(box, x, y, System.currentTimeMillis() - at) ? box : null;
        }
        return null;
    }

    /** Whether the box under the cursor changed; plays the hover tick. Holds {@link #input}. */
    private boolean pointerMoved() {
        Layout.Placed under = aimed(view.targets(), px(), py(), pointedBox);
        String now = under == null ? null : under.key();
        if (Objects.equals(now, pointed)) return false;
        if (under != null && under.node().onClick() != null && !now.equals("~dim")) {
            leftKey = null;
        } else if (pointedBox != null && pointedBox.node().onClick() != null && !pointedBox.key().equals("~dim")) {
            leftKey = pointedBox.key();
            leftAt = System.currentTimeMillis();
        }
        pointed = now;
        pointedBox = under;
        if (now != null && under.node().hover() != null) sound("ui.button.click", 0.15f, 2.0f);
        return true;
    }

    boolean confirmed(int teleportId) {
        synchronized (input) {
            if (recentreId == 0 || teleportId != recentreId) return false;
            lastPitch -= recentreBy;
            lastYaw -= recentreYaw;
            recentreId = 0;
            return true;
        }
    }

    /** The box with this node id as last laid out, for tests. */
    Layout.@Nullable Placed placedBox(String id) {
        for (Layout.Placed box : view.placed()) if (id.equals(box.node().id())) return box;
        return null;
    }

    /** The cursor in layout pixels, read once. */
    double[] pointer() {
        synchronized (input) {
            return new double[]{px(), py()};
        }
    }

    void click(boolean right) {
        if (!open || away || !inputs.take(System.nanoTime())) return;
        act(right);
    }

    /** A click already counted against the input budget. */
    private void act(boolean right) {
        if (!open || away) return;
        List<Layout.Placed> targets = view.targets();
        double[] at = pointer();
        boolean shift;
        boolean stayed;
        Layout.Placed lit;
        synchronized (input) {
            // With Shift held to close, a click while it is down is a shift-click, and the screen stays.
            stayed = closing != 0;
            shift = board ? shifting : sprinting || shifting && stayed;
            sneakClicked = true;
            closing = 0;
            lit = pointedBox;
        }
        if (stayed) closingChanged();
        // What is lit is what gets clicked, near the edge it stays lit past as well.
        Layout.Placed shown = aimed(targets, at[0], at[1], lit);
        Layout.Placed box = shown != null && (shown.node().onClick() != null || shift && shown.node().onShiftClick() != null)
                ? shown : Layout.under(targets, at[0], at[1],
                node -> node.onClick() != null || shift && node.onShiftClick() != null);
        // Just off the box that was lit, with no other to go to: the click was meant for it.
        if (box == null || box.key().equals("~dim")) {
            Layout.Placed kept = forgiven(targets, at[0], at[1]);
            if (kept != null) box = kept;
        }
        synchronized (input) {
            leftKey = null;
        }
        if (fitStep == 1 && (box == null || box.node().id() == null || !box.node().id().startsWith("~fit."))) {
            double x, y;
            synchronized (input) {
                x = cursorX;
                y = cursorY;
            }
            tasks.runAtEntity(player, () -> fitMeasured(x, y));
            return;
        }
        if (box == null) return;
        // The dimmer dismisses only from outside the overlay: a click on the overlay's own background is not one.
        if (box.key().equals("~dim") && Layout.under(targets, at[0], at[1], node -> true) != box) return;
        Consumer<ScreenEvent> handler = shift && box.node().onShiftClick() != null ? box.node().onShiftClick()
                : box.node().onClick();
        if (handler == box.node().onClick() && box.node().holdTicks() > 0) {
            // A held mouse button never reaches the server: say which key to hold instead.
            String key = box.node().key() == null || box.node().key().equals("space")
                    ? net.exylia.lib.text.Phrases.tr("Space") : box.node().key().toUpperCase(java.util.Locale.ROOT);
            sound("ui.button.click", 0.25f, 0.8f);
            toast(net.exylia.lib.text.Phrases.tr("Hold {0} to confirm", key));
            return;
        }
        ScreenEvent event = new ScreenEvent(this, right ? ScreenEvent.Kind.RIGHT : ScreenEvent.Kind.LEFT, 0,
                box.node().id(), null, shift);
        sound("ui.button.click", 0.35f, 1.4f);
        press(box.key());
        handle(handler, event);
    }

    /** Shows a box pressed for a moment (its {@code :active} style). */
    private void press(String key) {
        lastPress = System.currentTimeMillis();
        tasks.runAtEntity(player, () -> {
            synchronized (this) {
                if (!open || away) return;
                activeKey = key;
                resync = true;
                int mine = ++activeGen;
                tasks.runAtEntityLater(player, ACTIVE_TICKS, () -> {
                    synchronized (this) {
                        if (activeGen != mine || !open || away) return;
                        activeKey = null;
                        sync(false);
                    }
                });
            }
        });
    }

    void wheel(int slot) {
        int steps;
        synchronized (input) {
            steps = slot - heldSlot;
            if (steps > 4) steps -= 9;
            if (steps < -4) steps += 9;
            heldSlot = slot;
        }
        if (steps == 0 || !open || away || !inputs.take(System.nanoTime())) return;
        double[] at = pointer();
        Layout.Placed box = Layout.under(view.targets(), at[0], at[1], node -> node.onScroll() != null);
        if (box == null) return;
        handle(box.node().onScroll(), new ScreenEvent(this, ScreenEvent.Kind.SCROLL, steps, box.node().id()));
    }

    private int keysDown;

    /** Movement keys as bits (w, a, s, d, space): a key just pressed clicks the box bound to it, or moves the focus. */
    void keys(int down) {
        int pressed;
        int released;
        synchronized (input) {
            pressed = down & ~keysDown;
            released = keysDown & ~down;
            keysDown = down;
        }
        Hold held = hold;
        if (held != null && (released & held.bit()) != 0) endHold(held.gen(), false);
        if (pressed == 0 || !open || away || !inputs.take(System.nanoTime())) return;
        boolean sprint;
        synchronized (input) {
            sprint = sprinting;
        }
        // On a board a sprinting jump is only that.
        if ((pressed & 16) != 0 && sprint && !board) {
            sound("ui.button.click", 0.35f, 1.4f);
            tasks.runAtEntity(player, () -> {
                if (open() && confirm == null) settings(!settingsOpen);
            });
            return;
        }
        if (screen.navigate()) {
            if ((pressed & 16) != 0) {
                if (!holdPointed()) act(false);
                return;
            }
            for (int bit = 0; bit < 4; bit++) if ((pressed & 1 << bit) != 0) focus(bit);
            return;
        }
        // The hold box under the cursor takes Space from the box bound to it.
        if ((pressed & 16) != 0 && holdPointed()) pressed &= ~16;
        List<Layout.Placed> targets = view.targets();
        for (int bit = 0; bit < Compile.KEYS.size(); bit++) {
            if ((pressed & 1 << bit) == 0) continue;
            Layout.Placed box = bound(targets, Compile.KEYS.get(bit));
            if (box == null) continue;
            if (box.node().holdTicks() > 0) startHold(box, 1 << bit, false);
            else strike(box);
        }
    }

    /** The box a key clicks: the first bound to it, or among pagers the one of the list under the cursor. */
    private Layout.Placed bound(List<Layout.Placed> targets, String key) {
        Layout.Placed first = null;
        Node list = null;
        for (Layout.Placed box : targets) {
            if (!key.equals(box.node().key()) || box.node().onClick() == null) continue;
            if (first == null) {
                first = box;
                if (box.node().turns() == null) return box;
                double[] at = pointer();
                Layout.Placed under = Layout.under(targets, at[0], at[1], node -> node.onScroll() != null);
                if (under == null) return box;
                list = under.node();
            }
            if (box.node().turns() == list) return box;
        }
        return first;
    }

    /** Clicks a box from a key. */
    private void strike(Layout.Placed box) {
        sound("ui.button.click", 0.35f, 1.4f);
        press(box.key());
        handle(box.node().onClick(), new ScreenEvent(this, ScreenEvent.Kind.LEFT, 0, box.node().id()));
    }

    // ------------------------------------------------------------------
    // Hold to confirm (1.672.0)
    // ------------------------------------------------------------------

    /**
     * A hold in progress: the held box's layout key, the movement bit holding it, its colour, what it would run, and
     * whether the cursor chose the box.
     */
    private record Hold(String key, int bit, long gen, String colour, Object action, boolean pointed) {
    }

    private volatile Hold hold;
    private long holdGen;
    /** The hold a frame was last drawn with; guarded by {@code this}. */
    private long holdDrawn;

    /**
     * Space on the hold box under the cursor starts its hold, or is refused when the box is disabled; false when the
     * cursor is on none. Read from the current layout: a render may have changed what a still cursor is on.
     */
    private boolean holdPointed() {
        double x, y;
        Layout.Placed lit;
        synchronized (input) {
            x = px();
            y = py();
            lit = pointedBox;
        }
        List<Layout.Placed> targets = view.targets();
        Layout.Placed box = aimed(targets, x, y, lit);
        // A part of the button that only has a tooltip is still the button.
        if (box == null || box.node().onClick() == null) box = Layout.under(targets, x, y, node -> node.onClick() != null);
        if (box == null) return false;
        if (box.node().holdTicks() > 0) startHold(box, 16, true);
        else if (box.node().holdAction() != null) strike(box);
        else return false;
        return true;
    }

    /**
     * Whether a render took the held box away (gone, disabled, under an overlay), gave it something else to run, or
     * put another button under the cursor that was on it. Holds the lock.
     */
    private boolean holdMoved(List<Layout.Placed> laid, Hold held) {
        int from = Layout.overlayStart(laid);
        List<Layout.Placed> targets = from < 0 ? laid : laid.subList(from, laid.size());
        Layout.Placed box = null;
        for (Layout.Placed one : targets) {
            if (one.key().equals(held.key())) {
                box = one;
                break;
            }
        }
        if (box == null || box.node().onClick() == null || box.node().holdTicks() <= 0
                || !Objects.equals(box.node().holdAction(), held.action())) return true;
        // Not on the hold's first frame, when its own label may have resized the button.
        if (!held.pointed() || holdDrawn != held.gen()) return false;
        Layout.Placed before = underPointer();
        if (before == null || !before.key().equals(held.key())) return false;
        double[] at = pointer();
        Layout.Placed now = aimed(targets, at[0], at[1], hoveredBox);
        return now != null && now.node().onClick() != null && !now.key().equals(held.key());
    }

    /** Draws the held box's bar, growing over the hold, and runs the click when it is full. */
    private void startHold(Layout.Placed box, int bit, boolean pointed) {
        int ticks = box.node().holdTicks();
        long gen;
        synchronized (this) {
            if (hold != null) return;
            gen = ++holdGen;
            hold = new Hold(box.key(), bit, gen,
                    box.node().holdColour() != null ? box.node().holdColour() : "{primary}",
                    box.node().holdAction(), pointed);
            resync = true;
        }
        sound("ui.button.click", 0.25f, 1.0f);
        redraw();
        tasks.runAtEntityLater(player, ticks + 1, () -> endHold(gen, true));
    }

    /** Ends hold {@code gen}: let go early ({@code done} false) does nothing more; a full hold clicks the box. */
    private void endHold(long gen, boolean done) {
        Hold ended;
        synchronized (this) {
            ended = hold;
            if (ended == null || ended.gen() != gen) return;
            hold = null;
            resync = true;
        }
        Layout.Placed box = null;
        if (done && open()) {
            for (Layout.Placed one : view.targets()) {
                if (one.key().equals(ended.key())) {
                    box = one;
                    break;
                }
            }
        }
        if (box == null || box.node().onClick() == null) {
            redraw();
            return;
        }
        strike(box);
    }

    /**
     * Puts the held box's {@code holdLabel} in place of its first text. The box is found by its layout key, so one
     * without an id inside a repeat is still the right one: a layout of its own, only while a hold with a label runs.
     */
    static void holdLabel(Node root, String key, double width, double height) {
        if (!hasHoldLabel(root)) return;
        for (Layout.Placed box : Layout.lay(root, width, height)) {
            if (!box.key().equals(key)) continue;
            Node label = box.node().holdLabel();
            if (label == null) return;
            // A box of only words (<button>Go</button>) is itself the text: its words change, its box stays.
            if (box.node().kind() == Node.Kind.TEXT) {
                if (label.text() != null) box.node().swapText(label.text());
            } else {
                swapFirstText(box.node(), label);
            }
            return;
        }
    }

    private static boolean hasHoldLabel(Node node) {
        if (node.holdLabel() != null) return true;
        for (Node child : node.children()) if (hasHoldLabel(child)) return true;
        return false;
    }

    private static boolean swapFirstText(Node node, Node label) {
        List<Node> children = node.children();
        for (int i = 0; i < children.size(); i++) {
            if (children.get(i).kind() == Node.Kind.TEXT) {
                children.set(i, label);
                return true;
            }
            if (swapFirstText(children.get(i), label)) return true;
        }
        return false;
    }

    /**
     * The held box's bar: 2 px on its bottom edge, growing from 1 px to full width over the hold. It grows as an
     * animation from its left edge, not a width transition: a box inside an animated one (a pulsing button) is sent
     * where the animation puts it every step, which would jump a transition to its end. Holds the lock.
     */
    private void addHoldBar(List<Layout.Placed> laid, Hold held) {
        for (int i = 0; i < laid.size(); i++) {
            Layout.Placed box = laid.get(i);
            if (!box.key().equals(held.key())) continue;
            double h = Math.min(2, box.h());
            Node bar = Node.box().background(held.colour()).enter(Motion.Tween.NONE)
                    .animation(holdGrowth(box.w(), box.node().holdTicks()));
            laid.add(new Layout.Placed(bar, box.key() + "#hold", box.x(), box.y() + box.h() - h, box.w(), h,
                    box.depth() + 1, i, null));
            return;
        }
    }

    /** A bar {@code width} wide growing linearly from 1 px at its left edge to all of it over {@code ticks}. */
    static Motion.Keyframes holdGrowth(double width, int ticks) {
        double from = width <= 1 ? 1 : 1 / width;
        // Narrowed about its centre, then moved back so its left edge stays put.
        Motion.Transform start = new Motion.Transform(-width * (1 - from) / 2, 0, 1, from);
        return new Motion.Keyframes(List.of(new Motion.Frame(0, start), new Motion.Frame(1, Motion.Transform.NONE)),
                Math.max(1, ticks), Motion.Ease.LINEAR, false);
    }

    /**
     * Moves the cursor to the nearest clickable box that way (0 up, 1 left, 2 down, 3 right): the focus is the
     * cursor, so the hover, {@code :focus} and Space all follow it.
     */
    private void focus(int direction) {
        boolean moved;
        synchronized (input) {
            double x = px(), y = py();
            Layout.Placed best = null;
            double bestScore = Double.MAX_VALUE;
            for (Layout.Placed box : view.targets()) {
                if (box.node().onClick() == null || box.key().equals("~dim") || box.holds(x, y)) continue;
                double dx = box.x() + box.w() / 2 - x;
                double dy = box.y() + box.h() / 2 - y;
                double along = switch (direction) {
                    case 0 -> -dy;
                    case 1 -> -dx;
                    case 2 -> dy;
                    default -> dx;
                };
                double across = direction % 2 == 0 ? Math.abs(dx) : Math.abs(dy);
                // Only boxes that lie that way (within about 60 degrees): never a far box barely past the cursor.
                if (along <= 1 || across > along * 2) continue;
                double score = along + across * 2;
                if (score < bestScore) {
                    bestScore = score;
                    best = box;
                }
            }
            if (best == null) return;
            cursorX = (best.x() + best.w() / 2 - screen.width() / 2) * unit;
            cursorY = (screen.height() / 2 - best.y() - best.h() / 2) * unit;
            List<PacketWrapper<?>> out = new ArrayList<>();
            cursor(out, 2);
            wire.send(out);
            moved = pointerMoved();
        }
        if (moved && hoverQueued.compareAndSet(false, true)) tasks.runAtEntity(player, this::hoverMoved);
    }

    /** Sprint held: the next click is a shift-click. */
    void sprint(boolean down) {
        synchronized (input) {
            sprinting = down;
        }
    }

    /**
     * The viewer clicked in or closed their own inventory over a board: it closes, giving back what it hid there. Not for
     * an inventory that was already open when the board went up, until their client has put it away. Any thread.
     */
    void inventoryUsed() {
        if (shutPing != 0 && System.nanoTime() - shutAt < SHUT_NANOS) return;
        tasks.runAtEntity(player, () -> {
            if (board && open() && !away) close();
        });
    }

    void shift(boolean down) {
        if (board) {
            boolean closes;
            BoardSeat moved = null;
            synchronized (input) {
                if (down == shifting) return;
                shifting = down;
                closes = !down && !sneakClicked;
                sneakClicked = false;
                // The eyes drop with the sneak on the client at once; the server says so a tick later.
                double before = eyeHeight;
                eyeHeight = down ? before * 1.27 / 1.62 : before * 1.62 / 1.27;
                eyeY += eyeHeight - before;
                if (seat != null && !away) {
                    // The board sinks and rises with the eyes: a sneak-click lands on what was aimed at before the sneak.
                    seat = moved = seat.higher(eyeHeight - before);
                }
            }
            if (moved != null && standing) wire.move(moved);
            reaim();
            // A sneak with no click closes it, as it leaves a chest: with one, it was a shift-click.
            if (closes && open && !away && boardSettings().closeWithSneak()) tasks.runAtEntity(player, () -> {
                if (open() && !away) close();
            });
            return;
        }
        boolean pressed;
        boolean tap = ScreenSettings.get().closeWithShift();
        long gen = 0;
        boolean ended;
        synchronized (input) {
            pressed = down && !shifting;
            shifting = down;
            ended = !down && closing != 0;
            if (ended) closing = 0;
            if (pressed && !tap && open && !away) closing = gen = ++closingGen;
        }
        if (ended) closingChanged();
        if (!pressed || !open || away) return;
        // Shift closes the screen, from anywhere: going back is the Back button's (or the back action's) job.
        if (tap) {
            tasks.runAtEntity(player, () -> {
                if (open()) close();
            });
            return;
        }
        // Held: a bar fills along the bottom, and the screen closes only if Shift is still down when it is full.
        closingChanged();
        long held = gen;
        tasks.runAtEntityLater(player, CLOSE_HOLD_TICKS + 1, () -> {
            boolean still;
            synchronized (input) {
                still = closing == held;
                if (still) closing = 0;
            }
            if (still && open()) close();
        });
    }

    /** Draws or takes away the Shift hold's bar. */
    private void closingChanged() {
        synchronized (this) {
            resync = true;
        }
        redraw();
    }

    /** Whether a Shift hold is closing the screen now. */
    private boolean closingHeld() {
        synchronized (input) {
            return closing != 0;
        }
    }

    /** On the viewer's thread: closes the confirm or the dialog, then asks the screen to go back. */
    @Override
    public boolean back() {
        if (!open) return false;
        if (confirm != null) {
            confirm = null;
            renderNow();
            return true;
        }
        View now = view;
        if (now.overlayFrom() >= 0) {
            // The dialog is the box after its dimmer.
            int at = now.overlayFrom() + 1 < now.placed().size() ? now.overlayFrom() + 1 : now.overlayFrom();
            Consumer<ScreenSession> dismiss = now.placed().get(at).node().onDismiss();
            if (dismiss != null) {
                guarded(() -> dismiss.accept(this));
                renderNow();
                return true;
            }
        }
        java.util.function.Predicate<ScreenSession> onBack = screen.onBack();
        if (onBack != null) {
            boolean[] went = {false};
            guarded(() -> went[0] = onBack.test(this));
            if (went[0]) return true;
        }
        return false;
    }

    /** What the pointer can reach: only the overlay while one is open. Holds the lock. */
    private List<Layout.Placed> targets() {
        return overlayFrom < 0 ? placed : placed.subList(overlayFrom, placed.size());
    }

    /** On a network thread. A held chat line that answers the click just made also shows on the screen. */
    void answer(Component line) {
        if (System.currentTimeMillis() - lastPress > ANSWER_MILLIS || !open() || !plugin.isEnabled()) return;
        tasks.runAtEntity(player, () -> {
            // The line is the same news as a result on the frame, and would sit on top of it; it still arrives on close.
            if (!"".equals(String.valueOf(state.getOrDefault(net.exylia.lib.screen.GameFrame.RESULT, "")))) return;
            toastLine(line, null);
        });
    }

    @Override
    public void toast(@NotNull String text) {
        toast(null, text);
    }

    @Override
    public void toast(@Nullable String tone, @NotNull String text) {
        toastLine(net.exylia.lib.text.Text.of(text).build(), tone);
    }

    private void toastLine(Component text, @Nullable String tone) {
        boolean links = net.exylia.lib.input.Links.showable(player, text);
        long millis = links ? LINK_TOAST_MILLIS : TOAST_MILLIS;
        synchronized (this) {
            toasts.add(new Toast(text, tone, System.currentTimeMillis() + millis, ++toastSeq, links));
            while (toasts.size() > MAX_TOASTS) toasts.remove(0);
            toastVersion++;
        }
        if ("success".equals(tone)) sound("entity.experience_orb.pickup", 0.3f, 1.6f);
        else if ("error".equals(tone)) {
            sound("entity.villager.no", 0.35f, 1f);
            ScreenRuntime.heard(player);
        }
        redraw();
        if (open() && plugin.isEnabled()) tasks.runAtEntityLater(player, millis / 50 + 1, this::redraw);
    }

    /** Runs a handler on the viewer's thread, then renders once, taking along the redraws its set() calls asked for. */
    private void handle(Consumer<ScreenEvent> handler, ScreenEvent event) {
        tasks.runAtEntity(player, () -> {
            if (!open()) return;
            Consumer<ScreenSession> input = screen.onInput();
            if (input != null) guarded(() -> input.accept(this));
            // Where the plugin asked for the board, closeInventory() in any click closes it, as it always has; anywhere else
            // only one written for a chest does, so a plugin that knows nothing of boards behaves as at the eyes.
            if (board && asked) ScreenRuntime.asChest(player.getUniqueId(), () -> guarded(() -> handler.accept(event)));
            else guarded(() -> handler.accept(event));
            if (!open()) return;
            // One render a tick at most: a burst of handlers in the same tick shares the coalesced redraw.
            if (System.nanoTime() - renderedAt < 50_000_000L) redraw();
            else renderNow();
        });
    }


    private void guarded(Runnable task) {
        try {
            task.run();
        } catch (RuntimeException failure) {
            plugin.getLogger().log(Level.WARNING, "A screen handler failed for " + player.getName(), failure);
        }
    }

    private void sound(String key, float volume, float pitch) {
        tasks.runAtEntity(player, () -> player.playSound(player.getLocation(), key, SoundCategory.MASTER, volume, pitch));
    }

}
