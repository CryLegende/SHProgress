package org.Cry_Legende.sHProgress.tree;

import java.util.Comparator;
import java.util.List;

/**
 * Un compteur en base et les progrès qui le lisent. Un progrès ordinaire est seul sur le sien ; des paliers (option
 * « compteur ») partagent celui du premier : 5 000, puis 50 000, puis 500 000 des mêmes créatures, comptées une fois.
 */
public final class Counter {

    private final String id;
    private final ConfiguredAdvancement first;
    // du plus petit au plus grand
    private final ConfiguredAdvancement[] tiers;

    Counter(ConfiguredAdvancement first, List<ConfiguredAdvancement> tiers) {
        this.id = first.getFullId();
        this.first = first;
        this.tiers = tiers.stream().sorted(Comparator.comparingInt(ConfiguredAdvancement::getAmount)).toArray(ConfiguredAdvancement[]::new);
    }

    /** Identifiant du compteur en base : celui du premier progrès. */
    public String id() {
        return id;
    }

    /** Le progrès qui donne son type, ses valeurs et son parent au compteur. */
    public ConfiguredAdvancement first() {
        return first;
    }

    /** Les progrès qui lisent ce compteur, par quantité croissante. Ne pas modifier. */
    public ConfiguredAdvancement[] tiers() {
        return tiers;
    }

    /** Valeur à laquelle tous les paliers sont finis : le compteur s'arrête là. */
    public int cap() {
        return tiers[tiers.length - 1].getAmount();
    }
}
