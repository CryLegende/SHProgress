package org.Cry_Legende.sHProgress.data;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.Cry_Legende.sHProgress.data.ProgressStore.Gain;
import org.Cry_Legende.sHProgress.data.ProgressStore.ImportMismatch;
import org.Cry_Legende.sHProgress.data.ProgressStore.ImportResult;
import org.Cry_Legende.sHProgress.data.ProgressStore.Loaded;
import org.Cry_Legende.sHProgress.tree.First;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Requêtes de la progression sur une base H2 en mode MariaDB : gains de deux serveurs qui s'additionnent, récompense
 * donnée une seule fois, reprise des fichiers vérifiée et relançable.
 */
class ProgressStoreTest {

    private HikariDataSource pool;
    private ProgressStore store;

    @BeforeEach
    void setUp() throws Exception {
        HikariConfig hikari = new HikariConfig();
        hikari.setJdbcUrl("jdbc:h2:mem:shp" + UUID.randomUUID().toString().replace("-", "") + ";MODE=MariaDB;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        hikari.setDriverClassName("org.h2.Driver");
        hikari.setMaximumPoolSize(24);
        pool = new HikariDataSource(hikari);
        store = new ProgressStore(pool);
        store.createTables();
    }

    @AfterEach
    void tearDown() {
        pool.close();
    }

    private static void parallel(int threads, ThrowingRunnable task) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(executor.submit(() -> {
                start.await();
                task.run();
                return null;
            }));
        }
        start.countDown();
        for (Future<?> future : futures) {
            future.get(30, TimeUnit.SECONDS);
        }
        executor.shutdown();
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    @Test
    void gainsFromTwoServersAddUp() throws Exception {
        UUID player = UUID.randomUUID();
        // deux serveurs écrivent chacun 10 fois +1 sur le même progrès : aucun gain n'est écrasé
        parallel(2, () -> {
            for (int i = 0; i < 10; i++) {
                store.add(player, Map.of("tree/charbon", new Gain(1, 500)));
            }
        });
        assertEquals(20, store.load(player).get("tree/charbon"));
    }

    @Test
    void gainsStopAtTheCapAndAtZero() throws Exception {
        UUID player = UUID.randomUUID();
        store.add(player, Map.of("tree/a", new Gain(8, 10)));
        store.add(player, Map.of("tree/a", new Gain(8, 10)));
        assertEquals(10, store.load(player).get("tree/a"));
        store.add(player, Map.of("tree/a", new Gain(-50, 10)));
        assertEquals(0, store.load(player).get("tree/a"));
        // première écriture plafonnée aussi
        store.add(player, Map.of("tree/b", new Gain(99, 10)));
        assertEquals(10, store.load(player).get("tree/b"));
    }

    @Test
    void rewardIsClaimedByOneServerOnly() throws Exception {
        UUID player = UUID.randomUUID();
        List<Boolean> results = new CopyOnWriteArrayList<>();
        parallel(16, () -> results.add(store.claimReward(player, "tree/charbon", System.currentTimeMillis())));
        assertEquals(16, results.size());
        assertEquals(1, results.stream().filter(Boolean::booleanValue).count());
        // un autre progrès du même joueur reste réservable
        assertTrue(store.claimReward(player, "tree/fer", System.currentTimeMillis()));
        assertFalse(store.claimReward(player, "tree/fer", System.currentTimeMillis()));
    }

    @Test
    void twoConcurrentClaimsOfManyRewardsGiveEachOnce() throws Exception {
        UUID player = UUID.randomUUID();
        List<String> given = new CopyOnWriteArrayList<>();
        parallel(2, () -> {
            for (int i = 0; i < 200; i++) {
                if (store.claimReward(player, "tree/p" + i, 1L)) {
                    given.add("tree/p" + i);
                }
            }
        });
        assertEquals(200, given.size());
        assertEquals(200, given.stream().distinct().count());
    }

    @Test
    void loadPlayerGivesProgressAndRewards() throws Exception {
        UUID player = UUID.randomUUID();
        store.add(player, Map.of("tree/a", new Gain(4, 10)));
        store.claimReward(player, "tree/b", 1L);
        Loaded loaded = store.loadPlayer(player);
        assertEquals(Map.of("tree/a", 4), loaded.progress());
        assertEquals(java.util.Set.of("tree/b"), loaded.rewarded());
        Loaded nobody = store.loadPlayer(UUID.randomUUID());
        assertTrue(nobody.progress().isEmpty());
        assertTrue(nobody.rewarded().isEmpty());
    }

    @Test
    void theFirstPlayerIsKeptOnceEvenWhenManyFinishTogether() throws Exception {
        List<UUID> winners = new CopyOnWriteArrayList<>();
        parallel(16, () -> {
            UUID player = UUID.randomUUID();
            if (store.claimFirst("tree/a", player, "J" + player.toString().substring(0, 5), 42L)) {
                winners.add(player);
            }
        });
        assertEquals(1, winners.size());
        Map<String, First> firsts = store.loadFirsts();
        assertEquals(new First("J" + winners.get(0).toString().substring(0, 5), 42L), firsts.get("tree/a"));
        // nom retiré par le staff : la place reste prise
        store.clearFirst("tree/a");
        assertEquals(First.UNKNOWN, store.loadFirsts().get("tree/a"));
        assertFalse(store.claimFirst("tree/a", UUID.randomUUID(), "Autre", 43L));
    }

    @Test
    void whatWasFinishedBeforeTheFirstsHasNoName() throws Exception {
        try (java.sql.Connection c = pool.getConnection(); java.sql.Statement st = c.createStatement()) {
            st.executeUpdate("DROP TABLE " + ProgressStore.FIRSTS);
            // reste d'une création arrêtée au milieu
            st.executeUpdate("CREATE TABLE " + ProgressStore.FIRSTS + "_new (advancement VARCHAR(128))");
        }
        store.claimReward(UUID.randomUUID(), "tree/a", 1L);
        store.claimReward(UUID.randomUUID(), "tree/a", 2L);
        store.createTables();
        assertEquals(Map.of("tree/a", First.UNKNOWN), store.loadFirsts());
        assertFalse(store.claimFirst("tree/a", UUID.randomUUID(), "Tard", 3L), "quelqu'un l'avait déjà terminé");
        assertTrue(store.claimFirst("tree/b", UUID.randomUUID(), "Vrai", 3L));
        store.createTables(); // un démarrage suivant ne touche plus à la table
        assertEquals(new First("Vrai", 3L), store.loadFirsts().get("tree/b"));
    }

    private static Map<UUID, Map<String, Integer>> files(UUID first, UUID second) {
        Map<UUID, Map<String, Integer>> data = new LinkedHashMap<>();
        data.put(first, Map.of("tree/a", 5, "tree/b", 10, "tree/c", 0));
        data.put(second, Map.of("tree/a", 10));
        return data;
    }

    @Test
    void importCopiesAndVerifiesThenCanBeRerun() throws Exception {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        ImportResult done = store.importProgress(files(first, second), (id, value) -> value >= 10, 1L);
        assertEquals(2, done.players());
        assertEquals(3, done.rows());
        assertEquals(2, done.rewards());
        assertEquals(Map.of("tree/a", 5, "tree/b", 10), store.load(first));
        assertFalse(store.claimReward(first, "tree/b", 2L));
        assertFalse(store.claimReward(second, "tree/a", 2L));
        assertTrue(store.claimReward(first, "tree/a", 2L), "un progrès commencé n'est pas récompensé");
        // relancée (suppression des fichiers inachevée) : les lignes égales passent, rien n'est compté deux fois
        ImportResult again = store.importProgress(files(first, second), (id, value) -> value >= 10, 3L);
        assertEquals(3, again.rows());
        assertEquals(Map.of("tree/a", 5, "tree/b", 10), store.load(first));
    }

    @Test
    void importAcceptsAHigherValueAlreadyInTheBase() throws Exception {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        // le joueur a joué depuis une première reprise dont la suppression n'avait pas abouti
        store.add(second, Map.of("tree/a", new Gain(10, 10)));
        store.add(first, Map.of("tree/a", new Gain(8, 10), "tree/b", new Gain(10, 10)));
        ImportResult result = store.importProgress(files(first, second), (id, value) -> value >= 10, 1L);
        assertEquals(3, result.rows());
        assertEquals(Map.of("tree/a", 8, "tree/b", 10), store.load(first), "la valeur de la base n'est pas touchée");
    }

    @Test
    void importWithAMissingRowOrALowerValueIsRefused() throws Exception {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        store.add(first, Map.of("tree/a", new Gain(4, 10)));
        assertThrows(ImportMismatch.class, () -> store.importProgress(files(first, second), (id, value) -> value >= 10, 1L));
        assertEquals(Map.of("tree/a", 4), store.load(first));
        assertTrue(store.load(second).isEmpty());
    }

    @Test
    void aDeletedRewardCanBeClaimedAgain() throws Exception {
        UUID player = UUID.randomUUID();
        assertTrue(store.claimReward(player, "tree/a", 1L));
        assertFalse(store.claimReward(player, "tree/a", 2L));
        store.deleteReward(player, "tree/a");
        assertTrue(store.claimReward(player, "tree/a", 3L));
        store.deleteReward(player, "tree/inconnu");
    }

    @Test
    void importWithADifferentValueAlreadyInTheBaseWritesNothing() throws Exception {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        // le second joueur a déjà une autre valeur en base : tout est annulé, y compris le premier joueur
        store.add(second, Map.of("tree/a", new Gain(7, 10)));
        assertThrows(ImportMismatch.class, () -> store.importProgress(files(first, second), (id, value) -> value >= 10, 1L));
        assertTrue(store.load(first).isEmpty());
        assertEquals(Map.of("tree/a", 7), store.load(second));
        assertTrue(store.loadPlayer(first).rewarded().isEmpty());
        assertTrue(store.loadPlayer(second).rewarded().isEmpty());
    }
}
