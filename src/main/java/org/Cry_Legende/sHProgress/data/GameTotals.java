package org.Cry_Legende.sHProgress.data;

import org.Cry_Legende.sHProgress.NomsJeu;
import org.Cry_Legende.sHProgress.tree.ConfiguredAdvancement;
import org.bukkit.Material;
import org.bukkit.Statistic;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;

/**
 * Totaux des statistiques du jeu. Le jeu compte tout depuis la première connexion : un palier ajouté après coup part de
 * ce total au lieu de repartir de la quantité où le compteur s'arrêtait avant lui.
 */
final class GameTotals {

    private GameTotals() {
    }

    /** Total du joueur pour ce que ce progrès compte, 0 quand le jeu ne le compte pas. */
    static int of(Player player, ConfiguredAdvancement conf) {
        long total = 0;
        switch (conf.getType()) {
            case "killentity" -> {
                if (conf.getValues().contains("ANY")) {
                    return player.getStatistic(Statistic.MOB_KILLS);
                }
                for (String name : conf.getValues()) {
                    EntityType type = NomsJeu.entite(name, null, null);
                    total += type == null ? 0 : read(() -> player.getStatistic(Statistic.KILL_ENTITY, type));
                }
            }
            case "blockbreak" -> total = materials(player, Statistic.MINE_BLOCK, conf);
            case "craftitem" -> total = materials(player, Statistic.CRAFT_ITEM, conf);
            default -> {
                return 0;
            }
        }
        return (int) Math.min(Integer.MAX_VALUE, total);
    }

    private static long materials(Player player, Statistic statistic, ConfiguredAdvancement conf) {
        long total = 0;
        for (String name : conf.getValues()) {
            Material material = Material.matchMaterial(name);
            total += material == null ? 0 : read(() -> player.getStatistic(statistic, material));
        }
        return total;
    }

    private static int read(java.util.function.IntSupplier statistic) {
        try {
            return statistic.getAsInt();
        } catch (IllegalArgumentException notCounted) {
            return 0; // le jeu n'a pas de statistique pour ce bloc ou cette créature
        }
    }
}
