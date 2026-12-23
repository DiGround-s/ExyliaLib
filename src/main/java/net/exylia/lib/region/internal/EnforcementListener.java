package net.exylia.lib.region.internal;

import net.exylia.lib.region.RegionSnapshot;
import net.exylia.lib.task.Tasks;
import net.exylia.lib.util.combat.Culprits;
import net.exylia.lib.region.internal.RegionEnforcement.Check;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Directional;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.GlowItemFrame;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Painting;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Trident;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.AreaEffectCloudApplyEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.PotionSplashEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectTypeCategory;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Applies the common policies of the regions whose owner asked for it.
 *
 * <h2>Why HIGH with ignoreCancelled</h2>
 * A protection refuses at {@code HIGH} or earlier, so the plugin that owns a region can
 * still overrule it at {@code HIGHEST} — a duel room re-allowing PvP — and a refusal
 * already made by somebody else is not looked at twice.
 *
 * <h2>What is not here</h2>
 * {@code entry}, {@code exit} and {@code region_members_only} have one consumer and no
 * member concept in the library; explosions have no player to put through an audience, so
 * the one explosion rule here, {@code explosion_player_blocks_only}, asks none; temporary
 * and re-given blocks belong to {@link PlacedBlockRuntime}.
 *
 * <p>Every handler returns on {@link RegionEnforcement#active()} first. Handlers run on
 * the thread that owns the event, as Folia requires, and schedule nothing but the
 * projectile check of {@code projectiles_stay_inside}, which follows the projectile.
 */
public final class EnforcementListener implements Listener {

    /** How often a bound projectile is checked, in ticks. */
    private static final long PROJECTILE_CHECK_TICKS = 5;
    /** Checks before a bound projectile is removed anyway: a minute. */
    private static final int PROJECTILE_MAX_CHECKS = 240;

    private final Plugin plugin;

    public EnforcementListener(Plugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (!RegionEnforcement.active()) return;
        Block block = event.getBlock();
        if (denies(event.getPlayer(), block, Check.BREAK, block.getType())) event.setCancelled(true);
    }

    /** Scooping a fluid takes it out of the region, so it is a break of that fluid. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent event) {
        if (!RegionEnforcement.active()) return;
        Block block = event.getBlock();
        if (denies(event.getPlayer(), block, Check.BREAK, block.getType())) event.setCancelled(true);
    }

    /** Also every block of a multi-place: {@code BlockMultiPlaceEvent} shares this handler list. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        if (!RegionEnforcement.active()) return;
        Block block = event.getBlockPlaced();
        if (denies(event.getPlayer(), block, Check.BUILD, block.getType())) event.setCancelled(true);
    }

    /**
     * Pouring a bucket is building, though it never fires a place event. Against a
     * block list it counts as the bucket, such as {@code WATER_BUCKET}.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        if (!RegionEnforcement.active()) return;
        if (denies(event.getPlayer(), event.getBlock(), Check.BUILD, event.getBucket())) {
            event.setCancelled(true);
        }
    }

    /**
     * TNT, creepers, crystals, fireballs: the explosion goes off and still hurts, but the
     * map's blocks are taken out of what it breaks. The block record is armed for every
     * region declaring the flag, so a server without one returns on its gate.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        if (!RegionEnforcement.active() || !PlacedBlockRuntime.tracking()) return;
        spareMap(event.blockList());
    }

    /** Beds and respawn anchors set off in the wrong dimension. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        if (!RegionEnforcement.active() || !PlacedBlockRuntime.tracking()) return;
        spareMap(event.blockList());
    }

    /** Nothing is pushed into a region, or out of it, by a piston standing outside. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        if (!RegionEnforcement.active()) return;
        Block piston = event.getBlock();
        // The head itself takes the block in front.
        if (across(piston, piston.getRelative(event.getDirection()), Check.BUILD, Material.PISTON_HEAD)
                || moves(piston, event.getBlocks(), event.getDirection())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        if (!RegionEnforcement.active()) return;
        if (moves(event.getBlock(), event.getBlocks(), event.getDirection())) event.setCancelled(true);
    }

    private static boolean moves(Block piston, List<Block> blocks, BlockFace direction) {
        for (Block block : blocks) {
            if (across(piston, block, Check.BREAK, block.getType())
                    || across(piston, block.getRelative(direction), Check.BUILD, block.getType())) return true;
        }
        return false;
    }

    /** Water and lava poured outside stop at the edge; a fountain inside flows on. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFlow(BlockFromToEvent event) {
        if (!RegionEnforcement.active()) return;
        if (across(event.getBlock(), event.getToBlock(), Check.BUILD, event.getBlock().getType())) event.setCancelled(true);
    }

    /** A dispenser on the edge empties its bucket into the block in front. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDispense(BlockDispenseEvent event) {
        if (!RegionEnforcement.active() || !event.getItem().getType().name().endsWith("BUCKET")) return;
        Block block = event.getBlock();
        if (!(block.getBlockData() instanceof Directional facing)) return;
        Block front = block.getRelative(facing.getFacing());
        boolean scoops = event.getItem().getType() == Material.BUCKET;
        if (across(block, front, scoops ? Check.BREAK : Check.BUILD,
                scoops ? front.getType() : event.getItem().getType())) event.setCancelled(true);
    }

    /** Sand dropped or thrown from outside does not land inside. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onLand(EntityChangeBlockEvent event) {
        if (!RegionEnforcement.active()) return;
        if (!(event.getEntity() instanceof FallingBlock falling) || event.getTo().isAir()) return;
        Location origin = falling.getOrigin();
        Block block = event.getBlock();
        if (origin == null || !block.getWorld().equals(origin.getWorld())) return;
        if (RegionEnforcement.deniesAcross(block.getWorld().getUID(), origin.getBlockX(), origin.getBlockY(), origin.getBlockZ(),
                block.getX(), block.getY(), block.getZ(), Check.BUILD, event.getTo())) event.setCancelled(true);
    }

    /** Paintings and frames are part of the map, though they are entities: breaking one is a break. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHangingBreak(HangingBreakEvent event) {
        if (!RegionEnforcement.active()) return;
        Entity hanging = event.getEntity();
        if (event instanceof HangingBreakByEntityEvent by && Culprits.playerBehind(by.getRemover()) instanceof Player player) {
            if (breaksEntity(player, hanging)) event.setCancelled(true);
        } else if (event.getCause() == HangingBreakEvent.RemoveCause.EXPLOSION) {
            Block block = hanging.getLocation().getBlock();
            if (RegionEnforcement.sparesFromExplosion(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ())) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHangingPlace(HangingPlaceEvent event) {
        if (!RegionEnforcement.active() || event.getPlayer() == null) return;
        Location at = event.getEntity().getLocation();
        if (RegionEnforcement.denies(event.getPlayer(), at.getWorld().getUID(), at.getBlockX(), at.getBlockY(), at.getBlockZ(),
                Check.BUILD, shape(event.getEntity()))) event.setCancelled(true);
    }

    /** Hitting a frame takes its item out, and hitting an armour stand breaks it. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHitDecoration(EntityDamageByEntityEvent event) {
        if (!RegionEnforcement.active()) return;
        if (!(event.getEntity() instanceof ItemFrame || event.getEntity() instanceof ArmorStand)) return;
        Player player = Culprits.playerBehind(event);
        if (player != null && breaksEntity(player, event.getEntity())) event.setCancelled(true);
    }

    private static boolean breaksEntity(Player player, Entity decoration) {
        Location at = decoration.getLocation();
        return RegionEnforcement.denies(player, at.getWorld().getUID(), at.getBlockX(), at.getBlockY(), at.getBlockZ(),
                Check.BREAK, shape(decoration));
    }

    /** The item a decoration is placed with, which is what a block list names it by. */
    private static Material shape(Entity decoration) {
        if (decoration instanceof ArmorStand) return Material.ARMOR_STAND;
        if (decoration instanceof GlowItemFrame) return Material.GLOW_ITEM_FRAME;
        if (decoration instanceof ItemFrame) return Material.ITEM_FRAME;
        return decoration instanceof Painting ? Material.PAINTING : Material.LEAD;
    }

    private static boolean across(Block from, Block to, Check check, Material material) {
        return RegionEnforcement.deniesAcross(to.getWorld().getUID(), from.getX(), from.getY(), from.getZ(),
                to.getX(), to.getY(), to.getZ(), check, material);
    }

    /**
     * Refuses the block, not the hand: cancelling the whole click would also stop a
     * player looking at a block from eating, drinking, throwing a pearl or drawing a
     * bow. Stepping on a plate or trampling farmland has no hand to keep, so it is
     * cancelled outright.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        if (!RegionEnforcement.active()) return;
        Block block = event.getClickedBlock();
        if (block == null || !denies(event.getPlayer(), block, Check.INTERACT, null)) return;
        if (event.getAction() == Action.PHYSICAL) {
            event.setCancelled(true);
        } else {
            event.setUseInteractedBlock(Event.Result.DENY);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        if (!RegionEnforcement.active()) return;
        if (usesEntity(event.getRightClicked(), event.getPlayer())) event.setCancelled(true);
    }

    /** Armour stands are clicked through this one; it has its own handler list. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteractAtEntity(PlayerInteractAtEntityEvent event) {
        if (!RegionEnforcement.active()) return;
        if (usesEntity(event.getRightClicked(), event.getPlayer())) event.setCancelled(true);
    }

    /**
     * Both ends: a player outside cannot shoot into a no-PvP region, nor out of one.
     * Arrows, TNT, crystals, potions and tamed wolves count as whoever is behind them.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        if (!RegionEnforcement.active()) return;
        if (!(event.getEntity() instanceof Player victim)) return;
        Player attacker = Culprits.playerBehind(event);
        if (attacker != null && RegionEnforcement.pvpDenied(attacker, victim)) event.setCancelled(true);
    }

    /** A harmful splash reaches no protected player; a healing one still does. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSplash(PotionSplashEvent event) {
        if (!RegionEnforcement.active()) return;
        Player thrower = Culprits.playerBehind(event.getPotion());
        if (thrower == null || !harmful(event.getPotion().getEffects())) return;
        for (LivingEntity hit : event.getAffectedEntities()) {
            if (hit instanceof Player victim && RegionEnforcement.pvpDenied(thrower, victim)) event.setIntensity(victim, 0);
        }
    }

    /** The same for a lingering potion's cloud. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCloud(AreaEffectCloudApplyEvent event) {
        if (!RegionEnforcement.active()) return;
        AreaEffectCloud cloud = event.getEntity();
        Player thrower = Culprits.playerBehind(cloud);
        if (thrower == null) return;
        List<PotionEffect> effects = new ArrayList<>(cloud.getCustomEffects());
        if (cloud.getBasePotionType() != null) effects.addAll(cloud.getBasePotionType().getPotionEffects());
        if (!harmful(effects)) return;
        event.getAffectedEntities().removeIf(hit -> hit instanceof Player victim && RegionEnforcement.pvpDenied(thrower, victim));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFall(EntityDamageEvent event) {
        if (!RegionEnforcement.active()) return;
        if (event.getCause() != EntityDamageEvent.DamageCause.FALL
                || !(event.getEntity() instanceof Player player)) return;
        if (denies(player, player.getLocation(), Check.FALL_DAMAGE)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        if (!RegionEnforcement.active()) return;
        Player player = event.getPlayer();
        if (denies(player, player.getLocation(), Check.ITEM_DROP)) event.setCancelled(true);
    }

    /** The Bukkit event rather than Paper's attempt event, so the library loads on Spigot. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        if (!RegionEnforcement.active()) return;
        if (!(event.getEntity() instanceof Player player)) return;
        if (denies(player, player.getLocation(), Check.ITEM_PICKUP)) event.setCancelled(true);
    }

    /**
     * {@code projectiles_stay_inside}: a player's projectile is removed once it leaves the
     * footprint of the region it was launched in, or after a minute. Drakense FFA piled up
     * 14,655 wind charges hanging in the non-ticking chunks around one arena, reloaded with
     * the chunks every time a player came near.
     *
     * <p>{@code MONITOR}: only a launch that happened is bound. The check runs on the
     * projectile's own thread and its timer ends when the projectile does.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLaunch(ProjectileLaunchEvent event) {
        if (!RegionEnforcement.active()) return;
        Projectile projectile = event.getEntity();
        if (projectile instanceof Trident || !(projectile.getShooter() instanceof Player player)) return;
        Location at = projectile.getLocation();
        List<RegionSnapshot> bounds = RegionEnforcement.projectileBounds(player,
                projectile.getWorld().getUID(), at.getX(), at.getY(), at.getZ());
        if (bounds.isEmpty()) return;
        double launchY = at.getY();
        int[] checks = {0};
        Tasks.of(plugin).runAtEntityTimer(projectile, PROJECTILE_CHECK_TICKS, PROJECTILE_CHECK_TICKS, handle -> {
            Location now = projectile.getLocation();
            UUID worldId = projectile.getWorld().getUID();
            if (++checks[0] >= PROJECTILE_MAX_CHECKS
                    || RegionEnforcement.leftBounds(bounds, worldId, now.getX(), launchY, now.getZ())) {
                projectile.remove();
                handle.cancel();
            }
        });
    }

    /**
     * Any entity but a player: armour stands and frames, but also trading, mounting,
     * leashing and milking. Right-clicking a player is left to the plugins that give it
     * a meaning.
     */
    private static boolean usesEntity(Entity entity, Player player) {
        return !(entity instanceof Player)
                && denies(player, entity.getLocation(), Check.INTERACT);
    }

    private static boolean harmful(Collection<PotionEffect> effects) {
        for (PotionEffect effect : effects) {
            if (effect.getType().getCategory() == PotionEffectTypeCategory.HARMFUL) return true;
        }
        return false;
    }

    private static void spareMap(List<Block> blocks) {
        blocks.removeIf(block -> RegionEnforcement.sparesFromExplosion(block.getWorld().getUID(),
                block.getX(), block.getY(), block.getZ()));
    }

    /** At the block's minimum corner, which is the coordinate region shapes agree with. */
    private static boolean denies(Player player, Block block, Check check, Material material) {
        return RegionEnforcement.denies(player, block.getWorld().getUID(),
                block.getX(), block.getY(), block.getZ(), check, material);
    }

    private static boolean denies(Player player, Location at, Check check) {
        return at.getWorld() != null && RegionEnforcement.denies(player, at.getWorld().getUID(),
                at.getX(), at.getY(), at.getZ(), check, null);
    }
}
