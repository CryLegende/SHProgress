package org.Cry_Legende.sHProgress.data;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.Cry_Legende.sHProgress.data.ProgressStore.Gain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Gains jamais perdus en silence : essais, orphelins réessayés, écriture finale bornée et journalisée. */
class GainWriterTest {

    /** Une base qui refuse les écritures tant qu'elle est « tombée », et compte les essais. */
    private static final class FlakyStore extends ProgressStore {

        boolean down;
        int calls;
        int failFirst;

        FlakyStore(HikariDataSource pool) {
            super(pool);
        }

        @Override
        public void add(UUID uuid, Map<String, Gain> gains) throws SQLException {
            calls++;
            if (down || failFirst > 0) {
                failFirst--;
                throw new SQLException("base injoignable");
            }
            super.add(uuid, gains);
        }
    }

    private HikariDataSource pool;
    private FlakyStore store;
    private final List<String> severe = new ArrayList<>();
    private Logger log;

    @BeforeEach
    void setUp() throws Exception {
        HikariConfig hikari = new HikariConfig();
        hikari.setJdbcUrl("jdbc:h2:mem:shw" + UUID.randomUUID().toString().replace("-", "") + ";MODE=MariaDB;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        hikari.setDriverClassName("org.h2.Driver");
        hikari.setMaximumPoolSize(4);
        pool = new HikariDataSource(hikari);
        store = new FlakyStore(pool);
        store.createTables();
        log = Logger.getAnonymousLogger();
        log.setUseParentHandlers(false);
        log.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                if (record.getLevel().intValue() >= java.util.logging.Level.SEVERE.intValue()) {
                    severe.add(record.getMessage());
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
    }

    @AfterEach
    void tearDown() {
        pool.close();
    }

    private static Map<String, Gain> gain(int amount) {
        return Map.of("tree/a", new Gain(amount, 100));
    }

    @Test
    void writeRetriesThenSucceeds() throws Exception {
        GainWriter writer = new GainWriter(store, log, 3, 0);
        UUID player = UUID.randomUUID();
        store.failFirst = 2;
        writer.write(player, gain(4));
        assertEquals(3, store.calls);
        assertEquals(4, store.load(player).get("tree/a"));
    }

    @Test
    void writeGivesUpAfterTheAttempts() {
        GainWriter writer = new GainWriter(store, log, 3, 0);
        store.down = true;
        assertThrows(SQLException.class, () -> writer.write(UUID.randomUUID(), gain(4)));
        assertEquals(3, store.calls);
    }

    @Test
    void anOrphanIsRetriedUntilTheBaseIsBack() throws Exception {
        GainWriter writer = new GainWriter(store, log, 1, 0);
        UUID gone = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        writer.orphan(gone, gain(7));
        writer.orphan(other, gain(2));
        store.down = true;
        writer.retryOrphans();
        assertEquals(2, writer.orphans(), "rien n'est perdu");
        assertEquals(1, store.calls, "base injoignable : un seul essai par passage");
        store.down = false;
        writer.retryOrphans();
        assertEquals(0, writer.orphans());
        assertEquals(7, store.load(gone).get("tree/a"));
        assertEquals(2, store.load(other).get("tree/a"));
    }

    @Test
    void theFinalWriteWritesEverythingWhenTheBaseIsThere() throws Exception {
        GainWriter writer = new GainWriter(store, log, 1, 0);
        UUID orphan = UUID.randomUUID();
        UUID online = UUID.randomUUID();
        writer.orphan(orphan, gain(3));
        assertEquals(0, writer.finalWrite(Map.of(online, gain(5)), 10_000));
        assertEquals(3, store.load(orphan).get("tree/a"));
        assertEquals(5, store.load(online).get("tree/a"));
        assertTrue(severe.isEmpty());
    }

    @Test
    void theFinalWriteStopsAtTheFirstFailureAndLogsTheRest() {
        GainWriter writer = new GainWriter(store, log, 3, 0);
        UUID orphan = UUID.randomUUID();
        writer.orphan(orphan, gain(3));
        Map<UUID, Map<String, Gain>> online = new LinkedHashMap<>();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        online.put(first, gain(5));
        online.put(second, Map.of("tree/b", new Gain(9, 50)));
        store.down = true;
        assertEquals(3, writer.finalWrite(online, 10_000));
        assertEquals(1, store.calls, "plus d'essai joueur par joueur");
        String all = String.join("\n", severe);
        assertTrue(all.contains(orphan.toString()) && all.contains("tree/a") && all.contains("gain 3"));
        assertTrue(all.contains(first.toString()) && all.contains("gain 5"));
        assertTrue(all.contains(second.toString()) && all.contains("tree/b") && all.contains("gain 9") && all.contains("plafond 50"));
        assertEquals(0, writer.orphans(), "la file est vidée : tout est dans la console");
    }

    @Test
    void anExhaustedBudgetTriesNothing() {
        GainWriter writer = new GainWriter(store, log, 3, 0);
        UUID player = UUID.randomUUID();
        assertEquals(1, writer.finalWrite(Map.of(player, gain(5)), 0));
        assertEquals(0, store.calls);
        assertTrue(severe.stream().anyMatch(line -> line.contains(player.toString())));
    }
}
