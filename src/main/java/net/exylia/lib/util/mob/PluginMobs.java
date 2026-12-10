package net.exylia.lib.util.mob;

import net.exylia.lib.input.FormField;
import net.exylia.lib.input.FormKey;
import net.exylia.lib.input.Inputs;
import net.exylia.lib.task.TaskScheduler;
import net.exylia.lib.task.Tasks;
import net.exylia.lib.text.Phrases;
import net.exylia.lib.util.editor.EditorForm;
import net.exylia.lib.util.editor.Editors;
import net.exylia.lib.util.editor.ListEditor;
import net.exylia.lib.util.mob.internal.MobEngine;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;

/**
 * One plugin's custom mobs.
 *
 * <pre>{@code
 * PluginMobs mobs = Mobs.of(this);
 * templates.forEach(mobs::register);
 *
 * if (mobs.count("frost_knight") < 6) {
 *     mobs.spawn(mobs.template("frost_knight"), spot);
 * }
 *
 * mobs.onDeath(death -> {
 *     if (death.killer() == null || death.playerShare() < 0.5) return;
 *     Rewards.of(this).give(death.killer(), death.template().rewards());
 * });
 * }</pre>
 *
 * <h2>Threads</h2>
 * The registry, {@link #live}, {@link #count}, the handlers, {@link #auras}
 * and {@link #effectRadius} are safe from any thread. {@link #spawn} is too: it moves onto the location's thread.
 * {@link #templateOf} and {@link #isMob} read the entity and belong on its
 * thread. Death and hit handlers run on the mob's thread: a death inside the
 * death event, a break or an expiry just before the mob is removed.
 *
 * <h2>Lifecycle</h2>
 * Listeners and timers belong to the plugin. When it is disabled, its live
 * mobs are removed and its templates forgotten. Every mob runs one entity timer,
 * once a second, for its interval skills, hunting, lifetime, leash and look
 * cycles — every other tick instead for a mob with an aura, a {@code <rainbow>}
 * name or {@link MobFlag#WANDERS}, which does the one-second work on every
 * tenth pass; that is also how the
 * runtime learns a mob is gone without a Paper-only event, so {@link #live} and
 * {@link #count} can still include a mob for up to a second after it was
 * unloaded or removed by something else.
 *
 * <h2>Palette reloads</h2>
 * Not applicable: nothing derived from the palette is kept. A name is rendered
 * onto the entity when it spawns and each time its health changes.
 *
 * @since 1.192.0
 */
public final class PluginMobs {

    private final Plugin plugin;
    private final MobEngine engine;

    PluginMobs(@NotNull Plugin plugin) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.engine = new MobEngine(plugin);
        engine.start();
    }

    /** The plugin these mobs belong to. */
    public @NotNull Plugin plugin() {
        return plugin;
    }

    // ---------------------------------------------------------------- registry

    /**
     * Makes a template spawnable, replacing one with the same id.
     *
     * <p>Mobs already alive keep the template they were spawned from; the new
     * one applies to the next spawn. Call it again for every template on reload.
     *
     * @param template the template
     * @return this
     */
    public @NotNull PluginMobs register(@NotNull MobTemplate template) {
        engine.register(Objects.requireNonNull(template, "template"));
        return this;
    }

    /**
     * Forgets a template. Mobs alive from it stay until they die or unload.
     *
     * @param id the template id
     * @return whether there was one
     */
    public boolean unregister(@NotNull String id) {
        return engine.unregister(id);
    }

    /**
     * A registered template.
     *
     * @param id the template id
     * @return the template, or {@code null}
     */
    public @Nullable MobTemplate template(@NotNull String id) {
        return engine.template(id);
    }

    /** Every registered template, in no particular order. */
    public @NotNull Collection<MobTemplate> templates() {
        return engine.templates();
    }

    // ------------------------------------------------------------------- spawn

    /**
     * Spawns a mob from a template.
     *
     * <p>Runs on the location's thread: inline when the caller already owns
     * it, on its next tick otherwise. The template does not have to be
     * registered, although a summon skill only finds registered ones.
     *
     * <p>The mob is not saved with its chunk and does not despawn with
     * distance; it unloads with its chunk and is not coming back. It carries
     * {@code exylialib:mob} = {@code <plugin>:<template id>}.
     *
     * @param template what to spawn
     * @param location where
     * @return the mob, completed on the location's thread; failed with
     *         {@link IllegalArgumentException} for a type that is not a living
     *         entity, or {@link IllegalStateException} when another plugin
     *         cancelled the spawn or these mobs have been released
     */
    public @NotNull CompletableFuture<LivingEntity> spawn(@NotNull MobTemplate template,
                                                          @NotNull Location location) {
        Objects.requireNonNull(template, "template");
        Location at = Objects.requireNonNull(location, "location").clone();
        CompletableFuture<LivingEntity> spawned = new CompletableFuture<>();
        if (at.getWorld() == null) {
            spawned.completeExceptionally(new IllegalArgumentException("the location has no world"));
            return spawned;
        }
        Runnable work = () -> {
            try {
                spawned.complete(engine.spawnHere(template, at, false));
            } catch (RuntimeException | LinkageError failure) {
                spawned.completeExceptionally(failure);
            }
        };
        TaskScheduler tasks = Tasks.of(plugin);
        if (tasks.isOwnedBy(at)) {
            work.run();
        } else if (tasks.runAtLocation(at, work).isCancelled()) {
            // A plugin on its way down schedules nothing; a caller left waiting
            // on a future nothing will complete is worse than an answer.
            spawned.completeExceptionally(new IllegalStateException(plugin.getName() + " is not running"));
        }
        return spawned;
    }

    // ------------------------------------------------------------------ lookup

    /**
     * Whether an entity is one of this plugin's custom mobs, alive in this run or not.
     *
     * @param entity the entity
     * @return whether it carries this plugin's tag
     */
    public boolean isMob(@NotNull Entity entity) {
        return engine.isMob(entity);
    }

    /**
     * The template a mob was spawned from.
     *
     * @param entity the entity
     * @return its template, or {@code null} for anything that is not this plugin's mob
     */
    public @Nullable MobTemplate templateOf(@NotNull Entity entity) {
        return engine.templateOf(entity);
    }

    /** This plugin's mobs alive right now. */
    public @NotNull List<LivingEntity> live() {
        return engine.live();
    }

    /**
     * How many mobs of a template are alive — what a spawner checks its cap against.
     *
     * @param templateId the template id
     * @return the count, summoned minions included
     */
    public int count(@NotNull String templateId) {
        return engine.count(templateId);
    }

    /**
     * Listens for this plugin's mobs dying.
     *
     * <p>The library has already applied the template's drop switches and
     * added its experience; what the killer is owed is the handler's call.
     * A handler that throws is reported and does not stop the others.
     *
     * @param handler told each death, on the mob's thread
     * @return this
     */
    public @NotNull PluginMobs onDeath(@NotNull Consumer<MobDeath> handler) {
        engine.onDeath(Objects.requireNonNull(handler, "handler"));
        return this;
    }

    /**
     * Stops telling a death handler. A module that can be turned off and on
     * again removes its handler as it goes off, or it is told every death twice.
     *
     * @param handler the same instance {@link #onDeath} was given
     * @return whether it was listening
     * @since 1.195.0
     */
    public boolean offDeath(@NotNull Consumer<MobDeath> handler) {
        return engine.offDeath(Objects.requireNonNull(handler, "handler"));
    }

    /**
     * Listens for players' hits on this plugin's mobs: counted hits in hits
     * mode ({@link MobBehaviour#usesHits()}), the breaking one included, and
     * melee hits or projectiles that did damage in health mode, the killing
     * one included. {@link MobHit#counted()} tells them apart.
     *
     * <p>A handler that throws is reported and does not stop the others.
     *
     * @param handler told each hit, on the mob's thread; in hits mode after its
     *                {@code DAMAGED} skills and before the break, in health mode
     *                once the damage is final, before it dies
     * @return this
     * @since 1.195.0
     */
    public @NotNull PluginMobs onHit(@NotNull Consumer<MobHit> handler) {
        engine.onHit(Objects.requireNonNull(handler, "handler"));
        return this;
    }

    /**
     * Stops telling a hit handler.
     *
     * @param handler the same instance {@link #onHit} was given
     * @return whether it was listening
     * @since 1.195.0
     */
    public boolean offHit(@NotNull Consumer<MobHit> handler) {
        return engine.offHit(Objects.requireNonNull(handler, "handler"));
    }

    /**
     * Listens for this plugin's mobs enraging ({@link MobFight#enrage()}): to
     * tell the players nearby, say. {@link #templateOf} says which mob it is.
     *
     * <p>A handler that throws is reported and does not stop the others.
     *
     * @param handler told the mob, on its own thread, once its multipliers are
     *                on; its boss bar turns red in the same pass
     * @return this
     * @since 1.772.0
     */
    public @NotNull PluginMobs onEnrage(@NotNull Consumer<LivingEntity> handler) {
        engine.onEnrage(Objects.requireNonNull(handler, "handler"));
        return this;
    }

    /**
     * Stops telling an enrage handler.
     *
     * @param handler the same instance {@link #onEnrage} was given
     * @return whether it was listening
     * @since 1.772.0
     */
    public boolean offEnrage(@NotNull Consumer<LivingEntity> handler) {
        return engine.offEnrage(Objects.requireNonNull(handler, "handler"));
    }

    // ------------------------------------------------------------------- looks

    /**
     * The auras a {@link MobLook#aura()} can name, replacing the ones before.
     *
     * <pre>{@code
     * mobs.auras(Map.of("sparks", List.of(
     *         "[CIRCLE] ELECTRIC_SPARK;radius:1.0;points:3;y:1.4;rotate:%angle%",
     *         "[PARTICLE] END_ROD;count:1;offset:0.5,0.6,0.5;speed:0.01;y:1.4")));
     * }</pre>
     *
     * <p>Each entry is an aura's name and the sequence lines of one frame. A
     * frame is drawn at the mob's feet every other tick; {@code %angle%}
     * turns 20 degrees a frame (a full turn in 18 frames) and {@code %angle2%}
     * and {@code %angle3%} run 120 and 240 degrees ahead of it, so a
     * {@code rotate:%angle%} shape spins around the mob. The map's order counts:
     * a look naming an aura that is not here wears the first one, and CYCLE and
     * RANDOM pick from them all. Mobs alive keep the aura they spawned with,
     * except a CYCLE, which reads the new set on its next second.
     *
     * @param auras frame lines by aura name, in order; copied
     * @return this
     * @since 1.195.0
     */
    public @NotNull PluginMobs auras(@NotNull Map<String, List<String>> auras) {
        engine.auras(Objects.requireNonNull(auras, "auras"));
        return this;
    }

    /**
     * The auras registered, in order.
     *
     * @since 1.195.0
     */
    public @NotNull Map<String, List<String>> auras() {
        return engine.auras();
    }

    /**
     * How far away skill effect lines, effect skills and auras are seen, in
     * blocks; {@value net.exylia.lib.util.sequence.SequenceTarget#DEFAULT_RADIUS} until set.
     *
     * @param blocks the radius
     * @return this
     * @since 1.195.0
     */
    public @NotNull PluginMobs effectRadius(double blocks) {
        engine.effectRadius(blocks);
        return this;
    }

    /**
     * How far away effects are seen, in blocks.
     *
     * @since 1.195.0
     */
    public double effectRadius() {
        return engine.effectRadius();
    }

    /**
     * How much these mobs draw: whether they react at all, how far their
     * numbers are seen, how hard the screen shakes and how many large effects
     * play at once. {@link MobVisuals#DEFAULT} until set; applies to mobs
     * already alive from their next reaction.
     *
     * <pre>{@code
     * mobs.visuals(new MobVisuals(config.indicatorRange(), config.maxCasts(),
     *         config.reactions(), config.shake()));
     * }</pre>
     *
     * @param visuals the settings
     * @return this
     * @since 1.199.0
     */
    public @NotNull PluginMobs visuals(@NotNull MobVisuals visuals) {
        engine.visuals(Objects.requireNonNull(visuals, "visuals"));
        return this;
    }

    /**
     * How much these mobs draw.
     *
     * @since 1.199.0
     */
    public @NotNull MobVisuals visuals() {
        return engine.visuals();
    }

    /**
     * The colours skill styles are drawn in, by role. {@link MobTheme#DEFAULT}
     * until set; palette tokens follow a palette reload on their own.
     *
     * <pre>{@code
     * mobs.theme(MobTheme.DEFAULT.withTelegraph(config.telegraph()));
     * }</pre>
     *
     * @param theme the colours
     * @return this
     * @since 1.200.0
     */
    public @NotNull PluginMobs theme(@NotNull MobTheme theme) {
        engine.theme(Objects.requireNonNull(theme, "theme"));
        return this;
    }

    /**
     * The colours skill styles are drawn in.
     *
     * @since 1.200.0
     */
    public @NotNull MobTheme theme() {
        return engine.theme();
    }

    /**
     * Plays a skill's style to one player: a stand-in caster appears four
     * blocks in front of them and casts it at them, wind-up and impact, with
     * everything that plays out over time — a dash, a chain's jumps, a zone, a
     * shield, a barrage. Nobody else sees it and nothing lands: no damage, no
     * mob, no minion. The skills editor's PREVIEW does this.
     *
     * <p>On the player's thread.
     *
     * @param viewer who watches it
     * @param skill  the skill, as it would be cast
     * @return how long it plays, in milliseconds; {@code 0} when the skill has
     *         no style ({@link MobSkills#styleOf})
     * @since 1.200.0
     */
    public long preview(@NotNull Player viewer, @NotNull MobSkill skill) {
        return engine.preview(Objects.requireNonNull(viewer, "viewer"), Objects.requireNonNull(skill, "skill"));
    }

    // ----------------------------------------------------------------- editors

    /**
     * A screen for editing a template's skills.
     *
     * <pre>{@code
     * mobs.skillsEditor(template.skills())
     *     .title("{primary}&lSKILLS {letters_black}» {highlight}" + template.id())
     *     .onSave(skills -> store.save(template.withSkills(skills)))
     *     .open(player);
     * }</pre>
     *
     * <p>Adding offers the {@link MobSkills#library()} first — each preset
     * prefilled, asked only when it fires — or CUSTOM, which asks what the skill
     * does, then when, then opens a form with only the fields that type reads.
     * A row click offers MECHANICS, TIMING &amp; AIM, CONDITIONS, LOOK (style,
     * tint, wind-up and impact lines) and PREVIEW.
     *
     * @param skills what is being edited; copied, never held
     * @return the editor, ready to open
     */
    public @NotNull ListEditor<MobSkill> skillsEditor(@NotNull List<MobSkill> skills) {
        return Editors.of(plugin).list(new MobSkillDescriptor(plugin, this), MobSkill.class, skills);
    }

    /**
     * The attacks of a model mob with a body ({@link MobModel#attacks}), as a
     * list: each row a blow or a throw, a click opening one form with reach,
     * arc, damage, cooldown, knockback, animation and wind-up, prefilled.
     *
     * <pre>{@code
     * mobs.attacksEditor(template.model().attacks())
     *     .title("{primary}&lATTACKS")
     *     .onSave(attacks -> store.save(template.withModel(template.model().withAttacks(attacks))))
     *     .open(player);
     * }</pre>
     *
     * @param attacks what is being edited; copied, never held. Empty strikes with
     *                {@link MobAttack#DEFAULT}
     * @return the editor, ready to open
     * @since 1.327.0
     */
    public @NotNull ListEditor<MobAttack> attacksEditor(@NotNull List<MobAttack> attacks) {
        return Editors.of(plugin).list(new MobAttackDescriptor(plugin), MobAttack.class, attacks);
    }

    /**
     * One form with a field per attribute in {@link MobTemplate#ATTRIBUTES},
     * prefilled; a blank field leaves the type's vanilla value.
     *
     * <p>Keys outside that list are kept as they are.
     *
     * @param viewer     who is editing
     * @param attributes the values as they stand
     * @return the edited values, or nothing when the viewer backed out
     */
    public @NotNull CompletionStage<Optional<Map<String, Double>>> attributesEditor(
            @NotNull Player viewer, @NotNull Map<String, Double> attributes) {
        EditorForm form = EditorForm.of(plugin, viewer, Phrases.tr("{primary}&lATTRIBUTES"));
        for (String key : MobTemplate.ATTRIBUTES) {
            FormKey<BigDecimal> field = FormKey.decimal(key);
            Double current = attributes.get(key);
            form.field(field, FormField.decimal(field, readable(key))
                    .defaultValue(current == null ? null : BigDecimal.valueOf(current))
                    .optional());
        }
        form.hint(Phrases.tr("Blank keeps the vanilla value."));
        return form.ask(values -> {
            Map<String, Double> edited = new LinkedHashMap<>(attributes);
            for (String key : MobTemplate.ATTRIBUTES) {
                FormKey<BigDecimal> field = FormKey.decimal(key);
                if (values.has(field)) {
                    edited.put(key, values.get(field).doubleValue());
                } else {
                    edited.remove(key);
                }
            }
            return Map.copyOf(edited);
        });
    }

    /**
     * One form with a checkbox per {@link MobFlag}, prefilled.
     *
     * @param viewer who is editing
     * @param flags  the flags as they stand
     * @return the edited flags, or nothing when the viewer backed out
     */
    public @NotNull CompletionStage<Optional<Set<MobFlag>>> flagsEditor(@NotNull Player viewer,
                                                                        @NotNull Set<MobFlag> flags) {
        EditorForm form = EditorForm.of(plugin, viewer, Phrases.tr("{primary}&lFLAGS"));
        for (MobFlag flag : MobFlag.values()) {
            form.flag(FormKey.flag(flag.name()), flag.description(), flags.contains(flag));
        }
        return form.ask(values -> {
            Set<MobFlag> edited = EnumSet.noneOf(MobFlag.class);
            for (MobFlag flag : MobFlag.values()) {
                if (values.getOr(FormKey.flag(flag.name()), Boolean.FALSE)) edited.add(flag);
            }
            return Set.copyOf(edited);
        });
    }

    /**
     * One form for a {@link MobBehaviour}, prefilled: hits, hit cooldown,
     * lifetime and roam.
     *
     * @param viewer    who is editing
     * @param behaviour the behaviour as it stands
     * @return the edited behaviour, or nothing when the viewer backed out
     * @since 1.195.0
     */
    public @NotNull CompletionStage<Optional<MobBehaviour>> behaviourEditor(@NotNull Player viewer,
                                                                            @NotNull MobBehaviour behaviour) {
        FormKey<Long> hits = FormKey.integer("hits");
        FormKey<Duration> cooldown = FormKey.duration("hit_cooldown");
        FormKey<Duration> lifetime = FormKey.duration("lifetime");
        FormKey<BigDecimal> roam = FormKey.decimal("roam");
        EditorForm form = EditorForm.of(plugin, viewer, Phrases.tr("{primary}&lBEHAVIOUR"))
                .integer(hits, Phrases.tr("Hits to break it"), behaviour.hits())
                .hint(Phrases.tr("0 lets its health decide. Above 0 nothing hurts it; each player's hit counts one."))
                .field(cooldown, FormField.duration(cooldown, Phrases.tr("Between two hits of one player"))
                        .defaultValue(zeroAsBlank(behaviour.hitCooldown())).optional())
                .hint(Phrases.tr("Hits mode only. 500ms, 1s. 0 for none."))
                .field(lifetime, FormField.duration(lifetime, Phrases.tr("Leaves after"))
                        .defaultValue(zeroAsBlank(behaviour.lifetime())).optional())
                .hint(Phrases.tr("5m, 1h. 0 stays until it dies."))
                .decimal(roam, Phrases.tr("Roam, in blocks"), BigDecimal.valueOf(behaviour.roam()).stripTrailingZeros())
                .hint(Phrases.tr("0 goes anywhere. Past it, it walks back; 8 blocks further, it is put back."));
        return form.ask(values -> new MobBehaviour(
                (int) Math.max(0, Math.min(Integer.MAX_VALUE, values.getOr(hits, 0L))),
                values.getOr(cooldown, Duration.ZERO),
                values.getOr(lifetime, Duration.ZERO),
                values.getOr(roam, BigDecimal.ZERO).doubleValue()));
    }

    /**
     * A {@link MobLook}, one part at a time: first APPEARANCE or REACTIONS.
     *
     * <ul>
     *   <li><b>APPEARANCE</b> &mdash; one form, prefilled, with the choices of
     *       this type in each hint. A field the type cannot use (a zombie's
     *       variant, a cow's body) is not asked and keeps its value.</li>
     *   <li><b>REACTIONS</b> &mdash; which reaction: spawn, hurt, death, low or
     *       numbers, each showing what it is set to; then a choice of AUTO, NONE
     *       and the reactions there are, with the current one ticked.</li>
     * </ul>
     *
     * @param viewer who is editing
     * @param type   the template's type, which decides the variants and bodies offered
     * @param look   the look as it stands
     * @return the edited look, or nothing when the viewer backed out
     * @since 1.195.0
     */
    public @NotNull CompletionStage<Optional<MobLook>> lookEditor(@NotNull Player viewer, @NotNull EntityType type,
                                                                  @NotNull MobLook look) {
        return Inputs.of(plugin)
                .choice(viewer, Phrases.tr("{primary}&lLOOK"), List.of("APPEARANCE", "REACTIONS"))
                .label(part -> part.equals("APPEARANCE") ? Phrases.tr("{primary}&lAPPEARANCE")
                        : Phrases.tr("{primary}&lREACTIONS"))
                .icon(part -> part.equals("APPEARANCE") ? Material.PINK_CARPET : Material.FIREWORK_STAR)
                .key(part -> part)
                .open()
                .thenCompose(part -> {
                    if (!part.completed()) return CompletableFuture.completedFuture(Optional.<MobLook>empty());
                    return part.value().equals("APPEARANCE") ? appearance(viewer, type, look) : reactions(viewer, look);
                });
    }

    private CompletionStage<Optional<MobLook>> appearance(Player viewer, EntityType type, MobLook look) {
        FormKey<String> variant = FormKey.text("variant");
        FormKey<String> body = FormKey.text("body");
        FormKey<String> glow = FormKey.text("glow");
        FormKey<String> aura = FormKey.text("aura");
        List<String> variants = MobLook.variants(type);
        List<String> bodies = MobLook.bodies(type);
        EditorForm form = EditorForm.of(plugin, viewer, Phrases.tr("{primary}&lAPPEARANCE"));
        if (!variants.isEmpty()) {
            pick(form, variant, Phrases.tr("Variant"), look.variant(), variants, true).hint(Phrases.tr("CYCLE changes it every second."));
        }
        if (!bodies.isEmpty()) {
            pick(form, body, Phrases.tr("Worn on its back"), look.body(), bodies, true);
        }
        pick(form, glow, Phrases.tr("Outline colour"), look.glow(), MobLook.GLOWS, true).hint(Phrases.tr("Anything but NONE makes it glow."));
        List<String> auraNames = List.copyOf(engine.auras().keySet());
        if (auraNames.isEmpty()) {
            form.field(aura, optionalText(aura, Phrases.tr("Aura"), look.aura())).hint(Phrases.tr("No auras are registered. NONE for none."));
        } else {
            pick(form, aura, Phrases.tr("Aura"), look.aura(), auraNames, false);
        }
        return form.ask(values -> look
                .withVariant(variants.isEmpty() ? look.variant() : none(values.getOr(variant, "")))
                .withBody(bodies.isEmpty() ? look.body() : none(values.getOr(body, "")))
                .withGlow(none(values.getOr(glow, "")))
                .withAura(none(values.getOr(aura, ""))));
    }

    /** The reactions a look can set, in the order the menu lists them. */
    private enum Reaction {
        SPAWN(Material.ENDER_EYE, MobLook.SPAWNS),
        HURT(Material.IRON_SWORD, MobLook.HURTS),
        DEATH(Material.SKELETON_SKULL, MobLook.DEATHS),
        LOW(Material.REDSTONE, MobLook.LOWS),
        NUMBERS(Material.NAME_TAG, List.of());

        private final Material icon;
        private final List<String> ids;

        Reaction(Material icon, List<String> ids) {
            this.icon = icon;
            this.ids = ids;
        }

        String of(MobLook look) {
            return switch (this) {
                case SPAWN -> look.spawn();
                case HURT -> look.hurt();
                case DEATH -> look.death();
                case LOW -> look.low();
                case NUMBERS -> look.numbers() ? "on" : "off";
            };
        }

        MobLook with(MobLook look, String id) {
            return switch (this) {
                case SPAWN -> look.withSpawn(id);
                case HURT -> look.withHurt(id);
                case DEATH -> look.withDeath(id);
                case LOW -> look.withLow(id);
                case NUMBERS -> look.withNumbers(id.equals("on"));
            };
        }
    }

    /**
     * The REACTIONS half of {@link #lookEditor} alone: for a mob wearing a 3D
     * model, whose variant, body and outline are the model's, not its carrier's.
     *
     * @param viewer who is editing
     * @param look   the look as it stands
     * @return the edited look, or nothing when the viewer backed out
     * @since 1.331.0
     */
    public @NotNull CompletionStage<Optional<MobLook>> reactionsEditor(@NotNull Player viewer, @NotNull MobLook look) {
        return reactions(viewer, look);
    }

    /**
     * One form for a model mob's {@link MobBody}, prefilled: its kind, speed,
     * the distance it keeps, when it flees and how high it floats.
     *
     * <pre>{@code
     * mobs.bodyEditor(player, template.model().body())
     *     .thenAccept(edited -> edited.ifPresent(body ->
     *             store.save(template.withModel(template.model().withBody(body)))));
     * }</pre>
     *
     * @param viewer who is editing
     * @param body   the body as it stands
     * @return the edited body, or nothing when the viewer backed out
     * @since 1.331.0
     */
    public @NotNull CompletionStage<Optional<MobBody>> bodyEditor(@NotNull Player viewer, @NotNull MobBody body) {
        FormKey<String> kind = FormKey.text("kind");
        FormKey<BigDecimal> speed = FormKey.decimal("speed");
        FormKey<BigDecimal> keep = FormKey.decimal("keep");
        FormKey<BigDecimal> flee = FormKey.decimal("flee");
        FormKey<BigDecimal> hover = FormKey.decimal("hover");
        String current = body.kind().name();
        EditorForm form = EditorForm.of(plugin, viewer, Phrases.tr("{primary}&lBODY"))
                .choice(kind, Phrases.tr("Kind"), current, MobSkillDescriptor.options(MobBody.Kind.values()))
                .hint(Phrases.tr("Walker, heavy, climber, flyer, hover, swimmer or static. Vanilla keeps the type's own AI and size."))
                .decimal(speed, Phrases.tr("Speed, blocks a second"), MobSkillDescriptor.decimal(body.speed()))
                .hint(Phrases.tr("0 is its kind's own."))
                .decimal(keep, Phrases.tr("Keeps away, in blocks"), MobSkillDescriptor.decimal(body.keepDistance()))
                .hint(Phrases.tr("For archers and casters. 0 closes in to strike."))
                .decimal(flee, Phrases.tr("Flees below, in percent of its health"),
                        MobSkillDescriptor.decimal(body.fleeBelow() * 100))
                .hint(Phrases.tr("0 never flees."))
                .decimal(hover, Phrases.tr("Floats over the ground, in blocks"), MobSkillDescriptor.decimal(body.hover()))
                .hint(Phrases.tr("Hover and flyer only. 0 is its kind's own."));
        return form.ask(values -> {
            MobBody.Kind picked = MobBody.Kind.of(values.getOr(kind, current));
            return new MobBody(picked == null ? body.kind() : picked,
                    values.getOr(speed, BigDecimal.ZERO).doubleValue(),
                    values.getOr(keep, BigDecimal.ZERO).doubleValue(),
                    values.getOr(flee, BigDecimal.ZERO).doubleValue() / 100,
                    values.getOr(hover, BigDecimal.ZERO).doubleValue());
        });
    }

    /**
     * One form for a model mob's {@link MobSounds}, prefilled: each sound as
     * {@code sound|volume|pitch}, blank for silence, and how often it speaks.
     *
     * @param viewer who is editing
     * @param sounds the sounds as they stand
     * @return the edited sounds, or nothing when the viewer backed out
     * @since 1.331.0
     */
    public @NotNull CompletionStage<Optional<MobSounds>> soundsEditor(@NotNull Player viewer,
                                                                      @NotNull MobSounds sounds) {
        FormKey<String> ambient = FormKey.text("ambient");
        FormKey<String> step = FormKey.text("step");
        FormKey<String> hurt = FormKey.text("hurt");
        FormKey<String> death = FormKey.text("death");
        FormKey<String> attack = FormKey.text("attack");
        FormKey<BigDecimal> every = FormKey.decimal("every");
        EditorForm form = EditorForm.of(plugin, viewer, Phrases.tr("{primary}&lSOUNDS"))
                .field(ambient, optionalText(ambient, Phrases.tr("Now and then"), sounds.ambient()))
                .hint(Phrases.tr("Each is sound|volume|pitch, such as minecraft:entity.iron_golem.step|0.7|0.7. Blank is silent."))
                .decimal(every, Phrases.tr("Now and then, every seconds"), MobSkillDescriptor.decimal(sounds.every()))
                .field(step, optionalText(step, Phrases.tr("Each step"), sounds.step()))
                .field(hurt, optionalText(hurt, Phrases.tr("Hurt"), sounds.hurt()))
                .field(death, optionalText(death, Phrases.tr("Death"), sounds.death()))
                .field(attack, optionalText(attack, Phrases.tr("Each blow"), sounds.attack()));
        return form.ask(values -> new MobSounds(values.getOr(ambient, ""), values.getOr(step, ""),
                values.getOr(hurt, ""), values.getOr(death, ""), values.getOr(attack, ""),
                values.getOr(every, BigDecimal.valueOf(sounds.every())).doubleValue()));
    }

    private CompletionStage<Optional<MobLook>> reactions(Player viewer, MobLook look) {
        return Inputs.of(plugin)
                .choice(viewer, Phrases.tr("{primary}&lREACTIONS"), List.of(Reaction.values()))
                .label(reaction -> "{primary}&l" + reaction.name() + " &8[{info}" + shown(reaction.of(look)) + "&8]")
                .icon(reaction -> reaction.icon)
                .key(Enum::name)
                .open()
                .thenCompose(reaction -> {
                    if (!reaction.completed()) return CompletableFuture.completedFuture(Optional.<MobLook>empty());
                    Reaction part = reaction.value();
                    List<String> options = new java.util.ArrayList<>();
                    if (part == Reaction.NUMBERS) {
                        options.addAll(List.of("on", "off"));
                    } else {
                        options.add("auto");
                        options.add(MobLook.OFF);
                        options.addAll(part.ids);
                    }
                    String current = part.of(look).isEmpty() ? "auto" : part.of(look);
                    return Inputs.of(plugin)
                            .choice(viewer, "{primary}&l" + part.name(), options)
                            .label(option -> "{primary}&l" + option.toUpperCase(Locale.ROOT))
                            .icon(option -> reactionIcon(option, part.icon))
                            .key(option -> option)
                            .defaultValue(options.contains(current) ? current : "auto")
                            .open()
                            .thenApply(picked -> picked.completed()
                                    ? Optional.of(part.with(look, picked.value()))
                                    : Optional.<MobLook>empty());
                });
    }

    /** What a reaction reads as in a menu: AUTO for blank. */
    private static String shown(String id) {
        return id.isEmpty() ? Phrases.tr("auto") : id;
    }

    private static Material reactionIcon(String option, Material fallback) {
        return switch (option) {
            case "auto" -> Material.NETHER_STAR;
            case MobLook.OFF, "off" -> Material.BARRIER;
            case "on" -> Material.LIME_DYE;
            case "rise" -> Material.ROOTED_DIRT;
            case "portal" -> Material.CRYING_OBSIDIAN;
            case "drop" -> Material.FEATHER;
            case "bolt" -> Material.LIGHTNING_ROD;
            case "spark" -> Material.FLINT_AND_STEEL;
            case "pop" -> Material.COOKIE;
            case "ragdoll" -> Material.ARMOR_STAND;
            case "shatter" -> Material.GLASS;
            case "pinata" -> Material.CAKE;
            case "wounded" -> Material.REDSTONE;
            case "frantic" -> Material.WATER_BUCKET;
            default -> fallback;
        };
    }

    /**
     * The fight a template's skills share: first which part, then its screen.
     *
     * <ul>
     *   <li><b>TIMING</b> — one form: the global cooldown, and one period per
     *       rotation group the skills use. A group left out of
     *       {@code groupsInUse} loses its period on save.</li>
     *   <li><b>PHASES</b> — a list editor over the phases: below which share of
     *       health each starts, its name suffix, style and multipliers.</li>
     * </ul>
     *
     * <pre>{@code
     * Set<String> groups = template.skills().stream().map(skill -> skill.cast().group())
     *         .filter(group -> !group.isEmpty()).collect(Collectors.toSet());
     * mobs.fightEditor(player, template.fight(), groups)
     *     .thenAccept(edited -> edited.ifPresent(fight -> store.save(template.withFight(fight))));
     * }</pre>
     *
     * @param viewer      who is editing
     * @param fight       the fight as it stands
     * @param groupsInUse the rotation groups the template's skills name
     * @return the edited fight, or nothing when the viewer backed out
     * @since 1.198.0
     */
    public @NotNull CompletionStage<Optional<MobFight>> fightEditor(@NotNull Player viewer, @NotNull MobFight fight,
                                                                    @NotNull Set<String> groupsInUse) {
        List<String> groups = new java.util.TreeSet<>(groupsInUse).stream().filter(group -> !group.isBlank()).toList();
        return Inputs.of(plugin)
                .choice(viewer, Phrases.tr("{primary}&lFIGHT"), List.of("TIMING", "PHASES"))
                .label(part -> part.equals("TIMING") ? Phrases.tr("{primary}&lTIMING")
                        : Phrases.tr("{primary}&lPHASES &8[{info}{0}&8]", fight.phases().size()))
                .icon(part -> part.equals("TIMING") ? Material.CLOCK : Material.BLAZE_POWDER)
                .key(part -> part)
                .open()
                .thenCompose(part -> {
                    if (!part.completed()) return CompletableFuture.completedFuture(Optional.<MobFight>empty());
                    return part.value().equals("TIMING") ? fightTiming(viewer, fight, groups) : phases(viewer, fight);
                });
    }

    private CompletionStage<Optional<MobFight>> fightTiming(Player viewer, MobFight fight, List<String> groups) {
        FormKey<Duration> gcd = FormKey.duration("gcd");
        EditorForm form = EditorForm.of(plugin, viewer, Phrases.tr("{primary}&lTIMING"))
                .field(gcd, FormField.duration(gcd, Phrases.tr("Between two attacks"))
                        .defaultValue(zeroAsBlank(fight.globalCooldown())).optional())
                .hint(Phrases.tr("After any skill but EFFECT and COMMAND, how long before the next. 0 for none."));
        for (int index = 0; index < groups.size(); index++) {
            FormKey<Duration> period = FormKey.duration("group_" + index);
            form.field(period, FormField.duration(period, Phrases.tr("Group {0}, every", groups.get(index)))

                            .defaultValue(fight.period(groups.get(index))))
                    .hint(Phrases.tr("One skill of the group per period, picked by weight. 1s at least."));
        }
        return form.ask(values -> {
            Map<String, Duration> periods = new LinkedHashMap<>();
            for (int index = 0; index < groups.size(); index++) {
                periods.put(groups.get(index), values.getOr(FormKey.duration("group_" + index),
                        fight.period(groups.get(index))));
            }
            return fight.withGlobalCooldown(values.getOr(gcd, Duration.ZERO)).withGroups(periods);
        });
    }

    private CompletionStage<Optional<MobFight>> phases(Player viewer, MobFight fight) {
        CompletableFuture<Optional<MobFight>> edited = new CompletableFuture<>();
        Editors.of(plugin).list(new MobPhaseDescriptor(plugin), MobPhase.class, fight.phases())
                .title(Phrases.tr("{primary}&lPHASES"))
                .onSave(phases -> edited.complete(Optional.of(fight.withPhases(phases))))
                .onCancel(() -> edited.complete(Optional.empty()))
                .open(viewer);
        return edited;
    }

    /** Prefilled; blank clears it, and so does NONE, which older hints still name. */
    static FormField<String> optionalText(FormKey<String> key, String label, String current) {
        return FormField.text(key, label).defaultValue(current).optional();
    }

    /** A part picked from its names, NONE first, and CYCLE and RANDOM when the part has them. */
    private static EditorForm pick(EditorForm form, FormKey<String> key, String label, String current,
                                   List<String> names, boolean rolls) {
        List<String> keys = new java.util.ArrayList<>();
        keys.add(NONE);
        if (rolls) keys.addAll(List.of(MobLook.CYCLE, MobLook.RANDOM));
        keys.addAll(names);
        String shown = current.isBlank() ? NONE : current;
        return form.choice(key, label, shown, MobSkillDescriptor.options(keys, shown));
    }

    private static final String NONE = "NONE";

    private static String none(String picked) {
        return picked.trim().equalsIgnoreCase(NONE) ? "" : picked.trim();
    }

    private static @Nullable Duration zeroAsBlank(Duration duration) {
        return duration.isZero() ? null : duration;
    }

    private static String readable(String key) {
        String words = key.replace('_', ' ');
        return Character.toUpperCase(words.charAt(0)) + words.substring(1);
    }

    void stop() {
        engine.stop();
    }
}
