package org.Cry_Legende.sHProgress.listeners;

import org.Cry_Legende.sHProgress.data.PlayerDataManager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.plugin.Plugin;

public class PlayerConnectionListener implements Listener {

    private final Plugin plugin;
    private final PlayerDataManager dataManager;

    public PlayerConnectionListener(Plugin plugin, PlayerDataManager dataManager) {
        this.plugin = plugin;
        this.dataManager = dataManager;
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        // Charge les données du joueur depuis son fichier .yml (ou depuis la base du réseau avec SHNetwork)
        dataManager.onJoin(event.getPlayer().getUniqueId());
    }

    // LOWEST : avant UltimateAdvancementAPI, qui décharge le joueur à son départ ; les récompenses en attente lui sont encore données
    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerQuit(PlayerQuitEvent event) {
        // Sauvegarde et retire les données du joueur du cache
        dataManager.unloadPlayerData(event.getPlayer().getUniqueId());
    }

    // Arrêt ou rechargement du plugin : PluginDisableEvent part avant onDisable. En LOWEST, avant UltimateAdvancementAPI
    // (HIGHEST) qui retire alors les onglets du plugin : les progrès terminés au dernier tick donnent encore leur récompense.
    @EventHandler(priority = EventPriority.LOWEST)
    public void onPluginDisable(PluginDisableEvent event) {
        if (event.getPlugin() == plugin) {
            dataManager.runAllDeferred();
        }
    }
}