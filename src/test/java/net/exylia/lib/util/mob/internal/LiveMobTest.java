package net.exylia.lib.util.mob.internal;

import net.exylia.lib.util.mob.MobBehaviour;
import net.exylia.lib.util.mob.MobEnrage;
import net.exylia.lib.util.mob.MobFight;
import net.exylia.lib.util.mob.MobSkill;
import net.exylia.lib.util.mob.MobTemplate;
import org.bukkit.entity.EntityType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LiveMobTest {

    private static final UUID ALEX = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID STEVE = UUID.fromString("00000000-0000-0000-0000-00000000000b");

    private static LiveMob mob(MobSkill... skills) {
        return new LiveMob(MobTemplate.of("knight", EntityType.ZOMBIE).withSkills(List.of(skills)), null, false, 0);
    }

    @Test
    @DisplayName("a cooldown starts when the skill fires and holds until it runs out")
    void cooldown() {
        MobSkill leap = MobSkill.of(MobSkill.Type.LEAP, MobSkill.Trigger.ATTACK).withCooldown(Duration.ofSeconds(5));
        LiveMob mob = mob(leap);

        assertTrue(mob.attempt(0, leap, 1_000, 0));
        assertFalse(mob.attempt(0, leap, 5_999, 0));
        assertTrue(mob.attempt(0, leap, 6_000, 0));
    }

    @Test
    @DisplayName("a lost roll does not start the cooldown of an event skill")
    void lostRollKeepsReady() {
        MobSkill half = MobSkill.of(MobSkill.Type.HEAL, MobSkill.Trigger.DAMAGED)
                .withChance(0.5).withCooldown(Duration.ofSeconds(10));
        LiveMob mob = mob(half);

        assertFalse(mob.attempt(0, half, 1_000, 0.9));
        assertTrue(mob.attempt(0, half, 1_001, 0.1));
    }

    @Test
    @DisplayName("an interval skill waits its first period and spends each period, won or lost")
    void interval() {
        MobSkill every = MobSkill.of(MobSkill.Type.PUSH, MobSkill.Trigger.INTERVAL)
                .withChance(0.5).withCooldown(Duration.ofSeconds(10));
        LiveMob mob = mob(every);

        assertFalse(mob.attempt(0, every, 9_999, 0), "not before its first period");
        assertFalse(mob.attempt(0, every, 10_000, 0.9), "lost the roll");
        assertFalse(mob.attempt(0, every, 11_000, 0.1), "and that spent the period");
        assertTrue(mob.attempt(0, every, 20_000, 0.1));
    }

    @Test
    @DisplayName("an interval shorter than the mob's timer runs at the timer")
    void intervalFloor() {
        MobSkill fast = MobSkill.of(MobSkill.Type.PUSH, MobSkill.Trigger.INTERVAL).withCooldown(Duration.ZERO);

        assertEquals(MobSkill.MIN_INTERVAL, fast.period());
    }

    @Test
    @DisplayName("a low-health skill fires once, the first time health reaches the threshold")
    void lowHealthOnce() {
        MobSkill enrage = MobSkill.of(MobSkill.Type.HEAL, MobSkill.Trigger.LOW_HEALTH);
        LiveMob mob = mob(enrage);

        assertFalse(mob.lowHealth(0, enrage, 0.8, 0));
        assertTrue(mob.lowHealth(0, enrage, 0.3, 0));
        assertFalse(mob.lowHealth(0, enrage, 0.1, 0));
    }

    @Test
    @DisplayName("the top damager is whoever dealt most, and the share counts every source")
    void damage() {
        LiveMob mob = mob();
        mob.hurt(ALEX, 6);
        mob.hurt(STEVE, 10);
        mob.hurt(ALEX, 6);
        mob.hurt(null, 8);
        mob.hurt(STEVE, Double.NaN);

        assertEquals(Map.of(ALEX, 12.0, STEVE, 10.0), mob.damage());
        assertEquals(ALEX, mob.topDamager());
        assertEquals(22.0 / 30.0, mob.playerShare(), 1e-9);
    }

    @Test
    @DisplayName("a mob only the environment hurt has no top damager and no player share")
    void environmentOnly() {
        LiveMob mob = mob();
        mob.hurt(null, 20);

        assertNull(mob.topDamager());
        assertEquals(0, mob.playerShare());
        assertEquals(0, mob().playerShare(), "untouched is zero, not a division by zero");
    }

    @Test
    @DisplayName("a mob with no timer yet counts as gone")
    void aliveNeedsTimer() {
        assertFalse(mob().alive());
    }

    private static LiveMob hitsMob(int hits, long cooldownMillis, long lifetimeMillis) {
        return new LiveMob(MobTemplate.of("pinata", EntityType.LLAMA).withBehaviour(new MobBehaviour(hits,
                Duration.ofMillis(cooldownMillis), Duration.ofMillis(lifetimeMillis), 0)), null, false, 0);
    }

    @Test
    @DisplayName("hits count down, one per player per cooldown, and each counts one in the ledger")
    void hitsCountDown() {
        LiveMob mob = hitsMob(3, 500, 0);

        assertTrue(mob.usesHits());
        assertEquals(2, mob.hit(ALEX, 1_000));
        assertEquals(-1, mob.hit(ALEX, 1_499), "Alex is still on his cooldown");
        assertEquals(1, mob.hit(STEVE, 1_100), "the cooldown is per player");
        assertEquals(0, mob.hit(ALEX, 1_500), "the last hit breaks it");
        assertEquals(-1, mob.hit(STEVE, 5_000), "a broken mob counts nothing");

        assertEquals(Map.of(ALEX, 2.0, STEVE, 1.0), mob.damage());
        assertEquals(ALEX, mob.topDamager());
        assertEquals(1.0, mob.playerShare());
        assertEquals(0, mob.hitsLeft());
        assertEquals(3, mob.maxHits());
    }

    @Test
    @DisplayName("a mob with no hits is a health mob and counts none")
    void healthMobCountsNoHits() {
        LiveMob mob = mob();

        assertFalse(mob.usesHits());
        assertEquals(-1, mob.hit(ALEX, 0));
    }

    @Test
    @DisplayName("the lifetime runs out at its length, and zero never does")
    void lifetime() {
        assertFalse(hitsMob(1, 0, 60_000).expired(59_999));
        assertTrue(hitsMob(1, 0, 60_000).expired(60_000));
        assertFalse(mob().expired(Long.MAX_VALUE / 2));
    }

    @Test
    @DisplayName("the leash walks back past the roam and teleports eight blocks further")
    void leash() {
        assertEquals(LiveMob.Leash.STAY, LiveMob.leash(true, 10 * 10, 10));
        assertEquals(LiveMob.Leash.WALK_BACK, LiveMob.leash(true, 10.1 * 10.1, 10));
        assertEquals(LiveMob.Leash.WALK_BACK, LiveMob.leash(true, 18 * 18, 10));
        assertEquals(LiveMob.Leash.TELEPORT_BACK, LiveMob.leash(true, 18.1 * 18.1, 10));
        assertEquals(LiveMob.Leash.TELEPORT_BACK, LiveMob.leash(false, 0, 10), "another world");
        assertEquals(LiveMob.Leash.STAY, LiveMob.leash(false, 1e9, 0), "no roam, no leash");
    }

    @Test
    @DisplayName("only the latest speed boost puts the speed back")
    void speedBoost() {
        LiveMob mob = mob();
        mob.baseSpeed(0.175);
        int first = mob.boostSpeed();
        int second = mob.boostSpeed();

        assertFalse(mob.endBoost(first), "an earlier boost must not cut the later one short");
        assertTrue(mob.endBoost(second));
        assertEquals(0.175, mob.baseSpeed());
    }

    @Test
    @DisplayName("the global cooldown only ever moves later, and a staged cast holds the mob's turn until it ends")
    void globalCooldownAndActive() {
        LiveMob mob = mob(MobSkill.of(MobSkill.Type.LEAP, MobSkill.Trigger.INTERVAL));

        assertFalse(mob.globalCooling(0));
        mob.globalCooldown(3_000);
        mob.globalCooldown(1_000);
        assertTrue(mob.globalCooling(2_999), "an earlier deadline does not shorten it");
        assertFalse(mob.globalCooling(3_000));

        assertNull(mob.active());
        MobCaster.Active active = new MobCaster.Active();
        mob.active(active);
        assertEquals(active, mob.active());
        mob.active(null);
        assertNull(mob.active());
    }

    @Test
    @DisplayName("a step sounds once per stride on the ground, never for a knock or a jump")
    void stride() {
        LiveMob mob = mob();

        assertFalse(mob.stride(0, 0, true, 1));
        assertFalse(mob.stride(0.6, 0, true, 1));
        assertTrue(mob.stride(1.2, 0, true, 1));
        assertFalse(mob.stride(1.8, 0, true, 1));
        assertFalse(mob.stride(4, 0, true, 1), "a knock of two blocks is no step");
        assertFalse(mob.stride(4.9, 0, false, 1), "in the air");
        assertFalse(mob.stride(5.3, 0, true, 1));
        assertTrue(mob.stride(6.0, 0, true, 1));
    }

    @Test
    @DisplayName("the ambient sound waits a random part of its gap, then repeats around it")
    void ambient() {
        LiveMob mob = mob();
        java.util.Random fixed = new java.util.Random(4);

        assertFalse(mob.ambientDue(1_000, 8, fixed), "never as it spawns");
        assertFalse(mob.ambientDue(4_000, 8, fixed));
        assertTrue(mob.ambientDue(14_000, 8, fixed));
        assertFalse(mob.ambientDue(14_050, 8, fixed));
        assertFalse(mob().ambientDue(99_000, 0, fixed), "zero is never");
    }

    @Test
    @DisplayName("enrage comes once, after its time from the spawn, and never without one")
    void enrageTimer() {
        MobFight fight = MobFight.NONE.withEnrage(new MobEnrage(Duration.ofSeconds(300), 1.5, 1.3));
        LiveMob boss = new LiveMob(MobTemplate.of("boss", EntityType.ZOMBIE).withFight(fight), null, false, 1_000);
        assertFalse(boss.enrageDue(300_999));
        assertTrue(boss.enrageDue(301_000));
        assertTrue(boss.enraged());
        assertFalse(boss.enrageDue(400_000), "only once");
        assertFalse(mob().enrageDue(Long.MAX_VALUE / 2), "off by default");
        assertEquals(10, new MobEnrage(Duration.ofSeconds(1), 99, 0).damage());
        assertEquals(0.1, new MobEnrage(Duration.ofSeconds(1), 99, 0).speed());
    }

    @Test
    @DisplayName("the arena: inside within its radius in its world, everywhere without one")
    void arenaInside() {
        assertTrue(LiveMob.inside(true, 40 * 40, 40));
        assertFalse(LiveMob.inside(true, 40 * 40 + 1, 40));
        assertFalse(LiveMob.inside(false, 0, 40), "another world is outside");
        assertTrue(LiveMob.inside(false, 1e9, 0), "no arena");
        assertTrue(mob().inArena(new org.bukkit.Location(null, 1e6, 0, 0)));
    }

    @Test
    @DisplayName("a hit from outside the arena earns no credit, but still counts as damage taken")
    void arenaCredit() {
        LiveMob boss = mob();
        boss.hurt(LiveMob.credited(ALEX, true), 30);
        boss.hurt(LiveMob.credited(STEVE, false), 70);
        assertEquals(Map.of(ALEX, 30.0), boss.damage());
        assertEquals(ALEX, boss.topDamager());
        assertEquals(0.3, boss.playerShare(), 1e-9);
    }
}
