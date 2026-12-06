package org.Cry_Legende.sHProgress.listeners;

import org.Cry_Legende.sHProgress.SHProgress;
import org.Cry_Legende.sHProgress.advancement.AdvancementManager;
import org.Cry_Legende.sHProgress.advancement.ConfiguredAdvancement;
import org.Cry_Legende.sHProgress.data.PlayerDataManager;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;

public class BlockPlaceListener implements Listener {
    private final AdvancementManager manager;
    private final PlayerDataManager dataManager;

    public BlockPlaceListener(SHProgress plugin) {
        this.manager = plugin.getAdvancementManager();
        this.dataManager = plugin.getPlayerDataManager();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        // Les valeurs sont découpées et classées par bloc au chargement : une lecture de table, parfois aucun progrès
        ConfiguredAdvancement[] targets = manager.lookup("blockplace", event.getBlock().getType().name());
        if (targets.length == 0) {
            return;
        }
        Player player = event.getPlayer();
        for (ConfiguredAdvancement advConfig : targets) {
            dataManager.incrementProgression(player, advConfig, 1);
        }
    }
}