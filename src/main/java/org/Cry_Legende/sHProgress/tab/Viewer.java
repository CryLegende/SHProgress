package org.Cry_Legende.sHProgress.tab;

import org.Cry_Legende.sHProgress.tree.Trees;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Ce que le client d'un joueur a reçu. Tout est lu et écrit par le fil principal, sauf les barres en attente que les
 * fils des régions notent.
 */
public final class Viewer {

    /** Les arbres dont le client a reçu les onglets ; null tant que rien n'est parti. */
    volatile Trees sent;
    /** Onglets que le client a reçus. */
    final Set<String> shownTabs = new HashSet<>();
    /** Barre que le client montre pour chaque progrès, par rang du progrès dans {@link #sent}. */
    int[] shown = new int[0];
    /** Progrès dont le compteur a bougé depuis le dernier passage, par identifiant. */
    final ConcurrentHashMap<String, Boolean> pending = new ConcurrentHashMap<>();

    /** Note qu'un progrès a bougé : sa barre part au prochain passage de l'affichage groupé. */
    public void mark(String advancementId) {
        pending.put(advancementId, Boolean.TRUE);
    }
}
