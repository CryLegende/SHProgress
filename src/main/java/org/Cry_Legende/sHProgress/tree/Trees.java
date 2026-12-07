package org.Cry_Legende.sHProgress.tree;

import com.github.retrooper.packetevents.protocol.advancements.AdvancementHolder;
import com.github.retrooper.packetevents.resources.ResourceLocation;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Tout ce que les arbres chargés ont produit, y compris le modèle d'onglet prêt à envoyer. Un chargement construit un
 * nouvel exemplaire à côté puis le publie d'un coup : les événements lus depuis plusieurs fils ne voient jamais des
 * tables à moitié remplies. Jamais modifié après sa construction, partagé par tous les joueurs.
 */
public final class Trees {

    public static final Trees EMPTY = new Trees(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Integer.MAX_VALUE, 0);

    /**
     * Un progrès de l'onglet ou sa racine.
     *
     * @param conf   le progrès configuré ; null pour la racine de l'arbre
     * @param index  rang du progrès dans tous les arbres (0 à n-1, −1 pour une racine), sert aux tableaux par joueur
     * @param max    nombre de critères du progrès chez le client, donc valeur de la barre une fois terminé
     */
    public record Node(ConfiguredAdvancement conf, String tab, ResourceLocation id, int index, int max, AdvancementHolder holder) {

        public boolean isRoot() {
            return conf == null;
        }
    }

    /** Un onglet : la racine, puis ses progrès dans l'ordre où le client doit les recevoir (le parent avant l'enfant). */
    public record Tab(String id, String showIf, List<Node> nodes, List<AdvancementHolder> holders, Set<ResourceLocation> ids) {
    }

    /** Tous les progrès configurés, dans l'ordre des fichiers, y compris ceux dont le parent manque. */
    final Map<String, ConfiguredAdvancement> configured;
    // identifiant en minuscules -> progrès, pour /shprogress progress qui ignore la casse
    final Map<String, ConfiguredAdvancement> configuredLower;
    /** Progrès affichés (hors racines) par identifiant complet « arbre/progrès ». */
    final Map<String, Node> nodes;
    final Map<String, Tab> tabs;
    // un index par type d'objectif (blockbreak, killentity...) pour ne pas tout parcourir à chaque événement
    final Map<String, ObjectiveIndex> index;
    /** Plafond de critères par progrès chez le client, tel que lu au chargement. */
    final int cap;
    final int nodeCount;

    Trees(Map<String, ConfiguredAdvancement> configured, Map<String, ConfiguredAdvancement> configuredLower, Map<String, Node> nodes,
          Map<String, Tab> tabs, Map<String, ObjectiveIndex> index, int cap, int nodeCount) {
        this.configured = configured;
        this.configuredLower = configuredLower;
        this.nodes = nodes;
        this.tabs = tabs;
        this.index = index;
        this.cap = cap;
        this.nodeCount = nodeCount;
    }

    public Map<String, Tab> tabs() {
        return tabs;
    }

    public Map<String, Node> nodes() {
        return nodes;
    }

    public Map<String, ConfiguredAdvancement> configured() {
        return configured;
    }

    public int cap() {
        return cap;
    }

    /** Nombre de progrès affichés, donc taille des tableaux par joueur indexés par {@link Node#index()}. */
    public int nodeCount() {
        return nodeCount;
    }

    /**
     * Valeur de la barre (nombre de critères faits chez le client) pour un compteur réel de ce progrès, ou -1 si le
     * progrès n'est plus dans les arbres chargés.
     */
    public int barOf(String fullId, int real) {
        ConfiguredAdvancement conf = configured.get(fullId);
        return conf == null ? -1 : CriteriaCap.bar(real, conf.getAmount(), cap);
    }
}
