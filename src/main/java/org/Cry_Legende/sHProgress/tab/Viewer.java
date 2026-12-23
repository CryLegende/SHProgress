package org.Cry_Legende.sHProgress.tab;

import org.Cry_Legende.sHProgress.tree.First;
import org.Cry_Legende.sHProgress.tree.Trees;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Ce que le client d'un joueur a reçu. Tout est lu et écrit par le fil principal, sauf l'onglet demandé que le fil
 * réseau note.
 */
public final class Viewer {

    /** Les arbres dont le client a reçu les onglets ; null tant que rien n'est parti. */
    volatile Trees sent;
    /** Onglets que le client a reçus. */
    final Set<String> shownTabs = new HashSet<>();
    /** Compte écrit dans la description de chaque progrès, par rang du progrès dans {@link #sent}. */
    int[] written = new int[0];
    /** Premier joueur du serveur écrit dans la description de chaque progrès, par rang. */
    First[] firsts = new First[0];
    /** Racine de l'onglet que le joueur vient d'ouvrir, null quand rien n'est demandé. */
    final AtomicReference<String> opened = new AtomicReference<>();

    /** Les arbres que le client montre, ou null avant le premier envoi. */
    public Trees sent() {
        return sent;
    }
}
