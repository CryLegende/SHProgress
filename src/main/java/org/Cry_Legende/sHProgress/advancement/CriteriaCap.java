package org.Cry_Legende.sHProgress.advancement;

/**
 * Barre d'un progrès chez le client. UltimateAdvancementAPI envoie un critère par unité de la quantité : un progrès de
 * 5 000 pèse 5 000 critères dans chaque envoi de l'onglet. Le client n'en reçoit donc qu'au plus {@code cap} par
 * progrès, et le compteur réel est ramené proportionnellement sur cette barre. Le compteur réel, la quantité et les
 * récompenses ne changent pas : le progrès se termine à la quantité réelle, et seulement à elle.
 */
public final class CriteriaCap {

    /** Valeur de {@code affichage.plafond-criteres} quand la clé manque. */
    public static final int DEFAULT = 100;

    private CriteriaCap() {
    }

    /** Plafond lu dans la configuration : 0 ou moins = aucun plafond (une barre de la taille de la quantité). */
    public static int fromConfig(int configured) {
        return configured <= 0 ? Integer.MAX_VALUE : configured;
    }

    /** Nombre de critères du progrès chez le client, donc valeur de la barre une fois le progrès terminé. */
    public static int max(int amount, int cap) {
        return Math.min(Math.max(1, amount), cap);
    }

    /**
     * Valeur de la barre pour un compteur réel. Croît avec le compteur, vaut 0 à 0 et ne vaut {@link #max} que quand
     * le compteur a atteint la quantité : jamais « terminé » avant l'heure, jamais « en cours » une fois fini. Un
     * progrès commencé montre au moins 1.
     */
    public static int bar(int real, int amount, int cap) {
        int goal = Math.max(1, amount);
        int max = max(goal, cap);
        if (real >= goal) {
            return max;
        }
        if (real <= 0) {
            return 0;
        }
        if (max == goal) {
            return real; // pas de plafond pour ce progrès : une unité = un critère
        }
        long scaled = (long) real * max / goal;
        return (int) Math.max(Math.min(1, max - 1), Math.min(scaled, max - 1));
    }
}
