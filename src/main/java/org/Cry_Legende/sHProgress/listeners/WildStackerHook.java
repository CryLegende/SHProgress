package org.Cry_Legende.sHProgress.listeners;

import com.bgsoftware.wildstacker.api.WildStackerAPI;
import com.bgsoftware.wildstacker.api.enums.EntityFlag;
import com.bgsoftware.wildstacker.api.objects.StackedEntity;
import org.bukkit.entity.LivingEntity;

/**
 * Pont vers WildStacker. Cette classe n'est chargée que si WildStacker est installé : seule {@link StackKills} l'appelle.
 * Pendant l'événement de mort qu'il lance pour une pile, l'entité porte la marque DEAD_ENTITY et sa quantité est le nombre
 * de créatures mortes ; une mort ordinaire n'a pas la marque.
 */
final class WildStackerHook {

    private WildStackerHook() {
    }

    static int deaths(LivingEntity entity) {
        StackedEntity stack;
        try {
            stack = WildStackerAPI.getStackedEntity(entity);
        } catch (IllegalArgumentException notStackable) {
            return 1;
        }
        return stack.hasFlag(EntityFlag.DEAD_ENTITY) ? Math.max(1, stack.getStackAmount()) : 1;
    }
}
