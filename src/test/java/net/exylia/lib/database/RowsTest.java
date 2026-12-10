package net.exylia.lib.database;

import net.exylia.lib.database.internal.EntityModel;
import net.exylia.lib.database.internal.SqlBackend;
import net.exylia.lib.database.internal.SqlSettings;
import net.exylia.lib.database.internal.SqlStorage;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** The anti-dupe rule: contents go back only once the row is provably gone. */
class RowsTest {

    @Table("rows_listings")
    record Listing(@Id UUID id, @Column String item) {
    }

    private static final EntityModel<Listing> MODEL = EntityModel.of(Listing.class);
    private static final Plugin PLUGIN = (Plugin) Proxy.newProxyInstance(Plugin.class.getClassLoader(),
            new Class<?>[]{Plugin.class}, (proxy, method, args) -> switch (method.getName()) {
                case "getLogger" -> Logger.getLogger("RowsTest");
                case "getName" -> "RowsTest";
                default -> null;
            });

    private SqlBackend backend;
    private Repository<Listing> repository;

    @BeforeEach
    void setUp() throws Exception {
        backend = SqlBackend.open(SqlSettings.memory("h2", "rows_" + UUID.randomUUID()), "RowsTest");
        backend.ensureTable(MODEL);
        repository = new Repository<>(new SqlStorage(backend, Runnable::run, warning -> { }), MODEL);
    }

    @AfterEach
    void tearDown() {
        backend.close();
    }

    @Test
    void aRowThatLandedIsRemovedBeforeItsContentsGoBack() {
        Listing listing = new Listing(UUID.randomUUID(), "diamond");
        repository.save(listing).join();
        assertEquals(Rows.Written.NO, Rows.discard(PLUGIN, repository, listing.id(), "listing").join());
        assertEquals(Optional.empty(), repository.find(listing.id()).join());
    }

    @Test
    void aRowThatNeverLandedIsAlsoNo() {
        assertEquals(Rows.Written.NO, Rows.discard(PLUGIN, repository, UUID.randomUUID(), "listing").join());
    }

    @Test
    void aRemovalThatCannotBeMadeHandsNothingBack() {
        backend.close();
        assertEquals(Rows.Written.UNKNOWN, Rows.discard(PLUGIN, repository, UUID.randomUUID(), "listing").join());
    }

    @Test
    void readBackAnswersOrGivesUp() {
        Listing listing = new Listing(UUID.randomUUID(), "emerald");
        repository.save(listing).join();
        assertEquals(Optional.of(listing), Rows.readBack(repository, listing.id()).join());
        backend.close();
        assertThrows(CompletionException.class, () -> Rows.readBack(repository, listing.id(), 1, 1).join());
    }
}
