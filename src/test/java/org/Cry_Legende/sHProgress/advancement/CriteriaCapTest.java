package org.Cry_Legende.sHProgress.advancement;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** La barre plafonnée reprend le compteur réel proportionnellement et ne termine qu'à la quantité réelle. */
class CriteriaCapTest {

    private static final int CAP = 100;

    @Test
    void proportionalOnTheBar() {
        assertEquals(50, CriteriaCap.bar(750, 1500, CAP));
        assertEquals(50, CriteriaCap.bar(2500, 5000, CAP));
        assertEquals(25, CriteriaCap.bar(125, 500, CAP));
        assertEquals(10, CriteriaCap.bar(500, 5000, CAP));
    }

    @Test
    void neverCompleteBeforeTheRealGoal() {
        assertEquals(99, CriteriaCap.bar(1499, 1500, CAP));
        assertEquals(99, CriteriaCap.bar(4999, 5000, CAP));
        assertEquals(99, CriteriaCap.bar(499, 500, CAP));
        assertEquals(100, CriteriaCap.bar(1500, 1500, CAP));
        assertEquals(100, CriteriaCap.bar(5000, 5000, CAP));
    }

    @Test
    void aStartedAdvancementShowsAtLeastOne() {
        assertEquals(0, CriteriaCap.bar(0, 5000, CAP));
        assertEquals(1, CriteriaCap.bar(1, 5000, CAP));
        assertEquals(1, CriteriaCap.bar(49, 5000, CAP));
        assertEquals(1, CriteriaCap.bar(50, 5000, CAP));
        assertEquals(2, CriteriaCap.bar(100, 5000, CAP));
    }

    @Test
    void realCounterAboveTheGoalCountsAsDone() {
        // quelques fichiers de joueurs ont un compteur au-dessus de la quantité (quantité abaissée depuis)
        assertEquals(100, CriteriaCap.bar(2000, 1500, CAP));
        assertEquals(100, CriteriaCap.bar(Integer.MAX_VALUE, 5000, CAP));
        assertEquals(12, CriteriaCap.bar(40, 12, CAP));
    }

    @Test
    void negativeCounterIsZero() {
        assertEquals(0, CriteriaCap.bar(-5, 1500, CAP));
    }

    @Test
    void smallGoalsKeepOneCriterionPerUnit() {
        assertEquals(100, CriteriaCap.max(100, CAP));
        for (int real = 0; real <= 100; real++) {
            assertEquals(real, CriteriaCap.bar(real, 100, CAP));
        }
        for (int real = 0; real <= 12; real++) {
            assertEquals(real, CriteriaCap.bar(real, 12, CAP));
        }
        assertEquals(1, CriteriaCap.max(1, CAP));
        assertEquals(0, CriteriaCap.bar(0, 1, CAP));
        assertEquals(1, CriteriaCap.bar(1, 1, CAP));
        // une quantité de 0 ou négative est lue comme 1, comme ConfiguredAdvancement
        assertEquals(1, CriteriaCap.max(0, CAP));
        assertEquals(1, CriteriaCap.bar(1, 0, CAP));
    }

    @Test
    void maxIsTheCriteriaCountSentToTheClient() {
        assertEquals(100, CriteriaCap.max(1500, CAP));
        assertEquals(100, CriteriaCap.max(5000, CAP));
        assertEquals(100, CriteriaCap.max(101, CAP));
        assertEquals(12, CriteriaCap.max(12, CAP));
        assertEquals(50, CriteriaCap.max(5000, 50));
    }

    @Test
    void noCapWhenConfiguredToZero() {
        int none = CriteriaCap.fromConfig(0);
        assertEquals(Integer.MAX_VALUE, none);
        assertEquals(Integer.MAX_VALUE, CriteriaCap.fromConfig(-1));
        assertEquals(5000, CriteriaCap.max(5000, none));
        for (int real : new int[]{0, 1, 750, 4999, 5000}) {
            assertEquals(real, CriteriaCap.bar(real, 5000, none));
        }
        assertEquals(100, CriteriaCap.fromConfig(100));
    }

    @Test
    void capOfOneShowsOnlyDoneOrNot() {
        assertEquals(1, CriteriaCap.max(5000, 1));
        assertEquals(0, CriteriaCap.bar(0, 5000, 1));
        assertEquals(0, CriteriaCap.bar(4999, 5000, 1));
        assertEquals(1, CriteriaCap.bar(5000, 5000, 1));
    }

    @Test
    void barIsBoundedMonotonicAndCompleteExactlyAtTheGoal() {
        int[] goals = {1, 2, 3, 12, 99, 100, 101, 150, 500, 1000, 1500, 5000, 100_000};
        int[] caps = {1, 2, 3, 50, 100, 250, Integer.MAX_VALUE};
        for (int goal : goals) {
            for (int cap : caps) {
                int max = CriteriaCap.max(goal, cap);
                int previous = 0;
                int step = Math.max(1, goal / 5000);
                for (int real = 0; real <= goal + 3; real += step) {
                    int bar = CriteriaCap.bar(real, goal, cap);
                    assertTrue(bar >= 0 && bar <= max, goal + "/" + cap + " réel " + real + " : " + bar);
                    assertTrue(bar >= previous, "décroît à " + real + " (" + goal + "/" + cap + ")");
                    assertEquals(real >= goal, bar == max, goal + "/" + cap + " réel " + real + " : " + bar);
                    previous = bar;
                }
                assertEquals(max, CriteriaCap.bar(goal, goal, cap));
                if (goal > 1) {
                    assertTrue(CriteriaCap.bar(goal - 1, goal, cap) < max);
                }
            }
        }
    }

    @Test
    void totalCriteriaOfTheProdTreeFall() {
        // quantités des deux arbres de la prod (« tree » puis les 9 progrès de « premiers-pas ») : 40 130 critères sans plafond, 1 330 avec
        int[] amounts = {1, 500, 1, 1, 12, 1, 1, 1, 5000, 5000, 5000, 1, 1, 5000, 1, 100, 1000, 1500, 5000, 5000, 5000, 1000, 1000,
            1, 1, 1, 1, 1, 1, 1, 1, 1};
        long without = 0;
        long with = 0;
        for (int amount : amounts) {
            without += amount;
            with += CriteriaCap.max(amount, CAP);
        }
        assertEquals(40_130, without);
        assertEquals(1_330, with);
    }
}
