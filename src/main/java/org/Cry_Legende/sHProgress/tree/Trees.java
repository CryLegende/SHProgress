package org.Cry_Legende.sHProgress.tree;

import com.github.retrooper.packetevents.protocol.advancements.AdvancementHolder;
import com.github.retrooper.packetevents.resources.ResourceLocation;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Tout ce que les arbres chargés ont produit, y compris les onglets prêts à envoyer. Un chargement construit un
 * nouvel exemplaire à côté puis le publie d'un coup : les événements lus depuis plusieurs fils ne voient jamais des
 * tables à moitié remplies. Jamais modifié après sa construction, partagé par tous les joueurs.
 */
public final class Trees {

    public static final Trees EMPTY = new Trees(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Integer.MAX_VALUE, 0);

    /** Un progrès de l'onglet ou sa racine. */
    public static final class Node {

        private final ConfiguredAdvancement conf;
        private final String tab;
        private final ResourceLocation id;
        private final int index;
        private final int parent;
        private final int max;
        private final Display display;
        private final AdvancementHolder root;

        /** La racine d'un arbre : toujours faite, la même pour tous. */
        Node(String tab, ResourceLocation id, AdvancementHolder root) {
            this(null, tab, id, -1, -1, 1, null, root);
        }

        Node(ConfiguredAdvancement conf, String tab, ResourceLocation id, int index, int parent, int max, Display display) {
            this(conf, tab, id, index, parent, max, display, null);
        }

        private Node(ConfiguredAdvancement conf, String tab, ResourceLocation id, int index, int parent, int max, Display display, AdvancementHolder root) {
            this.conf = conf;
            this.tab = tab;
            this.id = id;
            this.index = index;
            this.parent = parent;
            this.max = max;
            this.display = display;
            this.root = root;
        }

        public boolean isRoot() {
            return conf == null;
        }

        /** Le progrès configuré ; null pour la racine de l'arbre. */
        public ConfiguredAdvancement conf() {
            return conf;
        }

        public String tab() {
            return tab;
        }

        public ResourceLocation id() {
            return id;
        }

        /** Rang du progrès dans tous les arbres (0 à n-1, −1 pour une racine), sert aux tableaux par joueur. */
        public int index() {
            return index;
        }

        /** Rang du progrès parent, −1 quand c'est la racine. */
        public int parent() {
            return parent;
        }

        /** Nombre de critères du progrès chez le client, donc valeur de la barre une fois terminé. */
        public int max() {
            return max;
        }

        /** Barre du client pour ce compte. Un secret n'en a pas : elle trahirait sa quantité. */
        public int bar(int count, int cap) {
            return conf == null || count >= conf.getAmount() ? max : conf.isSecret() ? 0 : CriteriaCap.bar(count, conf.getAmount(), cap);
        }

        /**
         * Compte écrit dans la description : la quantité une fois terminé, 0 quand la description n'en porte pas (une
         * seule unité, secret). Deux comptes qui donnent la même valeur donnent le même texte.
         */
        public int written(int count) {
            int amount = conf.getAmount();
            if (count >= amount) {
                return amount;
            }
            return amount == 1 || conf.isSecret() ? 0 : Math.max(0, count);
        }

        /** Le progrès pour ce compte ({@link #written}) et ce premier joueur (null quand il n'est pas affiché). */
        public AdvancementHolder holder(int written, First first) {
            return conf == null ? root : display.holder(written, first);
        }

        /** Un secret qui vient d'être réussi, avec son vrai titre et l'option de toast. */
        public AdvancementHolder revealed(First first) {
            return display.revealed(first);
        }
    }

    /** Un onglet : la racine, puis ses progrès dans l'ordre où le client doit les recevoir (le parent avant l'enfant). */
    public record Tab(String id, String showIf, List<Node> nodes, Set<ResourceLocation> ids) {

        /** Identifiant de la racine, celui que le client donne quand le joueur ouvre l'onglet. */
        public ResourceLocation rootId() {
            return nodes.getFirst().id();
        }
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
    // compteurs que le plugin relève lui-même, et compteurs à plusieurs paliers, dans l'ordre des arbres (parent d'abord)
    private final Counter[] read;
    private final Counter[] tiered;

    Trees(Map<String, ConfiguredAdvancement> configured, Map<String, ConfiguredAdvancement> configuredLower, Map<String, Node> nodes,
          Map<String, Tab> tabs, Map<String, ObjectiveIndex> index, int cap, int nodeCount) {
        this.configured = configured;
        this.configuredLower = configuredLower;
        this.nodes = nodes;
        this.tabs = tabs;
        this.index = index;
        this.cap = cap;
        this.nodeCount = nodeCount;
        List<Counter> counters = nodes.values().stream().map(node -> node.conf().getCounter()).distinct().toList();
        this.read = counters.stream().filter(counter -> counter.first().getReading() != null).toArray(Counter[]::new);
        this.tiered = counters.stream().filter(counter -> counter.tiers().length > 1).toArray(Counter[]::new);
    }

    public Map<String, Tab> tabs() {
        return tabs;
    }

    /** L'onglet dont la racine a cet identifiant, ou null (onglet d'un autre plugin). */
    public Tab byRoot(String rootId) {
        for (Tab tab : tabs.values()) {
            if (tab.rootId().toString().equals(rootId)) {
                return tab;
            }
        }
        return null;
    }

    public Map<String, Node> nodes() {
        return nodes;
    }

    public Map<String, ConfiguredAdvancement> configured() {
        return configured;
    }

    /** Compteurs relevés par le plugin (placeholders, zones), un parent avant ses enfants. Ne pas modifier. */
    public Counter[] read() {
        return read;
    }

    /** Compteurs que plusieurs paliers partagent. Ne pas modifier. */
    public Counter[] tiered() {
        return tiered;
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
