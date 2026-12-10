package net.exylia.lib.util.mob;

import net.exylia.lib.util.Effects;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MobCodecTest {

    private final List<String> problems = new ArrayList<>();

    private void problem(String where, String problem) {
        problems.add(where + ": " + problem);
    }

    @Test
    @DisplayName("every skill type round-trips with every field it can hold")
    void skillsRoundTrip() {
        List<MobSkill> skills = new ArrayList<>();
        for (MobSkill.Type type : MobSkill.Type.values()) {
            for (MobSkill.Trigger trigger : MobSkill.Trigger.values()) {
                skills.add(MobSkill.of(type, trigger));
            }
        }
        skills.add(new MobSkill(MobSkill.Trigger.LOW_HEALTH, MobSkill.Type.COMMAND, 0.25,
                Duration.ofMillis(1500), 0.4, 2.5, 3, Duration.ofSeconds(7), "say %player% \"hi\"\nline two"));

        List<MobSkill> read = MobCodec.decodeSkills(MobCodec.encodeSkills(skills), this::problem);

        assertEquals(skills, read);
        assertTrue(problems.isEmpty(), problems.toString());
    }

    @Test
    @DisplayName("defaults are not written, and times are seconds")
    void skillsCompact() {
        String stored = MobCodec.encodeSkills(List.of(
                MobSkill.of(MobSkill.Type.TELEPORT, MobSkill.Trigger.ATTACK).withCooldown(Duration.ofMillis(2500))));

        assertEquals("[{\"trigger\":\"ATTACK\",\"type\":\"TELEPORT\",\"cooldown\":2.5}]", stored);
    }

    @Test
    @DisplayName("an unknown skill costs itself, not the list")
    void unknownSkillSkipped() {
        List<MobSkill> read = MobCodec.decodeSkills("""
                [{"trigger":"ATTACK","type":"BLACK_HOLE"},
                 {"trigger":"SOMEDAY","type":"LEAP"},
                 "nonsense",
                 {"trigger":"interval","type":"heal","amount":30}]""", this::problem);

        assertEquals(1, read.size());
        assertEquals(MobSkill.Type.HEAL, read.get(0).type());
        assertEquals(30, read.get(0).amount());
        assertEquals(1.0, read.get(0).chance(), "a missing chance always fires");
        assertEquals(3, problems.size(), problems.toString());
    }

    @Test
    @DisplayName("out-of-range numbers are clamped, not trusted")
    void skillClamped() {
        MobSkill skill = MobCodec.decodeSkills(
                "[{\"trigger\":\"DAMAGED\",\"type\":\"PUSH\",\"chance\":7,\"radius\":-3,\"cooldown\":-1}]").get(0);

        assertEquals(1, skill.chance());
        assertEquals(0, skill.radius());
        assertEquals(Duration.ZERO, skill.cooldown());
    }

    @Test
    @DisplayName("empty parts are stored as null, and null reads as empty")
    void emptyIsNull() {
        assertNull(MobCodec.encodeSkills(List.of()));
        assertNull(MobCodec.encodeAttributes(Map.of()));
        assertNull(MobCodec.encodeFlags(Set.of()));
        assertNull(MobCodec.encodeEffects(List.of()));
        assertTrue(MobCodec.decodeSkills(null).isEmpty());
        assertTrue(MobCodec.decodeAttributes(null).isEmpty());
        assertTrue(MobCodec.decodeFlags(null).isEmpty());
        assertTrue(MobCodec.decodeEffects(null).isEmpty());
    }

    @Test
    @DisplayName("attributes round-trip sorted, and old key spellings read as the new one")
    void attributes() {
        Map<String, Double> attributes = Map.of("max_health", 80.0, "attack_damage", 7.5, "scale", 1.4);

        String stored = MobCodec.encodeAttributes(attributes);

        assertEquals("{\"attack_damage\":7.5,\"max_health\":80.0,\"scale\":1.4}", stored);
        assertEquals(attributes, MobCodec.decodeAttributes(stored));
        assertEquals(Map.of("max_health", 20.0, "movement_speed", 0.3),
                MobCodec.decodeAttributes("{\"generic.max_health\":20,\"minecraft:movement_speed\":0.3,"
                        + "\"armor\":\"lots\"}", this::problem));
        assertEquals(1, problems.size(), problems.toString());
    }

    @Test
    @DisplayName("flags round-trip in declaration order, unknown ones reported")
    void flags() {
        Set<MobFlag> flags = EnumSet.of(MobFlag.NO_SUN_BURN, MobFlag.GLOWING);

        assertEquals("[\"GLOWING\",\"NO_SUN_BURN\"]", MobCodec.encodeFlags(flags));
        assertEquals(flags, MobCodec.decodeFlags("[\"GLOWING\",\"NO_SUN_BURN\",\"FLYING\"]", this::problem));
        assertEquals(1, problems.size());
    }

    @Test
    @DisplayName("potion effects store as the lines a config already writes")
    void effects() {
        List<Effects.ParsedEffect> effects = List.of(Effects.parse("SPEED|2|infinite"),
                Effects.parse("SLOWNESS|1|5|false|false"));

        String stored = MobCodec.encodeEffects(effects);

        assertEquals("[\"SPEED|2|infinite\",\"SLOWNESS|1|5|false|false\"]", stored);
        assertEquals(effects, MobCodec.decodeEffects(stored));
        assertEquals(1, MobCodec.decodeEffects("[\"SPEED|2\",\"minecraft:speed\"]", this::problem).size());
        assertEquals(1, problems.size());
    }

    @Test
    @DisplayName("a column that is not JSON is reported and reads as nothing")
    void malformed() {
        assertTrue(MobCodec.decodeSkills("{oops", this::problem).isEmpty());
        assertTrue(MobCodec.decodeFlags("{\"a\":1}", this::problem).isEmpty());
        assertEquals(2, problems.size());
    }

    @Test
    @DisplayName("a behaviour round-trips, writes only what is not a default, and none is null")
    void behaviourRoundTrip() {
        MobBehaviour behaviour = new MobBehaviour(40, Duration.ofMillis(500), Duration.ofMinutes(5), 12.5);

        assertEquals(behaviour, MobCodec.decodeBehaviour(MobCodec.encodeBehaviour(behaviour), this::problem));
        assertEquals("{\"hits\":40,\"hitCooldown\":0.5,\"lifetime\":300.0,\"roam\":12.5}",
                MobCodec.encodeBehaviour(behaviour));
        assertEquals("{\"roam\":3.0}", MobCodec.encodeBehaviour(MobBehaviour.NONE.withRoam(3)));
        assertEquals("{\"hits\":5}", MobCodec.encodeBehaviour(MobBehaviour.NONE.withHits(5)));
        assertNull(MobCodec.encodeBehaviour(MobBehaviour.NONE));
        assertEquals(MobBehaviour.NONE, MobCodec.decodeBehaviour(null));
        assertTrue(problems.isEmpty(), problems.toString());
    }

    @Test
    @DisplayName("a behaviour it cannot read costs the field, never the template")
    void behaviourTolerant() {
        assertEquals(MobBehaviour.NONE.withHits(5),
                MobCodec.decodeBehaviour("{\"hits\":5,\"roam\":\"far\",\"lifetime\":-3,\"wings\":true}", this::problem));
        assertEquals(MobBehaviour.NONE, MobCodec.decodeBehaviour("[1,2]", this::problem));
        assertEquals(MobBehaviour.NONE, MobCodec.decodeBehaviour("{broken", this::problem));
        assertEquals(2, problems.size(), problems.toString());
    }

    @Test
    @DisplayName("a look round-trips, blanks are not written, and keywords read in any case")
    void lookRoundTrip() {
        MobLook look = new MobLook("CREAMY", MobLook.CYCLE, "light_purple", "confetti");

        assertEquals(look, MobCodec.decodeLook(MobCodec.encodeLook(look), this::problem));
        assertEquals("{\"body\":\"CYCLE\",\"aura\":\"confetti\"}",
                MobCodec.encodeLook(new MobLook("", "cycle", " ", "confetti")));
        assertNull(MobCodec.encodeLook(MobLook.NONE));
        assertEquals(MobLook.NONE.withGlow(MobLook.RANDOM),
                MobCodec.decodeLook("{\"glow\":\"random\",\"sparkle\":1}", this::problem));
        assertEquals(MobLook.NONE, MobCodec.decodeLook("\"text\"", this::problem));
        assertEquals(1, problems.size(), problems.toString());
    }

    @Test
    @DisplayName("reactions round-trip, AUTO and numbers-on are not written, and a 1.195 look reads with every reaction AUTO")
    void lookReactions() {
        String stored = "{\"variant\":\"CREAMY\",\"body\":\"CYCLE\",\"glow\":\"RANDOM\",\"aura\":\"confetti\"}";
        MobLook old = MobCodec.decodeLook(stored, this::problem);
        assertEquals(new MobLook("CREAMY", MobLook.CYCLE, MobLook.RANDOM, "confetti"), old);
        assertEquals(MobLook.AUTO, old.spawn());
        assertTrue(old.numbers());
        assertEquals(stored, MobCodec.encodeLook(old), "an old look writes back byte for byte");

        MobLook look = MobLook.NONE.withSpawn(" Portal ").withHurt("auto").withDeath("OFF").withLow("frantic")
                .withNumbers(false);
        assertEquals("portal", look.spawn());
        assertEquals(MobLook.AUTO, look.hurt());
        assertEquals(MobLook.OFF, look.death());
        assertEquals("{\"spawn\":\"portal\",\"death\":\"none\",\"low\":\"frantic\",\"numbers\":false}",
                MobCodec.encodeLook(look));
        assertEquals(look, MobCodec.decodeLook(MobCodec.encodeLook(look), this::problem));
        assertTrue(look.vanillaAppearance());
        assertEquals(MobLook.NONE, MobCodec.decodeLook("{\"numbers\":\"maybe\"}", this::problem),
                "a numbers flag that is no boolean keeps them on");
        assertEquals(0, problems.size(), problems.toString());
    }

    @Test
    @DisplayName("a skill stored before effects existed still reads, and effects round-trip")
    void skillEffect() {
        List<MobSkill> old = MobCodec.decodeSkills(
                "[{\"trigger\":\"DAMAGED\",\"type\":\"PUSH\",\"radius\":3.0,\"amount\":1.2}]", this::problem);
        assertEquals(1, old.size());
        assertEquals("", old.get(0).effect());

        MobSkill blink = new MobSkill(MobSkill.Trigger.INTERVAL, MobSkill.Type.TELEPORT, 0.25, Duration.ofSeconds(4),
                0.3, 6, 0, Duration.ZERO, "", "[SOUND] ENTITY_ENDERMAN_TELEPORT;1;1.2\n[PARTICLE] PORTAL;count:50");
        String stored = MobCodec.encodeSkills(List.of(blink));
        assertTrue(stored.contains("\"effect\":"), stored);
        assertEquals(List.of(blink), MobCodec.decodeSkills(stored, this::problem));
        assertTrue(problems.isEmpty(), problems.toString());
    }

    @Test
    @DisplayName("a chance saved out of range by the old percent form reads back clamped")
    void chanceClamped() {
        List<MobSkill> read = MobCodec.decodeSkills(
                "[{\"trigger\":\"DAMAGED\",\"type\":\"JUMP\",\"chance\":1000000.0,\"threshold\":-2}]");

        assertEquals(1.0, read.get(0).chance());
        assertEquals(0.0, read.get(0).threshold());
    }

    @Test
    @DisplayName("a 1.195 skill column decodes to no cast and re-encodes byte for byte")
    void goldenLegacySkills() {
        String stored = "[{\"trigger\":\"DAMAGED\",\"type\":\"EFFECT\",\"text\":\"[SOUND] ENTITY_LLAMA_HURT;1;1.4\"},"
                + "{\"trigger\":\"INTERVAL\",\"type\":\"TELEPORT\",\"chance\":0.25,\"cooldown\":4.0,\"radius\":6.0,"
                + "\"effect\":\"[PARTICLE] PORTAL;count:50\"},"
                + "{\"trigger\":\"LOW_HEALTH\",\"type\":\"HEAL\",\"cooldown\":5.0,\"threshold\":0.4,\"amount\":20.0}]";

        List<MobSkill> read = MobCodec.decodeSkills(stored, this::problem);

        assertEquals(3, read.size());
        read.forEach(skill -> assertEquals(MobSkill.Cast.NONE, skill.cast()));
        assertEquals(stored, MobCodec.encodeSkills(read));
        assertNull(MobCodec.encodeFight(MobFight.NONE));
        assertEquals(MobFight.NONE, MobCodec.decodeFight(null));
        assertTrue(problems.isEmpty(), problems.toString());
    }

    @Test
    @DisplayName("a cast round-trips with every field, and writes only what is not a default")
    void castRoundTrip() {
        MobSkill.Cast cast = new MobSkill.Cast("slam", MobSkill.Aim.CONE, Duration.ofMillis(900), "slam", "{warning}",
                75, new MobSkill.Gate(0.1, 0.8, 2, 6, 16, 2), "melee", "stomp", "[SOUND] ENTITY_RAVAGER_ROAR;1;0.7");
        MobSkill skill = MobSkill.of(MobSkill.Type.AREA_DAMAGE, MobSkill.Trigger.INTERVAL).withCast(cast);

        assertEquals(List.of(skill), MobCodec.decodeSkills(MobCodec.encodeSkills(List.of(skill)), this::problem));
        MobSkill slam = MobSkill.of(MobSkill.Type.AREA_DAMAGE, MobSkill.Trigger.INTERVAL).withCast(MobSkill.Cast.NONE
                .withName("slam").withAim(MobSkill.Aim.SELF).withWindup(Duration.ofMillis(900)).withGroup("melee")
                .withWhen(MobSkill.Gate.ANY.withNearby(16).withRange(0, 6)));
        assertEquals("[{\"trigger\":\"INTERVAL\",\"type\":\"AREA_DAMAGE\",\"cooldown\":10.0,\"radius\":4.0,"
                + "\"amount\":4.0,\"cast\":{\"name\":\"slam\",\"aim\":\"SELF\",\"windup\":0.9,"
                + "\"when\":{\"maxRange\":6.0,\"nearby\":16.0},\"group\":\"melee\"}}]",
                MobCodec.encodeSkills(List.of(slam)));
        assertTrue(problems.isEmpty(), problems.toString());
    }

    @Test
    @DisplayName("an unknown aim is reported and read as AUTO; the rest of the cast survives")
    void unknownAim() {
        MobSkill skill = MobCodec.decodeSkills("[{\"trigger\":\"INTERVAL\",\"type\":\"PUSH\","
                + "\"cast\":{\"aim\":\"SIDEWAYS\",\"windup\":1.5,\"when\":7}}]", this::problem).get(0);

        assertEquals(MobSkill.Aim.AUTO, skill.cast().aim());
        assertEquals(Duration.ofMillis(1500), skill.cast().windup());
        assertEquals(MobSkill.Gate.ANY, skill.cast().when());
        assertEquals(2, problems.size(), problems.toString());
    }

    @Test
    @DisplayName("a fight round-trips, sorts its phases and drops what it cannot read")
    void fightRoundTrip() {
        MobFight fight = new MobFight(Duration.ofMillis(1500),
                Map.of("tricks", Duration.ofSeconds(4), "melee", Duration.ofSeconds(6)),
                List.of(new MobPhase(0.25, "", "&4☠", 1.5, 1.5, 2), new MobPhase(0.5, "enrage", "&c⚡", 1.3, 1.25, 1)));

        String stored = MobCodec.encodeFight(fight);

        assertEquals("{\"gcd\":1.5,\"groups\":{\"melee\":6.0,\"tricks\":4.0},\"phases\":["
                + "{\"below\":0.5,\"style\":\"enrage\",\"suffix\":\"&c⚡\",\"speed\":1.3,\"damage\":1.25},"
                + "{\"below\":0.25,\"suffix\":\"&4☠\",\"speed\":1.5,\"damage\":1.5,\"resist\":2.0}]}", stored);
        assertEquals(fight, MobCodec.decodeFight(stored, this::problem));
        assertTrue(problems.isEmpty(), problems.toString());

        MobFight tolerant = MobCodec.decodeFight("{\"groups\":{\"a\":\"soon\",\"b\":2},"
                + "\"phases\":[{\"suffix\":\"x\"},{\"below\":0.3}]}", this::problem);
        assertEquals(Map.of("b", Duration.ofSeconds(2)), tolerant.groups());
        assertEquals(1, tolerant.phases().size());
        assertEquals(2, problems.size(), problems.toString());
    }

    @Test
    @DisplayName("a model round-trips, leaves its defaults out and reads an unknown death as AUTO")
    void modelRoundTrip() {
        MobModel model = MobModel.of("Stone_Golem").withScale(1.5)
                .withState("cast:slam", "animation.golem.slam").withDeath(MobModel.Death.APART).withLookAt(false);

        String stored = MobCodec.encodeModel(model);

        assertEquals("{\"model\":\"stone_golem\",\"scale\":1.5,\"states\":{\"cast:slam\":\"animation.golem.slam\"},"
                + "\"death\":\"APART\",\"lookAt\":false}", stored);
        assertEquals(model, MobCodec.decodeModel(stored, this::problem));
        assertNull(MobCodec.encodeModel(MobModel.NONE));
        assertEquals(MobModel.NONE, MobCodec.decodeModel(null));
        assertEquals("{\"model\":\"wisp\"}", MobCodec.encodeModel(MobModel.of("wisp")));

        MobModel odd = MobCodec.decodeModel("{\"model\":\"wisp\",\"death\":\"EXPLODE\"}", this::problem);
        assertEquals(MobModel.Death.AUTO, odd.death());
        assertFalse(problems.isEmpty());
        assertTrue(MobTemplate.of("w", org.bukkit.entity.EntityType.ZOMBIE).withModel(odd).model().has());
    }

    @Test
    @DisplayName("model tweaks round-trip, and a model without them stores as before")
    void tweaksRoundTrip() {
        net.exylia.lib.model.ModelTweaks tweaks = net.exylia.lib.model.ModelTweaks.NONE
                .withOffset(0, -0.25, 0.5)
                .withBone("Cape", net.exylia.lib.model.ModelTweaks.Bone.HIDDEN)
                .withBone("crown", new net.exylia.lib.model.ModelTweaks.Bone(false, "minecraft:GOLD_BLOCK"))
                .withSpeed("walk", 1.25)
                .withSpeed("idle", 1)
                .withHitbox(2, 3.5);
        MobModel model = MobModel.of("king").withTweaks(tweaks);

        String stored = MobCodec.encodeModel(model);

        assertEquals("{\"model\":\"king\",\"tweaks\":{\"offset\":[0.0,-0.25,0.5],"
                + "\"bones\":{\"cape\":{\"hidden\":true},\"crown\":{\"material\":\"gold_block\"}},"
                + "\"speeds\":{\"walk\":1.25},\"hitbox\":[2.0,3.5]}}", stored);
        assertEquals(model, MobCodec.decodeModel(stored, this::problem));
        assertEquals(1.25, model.options().tweaks().speed("WALK"));
        assertEquals("{\"model\":\"wisp\"}", MobCodec.encodeModel(MobModel.of("wisp")
                .withTweaks(net.exylia.lib.model.ModelTweaks.NONE.withSpeed("walk", 1))));
        assertEquals(net.exylia.lib.model.ModelTweaks.NONE,
                MobCodec.decodeModel("{\"model\":\"wisp\",\"tweaks\":7}", this::problem).tweaks());
    }

    @Test
    @DisplayName("a model's own sounds round-trip, and a silent model stores as before")
    void soundsRoundTrip() {
        MobModel model = MobModel.of("golem").withSounds(net.exylia.lib.util.mob.MobSounds.NONE
                .withStep("minecraft:entity.iron_golem.step|1|0.7").withHurt(" ENTITY_IRON_GOLEM_HURT ")
                .withEvery(12));

        String stored = MobCodec.encodeModel(model);

        assertEquals("{\"model\":\"golem\",\"sounds\":{\"step\":\"minecraft:entity.iron_golem.step|1|0.7\","
                + "\"hurt\":\"ENTITY_IRON_GOLEM_HURT\",\"every\":12.0}}", stored);
        assertEquals(model, MobCodec.decodeModel(stored, this::problem));
        assertEquals("{\"model\":\"wisp\"}", MobCodec.encodeModel(MobModel.of("wisp")));
        assertEquals(net.exylia.lib.util.mob.MobSounds.NONE,
                MobCodec.decodeModel("{\"model\":\"wisp\",\"sounds\":3}", this::problem).sounds());
    }

    @Test
    @DisplayName("a body and its attacks round-trip, and a model on the vanilla body stores as before")
    void bodyRoundTrip() {
        MobModel model = MobModel.of("golem")
                .withBody(net.exylia.lib.util.mob.MobBody.of(net.exylia.lib.util.mob.MobBody.Kind.HEAVY).withSpeed(2.2))
                .withAttacks(List.of(net.exylia.lib.util.mob.MobAttack.melee("slam").withReach(2.5).withDamage(9)
                                .withCooldown(Duration.ofSeconds(3)),
                        net.exylia.lib.util.mob.MobAttack.ranged("bolt", "small_fireball")));

        String stored = MobCodec.encodeModel(model);

        assertEquals("{\"model\":\"golem\",\"body\":{\"kind\":\"HEAVY\",\"speed\":2.2},\"attacks\":["
                + "{\"name\":\"slam\",\"reach\":2.5,\"damage\":9.0,\"cooldown\":3.0},"
                + "{\"name\":\"bolt\",\"reach\":12.0,\"cooldown\":2.0,\"projectile\":\"SMALL_FIREBALL\"}]}", stored);
        assertEquals(model, MobCodec.decodeModel(stored, this::problem));
        assertTrue(model.custom());
        assertFalse(MobModel.of("golem").custom());
        assertEquals(List.of(net.exylia.lib.util.mob.MobAttack.DEFAULT), MobModel.of("golem").strikes());
        assertEquals(net.exylia.lib.util.mob.MobBody.VANILLA,
                MobCodec.decodeModel("{\"model\":\"w\",\"body\":{\"kind\":\"DRAGON\"}}", this::problem).body());
    }

    @Test
    @DisplayName("enrage and arena round-trip, and a fight without them reads as before")
    void enrageArenaRoundTrip() {
        MobFight fight = MobFight.NONE.withEnrage(new MobEnrage(Duration.ofSeconds(300), 1.5, 1.3)).withArena(40);
        String stored = MobCodec.encodeFight(fight);
        assertEquals(fight, MobCodec.decodeFight(stored, this::problem));
        assertTrue(stored.contains("\"enrage\":{\"after\":300.0,\"damage\":1.5,\"speed\":1.3}"), stored);
        assertTrue(stored.contains("\"arena\":40.0"), stored);
        MobFight old = MobCodec.decodeFight("{\"gcd\":1.5}", this::problem);
        assertEquals(MobEnrage.NONE, old.enrage());
        assertEquals(0, old.arena());
        assertNull(MobCodec.encodeFight(new MobFight(Duration.ZERO, Map.of(), List.of())));
    }

    @Test
    @DisplayName("a phase's model size and outline round-trip, and old phases keep the model as it is")
    void phaseLookRoundTrip() {
        MobFight fight = new MobFight(Duration.ZERO, Map.of(),
                List.of(new MobPhase(0.5, "", "", 1, 1, 1, 1.3, "#ff3b3b"), new MobPhase(0.2, "", "", 1, 1, 1)));

        MobFight read = MobCodec.decodeFight(MobCodec.encodeFight(fight), this::problem);

        assertEquals(fight, read);
        assertEquals(1.3, read.phases().get(0).size());
        assertEquals(0xFF3B3B, read.phases().get(0).glowColour());
        assertEquals(-1, read.phases().get(1).glowColour());
        assertEquals(0xFF5555, new MobPhase(0.5, "", "", 1, 1, 1, 1, "red").glowColour());
        assertEquals(-1, new MobPhase(0.5, "", "", 1, 1, 1, 1, "sparkly").glowColour());
    }
}
