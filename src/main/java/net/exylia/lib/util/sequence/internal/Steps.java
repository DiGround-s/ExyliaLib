package net.exylia.lib.util.sequence.internal;

import net.exylia.lib.camera.CameraHandle;
import net.exylia.lib.camera.CameraShot;
import net.exylia.lib.camera.internal.CameraRuntime;
import net.exylia.lib.effect.internal.HarmlessFireworks;
import net.exylia.lib.npc.NpcHandle;
import net.exylia.lib.npc.NpcModel;
import net.exylia.lib.npc.NpcMotion;
import net.exylia.lib.npc.internal.NpcRuntime;
import net.exylia.lib.ragdoll.RagdollMotion;
import net.exylia.lib.ragdoll.RagdollHandle;
import net.exylia.lib.ragdoll.RagdollModel;
import net.exylia.lib.ragdoll.internal.RagdollBuilder;
import net.exylia.lib.task.TaskHandle;
import net.exylia.lib.text.Text;
import net.exylia.lib.util.sequence.SequenceRun;
import net.exylia.lib.util.sequence.SequenceStep;
import net.exylia.lib.util.sequence.SequenceTarget;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.entity.Firework;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * The steps that are not shapes.
 *
 * <p>Each is a small immutable record holding what its line resolved to. They
 * are grouped here because individually they are a handful of lines each, and a
 * file per token would be twenty files that say almost nothing.
 */
final class Steps {

    private Steps() {
    }

    /**
     * A shot of whatever the sequence is doing, shown to whoever it is about.
     *
     * <p>Only ever the one or two players the line names. An effect is played
     * for everybody within its radius, and taking the eyes of thirty people
     * standing near a kill would be a line nobody could write safely: the
     * audience of a sequence and the subject of a camera are different things,
     * and this is the step where that distinction matters most.
     *
     * <p>Its trail is the length of the shot, so a preview does not give the
     * player back while they are still inside it.
     */
    record Camera(Plugin plugin, CameraShot shot, Camera.Who who) implements SequenceStep {

        /** Whose eyes a shot takes. */
        enum Who {

            /** Whoever caused the sequence: the killer, or the player who asked. */
            SOURCE,

            /** Whoever it happened to, when that is a player. */
            TARGET,

            /** Both of them, through one camera and therefore one framing. */
            BOTH
        }

        @Override
        public void play(@NotNull SequenceTarget target, @NotNull SequenceRun run) {
            List<Player> viewers = new java.util.ArrayList<>(2);
            if (who != Who.TARGET && target.source() != null) {
                viewers.add(target.source());
            }
            if (who != Who.SOURCE && target.target() instanceof Player subject
                    && !viewers.contains(subject)) {
                viewers.add(subject);
            }
            if (viewers.isEmpty()) {
                return;
            }
            CameraHandle camera = CameraRuntime.play(plugin, shot, target.location(), viewers);
            if (camera == null) {
                return;
            }
            // Owned by the run as well as by the camera module, the same way a
            // body is. A sequence that is called off mid-shot — a preview the
            // player closed, an emote somebody was hit out of — has to give
            // those eyes back with it, and the module's own end is the end of
            // the shot rather than the end of the sequence.
            run.owns(new TaskHandle() {
                @Override
                public void cancel() {
                    camera.stop();
                }

                @Override
                public boolean isCancelled() {
                    return !camera.isRunning();
                }

                @Override
                public boolean isRepeating() {
                    return false;
                }
            });
        }

        @Override
        public long trailMillis() {
            return shot.durationMillis();
        }

        @Override
        public boolean isEndless() {
            return shot.loops();
        }
    }

    /**
     * How close the source has to be to the body for there to be no direction
     * at all between them, in blocks squared. Ten centimetres.
     */
    private static final double SAME_SPOT = 0.01;

    /**
     * Turns a body towards whoever caused the effect.
     *
     * <p>Facing whoever did it is the difference between a body and a body that
     * was looking at something, which is why {@code face:} is on by default.
     *
     * <h2>Unless they are the same person</h2>
     * A self effect — an emote, a rank flourish, anything played with
     * {@code SequenceTarget.of(player)} — has the source standing exactly where
     * the body is drawn. There is no direction between a point and itself, and
     * {@code atan2(0, 0)} is zero, which is due south: every emote on the server
     * faced south whatever the player was looking at, while the camera filming
     * it orbited the direction they really faced. The two disagreed by however
     * far from south the player happened to be standing.
     *
     * <p>The location already carries the right yaw in that case, because it
     * came from the player. So the answer is to leave it alone rather than to
     * overwrite it with a degenerate angle.
     *
     * @param where  the body's location, turned in place
     * @param source whoever caused it, or {@code null}
     */
    static void faceSource(@NotNull Location where, @Nullable Player source) {
        if (source == null) {
            return;
        }
        Location from = source.getLocation();
        double dx = where.getX() - from.getX();
        double dz = where.getZ() - from.getZ();
        if (dx * dx + dz * dz < SAME_SPOT) {
            return;
        }
        where.setYaw((float) Math.toDegrees(Math.atan2(dx, -dz)));
    }

    /** A burst of particles at the anchor. */
    record Particles(ParticlePaint paint, double yShift) implements SequenceStep {
        @Override
        public void play(@NotNull SequenceTarget target, @NotNull SequenceRun run) {
            List<Player> observers = target.observers();
            if (observers.isEmpty()) {
                return;
            }
            Location where = yShift == 0.0
                    ? target.location()
                    : target.location().clone().add(0, yShift * target.scale(), 0);
            paint.forPlay(target).draw(observers, where);
        }
    }

    /**
     * A sound at the anchor.
     *
     * <p>Held as its key rather than as a {@code Sound}: the enum's constants
     * move between versions and several of them stopped being enum constants at
     * all, while the key is what the client actually receives. It is also what
     * lets a resource pack's own sound be written in a file.
     */
    record Noise(String key, float volume, float pitch) implements SequenceStep {
        @Override
        public void play(@NotNull SequenceTarget target, @NotNull SequenceRun run) {
            Location where = target.location();
            for (Player observer : target.observers()) {
                observer.playSound(where, key, volume, pitch);
            }
        }
    }

    /**
     * The camera of everyone near it tilts, as if they had been hit.
     *
     * <p>Only the observers the line already has, narrowed to its own radius:
     * a player who turned effects off is not shaken either. The strength is
     * the viewer's own damage-tilt setting, never ours.
     */
    record Shake(double radius) implements SequenceStep {
        @Override
        public void play(@NotNull SequenceTarget target, @NotNull SequenceRun run) {
            net.exylia.lib.packet.internal.ScreenShake.shake(target.location(), target.observers(), radius);
        }
    }

    /**
     * The look and sound of a lightning strike, without the strike.
     *
     * <p>No entity, no fire, no damage: a flash, sparks and thunder. What every
     * cosmetic actually wants, and what makes it safe to play in a lobby.
     */
    record Lightning(float volume, float pitch) implements SequenceStep {
        @Override
        public void play(@NotNull SequenceTarget target, @NotNull SequenceRun run) {
            List<Player> observers = target.observers();
            if (observers.isEmpty()) {
                return;
            }
            Location at = target.location();
            double scale = target.scale();
            Location above = at.clone().add(0, 1.5 * scale, 0);
            // Newer servers made the flash colourable and refuse it without one.
            Object flash = ParticlePaint.FLASH == null ? null
                    : ParticlePaint.dataFor(ParticlePaint.FLASH, Color.WHITE, 1f, null);
            for (Player observer : observers) {
                if (ParticlePaint.FLASH != null) {
                    observer.spawnParticle(ParticlePaint.FLASH, at, 1, 0, 0, 0, 0, flash);
                }
                if (ParticlePaint.SPARK != null) {
                    observer.spawnParticle(ParticlePaint.SPARK, above, 60, 0.3 * scale, 1.5 * scale, 0.3 * scale,
                            0.3 * scale);
                }
                observer.playSound(at, "entity.lightning_bolt.thunder", volume, pitch);
            }
        }
    }

    /** A firework that goes off where it is told, with nothing left behind. */
    record Fireworks(Color colour, Color fade, @Nullable String colourRaw, @Nullable String fadeRaw,
                     FireworkEffect.Type type, boolean trail, boolean flicker, int power)
            implements SequenceStep {
        @Override
        public void play(@NotNull SequenceTarget target, @NotNull SequenceRun run) {
            Location at = target.location();
            if (at.getWorld() == null) {
                return;
            }
            FireworkEffect effect = FireworkEffect.builder()
                    .withColor(Args.colourFor(target, colourRaw, colour))
                    .withFade(Args.colourFor(target, fadeRaw, fade))
                    .with(type)
                    .trail(trail)
                    .flicker(flicker)
                    .build();
            if (net.exylia.lib.display.internal.DisplayRuntime.isSupported()) {
                // A packet, so it goes off only for whoever the sequence is
                // for: a player who turned effects off, or who is outside the
                // radius, sees and hears nothing.
                net.exylia.lib.display.internal.DisplayRuntime.firework(target.observers(), at,
                        List.of(effect));
                return;
            }
            Firework firework = at.getWorld().spawn(at, Firework.class);
            HarmlessFireworks.tag(firework);
            FireworkMeta meta = firework.getFireworkMeta();
            meta.addEffect(effect);
            meta.setPower(power);
            firework.setFireworkMeta(meta);
            // Detonating in the same tick, rather than a task 50ms later: the
            // entity never ticks, never moves, never needs hiding from distant
            // players, and cannot be left behind by a cancelled sequence. The
            // tag above is what keeps the explosion from hurting anybody.
            firework.detonate();
        }
    }

    /** A console command, with the anchor's coordinates available to it. */
    record Command(String template) implements SequenceStep {
        @Override
        public void play(@NotNull SequenceTarget target, @NotNull SequenceRun run) {
            Location at = target.location();
            Player source = target.source();
            String command = template
                    .replace("{player}", source != null ? source.getName() : "")
                    .replace("{world}", at.getWorld() != null ? at.getWorld().getName() : "")
                    .replace("{x}", String.valueOf(at.getBlockX()))
                    .replace("{y}", String.valueOf(at.getBlockY()))
                    .replace("{z}", String.valueOf(at.getBlockZ()));
            run.scheduler().run(() ->
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command));
        }
    }

    /** A potion effect on whatever the sequence happened to. */
    record Potion(PotionEffectType type, int durationTicks, int amplifier,
                  boolean ambient, boolean particles, boolean icon) implements SequenceStep {
        @Override
        public void play(@NotNull SequenceTarget target, @NotNull SequenceRun run) {
            if (!(target.target() instanceof LivingEntity living)) {
                return;
            }
            run.scheduler().runAtEntity(living, () -> living.addPotionEffect(new PotionEffect(
                    type, durationTicks, amplifier, ambient, particles, icon)));
        }
    }

    /**
     * Who a line of text reaches.
     *
     * <p>{@code source} unless the line says otherwise, which is what every file
     * before 1.272.0 got. {@code nearby} is the sequence's own audience &mdash;
     * the observers within its radius, narrowed by its visibility rule &mdash;
     * and {@code all} is every player online, for an announcement a reveal
     * makes to the whole server.
     */
    enum Readers {
        SOURCE, TARGET, BOTH, NEARBY, ALL;

        static @Nullable Readers of(@NotNull String name) {
            return switch (name.trim().toLowerCase(java.util.Locale.ROOT)) {
                case "source", "{source}", "killer", "{killer}", "player", "self" -> SOURCE;
                case "target", "{target}", "victim", "{victim}" -> TARGET;
                case "both", "{both}" -> BOTH;
                case "nearby", "observers", "audience", "viewers" -> NEARBY;
                case "all", "everyone", "server" -> ALL;
                default -> null;
            };
        }

        List<Player> of(SequenceTarget target) {
            return switch (this) {
                case NEARBY -> target.observers();
                case ALL -> List.copyOf(Bukkit.getOnlinePlayers());
                default -> {
                    List<Player> readers = new java.util.ArrayList<>(2);
                    if (this != TARGET && target.source() != null) {
                        readers.add(target.source());
                    }
                    if (this != SOURCE && target.target() instanceof Player subject
                            && !readers.contains(subject)) {
                        readers.add(subject);
                    }
                    yield readers;
                }
            };
        }
    }

    /** A title, on whoever the line says; the source unless it says otherwise. */
    record TitleStep(String title, String subtitle, long fadeIn, long stay, long fadeOut,
                     Readers who) implements SequenceStep {

        TitleStep(String title, String subtitle, long fadeIn, long stay, long fadeOut) {
            this(title, subtitle, fadeIn, stay, fadeOut, Readers.SOURCE);
        }

        @Override
        public void play(@NotNull SequenceTarget target, @NotNull SequenceRun run) {
            String top = target.fill(title);
            String bottom = target.fill(subtitle);
            net.kyori.adventure.title.Title.Times times = net.kyori.adventure.title.Title.Times.times(
                    java.time.Duration.ofMillis(fadeIn),
                    java.time.Duration.ofMillis(stay),
                    java.time.Duration.ofMillis(fadeOut));
            for (Player reader : who.of(target)) {
                // Through Text, so a title in a sequence follows the palette and
                // resolves placeholders like every other message. Commons used
                // the legacy serialiser here, so {primary} arrived on screen
                // literally.
                reader.showTitle(net.kyori.adventure.title.Title.title(
                        Text.of(top).forPlayer(reader).build(),
                        Text.of(bottom).forPlayer(reader).build(), times));
            }
        }
    }

    /** An action bar, on whoever the line says; the source unless it says otherwise. */
    record ActionBarStep(String text, Readers who) implements SequenceStep {

        ActionBarStep(String text) {
            this(text, Readers.SOURCE);
        }

        @Override
        public void play(@NotNull SequenceTarget target, @NotNull SequenceRun run) {
            String line = target.fill(text);
            for (Player reader : who.of(target)) {
                reader.sendActionBar(Text.of(line).forPlayer(reader).build());
            }
        }
    }

    /** An advancement toast, to whoever the line says; the source unless it says otherwise. */
    record Toast(org.bukkit.Material icon, net.exylia.lib.toast.Toasts.Frame frame, String text, Readers who)
            implements SequenceStep {

        @Override
        public void play(@NotNull SequenceTarget target, @NotNull SequenceRun run) {
            String line = target.fill(text);
            for (Player reader : who.of(target)) {
                net.exylia.lib.toast.Toasts.send(reader, icon, line, frame);
            }
        }
    }

    /**
     * A line of chat, to whoever the line says; the source unless it says
     * otherwise.
     *
     * <p>The one thing ExyliaCommons' effect entries could do that a sequence
     * could not. Centring is {@code Text}'s, through the same {@code <center>}
     * tag every other message in the ecosystem uses, so there is no flag here.
     */
    record Message(String text, Readers who, @Nullable String owner) implements SequenceStep {

        Message(String text) {
            this(text, Readers.SOURCE, null);
        }

        Message(String text, Readers who) {
            this(text, who, null);
        }

        @Override
        public void play(@NotNull SequenceTarget target, @NotNull SequenceRun run) {
            String line = target.fill(text);
            // The prefix of the plugin whose file the line is in, as Text.from
            // would give it: a journey's "[MESSAGE] %prefix% ..." is that plugin's.
            if (owner != null) {
                line = net.exylia.lib.text.Prefixes.fill(line, net.exylia.lib.text.Prefixes.get(owner));
            }
            for (Player reader : who.of(target)) {
                reader.sendMessage(Text.of(line).forPlayer(reader).build());
            }
        }
    }

    /**
     * A player-shaped body, left where the sequence happened.
     *
     * <p>The one step that draws a person. Everything else in this module is
     * light or objects; a body is the thing that makes a death read as having
     * happened to somebody in particular.
     *
     * <p>Whose face it wears is decided when the sequence plays rather than
     * when the file is read, because the answer is whoever just died.
     */
    record Corpse(String owner, Face face, String texture, NpcMotion motion, long lifeMillis,
                  boolean equipped, int glowArgb, double yShift, boolean facesSource,
                  double scale, org.bukkit.inventory.ItemStack held,
                  org.bukkit.inventory.ItemStack offHand, float pitch)
            implements SequenceStep {

        /** Whose face the body wears. */
        enum Face {

            /** A texture written in the file. */
            FIXED,

            /** Whoever set the sequence off. */
            KILLER,

            /** Whoever it happened to. */
            VICTIM
        }

        @Override
        public void play(@NotNull SequenceTarget target, @NotNull SequenceRun run) {
            List<Player> observers = target.observers();
            if (observers.isEmpty()) {
                return;
            }
            NpcModel model = model(target);
            if (model == null) {
                NpcRuntime.explainOnce(face == Face.VICTIM
                        ? "[NPC] {victim} was written, but what died was not a player"
                        : face == Face.KILLER
                                ? "[NPC] {killer} was written, but nothing was credited with the kill"
                                : "the texture written on the [NPC] line could not be read");
                return;
            }
            Location where = yShift == 0.0
                    ? target.location().clone()
                    : target.location().clone().add(0, yShift * target.scale(), 0);
            if (pitch != 0f) {
                where.setPitch(pitch);
            }
            if (facesSource && !target.keepsFacing()) {
                faceSource(where, target.source());
            }
            NpcMotion moving = motion;
            // Never under a real player's name: the viewer's client would hang that name's scoreboard team on it
            // (a rank prefix, an AFK suffix, the below-name score), over a preview's stage as over the world.
            model = model.nameless();
            if (target.isScaled()) {
                // A miniature: the body and everything it does that much smaller.
                model = model.scale(model.scale() * target.scale());
                moving = motion.magnified(target.scale());
            }
            NpcHandle handle = NpcRuntime.show(owner, model, moving, where, lifeMillis, observers);
            if (handle == null) {
                return;
            }
            // Owned by the run as well as by the module, so a preview the player
            // closed does not leave somebody standing in the arena.
            run.owns(new TaskHandle() {
                @Override
                public void cancel() {
                    handle.remove();
                }

                @Override
                public boolean isCancelled() {
                    return !handle.isShowing();
                }

                @Override
                public boolean isRepeating() {
                    return false;
                }
            });
        }

        private @Nullable NpcModel model(SequenceTarget target) {
            // Either name falls back to the other. A preview has somebody
            // watching it and nobody it happened to, so {victim} in a preview
            // has to mean the person looking at it or a preview shows no body
            // at all — which is exactly what it did.
            Player killer = target.source();
            Player victim = target.target() instanceof Player player ? player : null;
            NpcModel model = switch (face) {
                case KILLER -> wearer(killer != null ? killer : victim);
                // A preview's mannequin stands in for a victim nobody is: the body that lies there is
                // the one that stood there.
                case VICTIM -> victim == null && target.standing() != null ? target.standing().get()
                        : wearer(victim != null ? victim : killer);
                case FIXED -> texture == null ? null : NpcModel.of("Body", texture, null);
            };
            if (model == null) {
                return null;
            }
            model = model.pose(motion.pose());
            if (glowArgb >= 0) {
                model = model.glow(glowArgb);
            }
            if (scale != 1.0) {
                model = model.scale(scale);
            }
            if (held != null) {
                model = model.holding(held);
            }
            if (offHand != null) {
                model = model.offHand(offHand);
            }
            return model;
        }

        private @Nullable NpcModel wearer(@Nullable Player player) {
            if (player == null) {
                return texture == null ? null : NpcModel.of("Body", texture, null);
            }
            NpcModel model = NpcModel.of(player);
            return equipped ? model.wearing(player) : model;
        }

        @Override
        public long trailMillis() {
            return lifeMillis;
        }
    }

    /** A pause before the rest of the sequence. */
    record Delay(long millis) implements SequenceStep {
        @Override
        public void play(@NotNull SequenceTarget target, @NotNull SequenceRun run) {
            // Nothing to do: the runner reads holdMillis and schedules the rest.
        }

        @Override
        public long holdMillis() {
            return millis;
        }
    }

    /**
     * A body that comes apart into its own pieces.
     *
     * <p>What {@code [NPC]} cannot do. A corpse is one fake player that can
     * only be moved by teleporting it, so it stutters, cannot turn smoothly and
     * cannot be taken apart. This is six to twenty-four displays whose whole
     * flight is solved the moment it plays and then drawn by the client at its
     * own frame rate.
     *
     * <p>Whose body it is is decided when the sequence plays, because the
     * answer is whoever just died.
     */
    /**
     * A body as its run owns it: cancelled, it is gone; settled, it stands back
     * up first.
     */
    private record Body(RagdollHandle handle) implements TaskHandle, SequenceRun.Settling {

        @Override
        public void cancel() {
            handle.remove();
        }

        @Override
        public boolean isCancelled() {
            return !handle.isShowing();
        }

        @Override
        public boolean isRepeating() {
            return false;
        }

        @Override
        public void settle(long millis) {
            handle.settle(millis);
        }
    }

    record Ragdoll(String owner, Corpse.Face face, RagdollMotion burst,
                   java.util.List<net.exylia.lib.ragdoll.RagdollProp> rigs, int detail, double scale,
                   int glowArgb, int brightness, double yShift, boolean facesSource,
                   @Nullable org.bukkit.inventory.ItemStack hold,
                   @Nullable org.bukkit.inventory.ItemStack offhand,
                   @Nullable org.bukkit.inventory.ItemStack hat,
                   int seat)
            implements SequenceStep {

        /**
         * The seat-th player watching who is neither the killer nor the victim.
         *
         * <p>What a crowd is made of: the people standing round the fight wear
         * the spectators' bodies. Nobody else there leaves the seat to
         * {@link #unfilled}.
         */
        private static @Nullable Player spectator(List<Player> observers, @Nullable Player killer,
                                                  @Nullable Player victim, int seat) {
            List<Player> others = new java.util.ArrayList<>(observers.size());
            for (Player observer : observers) {
                if (observer != killer && observer != victim) {
                    others.add(observer);
                }
            }
            return others.isEmpty() ? null : others.get(seat % others.size());
        }

        /**
         * A seat no spectator fills: somebody else online, or else whoever is
         * watching (the one not dying, when there is a choice). Never one of
         * vanilla's default skins while a real one is there to wear; before
         * 1.476.1 it was a default skin by seat.
         */
        private static RagdollModel unfilled(List<Player> observers, @Nullable Player killer,
                                             @Nullable Player victim, int seat) {
            java.util.Set<java.util.UUID> skip = new java.util.HashSet<>();
            for (Player observer : observers) {
                skip.add(observer.getUniqueId());
            }
            if (killer != null) skip.add(killer.getUniqueId());
            if (victim != null) skip.add(victim.getUniqueId());
            RagdollModel online = net.exylia.lib.npc.PreviewSkins.crowd(seat, skip);
            if (online != null) {
                return online;
            }
            for (Player observer : observers) {
                if (observer != victim) return RagdollModel.of(observer);
            }
            return RagdollModel.of(observers.get(0));
        }

        @Override
        public void play(@NotNull SequenceTarget target, @NotNull SequenceRun run) {
            List<Player> observers = target.observers();
            if (observers.isEmpty()) {
                return;
            }
            // Either name falls back to the other, as a corpse does: a preview
            // has somebody watching it and nobody it happened to.
            Player killer = target.source();
            Player victim = target.target() instanceof Player player ? player : null;
            Player whose = seat >= 0 ? spectator(observers, killer, victim, seat) : switch (face) {
                case VICTIM -> victim != null ? victim : killer;
                case KILLER -> killer != null ? killer : victim;
                case FIXED -> victim != null ? victim : killer;
            };
            RagdollModel worn = seat < 0 ? target.wearing() : null;
            if (whose == null && seat < 0 && worn == null) {
                NpcRuntime.explainOnce("[RAGDOLL] was written, but what died was not a player");
                return;
            }
            Location where = yShift == 0.0
                    ? target.location().clone()
                    : target.location().clone().add(0, yShift * target.scale(), 0);
            if (facesSource && !target.keepsFacing()) {
                faceSource(where, target.source());
            }
            // A body handed over by whoever played this (a placed NPC) starts
            // from its own size, outline and what it carries; the line still
            // has the last word on each.
            // Past the check above, nobody to wear means a crowd seat with no spectator.
            RagdollModel base = worn != null ? worn : whose != null ? RagdollModel.of(whose)
                    : unfilled(observers, killer, victim, seat);
            RagdollModel model = base
                    .detail(detail)
                    .scale(scale * base.scaleFactor())
                    .glow(glowArgb >= 0 ? glowArgb : base.glowArgb())
                    .light(brightness)
                    .carrying(hold != null ? hold : base.mainHand(),
                            offhand != null ? offhand : base.offHand(),
                            hat != null ? hat : base.hat())
                    .rigs(rigs);
            // Scaled as a whole: solved at its own size, then every piece's path and size magnified about
            // where it stands, so its flight, its landing and its pieces shrink together.
            RagdollHandle handle = new RagdollHandle(
                    RagdollBuilder.show(owner, model, burst, where, observers, run.tempo(), target.scale()));
            // Owned by the run as well as by the display module, so a preview
            // the player closed does not leave an arm spinning in the arena.
            run.owns(new Body(handle));
        }

        @Override
        public boolean isEndless() {
            return burst.loop();
        }

        @Override
        public double tempoFrom() {
            return burst.tempoFrom();
        }

        @Override
        public double tempoTo() {
            return burst.tempoTo();
        }
    }

    /**
     * A container's lid swung open or shut for the sequence's audience.
     *
     * <p>Packets only: the chest is not opened on the server, so nothing about
     * its contents or its redstone changes.
     */
    record Lid(boolean open, double yShift) implements SequenceStep {
        @Override
        public void play(@NotNull SequenceTarget target, @NotNull SequenceRun run) {
            Location at = yShift == 0.0
                    ? target.location()
                    : target.location().clone().add(0, yShift, 0);
            net.exylia.lib.packet.ChestLids.set(target.observers(), at, open);
        }
    }

    /** A step that does nothing, for a line that could not be understood. */
    record Broken() implements SequenceStep {
        @Override
        public void play(@NotNull SequenceTarget target, @NotNull SequenceRun run) {
        }
    }

    static @Nullable PotionEffectType potion(@NotNull String name) {
        return org.bukkit.Registry.EFFECT.get(
                org.bukkit.NamespacedKey.minecraft(name.trim().toLowerCase(java.util.Locale.ROOT)));
    }
}
