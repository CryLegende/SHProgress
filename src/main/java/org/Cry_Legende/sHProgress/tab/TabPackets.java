package org.Cry_Legende.sHProgress.tab;

import com.github.retrooper.packetevents.protocol.advancements.AdvancementHolder;
import com.github.retrooper.packetevents.protocol.advancements.AdvancementProgress;
import com.github.retrooper.packetevents.protocol.advancements.AdvancementProgress.CriterionProgress;
import com.github.retrooper.packetevents.resources.ResourceLocation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAdvancements;
import org.Cry_Legende.sHProgress.tree.Criteria;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Paquets « mise à jour des progrès » construits à partir du modèle d'onglet. Rien n'est jamais « reset » : le serveur
 * envoie le sien au premier tick du joueur et à chaque rechargement des datapacks. Un progrès terminé fait afficher son
 * toast au client quand le paquet porte {@code showAdvancements} : tous les envois sauf la fin d'un progrès sont donc
 * silencieux.
 */
public final class TabPackets {

    private static final CriterionProgress NOT_DONE = new CriterionProgress(null);
    private static final CriterionProgress DONE = new CriterionProgress(System.currentTimeMillis());
    // barre vide et barre pleine par nombre de critères, les seules qui se répètent d'un joueur à l'autre
    private static final ConcurrentHashMap<Integer, AdvancementProgress[]> BOUNDS = new ConcurrentHashMap<>();

    private TabPackets() {
    }

    /** La barre d'un progrès de {@code max} critères dont {@code bar} sont faits. */
    public static AdvancementProgress progress(int max, int bar) {
        if (bar <= 0 || bar >= max) {
            AdvancementProgress[] bounds = BOUNDS.computeIfAbsent(max, count -> new AdvancementProgress[] {build(count, 0), build(count, count)});
            return bar <= 0 ? bounds[0] : bounds[1];
        }
        return build(max, bar);
    }

    private static AdvancementProgress build(int max, int bar) {
        Map<String, CriterionProgress> criteria = new HashMap<>(max * 4 / 3 + 2);
        for (int i = 0; i < max; i++) {
            criteria.put(Criteria.name(i), i < bar ? DONE : NOT_DONE);
        }
        return new AdvancementProgress(criteria);
    }

    /**
     * Progrès ajoutés avec leur barre, sans toast. {@code removed} est retiré d'abord : un client ne change le texte d'un
     * progrès qu'il a déjà que s'il est retiré puis remis (les versions d'avant 26 gardent sinon l'ancien texte).
     */
    static WrapperPlayServerUpdateAdvancements silent(List<AdvancementHolder> added, Set<ResourceLocation> removed, Map<ResourceLocation, AdvancementProgress> progress) {
        return new WrapperPlayServerUpdateAdvancements(false, added, removed, progress, false);
    }

    /** Progrès qui viennent de se terminer, avec leur toast. */
    static WrapperPlayServerUpdateAdvancements toast(Map<ResourceLocation, AdvancementProgress> done) {
        return new WrapperPlayServerUpdateAdvancements(false, List.of(), Set.of(), done, true);
    }

    /** Retire des progrès du client. */
    public static WrapperPlayServerUpdateAdvancements remove(Set<ResourceLocation> removed) {
        return new WrapperPlayServerUpdateAdvancements(false, List.of(), removed, Map.of(), false);
    }
}
