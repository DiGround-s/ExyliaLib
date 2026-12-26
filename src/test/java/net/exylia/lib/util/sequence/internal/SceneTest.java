package net.exylia.lib.util.sequence.internal;

import net.exylia.lib.FakePlayer;
import net.exylia.lib.FakeServer;
import net.exylia.lib.display.DisplayKeyframe;
import net.exylia.lib.display.DisplayModel;
import net.exylia.lib.display.DisplayMotion;
import net.exylia.lib.display.Rotation;
import net.exylia.lib.display.internal.DisplayRuntime;
import net.exylia.lib.display.internal.DisplaySink;
import net.exylia.lib.task.Tasks;
import net.exylia.lib.util.sequence.Sequence;
import net.exylia.lib.util.sequence.SequenceFactory;
import net.exylia.lib.util.sequence.SequenceRun;
import net.exylia.lib.util.sequence.SequenceStep;
import net.exylia.lib.util.sequence.SequenceTarget;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@code [SCENE]}: what a file says, where its pieces end up and what a run leaves behind. */
class SceneTest {

    /** Two posts either side, a blade that falls between them and a sign in front that shows up late. */
    private static final String FRAME = """
            length: 2
            bones:
              frame:
                size: '0 1 | 1.8 1 | 2 0 back_in'
              post:
                parent: frame
                copies: 2
                radius: 0.86
                angle: 90
                move: '0 0,-3.4,0 | 0.4 0,0,0 back_out'
                cubes:
                  - 'stone 0.2x3x0.2 at 0,1.5,0'
              sign:
                parent: frame
                pivot: 0,1,0.7
                size: '0 0 | 1 0 | 1.2 1'
                cubes:
                  - 'item:red_concrete 0.8x0.03x0.11 rot 0,45,0 glow #55ff55'
            """;

    private final Map<Integer, List<Object[]>> sent = new HashMap<>();
    private final List<Integer> destroyed = new ArrayList<>();
    private World world;
    private Plugin plugin;
    @TempDir
    Path folder;

    @BeforeEach
    void setUp() throws Exception {
        FakeServer.install();
        FakeServer.reset();
        world = FakeServer.newWorld("scene");
        plugin = FakeServer.newPlugin("Scenic", folder.toFile());
        FakeServer.plugins(plugin);
        int[] next = {1};
        hooks(System::currentTimeMillis, () -> next[0]++, (DisplaySink) Proxy.newProxyInstance(
                SceneTest.class.getClassLoader(), new Class<?>[]{DisplaySink.class}, (proxy, method, args) -> {
                    if (method.getName().equals("spawn")) {
                        sent.computeIfAbsent((Integer) args[1], id -> new ArrayList<>()).add(args);
                    } else if (method.getName().equals("destroy")) {
                        destroyed.add((Integer) args[1]);
                    }
                    return null;
                }));
    }

    @AfterEach
    void tearDown() throws Exception {
        DisplayRuntime.releaseAll();
        hooks(null, null, null);
        FakeServer.reset();
    }

    private static void hooks(LongSupplier clock, DisplayRuntime.EntityIds ids, DisplaySink sink) throws Exception {
        var hooks = DisplayRuntime.class.getDeclaredMethod("testHooks", LongSupplier.class, DisplayRuntime.EntityIds.class,
                DisplaySink.class);
        hooks.setAccessible(true);
        hooks.invoke(null, clock, ids, sink);
    }

    private static Scene read(String yaml) {
        YamlConfiguration file = new YamlConfiguration();
        try {
            file.loadFromString(yaml);
        } catch (InvalidConfigurationException broken) {
            throw new AssertionError(broken);
        }
        return Scene.read(file);
    }

    private static SceneFolder.Ready ready(String yaml) {
        return SceneFolder.ready(read(yaml), cube -> DisplayModel.text(Component.text(cube.what())));
    }

    private static String wrong(String yaml) {
        return assertThrows(IllegalArgumentException.class, () -> read(yaml)).getMessage();
    }

    private static String bone(String body) {
        return "length: 1\nbones:\n  a:\n    cubes: ['stone 1x1x1']\n    " + body + "\n";
    }

    // ---------------------------------------------------------------- the file

    @Test
    @DisplayName("a mistake is named: the bone, the channel and the value")
    void mistakesAreNamed() {
        assertEquals("bone \"a\": move: there is no curve called \"bakc_out\"", wrong(bone("move: '0 0 | 1 1 bakc_out'")));
        assertTrue(wrong(bone("turn: '1 0 | 0.5 1'")).contains("0.5 is not after"));
        assertTrue(wrong(bone("radius: wide")).contains("radius: \"wide\" is not a number"));
        assertTrue(wrong(bone("pivot: 1,NaN,2")).contains("is not a number"));
        assertTrue(wrong(bone("parent: a")).contains("hangs from itself"));
        assertTrue(wrong(bone("parent: b")).contains("no bone \"b\""));
        assertTrue(wrong(bone("copies: 0")).contains("copies"));
        assertTrue(wrong("length: 900\nbones:\n  a:\n    cubes: ['stone 1x1x1']").contains("length"));
        assertTrue(wrong("bones:\n  a:\n    cubes: ['stone 1x1x1 glow red']").contains("glow"));
        assertTrue(wrong("length: 1\nbones:\n  a:\n    copies: 2").contains("no cubes"));
    }

    @Test
    @DisplayName("copies of copies count towards the ceiling, however many there are")
    void copiesCount() {
        String nested = "length: 1\nbones:\n  a:\n    copies: %d\n  b:\n    parent: a\n    copies: 10\n    cubes: ['stone 1x1x1']";
        assertEquals(90, SceneSolver.solve(read(nested.formatted(9))).size());
        assertTrue(wrong(nested.formatted(10)).contains("100 pieces"));
    }

    @Test
    @DisplayName("a file that is wrong is told by name and the others are still read")
    void oneBadFile() throws IOException {
        Files.writeString(folder.resolve("Good.yml"), FRAME);
        Files.writeString(folder.resolve("bad.yml"), "bones: [");
        File[] files = {folder.resolve("Good.yml").toFile(), folder.resolve("bad.yml").toFile()};
        List<String> problems = new ArrayList<>();

        SceneFolder.Loaded loaded = SceneFolder.load(files, 1, cube -> DisplayModel.text(Component.empty()), problems::add);

        assertEquals(java.util.Set.of("good"), loaded.scenes().keySet());
        assertEquals(1, problems.size());
        assertTrue(problems.getFirst().startsWith("scenes/bad.yml was skipped: "), problems.getFirst());
    }

    @Test
    @DisplayName("a line naming a scene that is missing or broken costs only itself, and a fixed file is read again")
    void badLines() throws IOException {
        Path file = Files.createDirectories(folder.resolve("scenes")).resolve("broken.yml");
        Files.writeString(file, "length: 1");
        List<String> problems = new ArrayList<>();
        SequenceCompiler compiler = new SequenceCompiler(Map.of(), (line, problem) -> problems.add(problem), "Scenic");

        List<SequenceStep> steps = compiler.compile(List.of("[SCENE] nothing", "[SCENE] broken", "[SCENE]", "[DELAY] 1"));

        assertEquals(1, steps.size());
        assertEquals(3, problems.size());
        assertTrue(problems.get(0).contains("no scene called \"nothing\""));
        assertEquals("scenes/broken.yml: it has no bones", problems.get(1));

        Files.writeString(file, "length: 1\nbones: {}");
        problems.clear();
        compiler.compile(List.of("[SCENE] broken"));
        assertEquals(List.of("scenes/broken.yml: it has no cubes"), problems);
        assertTrue(SequenceCompiler.isBuiltIn("SCENE"));
    }

    // -------------------------------------------------------------- the motion

    @Test
    @DisplayName("the poses kept are enough: what the client draws stays on the path at every tick")
    void thinningKeepsThePath() {
        Scene scene = read(FRAME);
        Scene.Bone post = scene.bones().get(1);
        List<SceneSolver.Piece> pieces = SceneSolver.solve(scene);
        assertEquals(3, pieces.size());
        List<DisplayKeyframe> kept = pieces.get(1).motion().poses();
        assertTrue(kept.size() < 25, "nothing was left out: " + kept.size());
        int[] secondCopy = {1, 0};
        for (int next = 1; next < kept.size(); next++) {
            DisplayKeyframe from = kept.get(next - 1);
            DisplayKeyframe to = kept.get(next);
            for (long at = from.atMillis(); at <= to.atMillis(); at += SceneSolver.TICK) {
                double share = (at - from.atMillis()) / (double) (to.atMillis() - from.atMillis());
                DisplayKeyframe drawn = SceneSolver.drawn(from, to, share, true);
                DisplayKeyframe real = SceneSolver.pose(scene, post, secondCopy, post.cubes().getFirst(), at);
                assertEquals(real.x(), drawn.x(), 0.016);
                assertEquals(real.y(), drawn.y(), 0.016);
                assertEquals(real.scaleY(), drawn.scaleY(), 0.016);
            }
        }
    }

    @Test
    @DisplayName("a piece is sent when it starts to show, not before")
    void sentWhenSeen() {
        assertEquals(1000, SceneSolver.solve(read(FRAME)).get(2).from());
    }

    @Test
    @DisplayName("a loop is one cycle long and never ends by itself")
    void loops() {
        SceneStep step = new SceneStep("Scenic", ready("loop: true\n" + FRAME), 1, 0, true, false);
        Sequence sequence = SequenceFactory.sequence(List.of(step));

        assertTrue(sequence.isEndless());
        assertEquals(2000, sequence.durationMillis());
        SceneFolder.Ready scene = ready("loop: true\n" + FRAME);
        assertEquals(2000, SceneStep.turned(scene.parts().getFirst().motion(), Rotation.NONE, 0.5).cycleMillis());
    }

    // ----------------------------------------------------------------- playing

    private SequenceRun play(SceneStep step, SequenceTarget target) {
        SequenceRun run = SequenceFactory.run(Tasks.of(plugin), () -> { });
        step.play(target, run);
        return run;
    }

    /** Where a piece spawned: its place in the world. */
    private double[] where(int id) {
        Location at = (Location) sent.get(id).getFirst()[3];
        DisplayKeyframe pose = (DisplayKeyframe) sent.get(id).getFirst()[4];
        assertEquals(0, at.getYaw(), "the client would turn it a second time");
        return new double[]{at.getX() + pose.x(), at.getY() + pose.y(), at.getZ() + pose.z()};
    }

    @Test
    @DisplayName("from north, south, east and west the figure turns whole and its front looks at the killer")
    void facesTheKiller() {
        String still = """
                length: 1
                bones:
                  side:
                    copies: 2
                    radius: 1
                    angle: 90
                    cubes: ['stone 0.2x1x0.2']
                  front:
                    pivot: 0,1,2
                    cubes: ['stone 1x1x0.1']
                """;
        for (int[] side : new int[][]{{0, -5}, {0, 5}, {5, 0}, {-5, 0}}) {
            sent.clear();
            Location at = new Location(world, 10, 64, 10, 77, 30);
            Player killer = new FakePlayer("Killer").at(at.clone().add(side[0], 0, side[1])).player();
            FakeServer.online(killer);

            play(new SceneStep("Scenic", ready(still), 1, 0, true, false), SequenceTarget.at(at).by(killer));

            List<double[]> places = sent.keySet().stream().sorted().map(this::where).toList();
            assertEquals(3, places.size());
            double[] front = places.get(2);
            assertEquals(10 + side[0] / 5.0 * 2, front[0], 1e-4);
            assertEquals(65, front[1], 1e-4);
            assertEquals(10 + side[1] / 5.0 * 2, front[2], 1e-4);
            for (double[] post : places.subList(0, 2)) {
                assertEquals(1, Math.hypot(post[0] - 10, post[2] - 10), 1e-4);
                assertEquals(Math.sqrt(1 + 4 + 1), Math.sqrt(Math.pow(post[0] - front[0], 2)
                        + Math.pow(post[1] - front[1], 2) + Math.pow(post[2] - front[2], 2)), 1e-4, "it came apart");
            }
            int last = sent.keySet().stream().mapToInt(Integer::intValue).max().orElseThrow();
            Rotation turned = ((DisplayKeyframe) sent.get(last).getFirst()[4]).rotation();
            float[] forward = turned.apply(new float[]{0, 0, 1});
            assertEquals(side[0] / 5.0, forward[0], 1e-4);
            assertEquals(side[1] / 5.0, forward[2], 1e-4);
        }
    }

    @Test
    @DisplayName("cancelled halfway, every piece on screen goes and the ones still to come never do")
    void cancelLeavesNothing() {
        Location at = new Location(world, 0, 64, 0);
        Player killer = new FakePlayer("Killer").at(at.clone().add(0, 0, 4)).player();
        FakeServer.online(killer);
        SequenceRun run = play(new SceneStep("Scenic", ready(FRAME), 1, 0, true, false), SequenceTarget.at(at).by(killer));
        assertEquals(2, sent.size());

        run.cancel();
        FakeServer.tick(60);

        assertEquals(2, sent.size(), "the late piece was shown after the cancel");
        assertEquals(sent.keySet(), new java.util.HashSet<>(destroyed));
    }

    @Test
    @DisplayName("the late piece shows on its tick, and only to whoever the target lets see it")
    void lateAndPrivate() {
        Location at = new Location(world, 0, 64, 0);
        Player killer = new FakePlayer("Killer").at(at.clone().add(0, 0, 4)).player();
        Player other = new FakePlayer("Other").at(at.clone().add(0, 0, 3)).player();
        FakeServer.online(killer, other);
        play(new SceneStep("Scenic", ready(FRAME), 1, 0, true, false), SequenceTarget.at(at).by(killer).onlyTo(killer));

        FakeServer.tick(19);
        assertEquals(2, sent.size());
        FakeServer.tick(2);
        assertEquals(3, sent.size());
        sent.values().forEach(spawns -> assertEquals(List.of(killer), spawns.getFirst()[0]));
    }

    @Test
    @DisplayName("a figure that follows rides the killer, with its floor at their feet")
    void follows() {
        Location at = new Location(world, 0, 64, 0);
        Player killer = new FakePlayer("Killer").at(at.clone().add(0, 0, 4)).player();
        FakeServer.online(killer);
        play(new SceneStep("Scenic", ready(FRAME), 1, 0, true, true), SequenceTarget.at(at).by(killer));

        assertEquals(2, sent.size());
        for (List<Object[]> spawns : sent.values()) {
            assertEquals(4, ((Location) spawns.getFirst()[3]).getZ(), 1e-6);
            assertEquals(-3.4 + 1.5 - killer.getHeight(), ((DisplayKeyframe) spawns.getFirst()[4]).y(), 1e-4);
        }
    }

    @Test
    @DisplayName("a miniature shrinks whole, and what is still underground is not drawn on the table")
    void miniature() {
        DisplayMotion post = ready(FRAME).parts().getFirst().motion();
        DisplayMotion small = SceneStep.turned(post, Rotation.NONE, 0.5);

        assertEquals(0, small.poses().getFirst().scaleY(), "it starts buried");
        for (DisplayKeyframe pose : small.poses()) {
            assertTrue(pose.y() - pose.scaleY() / 2 >= -1e-4, "below the table at " + pose.atMillis());
        }
        DisplayKeyframe standing = small.poses().stream().filter(pose -> pose.atMillis() >= 400).findFirst().orElseThrow();
        assertEquals(0.43, Math.abs(standing.x()), 0.02);
        assertEquals(1.5, standing.scaleY(), 0.02);
        assertFalse(SceneStep.turned(post, Rotation.NONE, 1).poses().getFirst().scaleY() == 0, "at full size the ground hides it");
    }
}
