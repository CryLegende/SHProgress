package org.Cry_Legende.sHProgress.listeners;

import io.papermc.paper.event.server.ServerResourcesReloadedEvent;
import org.Cry_Legende.sHProgress.data.ProgressService;
import org.Cry_Legende.sHProgress.tab.Viewers;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

public class PlayerConnectionListener implements Listener {

    private final ProgressService progress;
    private final Viewers viewers;

    public PlayerConnectionListener(ProgressService progress, Viewers viewers) {
        this.progress = progress;
        this.viewers = viewers;
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        // la progression du joueur est lue en base, hors du fil principal
        progress.join(event.getPlayer());
    }

    // LOWEST : les gains du joueur sont écrits avant que d'autres plugins le déchargent
    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerQuit(PlayerQuitEvent event) {
        progress.depart(event.getPlayer().getUniqueId());
    }

    // Le serveur vide l'onglet de chaque joueur quand les datapacks se rechargent : il est renvoyé, un joueur par tick
    @EventHandler
    public void onResourcesReloaded(ServerResourcesReloadedEvent event) {
        viewers.resyncAll(false, null);
    }
}
