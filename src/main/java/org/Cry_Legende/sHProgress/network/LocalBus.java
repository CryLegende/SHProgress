package org.Cry_Legende.sHProgress.network;

import org.Cry_Legende.sHProgress.SHProgress;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/** Sans SHNetwork : un seul serveur écrit la progression, personne à attendre au départ d'un joueur. */
public final class LocalBus implements NetBus {

    private final SHProgress plugin;

    public LocalBus(SHProgress plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean isMainThread() {
        return SHProgress.onServerThread();
    }

    @Override
    public void sync(Runnable task) {
        plugin.runOnServerThread(task);
    }

    @Override
    public void registerSaveTask(Function<Player, CompletableFuture<Void>> task) {
        // le plugin écrit lui-même au départ du joueur
    }

    @Override
    public CompletableFuture<Boolean> awaitSaved(UUID uuid, Duration timeout) {
        return CompletableFuture.completedFuture(true);
    }
}
