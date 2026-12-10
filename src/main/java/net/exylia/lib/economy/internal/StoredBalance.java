package net.exylia.lib.economy.internal;

import net.exylia.lib.database.Column;
import net.exylia.lib.database.DataKind;
import net.exylia.lib.database.Id;
import net.exylia.lib.database.Index;
import net.exylia.lib.database.Owner;
import net.exylia.lib.database.Table;

import java.util.UUID;

/**
 * One player's balance of one stored currency, in whole units of the currency's smallest step.
 *
 * <p>Public only because the database module compiles records by reflection; nothing outside the
 * library reads or writes it.
 *
 * @param id       {@code <currency>:<player>}
 * @param player   whose balance
 * @param currency the currency's id
 * @param units    the balance times ten to the currency's decimals
 * @since 1.748.0
 */
@Table(value = "exylia_stored_balances", data = DataKind.PROGRESS)
@Index(columns = {"currency", "units"})
public record StoredBalance(
        @Id(length = 128) String id,
        @Owner @Column UUID player,
        @Column(length = 64) String currency,
        @Column long units) {

    /** The row id of a balance. */
    public static String id(String currency, UUID player) {
        return currency + ':' + player;
    }
}
