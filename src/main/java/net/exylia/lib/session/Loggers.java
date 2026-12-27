package net.exylia.lib.session;

import net.exylia.lib.internal.PerPlugin;
import net.exylia.lib.platform.Attributes;
import net.exylia.lib.task.TaskScheduler;
import net.exylia.lib.task.Tasks;
import net.exylia.lib.util.combat.Culprits;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.EntityTransformEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffect;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

/**
 * The body a player leaves behind when they disconnect mid-game: a real, killable mob wearing their armour, named
 * after them with the time left. Back in time, they take its place; killed or timed out, the game decides what that
 * costs them. Bodies are never saved with the world, so a restart leaves nothing behind.
 *
 * <pre>{@code
 * Loggers loggers = Loggers.of(plugin);
 * loggers.leave(player, Duration.ofMinutes(2), new Loggers.Owner() { ... });   // during the quit
 * loggers.rejoin(player, (body, spot, health) -> { ... });                    // during the join
 * }</pre>
 *
 * Folia: {@link #leave} runs on the quitting player's thread, {@link #rejoin} on the joining player's; every callback
 * of an {@link Owner} runs on the body's thread.
 *
 * @since 1.761.0
 */
public final class Loggers implements Listener {

    private static final PerPlugin<Loggers> BY_PLUGIN = new PerPlugin<>(Loggers::new, Loggers::close);

    /** What a game decides about one body. Every method runs on the body's thread. */
    public interface Owner {
        /** The body's name, asked once a second; {@code secondsLeft} counts down to the time-out. */
        @NotNull Component name(@NotNull Body body, long secondsLeft);

        /** Whether this player may hurt the body now. Mobs never may; lava, fire, falls and the void always do. */
        boolean canHit(@NotNull Body body, @NotNull Player attacker);

        /** The body died (or was killed by something that is not a player when {@code killer} is null). */
        void killed(@NotNull Body body, @Nullable Player killer, @NotNull Location at);

        /** Nobody came back in time, or the body's chunk went away. */
        void timedOut(@NotNull Body body, @NotNull Location at);

        /** Whether the body should go quietly now (the game ended); asked once a second. Default: never. */
        default boolean over(@NotNull Body body) {
            return false;
        }
    }

    /** Called when a player takes their body's place: where it stood and the health it had. On the player's thread. */
    @FunctionalInterface
    public interface Resume {
        void resume(@NotNull Body body, @NotNull Location spot, double health);
    }

    /** What the player had when they left; the body only stands in for them. */
    public static final class Body {
        private final UUID player;
        private final String name;
        private final long until;
        private final Owner owner;
        private final ItemStack[] contents;
        private final int level;
        private final float exp;
        private final int food;
        private final float saturation;
        private final Collection<PotionEffect> effects;
        final AtomicBoolean done = new AtomicBoolean();
        volatile Zombie entity;
        volatile Location spot;

        Body(Player player, long until, Owner owner) {
            this.player = player.getUniqueId();
            this.name = player.getName();
            this.until = until;
            this.owner = owner;
            ItemStack[] raw = player.getInventory().getContents();
            this.contents = new ItemStack[raw.length];
            for (int i = 0; i < raw.length; i++) contents[i] = raw[i] == null ? null : raw[i].clone();
            this.level = player.getLevel();
            this.exp = player.getExp();
            this.food = player.getFoodLevel();
            this.saturation = player.getSaturation();
            this.effects = List.copyOf(player.getActivePotionEffects());
            this.spot = player.getLocation();
        }

        public @NotNull UUID player() {
            return player;
        }

        public @NotNull String name() {
            return name;
        }

        public @NotNull Owner owner() {
            return owner;
        }

        public int level() {
            return level;
        }

        /** Seconds until it times out. */
        public long secondsLeft() {
            return Math.max(0, (until - System.currentTimeMillis() + 999) / 1000);
        }

        /** Copies of every item the player carried, for drops. */
        public @NotNull List<ItemStack> items() {
            List<ItemStack> out = new ArrayList<>();
            for (ItemStack item : contents) if (item != null && !item.getType().isAir()) out.add(item.clone());
            return out;
        }

        /** Puts what they had back on the rejoining player. On their thread. */
        public void restore(@NotNull Player player, double health) {
            player.getInventory().setContents(contents);
            AttributeInstance max = player.getAttribute(Attributes.MAX_HEALTH);
            player.setHealth(Math.max(0.5, Math.min(health, max == null ? 20 : max.getValue())));
            player.setFoodLevel(food);
            player.setSaturation(saturation);
            player.setLevel(level);
            player.setExp(exp);
            player.getActivePotionEffects().forEach(effect -> player.removePotionEffect(effect.getType()));
            player.addPotionEffects(effects);
        }
    }

    private final Plugin plugin;
    private final TaskScheduler tasks;
    private final NamespacedKey key;
    private final Map<UUID, Body> byPlayer = new ConcurrentHashMap<>();
    private final Map<UUID, Body> byEntity = new ConcurrentHashMap<>();

    private Loggers(Plugin plugin) {
        this.plugin = plugin;
        this.tasks = Tasks.of(plugin);
        this.key = new NamespacedKey(plugin, "logger");
        Bukkit.getPluginManager().registerEvents(this, plugin);
        tasks.runTimer(20, 20, this::tick);
    }

    /** This plugin's bodies; one per plugin. */
    public static @NotNull Loggers of(@NotNull Plugin plugin) {
        return BY_PLUGIN.get(plugin);
    }

    /** Whether a player is away with a body standing in for them. */
    public boolean away(@NotNull UUID player) {
        return byPlayer.containsKey(player);
    }

    public @NotNull Optional<Body> body(@NotNull UUID player) {
        return Optional.ofNullable(byPlayer.get(player));
    }

    /** Every body standing now. */
    public @NotNull List<Body> bodies() {
        return List.copyOf(byPlayer.values());
    }

    /**
     * Leaves a body where the player stands, for {@code wait}. On the player's thread, during their quit. The body
     * wears their armour and holds their main hand; it has their health and maximum health.
     */
    public @NotNull Body leave(@NotNull Player player, @NotNull Duration wait, @NotNull Owner owner) {
        Body body = new Body(player, System.currentTimeMillis() + wait.toMillis(), owner);
        Location at = player.getLocation();
        AttributeInstance playerMax = player.getAttribute(Attributes.MAX_HEALTH);
        double max = playerMax == null ? 20 : playerMax.getValue();
        Zombie zombie = at.getWorld().spawn(at, Zombie.class, z -> {
            z.setAdult();
            z.setAware(false);
            z.setSilent(true);
            z.setPersistent(false);
            z.setRemoveWhenFarAway(false);
            z.setCanPickupItems(false);
            z.setShouldBurnInDay(false);
            z.getPersistentDataContainer().set(key, PersistentDataType.STRING, body.player.toString());
            AttributeInstance zombieMax = z.getAttribute(Attributes.MAX_HEALTH);
            if (zombieMax != null) zombieMax.setBaseValue(max);
            z.setHealth(Math.max(0.5, Math.min(max, player.getHealth())));
            dress(z.getEquipment(), player);
            z.customName(owner.name(body, body.secondsLeft()));
            z.setCustomNameVisible(true);
        });
        at.getChunk().addPluginChunkTicket(plugin);
        body.entity = zombie;
        Body old = byPlayer.put(body.player, body);
        if (old != null) discard(old);
        byEntity.put(zombie.getUniqueId(), body);
        return body;
    }

    private static void dress(@Nullable EntityEquipment equipment, Player player) {
        if (equipment == null) return;
        ItemStack[] armour = player.getInventory().getArmorContents();
        ItemStack[] copy = new ItemStack[armour.length];
        for (int i = 0; i < armour.length; i++) copy[i] = armour[i] == null ? null : armour[i].clone();
        equipment.setArmorContents(copy);
        equipment.setItemInMainHand(player.getInventory().getItemInMainHand().clone());
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            try {
                equipment.setDropChance(slot, 0f);
            } catch (IllegalArgumentException notForThisMob) {
                // Body and saddle slots.
            }
        }
    }

    /**
     * A player joined: when their body still stands, they take its place and {@code resume} runs on their thread.
     * Call it during the join. False when there is no body.
     */
    public boolean rejoin(@NotNull Player player, @NotNull Resume resume) {
        Body body = byPlayer.get(player.getUniqueId());
        if (body == null || !body.done.compareAndSet(false, true)) return false;
        Zombie zombie = body.entity;
        Runnable back = () -> {
            Location spot = zombie.isValid() ? zombie.getLocation() : body.spot;
            double health = zombie.isValid() ? zombie.getHealth() : 20;
            remove(body);
            Runnable then = () -> resume.resume(body, spot, health);
            if (tasks.isOwnedBy(player)) then.run();
            else tasks.runAtEntity(player, then);
        };
        // Inside the join when this thread owns the body (always on Paper), so nothing else moves the player first.
        if (tasks.isOwnedBy(zombie)) back.run();
        else tasks.runAtEntity(zombie, back, back);
        return true;
    }

    /** Removes these bodies quietly, nobody is out (a game ended). */
    public void discard(@NotNull Predicate<Body> which) {
        for (Body body : List.copyOf(byPlayer.values())) if (which.test(body)) discard(body);
    }

    private void discard(Body body) {
        if (!body.done.compareAndSet(false, true)) return;
        Zombie zombie = body.entity;
        if (zombie == null) remove(body);
        else tasks.runAtEntity(zombie, () -> remove(body), () -> remove(body));
    }

    // ------------------------------------------------------------------ the body's end

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDamage(EntityDamageEvent event) {
        Body body = byEntity.get(event.getEntity().getUniqueId());
        if (body == null) return;
        Player attacker = Culprits.playerBehind(event);
        if (attacker == null) {
            // Mobs leave it alone; lava, fire, falls and the void do not.
            if (event instanceof EntityDamageByEntityEvent) event.setCancelled(true);
        } else {
            event.setCancelled(!body.owner.canHit(body, attacker));
        }
        if (event.isCancelled() || !(event.getEntity() instanceof Zombie zombie)) return;
        if (event.getFinalDamage() >= zombie.getHealth() + zombie.getAbsorptionAmount()) {
            event.setCancelled(true);
            end(body, attacker, false);
        }
    }

    /** Anything that still kills it (the void, a command): the same end, nothing of the mob's own dropped. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onDeath(EntityDeathEvent event) {
        Body body = byEntity.get(event.getEntity().getUniqueId());
        if (body == null) return;
        event.getDrops().clear();
        event.setDroppedExp(0);
        end(body, event.getEntity().getKiller(), false);
    }

    @EventHandler(ignoreCancelled = true)
    public void onTarget(EntityTargetEvent event) {
        if (byEntity.containsKey(event.getEntity().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onTransform(EntityTransformEvent event) {
        if (byEntity.containsKey(event.getEntity().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onCombust(EntityCombustEvent event) {
        if (byEntity.containsKey(event.getEntity().getUniqueId()) && event.getClass() == EntityCombustEvent.class) event.setCancelled(true);
    }

    /** Killed or timed out. On the body's thread. */
    private void end(Body body, @Nullable Player killer, boolean timedOut) {
        if (!body.done.compareAndSet(false, true)) return;
        Zombie zombie = body.entity;
        Location at = zombie != null && zombie.isValid() ? zombie.getLocation() : body.spot;
        remove(body);
        if (timedOut) body.owner.timedOut(body, at);
        else body.owner.killed(body, killer, at);
    }

    private void remove(Body body) {
        byPlayer.remove(body.player, body);
        Zombie zombie = body.entity;
        if (zombie == null) return;
        byEntity.remove(zombie.getUniqueId());
        if (zombie.isValid()) {
            zombie.getChunk().removePluginChunkTicket(plugin);
            zombie.remove();
        }
    }

    // ------------------------------------------------------------------ the clock

    private void tick() {
        long now = System.currentTimeMillis();
        for (Body body : List.copyOf(byPlayer.values())) {
            Zombie zombie = body.entity;
            if (zombie == null) continue;
            tasks.runAtEntity(zombie, () -> {
                if (body.done.get()) return;
                if (body.owner.over(body)) {
                    body.done.set(true);
                    remove(body);
                } else if (now >= body.until) {
                    end(body, null, true);
                } else {
                    body.spot = zombie.getLocation();
                    zombie.customName(body.owner.name(body, body.secondsLeft()));
                }
            }, () -> {
                // The body is gone without dying (its chunk went): timed out where it last stood.
                if (!body.done.get()) tasks.runAtLocation(body.spot, () -> end(body, null, true));
            });
        }
    }

    /** Bodies go now. The library does it after the plugin's {@code onDisable}; calling it from there still works. */
    public static void release(@NotNull Plugin plugin) {
        BY_PLUGIN.release(plugin);
    }

    private void close() {
        HandlerList.unregisterAll(this);
        for (Body body : byPlayer.values()) {
            try {
                Entity entity = body.entity;
                if (entity != null && entity.isValid()) entity.remove();
            } catch (RuntimeException notThisThread) {
                // Folia: not saved with the world either way.
            }
        }
        byPlayer.clear();
        byEntity.clear();
    }
}
