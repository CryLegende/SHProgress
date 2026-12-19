package org.Cry_Legende.sHProgress.listeners;

import org.Cry_Legende.sHProgress.SHProgress;
import org.Cry_Legende.sHProgress.data.ProgressService;
import org.Cry_Legende.sHProgress.tree.ConfiguredAdvancement;
import org.Cry_Legende.sHProgress.tree.TreeManager;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;

public class EntityKillListener implements Listener {
    private final TreeManager manager;
    private final ProgressService progress;

    public EntityKillListener(SHProgress plugin) {
        this.manager = plugin.trees();
        this.progress = plugin.progress();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityDeath(EntityDeathEvent event) {
        Player player = event.getEntity().getKiller();
        if (player == null) {
            return;
        }

        // l'index gère le mot-clé "any" ; une pile WildStacker tuée d'un coup compte chacune de ses créatures mortes
        int deaths = 0;
        for (ConfiguredAdvancement advConfig : manager.lookup("killentity", event.getEntityType().name())) {
            if (deaths == 0) {
                deaths = StackKills.deaths(event.getEntity());
            }
            progress.gain(player, advConfig, deaths);
        }
    }
}