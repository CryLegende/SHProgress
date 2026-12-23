package org.Cry_Legende.sHProgress.tree;

import org.Cry_Legende.sHProgress.Messages;
import org.Cry_Legende.sHProgress.SHProgress;

import java.io.File;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

/** Les arbres chargés, publiés d'un coup à chaque chargement, et les recherches que les écouteurs et les commandes y font. */
public final class TreeManager {

    private static final ConfiguredAdvancement[] NO_ADVANCEMENTS = new ConfiguredAdvancement[0];

    private final SHProgress plugin;
    private final TreeLoader.Icons icons;
    private volatile Trees trees = Trees.EMPTY;

    public TreeManager(SHProgress plugin, TreeLoader.Icons icons) {
        this.plugin = plugin;
        this.icons = icons;
    }

    /** Lit les fichiers de trees/ et publie les arbres obtenus. */
    public Trees load() {
        int cap = CriteriaCap.fromConfig(plugin.getConfig().getInt("affichage.plafond-criteres", CriteriaCap.DEFAULT));
        Trees loaded = new TreeLoader(plugin.getLogger(), icons).load(new File(plugin.getDataFolder(), "trees"), cap, texts());
        trees = loaded;
        return loaded;
    }

    private Texts texts() {
        Messages messages = plugin.getMessages();
        DateTimeFormatter date;
        try {
            date = DateTimeFormatter.ofPattern(messages.raw("onglet.date"));
        } catch (IllegalArgumentException e) {
            plugin.getLogger().warning("messages.yml, onglet.date : format de date illisible, dd/MM/yyyy utilisé (" + e.getMessage() + ").");
            date = DateTimeFormatter.ofPattern("dd/MM/yyyy");
        }
        return new Texts(messages.raw("onglet.compte"), messages.raw("onglet.premier"), messages.raw("onglet.premier-sans-date"), date,
            messages.raw("onglet.secret-titre"), messages.raw("onglet.secret-sans-indice"), plugin.getConfig().getString("affichage.icone-secret", "BOOK"));
    }

    /** Les arbres actuels : un instantané qui ne change plus, à garder le temps d'une opération. */
    public Trees current() {
        return trees;
    }

    public ConfiguredAdvancement getConfigured(String fullId) {
        return trees.configured.get(fullId);
    }

    /** Le progrès d'identifiant « arbre/progrès », sans tenir compte de la casse (commande /shprogress progress). */
    public ConfiguredAdvancement findConfigured(String fullId) {
        return trees.configuredLower.get(fullId.toLowerCase(Locale.ROOT));
    }

    /**
     * Progrès du type d'objectif qui comptent pour ce nom de bloc, d'objet ou de créature (nom d'énumération en
     * majuscules, comme {@code Material.name()}). Jamais null ; le tableau ne doit pas être modifié.
     */
    public ConfiguredAdvancement[] lookup(String type, String name) {
        ObjectiveIndex index = trees.index.get(type);
        return index == null ? NO_ADVANCEMENTS : index.get(name);
    }

    /** Nombre d'arbres (onglets) chargés. */
    public int getTreeCount() {
        return trees.tabs.size();
    }

    public Collection<ConfiguredAdvancement> getConfiguredAdvancements() {
        return trees.configured.values();
    }

    /** Identifiants « arbre/progrès » des progrès affichés. */
    public List<String> getAdvancementIds() {
        return new ArrayList<>(trees.nodes.keySet());
    }
}
