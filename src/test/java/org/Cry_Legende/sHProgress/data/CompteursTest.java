package org.Cry_Legende.sHProgress.data;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Le compteur d'un progrès : plafonné, jamais négatif, exact quand plusieurs fils comptent en même temps. */
class CompteursTest {

    private static void assertChange(long change, int before, int after) {
        assertEquals(before, Counters.before(change));
        assertEquals(after, Counters.after(change));
    }

    @Test
    void addsAndCapsAtTheGoal() {
        Counters counters = new Counters();
        assertChange(counters.add("t/a", 3, 10), 0, 3);
        assertChange(counters.add("t/a", 50, 10), 3, 10);
        assertChange(counters.add("t/a", 1, 10), 10, 10);
        assertEquals(10, counters.get("t/a"));
    }

    @Test
    void neverGoesBelowZeroNorOverflows() {
        Counters counters = new Counters();
        assertChange(counters.add("t/a", -4, 10), 0, 0);
        assertTrue(counters.snapshot().isEmpty(), "un compteur à zéro n'est pas écrit");
        counters.add("t/a", 6, 10);
        assertChange(counters.add("t/a", -100, 10), 6, 0);
        assertChange(counters.add("t/a", 7, 10), 0, 7);
        assertChange(counters.add("t/a", Integer.MAX_VALUE, 10), 7, 10);
    }

    @Test
    void concurrentCountsAreNeitherLostNorDoubled() throws Exception {
        Counters progress = new Counters();
        int threads = 8;
        int each = 20_000;
        AtomicInteger gained = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        for (int t = 0; t < threads; t++) {
            pool.submit(() -> {
                start.await();
                for (int i = 0; i < each; i++) {
                    long change = progress.add("t/a", 1, 1_000_000);
                    gained.addAndGet(Counters.after(change) - Counters.before(change));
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
        Counters progress = new Counters();
        int goal = 1_000;
        AtomicInteger gained = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        for (int t = 0; t < 8; t++) {
            pool.submit(() -> {
                start.await();
                for (int i = 0; i < 5_000; i++) {
                    long change = progress.add("t/a", 3, goal);
                    gained.addAndGet(Counters.after(change) - Counters.before(change));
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
