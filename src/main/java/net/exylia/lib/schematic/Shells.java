package net.exylia.lib.schematic;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Predicate;
import java.util.zip.CRC32;

/**
 * Helpers for a shared shell: one schematic pasted once and walked on by every player, each drawn their own copy of
 * what stands in it (tycoon and ranch games). Pasting and installing the file are {@link PluginSchematics}.
 *
 * <pre>{@code
 * schematics.install("tycoon-forge", themeShell);           // off the server threads
 * if (!Shells.fingerprint(themeShell).equals(saved.print())) schematics.paste("tycoon-forge", corner);
 * Shells.protect(plugin, block -> inShell(block), "mygame.admin");
 * }</pre>
 *
 * @since 1.688.0
 */
public final class Shells {

    private Shells() {
    }

    /**
     * A short fingerprint of a file's bytes, to tell whether the shell pasted is the one the plugin ships now (a new
     * file is pasted again). Empty when the file cannot be read.
     */
    public static @NotNull String fingerprint(@NotNull Path file) {
        try {
            CRC32 crc = new CRC32();
            crc.update(Files.readAllBytes(file));
            return Long.toHexString(crc.getValue());
        } catch (IOException | RuntimeException unreadable) {
            return "";
        }
    }

    /**
     * Nobody breaks or places a block where {@code shell} says, except a player in creative with {@code bypass}: the
     * shell is one floor everybody shares.
     *
     * @param shell  whether a block belongs to the shell; asked on the block's thread
     * @param bypass the permission that, in creative, may still build there
     * @return the registered listener (unregistered with the plugin, or by {@code HandlerList.unregisterAll})
     */
    public static @NotNull Listener protect(@NotNull Plugin plugin, @NotNull Predicate<Block> shell, @NotNull String bypass) {
        Listener guard = new Listener() {
            @EventHandler(ignoreCancelled = true)
            public void onBreak(BlockBreakEvent event) {
                if (guarded(event.getPlayer(), event.getBlock())) event.setCancelled(true);
            }

            @EventHandler(ignoreCancelled = true)
            public void onPlace(BlockPlaceEvent event) {
                if (guarded(event.getPlayer(), event.getBlock())) event.setCancelled(true);
            }

            private boolean guarded(Player player, Block block) {
                return shell.test(block) && !(player.getGameMode() == GameMode.CREATIVE && player.hasPermission(bypass));
            }
        };
        Bukkit.getPluginManager().registerEvents(guard, plugin);
        return guard;
    }
}
