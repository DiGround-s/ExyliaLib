package net.exylia.lib.creative.internal;

import net.exylia.lib.database.Column;
import net.exylia.lib.database.DataKind;
import net.exylia.lib.database.Id;
import net.exylia.lib.database.Indexed;
import net.exylia.lib.database.Owner;
import net.exylia.lib.database.Table;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;

import java.util.UUID;

/**
 * What a player carried in one world group on one server, for
 * {@code WorldInventories}. Public only because the database module compiles
 * records by reflection.
 *
 * @param key    {@code uuid:server:group}
 * @param player the player
 * @param server the server it was stored on (groups are per server)
 * @param group  the world group
 * @param state  a {@code SnapshotCodec} text
 * @param savedAt when it was stored
 * @since 1.784.0
 */
@ApiStatus.Internal
@Table(value = "exylia_world_inventories", data = DataKind.PROGRESS)
public record WorldInventoryRow(
        @Id(length = 192) String key,
        @Owner @Indexed @Column(length = 36, nullable = false) UUID player,
        @Column(length = 64, nullable = false) String server,
        @Column(value = "inv_group", length = 64, nullable = false) String group,
        @Column(length = Column.UNBOUNDED) String state,
        @Column long savedAt) {

    public static @NotNull String key(@NotNull UUID player, @NotNull String server, @NotNull String group) {
        return player + ":" + server + ":" + group;
    }
}
