package net.exylia.lib.creative.internal;

import com.fastasyncworldedit.core.regions.FaweMask;
import com.fastasyncworldedit.core.regions.FaweMaskManager;
import com.fastasyncworldedit.core.util.WEManager;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.entity.Player;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.regions.CuboidRegion;
import com.sk89q.worldedit.util.Location;
import net.exylia.lib.creative.EditLimits;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.BoundingBox;
import org.jetbrains.annotations.ApiStatus;

import java.util.Locale;

/** Hands FAWE's region restrictions the box a rule allows; only loaded when FAWE is there. */
@ApiStatus.Internal
final class FaweLimits extends FaweMaskManager {

    private final EditLimits.Rule rule;

    private FaweLimits(String key, EditLimits.Rule rule) {
        super(key);
        this.rule = rule;
    }

    /** @return what removes the manager again */
    static Runnable register(Plugin plugin, EditLimits.Rule rule) {
        FaweLimits manager = new FaweLimits(plugin.getName(), rule);
        // FAWE only asks a manager for players holding fawe.<key>; everyone may, the rule decides.
        Permission permission = new Permission("fawe." + plugin.getName().toLowerCase(Locale.ROOT), PermissionDefault.TRUE);
        if (Bukkit.getPluginManager().getPermission(permission.getName()) == null) Bukkit.getPluginManager().addPermission(permission);
        WEManager.weManager().addManager(manager);
        return () -> WEManager.weManager().getManagers().remove(manager);
    }

    @Override
    public FaweMask getMask(Player player, MaskType type, boolean isWhitelist) {
        Location at = player.getLocation();
        World world = BukkitAdapter.adapt(player.getWorld());
        BoundingBox box = rule.editBox(player.getUniqueId(), world, at.getBlockX(), at.getBlockY(), at.getBlockZ());
        if (box == null) return null;
        BlockVector3 min = BlockVector3.at((int) Math.floor(box.getMinX()), (int) Math.floor(box.getMinY()), (int) Math.floor(box.getMinZ()));
        BlockVector3 max = BlockVector3.at((int) Math.ceil(box.getMaxX()) - 1, (int) Math.ceil(box.getMaxY()) - 1, (int) Math.ceil(box.getMaxZ()) - 1);
        // isValid stays false, so FAWE asks again before every edit and a mask never outlives its plot.
        return new FaweMask(new CuboidRegion(player.getWorld(), min, max));
    }
}
