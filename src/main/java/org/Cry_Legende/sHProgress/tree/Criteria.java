package org.Cry_Legende.sHProgress.tree;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Critères d'un progrès chez le client : « 0 » à « max-1 », une exigence par critère. Les noms et les listes sont
 * construits une fois et partagés par tous les progrès et tous les joueurs.
 */
public final class Criteria {

    private static final ConcurrentHashMap<Integer, List<List<String>>> REQUIREMENTS = new ConcurrentHashMap<>();
    private static volatile String[] names = new String[0];

    private Criteria() {
    }

    /** Nom du critère de rang {@code i}. */
    public static String name(int i) {
        String[] known = names;
        if (i >= known.length) {
            known = grow(i + 1);
        }
        return known[i];
    }

    private static synchronized String[] grow(int size) {
        String[] known = names;
        if (size <= known.length) {
            return known;
        }
        String[] bigger = new String[Math.max(size, known.length * 2)];
        System.arraycopy(known, 0, bigger, 0, known.length);
        for (int i = known.length; i < bigger.length; i++) {
            bigger[i] = Integer.toString(i);
        }
        names = bigger;
        return bigger;
    }

    /** Une exigence par critère : le progrès est terminé quand les {@code max} critères sont faits. */
    public static List<List<String>> requirements(int max) {
        return REQUIREMENTS.computeIfAbsent(max, count -> {
            List<List<String>> list = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                list.add(List.of(name(i)));
            }
            return Collections.unmodifiableList(list);
        });
    }
}
