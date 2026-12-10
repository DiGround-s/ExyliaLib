package net.exylia.lib.kits.internal;

import net.exylia.lib.database.Column;
import net.exylia.lib.database.DataKind;
import net.exylia.lib.database.Id;
import net.exylia.lib.database.Indexed;
import net.exylia.lib.database.Owner;
import net.exylia.lib.database.Table;
import org.jetbrains.annotations.ApiStatus;

/**
 * How one player arranged one kit, in the plugin's own database.
 *
 * @param id      {@code player:kit}
 * @param player  whose layout
 * @param kit     which kit
 * @param layout  {@link KitLayout#encode()}
 */
@ApiStatus.Internal
@Table(value = "exylia_kit_layouts", data = DataKind.ACCOUNT)
public record LayoutRow(
        @Id(length = 120) String id,
        @Owner @Indexed @Column(length = 36) String player,
        @Column(length = 64) String kit,
        @Column(length = 255) String layout) {
}
