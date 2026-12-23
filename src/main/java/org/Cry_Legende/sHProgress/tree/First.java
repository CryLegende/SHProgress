package org.Cry_Legende.sHProgress.tree;

/**
 * Le premier joueur du serveur à avoir terminé un progrès.
 *
 * @param name son pseudo ; null quand quelqu'un l'a terminé sans que l'on sache qui était le premier
 * @param at   la date en millisecondes, 0 quand elle n'est pas connue
 */
public record First(String name, long at) {

    /** Terminé avant que le premier soit noté : rien n'est affiché et personne d'autre ne prend la place. */
    public static final First UNKNOWN = new First(null, 0L);
}
