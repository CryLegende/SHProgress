package org.Cry_Legende.sHProgress.data;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Le compteur d'un progrès : plafonné, jamais négatif, exact quand plusieurs fils comptent en même temps. */
class CompteursTest {

    @Test
    void addsAndCapsAtTheGoal() {
        Map<String, Integer> progress = new ConcurrentHashMap<>();
        assertArrayEquals(new int[]{0, 3}, PlayerDataManager.addCapped(progress, "t/a", 3, 10));
        assertArrayEquals(new int[]{3, 10}, PlayerDataManager.addCapped(progress, "t/a", 50, 10));
        assertArrayEquals(new int[]{10, 10}, PlayerDataManager.addCapped(progress, "t/a", 1, 10));
        assertEquals(10, progress.get("t/a"));
    }

    @Test
    void neverGoesBelowZeroNorOverflows() {
        Map<String, Integer> progress = new ConcurrentHashMap<>();
        assertArrayEquals(new int[]{0, 0}, PlayerDataManager.addCapped(progress, "t/a", -4, 10));
        assertFalse(progress.containsKey("t/a"), "un compteur à zéro n'est pas écrit");
        PlayerDataManager.addCapped(progress, "t/a", 6, 10);
        assertArrayEquals(new int[]{6, 0}, PlayerDataManager.addCapped(progress, "t/a", -100, 10));
        assertArrayEquals(new int[]{0, 7}, PlayerDataManager.addCapped(progress, "t/a", 7, 10));
        assertArrayEquals(new int[]{7, 10}, PlayerDataManager.addCapped(progress, "t/a", Integer.MAX_VALUE, 10));
    }

    @Test
    void concurrentCountsAreNeitherLostNorDoubled() throws Exception {
        Map<String, Integer> progress = new ConcurrentHashMap<>();
        int threads = 8;
        int each = 20_000;
        AtomicInteger gained = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        for (int t = 0; t < threads; t++) {
            pool.submit(() -> {
                start.await();
                for (int i = 0; i < each; i++) {
                    int[] change = PlayerDataManager.addCapped(progress, "t/a", 1, 1_000_000);
                    gained.addAndGet(change[1] - change[0]);
                }
                return null;
            });
        }
        start.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));
        assertEquals(threads * each, progress.get("t/a"));
        assertEquals(threads * each, gained.get());
    }

    @Test
    void concurrentCountsStopAtTheGoalAndSumOfGainsMatch() throws Exception {
        Map<String, Integer> progress = new ConcurrentHashMap<>();
        int goal = 1_000;
        AtomicInteger gained = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        for (int t = 0; t < 8; t++) {
            pool.submit(() -> {
                start.await();
                for (int i = 0; i < 5_000; i++) {
                    int[] change = PlayerDataManager.addCapped(progress, "t/a", 3, goal);
                    gained.addAndGet(change[1] - change[0]);
                }
                return null;
            });
        }
        start.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));
        assertEquals(goal, progress.get("t/a"));
        // chaque gain n'est rendu qu'une fois : la somme est exactement l'objectif (récompense donnée une fois)
        assertEquals(goal, gained.get());
    }
}
