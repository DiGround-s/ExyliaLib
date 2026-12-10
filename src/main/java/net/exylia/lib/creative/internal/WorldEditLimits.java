package net.exylia.lib.creative.internal;

import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.MaxChangedBlocksException;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.WorldEditException;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.entity.BaseEntity;
import com.sk89q.worldedit.entity.Entity;
import com.sk89q.worldedit.event.extent.EditSessionEvent;
import com.sk89q.worldedit.extension.platform.Actor;
import com.sk89q.worldedit.extent.AbstractDelegateExtent;
import com.sk89q.worldedit.extent.Extent;
import com.sk89q.worldedit.function.pattern.Pattern;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.regions.Region;
import com.sk89q.worldedit.util.Location;
import com.sk89q.worldedit.util.eventbus.Subscribe;
import com.sk89q.worldedit.world.biome.BiomeType;
import com.sk89q.worldedit.world.block.BlockStateHolder;
import net.exylia.lib.creative.EditLimits;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.ApiStatus;

import java.util.Set;
import java.util.UUID;

/** The WorldEdit side of {@link EditLimits}; only loaded when WorldEdit or FAWE is there. */
@ApiStatus.Internal
public final class WorldEditLimits {

    private final EditLimits.Rule rule;

    private WorldEditLimits(EditLimits.Rule rule) {
        this.rule = rule;
    }

    public static void register(Plugin plugin, EditLimits.Rule rule) {
        WorldEditLimits limits = new WorldEditLimits(rule);
        // FAWE blocks extents it does not know as unsafe; there its region restrictions do the job instead.
        boolean fawe = Bukkit.getPluginManager().isPluginEnabled("FastAsyncWorldEdit");
        Runnable undo = fawe ? FaweLimits.register(plugin, rule) : () -> { };
        if (!fawe) WorldEdit.getInstance().getEventBus().register(limits);
        Bukkit.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void onDisable(PluginDisableEvent event) {
                if (event.getPlugin() != plugin) return;
                try {
                    undo.run();
                    if (fawe) return;
                    WorldEdit.getInstance().getEventBus().unregister(limits);
                } catch (Throwable gone) {
                    // WorldEdit stopped first.
                }
            }
        }, plugin);
    }

    @Subscribe
    public void onEditSession(EditSessionEvent event) {
        if (event.getStage() != EditSession.Stage.BEFORE_CHANGE || event.getWorld() == null) return;
        World world = BukkitAdapter.adapt(event.getWorld());
        Actor actor = event.getActor();
        UUID player = actor != null && actor.isPlayer() ? actor.getUniqueId() : null;
        EditLimits.Area area = rule.area(player, world);
        if (area == EditLimits.UNLIMITED) return;
        event.setExtent(new Limited(event.getExtent(), area));
    }

    /** Drops every change outside the area; bulk calls are walked block by block so none slips past. */
    private static final class Limited extends AbstractDelegateExtent {

        private final EditLimits.Area area;

        private Limited(Extent extent, EditLimits.Area area) {
            super(extent);
            this.area = area;
        }

        @Override
        public <T extends BlockStateHolder<T>> boolean setBlock(BlockVector3 at, T block) throws WorldEditException {
            return area.allows(at.getBlockX(), at.getBlockY(), at.getBlockZ()) && super.setBlock(at, block);
        }

        @Override
        public <T extends BlockStateHolder<T>> boolean setBlock(int x, int y, int z, T block) throws WorldEditException {
            return area.allows(x, y, z) && super.setBlock(x, y, z, block);
        }

        @Override
        public boolean setBiome(BlockVector3 at, BiomeType biome) {
            return area.allows(at.getBlockX(), at.getBlockY(), at.getBlockZ()) && super.setBiome(at, biome);
        }

        @Override
        public boolean setBiome(int x, int y, int z, BiomeType biome) {
            return area.allows(x, y, z) && super.setBiome(x, y, z, biome);
        }

        @Override
        public Entity createEntity(Location location, BaseEntity entity) {
            return allows(location) ? super.createEntity(location, entity) : null;
        }

        @Override
        public Entity createEntity(Location location, BaseEntity entity, UUID uuid) {
            return allows(location) ? super.createEntity(location, entity, uuid) : null;
        }

        private boolean allows(Location location) {
            return area.allows((int) Math.floor(location.getX()), (int) Math.floor(location.getY()), (int) Math.floor(location.getZ()));
        }

        @Override
        public <B extends BlockStateHolder<B>> int setBlocks(Region region, B block) throws MaxChangedBlocksException {
            int changed = 0;
            for (BlockVector3 at : region) {
                try {
                    if (setBlock(at, block)) changed++;
                } catch (WorldEditException failed) {
                    if (failed instanceof MaxChangedBlocksException max) throw max;
                }
            }
            return changed;
        }

        @Override
        public int setBlocks(Region region, Pattern pattern) throws MaxChangedBlocksException {
            int changed = 0;
            for (BlockVector3 at : region) {
                try {
                    if (area.allows(at.getBlockX(), at.getBlockY(), at.getBlockZ()) && super.setBlock(at, pattern.applyBlock(at))) changed++;
                } catch (WorldEditException failed) {
                    if (failed instanceof MaxChangedBlocksException max) throw max;
                }
            }
            return changed;
        }

        @Override
        public int setBlocks(Set<BlockVector3> positions, Pattern pattern) {
            int changed = 0;
            for (BlockVector3 at : positions) {
                try {
                    if (area.allows(at.getBlockX(), at.getBlockY(), at.getBlockZ()) && super.setBlock(at, pattern.applyBlock(at))) changed++;
                } catch (WorldEditException ignored) {
                    // A refused block is skipped like any other.
                }
            }
            return changed;
        }
    }
}
