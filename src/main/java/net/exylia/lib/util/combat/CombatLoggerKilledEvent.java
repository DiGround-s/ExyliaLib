package net.exylia.lib.util.combat;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * The stand-in a combat plugin left for a player who logged out in combat was killed while that player
 * was away.
 *
 * <p>The player is offline, so the server fires no {@code PlayerDeathEvent} for this death: this event is
 * the only sign that they lost what they were carrying. A plugin that keeps a record of deaths (inventory
 * backups, a staff log, statistics) listens here as well as to the server's own death event. When the
 * player comes back the combat plugin may kill them again to apply the death; that second death carries
 * nothing, because everything already fell here.
 *
 * <p>Fired by the combat plugin once per stand-in, after it died and before the items it held are
 * dropped, on the stand-in's own thread ({@link #isAsynchronous()} says which). Not cancellable: the
 * stand-in is already dead.
 *
 * @since 1.799.0
 */
public final class CombatLoggerKilledEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final UUID playerId;
    private final String playerName;
    private final Player killer;
    private final Location location;
    private final ItemStack[] inventory;
    private final ItemStack[] armor;
    private final ItemStack offHand;
    private final boolean dropped;

    /**
     * @param playerId   who logged out
     * @param playerName their name, as the combat plugin knew it
     * @param killer     the player behind the killing blow, or {@code null} when it was not a player
     * @param location   where the stand-in died
     * @param inventory  the 36 main slots the stand-in held, in the order of
     *                   {@code PlayerInventory#getStorageContents()}; copied
     * @param armor      the four armour slots, boots first, as {@code PlayerInventory#getArmorContents()}
     *                   orders them; copied
     * @param offHand    the off hand, or {@code null} when empty; copied
     * @param dropped    whether the items fell at {@code location}, rather than being kept for the player
     *                   because the world keeps inventories on death
     */
    public CombatLoggerKilledEvent(@NotNull UUID playerId, @NotNull String playerName, @Nullable Player killer,
                                   @NotNull Location location, ItemStack @NotNull [] inventory,
                                   ItemStack @NotNull [] armor, @Nullable ItemStack offHand, boolean dropped) {
        super(!Bukkit.isPrimaryThread());
        this.playerId = playerId;
        this.playerName = playerName;
        this.killer = killer;
        this.location = location.clone();
        this.inventory = copy(inventory);
        this.armor = copy(armor);
        this.offHand = offHand == null || offHand.isEmpty() ? null : offHand.clone();
        this.dropped = dropped;
    }

    /** Who logged out. They are not online, so there is no {@link Player} to hand over. */
    public @NotNull UUID getPlayerId() {
        return playerId;
    }

    /** Their name, as the combat plugin knew it. */
    public @NotNull String getPlayerName() {
        return playerName;
    }

    /** The player behind the killing blow, through projectiles and pets; {@code null} when it was not a player. */
    public @Nullable Player getKiller() {
        return killer;
    }

    /** Where the stand-in died. A copy. */
    public @NotNull Location getLocation() {
        return location.clone();
    }

    /**
     * The 36 main slots the stand-in held, empty slots as {@code null}.
     *
     * <p>The event's own copy, taken when it was built: changing it changes nothing the combat plugin
     * drops or keeps.
     */
    public ItemStack @NotNull [] getInventory() {
        return inventory;
    }

    /** The four armour slots, boots first, empty slots as {@code null}. The event's own copy. */
    public ItemStack @NotNull [] getArmor() {
        return armor;
    }

    /** The off hand, or {@code null} when it was empty. The event's own copy. */
    public @Nullable ItemStack getOffHand() {
        return offHand;
    }

    /**
     * Whether the items fell where the stand-in died. {@code false} when the world keeps inventories on
     * death, in which case the player is handed them back when they return.
     */
    public boolean isDropped() {
        return dropped;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static @NotNull HandlerList getHandlerList() {
        return HANDLERS;
    }

    private static ItemStack[] copy(ItemStack[] items) {
        ItemStack[] copied = new ItemStack[items.length];
        for (int slot = 0; slot < items.length; slot++) {
            ItemStack item = items[slot];
            copied[slot] = item == null || item.isEmpty() ? null : item.clone();
        }
        return copied;
    }
}
