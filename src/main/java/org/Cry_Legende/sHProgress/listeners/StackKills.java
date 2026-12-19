package org.Cry_Legende.sHProgress.listeners;

import org.bukkit.Bukkit;
import org.bukkit.entity.LivingEntity;

/**
 * Créatures mortes à un EntityDeathEvent. Quand un coup tue plusieurs créatures d'une pile WildStacker (Boucher, gros
 * dégâts répartis sur la pile, chute), WildStacker ne lance qu'un événement de mort pour toutes : elles comptent chacune,
 * comme si elles étaient tuées une à une. Toute autre mort vaut 1. À lire pendant l'événement.
 */
final class StackKills {

    private StackKills() {
    }

    static int deaths(LivingEntity entity) {
        if (!Bukkit.getPluginManager().isPluginEnabled("WildStacker")) {
            return 1;
        }
        try {
            return WildStackerHook.deaths(entity);
        } catch (RuntimeException | LinkageError e) {
            return 1;
        }
    }
}
