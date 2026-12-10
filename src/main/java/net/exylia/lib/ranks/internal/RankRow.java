package net.exylia.lib.ranks.internal;

import net.exylia.lib.database.Column;
import net.exylia.lib.database.DataKind;
import net.exylia.lib.database.Id;
import net.exylia.lib.database.Indexed;
import net.exylia.lib.database.Owner;
import net.exylia.lib.database.Table;
import org.jetbrains.annotations.ApiStatus;

/**
 * One player on one ladder, for {@link TableStorage}.
 *
 * @param id     {@code <uuid>:<ladder>}
 * @param state  {@code <rank>|<layers>}, the one column a write compares
 */
@ApiStatus.Internal
@Table(value = "exylia_ranks", data = DataKind.PROGRESS)
public record RankRow(
        @Id(length = 120) String id,
        @Owner @Indexed @Column(length = 36) String player,
        @Column(length = 64) String ladder,
        @Column(length = 700) String state) {
}
