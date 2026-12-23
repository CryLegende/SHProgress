package org.Cry_Legende.sHProgress.data;

import org.Cry_Legende.sHProgress.data.ProgressStore.Gain;
import org.Cry_Legende.sHProgress.tab.Viewer;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Un joueur connecté : ses compteurs en mémoire (nuls tant que la base n'a pas été lue), les gains pas encore écrits
 * en base et ce que son client a reçu.
 */
public final class PlayerProgress {

    /**
     * Gains pas encore écrits : progrès -> (somme ajoutée, plafond). Un ajout n'alloue rien une fois la case créée ; le
     * prélèvement remet la somme à zéro d'un seul geste : un gain ajouté pendant le prélèvement est pris ici ou au
     * suivant, jamais perdu ni doublé.
     */
    static final class Gains {

        private static final class Slot {
            final AtomicInteger sum = new AtomicInteger();
            volatile int cap;

            Slot(int cap) {
                this.cap = cap;
            }
        }

        private final ConcurrentHashMap<String, Slot> slots = new ConcurrentHashMap<>();

        void add(String advancement, int amount, int cap) {
            Slot slot = slots.get(advancement);
            if (slot == null) {
                slot = slots.computeIfAbsent(advancement, id -> new Slot(cap));
            }
            slot.cap = cap;
            slot.sum.addAndGet(amount);
        }

        Map<String, Gain> drain() {
            Map<String, Gain> copy = new HashMap<>();
            slots.forEach((id, slot) -> {
                int sum = slot.sum.getAndSet(0);
                if (sum != 0) {
                    copy.put(id, new Gain(sum, slot.cap));
                }
            });
            return copy;
        }

        void restore(Map<String, Gain> back) {
            back.forEach((id, gain) -> add(id, gain.amount(), gain.cap()));
        }
    }

    private final UUID uuid;
    private final String name;
    private final long joinedAt = System.nanoTime();
    private final Gains gains = new Gains();
    private final Viewer viewer = new Viewer();
    /** Progrès dont la récompense est déjà donnée ou en route. */
    private final Set<String> rewarded = ConcurrentHashMap.newKeySet();
    private volatile Counters counters;

    PlayerProgress(UUID uuid, String name) {
        this.uuid = uuid;
        this.name = name;
    }

    public UUID uuid() {
        return uuid;
    }

    public String name() {
        return name;
    }

    /** Instant d'arrivée, en nanosecondes ({@link System#nanoTime()}). */
    public long joinedAt() {
        return joinedAt;
    }

    public Viewer viewer() {
        return viewer;
    }

    /** Les compteurs, ou null tant que la progression du joueur n'est pas lue en base. */
    public Counters counters() {
        return counters;
    }

    /**
     * Compte {@code amount} pour ce progrès (plafonné à {@code max}) et note le gain à écrire en base. Rien n'est alloué
     * et rien n'attend ; appelable depuis n'importe quel fil. Rien ne compte tant que la progression n'est pas lue.
     *
     * @return {@link Counters#add} : valeur avant et valeur après (0 et 0 si rien n'a changé)
     */
    public long count(String advancementId, int amount, int max) {
        Counters current = counters;
        if (current == null) {
            return 0L;
        }
        long change = current.add(advancementId, amount, max);
        int before = Counters.before(change);
        int after = Counters.after(change);
        if (after != before) {
            gains.add(advancementId, after - before, max);
        }
        return change;
    }

    void setCounters(Counters loaded) {
        this.counters = loaded;
    }

    Set<String> rewarded() {
        return rewarded;
    }

    Gains gains() {
        return gains;
    }
}
