package org.Cry_Legende.sHProgress.data;

import org.Cry_Legende.sHProgress.data.ProgressStore.Gain;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Écriture des gains en base. Les gains d'un joueur parti dont l'écriture échoue ne sont jamais perdus en silence : ils
 * attendent dans la file des « orphelins », réessayée à chaque passage régulier et à l'arrêt ; ce qui reste à l'arrêt
 * est écrit en clair dans la console.
 *
 * <p>Toutes les méthodes bloquent : à appeler depuis le fil des écritures, jamais le fil principal en jeu.</p>
 */
final class GainWriter {

    private record Orphan(UUID uuid, Map<String, Gain> gains) {
    }

    private final ProgressStore store;
    private final Logger log;
    private final int attempts;
    private final long pauseMs;
    private final ConcurrentLinkedQueue<Orphan> orphans = new ConcurrentLinkedQueue<>();

    GainWriter(ProgressStore store, Logger log, int attempts, long pauseMs) {
        this.store = store;
        this.log = log;
        this.attempts = attempts;
        this.pauseMs = pauseMs;
    }

    /** Écrit les gains avec quelques essais rapprochés. */
    void write(UUID uuid, Map<String, Gain> gains) throws SQLException {
        SQLException last = null;
        for (int attempt = 1; attempt <= attempts; attempt++) {
            try {
                store.add(uuid, gains);
                return;
            } catch (SQLException e) {
                last = e;
                if (attempt < attempts && pauseMs > 0) {
                    try {
                        Thread.sleep(pauseMs);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }
        throw last;
    }

    /** Garde les gains d'un joueur parti dont l'écriture a échoué. */
    void orphan(UUID uuid, Map<String, Gain> gains) {
        if (!gains.isEmpty()) {
            orphans.add(new Orphan(uuid, gains));
        }
    }

    int orphans() {
        return orphans.size();
    }

    /** Un essai par orphelin ; au premier échec la base est considérée injoignable, le reste attend le prochain passage. */
    void retryOrphans() {
        List<Orphan> again = new ArrayList<>();
        Orphan orphan;
        boolean down = false;
        while ((orphan = orphans.poll()) != null) {
            if (down) {
                again.add(orphan);
                continue;
            }
            try {
                store.add(orphan.uuid(), orphan.gains());
            } catch (SQLException e) {
                down = true;
                again.add(orphan);
                log.log(Level.WARNING, "Gains d'un joueur parti toujours non écrits, nouvel essai au prochain passage : " + e.getMessage());
            }
        }
        orphans.addAll(again);
    }

    /**
     * Arrêt : écrit les orphelins et {@code remaining} (un essai par joueur), dans la limite de {@code budgetMs}. Au
     * premier échec, ou le budget épuisé, plus aucun essai : tout ce qui reste est écrit dans la console.
     *
     * @return nombre de joueurs dont les gains n'ont pas pu être écrits
     */
    int finalWrite(Map<UUID, Map<String, Gain>> remaining, long budgetMs) {
        long deadline = System.nanoTime() + budgetMs * 1_000_000L;
        List<Orphan> all = new ArrayList<>();
        Orphan orphan;
        while ((orphan = orphans.poll()) != null) {
            all.add(orphan);
        }
        remaining.forEach((uuid, gains) -> {
            if (!gains.isEmpty()) {
                all.add(new Orphan(uuid, gains));
            }
        });
        boolean stop = false;
        int lost = 0;
        for (Orphan entry : all) {
            if (!stop && System.nanoTime() < deadline) {
                try {
                    store.add(entry.uuid(), entry.gains());
                    continue;
                } catch (SQLException e) {
                    stop = true;
                    log.log(Level.SEVERE, "Base de la progression injoignable à l'arrêt, plus aucun essai : " + e.getMessage());
                }
            } else {
                stop = true;
            }
            lost++;
            entry.gains().forEach((id, gain) -> log.severe("Gain non écrit en base : joueur " + entry.uuid()
                + ", progrès " + id + ", gain " + gain.amount() + " (plafond " + gain.cap() + ")"));
        }
        return lost;
    }
}
