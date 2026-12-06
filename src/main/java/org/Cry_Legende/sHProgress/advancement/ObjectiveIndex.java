package org.Cry_Legende.sHProgress.advancement;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Progrès d'un type d'objectif (blockbreak, killentity...) classés par nom de bloc ou de créature : un événement
 * trouve ses progrès par une seule lecture de table, sans parcourir tous les progrès du type ni changer la casse.
 * Les progrès d'un nom sont dans l'ordre des fichiers d'arbre, comme avant. Construit au chargement, jamais modifié.
 */
public final class ObjectiveIndex {

    private static final ConfiguredAdvancement[] NONE = new ConfiguredAdvancement[0];
    private static final ObjectiveIndex EMPTY = new ObjectiveIndex(Map.of(), NONE);

    private final Map<String, ConfiguredAdvancement[]> byName;
    // progrès valables pour tout nom qui n'est listé nulle part ailleurs (mot-clé « any »)
    private final ConfiguredAdvancement[] others;

    private ObjectiveIndex(Map<String, ConfiguredAdvancement[]> byName, ConfiguredAdvancement[] others) {
        this.byName = byName;
        this.others = others;
    }

    public static ObjectiveIndex empty() {
        return EMPTY;
    }

    /**
     * @param advancements les progrès du type, dans l'ordre de chargement
     * @param acceptsAny   vrai si le mot-clé « any » compte pour tout nom (blockbreak, craftitem, killentity) ; faux
     *                     s'il n'est qu'un nom comme un autre qui ne correspond à rien (blockplace, consume)
     */
    public static ObjectiveIndex build(List<ConfiguredAdvancement> advancements, boolean acceptsAny) {
        Set<String> names = new LinkedHashSet<>();
        for (ConfiguredAdvancement adv : advancements) {
            names.addAll(adv.getValues());
        }
        Map<String, ConfiguredAdvancement[]> byName = new HashMap<>();
        for (String name : names) {
            if (acceptsAny && name.equals("ANY")) {
                continue;
            }
            byName.put(name, select(advancements, name, acceptsAny));
        }
        ConfiguredAdvancement[] others = acceptsAny ? select(advancements, null, true) : NONE;
        return new ObjectiveIndex(Map.copyOf(byName), others);
    }

    private static ConfiguredAdvancement[] select(List<ConfiguredAdvancement> advancements, String name, boolean acceptsAny) {
        List<ConfiguredAdvancement> found = new ArrayList<>();
        for (ConfiguredAdvancement adv : advancements) {
            if ((name != null && adv.getValues().contains(name)) || (acceptsAny && adv.getValues().contains("ANY"))) {
                found.add(adv);
            }
        }
        return found.isEmpty() ? NONE : found.toArray(NONE);
    }

    /** Progrès à faire avancer pour ce nom (nom d'énumération en majuscules, comme {@code Material.name()}). */
    public ConfiguredAdvancement[] get(String name) {
        ConfiguredAdvancement[] found = byName.get(name);
        return found != null ? found : others;
    }
}
