package org.Cry_Legende.sHProgress.data;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Compteurs réels d'un joueur, un par progrès. Plusieurs fils (les régions du serveur) comptent en même temps pour le
 * même joueur : chaque ajout est une opération atomique plafonnée à la quantité du progrès, qui n'alloue rien quand le
 * compteur existe déjà.
 */
public final class Counters {

    private final ConcurrentHashMap<String, AtomicInteger> values = new ConcurrentHashMap<>();

    public static Counters of(Map<String, Integer> loaded) {
        Counters counters = new Counters();
        loaded.forEach((id, value) -> {
            if (value != null && value > 0) {
                counters.values.put(id, new AtomicInteger(value));
            }
        });
        return counters;
    }

    public int get(String id) {
        AtomicInteger value = values.get(id);
        return value == null ? 0 : value.get();
    }

    /**
     * Ajoute {@code amount} au compteur, sans dépasser {@code max} ni descendre sous 0. Un compteur déjà au maximum ne
     * bouge plus. Un compteur à zéro qui n'existait pas n'est pas créé.
     *
     * @return la valeur avant dans les 32 bits de poids fort, la valeur après dans les autres ({@link #before}, {@link #after})
     */
    public long add(String id, int amount, int max) {
        AtomicInteger value = values.get(id);
        if (value == null) {
            if (amount <= 0) {
                return 0L;
            }
            value = values.computeIfAbsent(id, key -> new AtomicInteger());
        }
        for (;;) {
            int before = value.get();
            if (before >= max) {
                return pack(before, before);
            }
            int after = Math.max(0, Math.min((int) Math.min((long) before + amount, Integer.MAX_VALUE), max));
            if (value.compareAndSet(before, after)) {
                return pack(before, after);
            }
        }
    }

    private static long pack(int before, int after) {
        return ((long) before << 32) | (after & 0xFFFFFFFFL);
    }

    public static int before(long change) {
        return (int) (change >>> 32);
    }

    public static int after(long change) {
        return (int) change;
    }

    /** Copie des valeurs positives. */
    public Map<String, Integer> snapshot() {
        Map<String, Integer> copy = new HashMap<>();
        values.forEach((id, value) -> {
            int current = value.get();
            if (current > 0) {
                copy.put(id, current);
            }
        });
        return copy;
    }
}
