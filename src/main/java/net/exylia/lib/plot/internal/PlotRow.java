package net.exylia.lib.plot.internal;

import net.exylia.lib.database.Column;
import net.exylia.lib.database.DataKind;
import net.exylia.lib.database.Id;
import net.exylia.lib.database.Index;
import net.exylia.lib.database.Owner;
import net.exylia.lib.database.Table;

import java.util.UUID;

/**
 * One plot of a plot world.
 *
 * <p>Public only because the database module compiles records by reflection; nothing outside the
 * library reads or writes it.
 *
 * @param id         {@code <plots>:<index>}
 * @param plots      the plot world's id
 * @param index      the plot's place on the spiral
 * @param owner      who owns it, or {@code null}
 * @param state      a {@link net.exylia.lib.plot.PlotState} name
 * @param lastActive when its owner last joined, epoch milliseconds
 * @param cleared    whether its region files were deleted since it was archived or released
 * @since 1.748.0
 */
@Table(value = "exylia_plots", data = DataKind.WORLD)
@Index(columns = {"plots"})
public record PlotRow(
        @Id(length = 96) String id,
        @Column(length = 64) String plots,
        @Column("plot_index") int index,
        @Owner @Column UUID owner,
        @Column(length = 16) String state,
        @Column("last_active") long lastActive,
        @Column boolean cleared) {

    public static String id(String plots, int index) {
        return plots + ':' + index;
    }
}
