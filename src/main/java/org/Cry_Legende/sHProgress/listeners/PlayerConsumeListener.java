package org.Cry_Legende.sHProgress.listeners;

import org.Cry_Legende.sHProgress.SHProgress;
import org.Cry_Legende.sHProgress.data.ProgressService;
import org.Cry_Legende.sHProgress.tree.ConfiguredAdvancement;
import org.Cry_Legende.sHProgress.tree.TreeManager;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerItemConsumeEvent;

public class PlayerConsumeListener implements Listener {
    private final TreeManager manager;
    private final ProgressService progress;

    public PlayerConsumeListener(SHProgress plugin) {
        this.manager = plugin.trees();
        this.progress = plugin.progress();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerConsume(PlayerItemConsumeEvent event) {
        ConfiguredAdvancement[] targets = manager.lookup("consume", event.getItem().getType().name());
        if (targets.length == 0) {
            return;
        }
        Player player = event.getPlayer();
        for (ConfiguredAdvancement advConfig : targets) {
            progress.gain(player, advConfig, 1);
        }
    }
}