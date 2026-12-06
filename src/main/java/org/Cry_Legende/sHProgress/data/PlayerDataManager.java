package org.Cry_Legende.sHProgress.data;

import com.fren_gor.ultimateAdvancementAPI.advancement.Advancement;
import org.Cry_Legende.sHProgress.SHProgress;
import org.Cry_Legende.sHProgress.advancement.ConfiguredAdvancement;
import org.Cry_Legende.sHProgress.network.NetworkProgress;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.logging.Level;

public class PlayerDataManager {

    /** Suite d'une importation vers la base du réseau, rappelée sur le fil principal. */
    public interface ImportListener {

        void done(int players, int rows, int rewards);

        void failed(String error);
    }

    private final SHProgress plugin;
    private final File dataFolder;
    // Cache des joueurs en ligne ; maps concurrentes car la sauvegarde automatique est asynchrone
    private final Map<UUID, Map<String, Integer>> playerProgressCache = new ConcurrentHashMap<>();
    private final Set<UUID> dirty = ConcurrentHashMap.newKeySet();
    // La sauvegarde auto (asynchrone) et celle de la déconnexion ne doivent jamais écrire le même fichier en même temps
    private final Object saveLock = new Object();

    /**
     * Compteurs réels pas encore montrés au client, par joueur. UltimateAdvancementAPI renvoie tout l'onglet à chaque
     * mise à jour : on n'affiche donc une progression non terminée qu'au plus toutes les
     * {@code affichage.rafraichissement-secondes} secondes, et seulement si la barre plafonnée a bougé. Une progression
     * terminée part tout de suite (toast, récompenses), avec celles qui attendaient : l'onglet n'est renvoyé qu'une fois.
     */
    private final Map<UUID, Map<String, Integer>> pendingVisual = new ConcurrentHashMap<>();
    private static final long DEFAULT_REFRESH_SECONDS = 10L;

    /**
     * Mises à jour d'UltimateAdvancementAPI demandées depuis le fil d'une région : l'API n'est sûre que sur le fil
     * principal. Elles attendent ici et sont jouées au tick suivant, ou plus tôt : au départ du joueur, avant la
     * synchronisation de son onglet, à l'arrêt du plugin.
     */
    private final Map<UUID, Queue<Runnable>> deferred = new ConcurrentHashMap<>();

    // Non nul seulement avec SHNetwork : progression en base partagée, lue à l'arrivée du joueur
    private NetworkProgress net;

    public PlayerDataManager(SHProgress plugin) {
        this.plugin = plugin;
        this.dataFolder = new File(plugin.getDataFolder(), "playerdata");
        if (!dataFolder.exists()) {
            dataFolder.mkdirs();
        }
        startAutoSaveTask();
        scheduleVisualFlush();
    }

    // --- LOGIQUE DE CONNEXION / DÉCONNEXION ---

    /** Passe en mode réseau : la progression vient de la base, plus des fichiers. */
    public void enableNetwork(NetworkProgress network) {
        this.net = network;
    }

    /** Connexion d'un joueur : son fichier est lu tout de suite, ou sa progression en base après la barrière de passage. */
    public void onJoin(UUID uuid) {
        if (net == null) {
            loadPlayerData(uuid);
            return;
        }
        Duration wait = Duration.ofSeconds(Math.max(0, plugin.getConfig().getInt("reseau.attente-depart-secondes", 30)));
        net.load(uuid, wait, loaded -> applyLoaded(uuid, loaded));
    }

    /** Progression lue en base (fil principal) : mise en mémoire et poussée vers le client si le joueur est toujours là. */
    private void applyLoaded(UUID uuid, Map<String, Integer> loaded) {
        Player player = plugin.getServer().getPlayer(uuid);
        if (player == null) {
            return; // parti pendant la lecture
        }
        playerProgressCache.put(uuid, new ConcurrentHashMap<>(loaded));
        plugin.getAdvancementManager().syncAwaiting(player);
    }

    public boolean isLoaded(UUID uuid) {
        return playerProgressCache.containsKey(uuid);
    }

    public void loadPlayerData(UUID uuid) {
        playerProgressCache.put(uuid, readCounters(uuid));
    }

    /** Compteurs du fichier du joueur (vide s'il n'en a pas), dans une carte que plusieurs fils peuvent modifier. */
    private Map<String, Integer> readCounters(UUID uuid) {
        Map<String, Integer> progressMap = new ConcurrentHashMap<>();
        File playerFile = new File(dataFolder, uuid.toString() + ".yml");
        if (playerFile.exists()) {
            FileConfiguration config = YamlConfiguration.loadConfiguration(playerFile);
            ConfigurationSection progressSection = config.getConfigurationSection("progress");
            if (progressSection != null) {
                for (String key : progressSection.getKeys(false)) {
                    progressMap.put(key, progressSection.getInt(key));
                }
            }
        }
        return progressMap;
    }

    /**
     * Charge le fichier du joueur s'il n'est pas en mémoire. Avec SHNetwork, la lecture en base se fait à part
     * (jamais de SQL sur le fil principal) : rien n'est chargé ici et la réponse est fausse tant qu'elle n'est pas finie.
     *
     * @return vrai si la progression du joueur est en mémoire
     */
    public boolean loadIfAbsent(UUID uuid) {
        if (playerProgressCache.containsKey(uuid)) {
            return true;
        }
        if (net != null) {
            return false;
        }
        // computeIfAbsent : deux fils qui arrivent ici en même temps gardent la même carte, aucun compteur n'est écrasé
        playerProgressCache.computeIfAbsent(uuid, this::readCounters);
        return true;
    }

    public void savePlayerData(UUID uuid) {
        Map<String, Integer> progressMap = playerProgressCache.get(uuid);
        if (progressMap == null) {
            return; // Pas de données à sauvegarder
        }
        writeFile(uuid, progressMap);
    }

    private void writeFile(UUID uuid, Map<String, Integer> progressMap) {
        synchronized (saveLock) {
            dirty.remove(uuid);

            File playerFile = new File(dataFolder, uuid.toString() + ".yml");
            FileConfiguration config = new YamlConfiguration();
            config.set("progress", new HashMap<>(progressMap));

            // écrit à côté puis déplacé : un arrêt brutal ne laisse jamais un fichier de joueur à moitié écrit
            File temp = new File(dataFolder, uuid + ".yml.tmp");
            try {
                config.save(temp);
                try {
                    Files.move(temp.toPath(), playerFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(temp.toPath(), playerFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException e) {
                plugin.getLogger().severe("Impossible de sauvegarder les données du joueur " + uuid + " : " + e.getMessage());
                temp.delete();
            }
        }
    }

    public void unloadPlayerData(UUID uuid) {
        // Une récompense déjà gagnée se donne avant le départ : le joueur est encore là pour la recevoir
        runDeferred(uuid);
        deferred.remove(uuid);
        // Rien à montrer à un joueur parti : la progression enregistrée est repoussée à sa prochaine connexion
        pendingVisual.remove(uuid);
        plugin.getAdvancementManager().forgetAwaiting(uuid);
        if (net != null) {
            // les gains partent en base ; SHNetwork attend cette écriture avant de laisser le joueur arriver ailleurs
            net.depart(uuid);
            playerProgressCache.remove(uuid);
            return;
        }
        // retiré avant d'être écrit : un compteur qui arrive après n'est plus perdu entre l'écriture et le retrait
        Map<String, Integer> progressMap = playerProgressCache.remove(uuid);
        if (progressMap != null) {
            writeFile(uuid, progressMap);
        }
    }

    public void saveAll() {
        if (net != null) {
            net.flushAll();
            return;
        }
        playerProgressCache.keySet().forEach(this::savePlayerData);
    }

    /**
     * Récompense d'un progrès terminé. Sans SHNetwork elle est donnée tout de suite ; avec lui, le serveur qui
     * réserve la récompense en base la donne, les autres non.
     */
    public void giveReward(Player player, String advancementId, Runnable payout) {
        if (net == null) {
            payout.run();
            return;
        }
        net.claimReward(player.getUniqueId(), advancementId, player.getName(), payout);
    }

    /**
     * Copie les fichiers playerdata/ dans la base du réseau (sans toucher aux progressions déjà présentes).
     *
     * @return faux si le mode réseau n'est pas actif
     */
    public boolean importToNetwork(ImportListener listener) {
        if (net == null) {
            return false;
        }
        net.importFiles(dataFolder, (id, value) -> {
            ConfiguredAdvancement conf = plugin.getAdvancementManager().getConfigured(id);
            return conf != null && value >= conf.getAmount();
        }, listener);
        return true;
    }

    // --- GESTION DE LA PROGRESSION ---

    public int getProgression(UUID uuid, String advancementId) {
        Map<String, Integer> progress = playerProgressCache.get(uuid);
        return progress == null ? 0 : progress.getOrDefault(advancementId, 0);
    }

    /** Vrai en mode réseau (progression en base, plus de fichiers). */
    public boolean isNetwork() {
        return net != null;
    }

    /** Copie des compteurs d'un joueur en mémoire, ou null si ses données ne sont pas encore chargées. */
    public Map<String, Integer> snapshot(UUID uuid) {
        Map<String, Integer> progress = playerProgressCache.get(uuid);
        return progress == null ? null : new java.util.HashMap<>(progress);
    }

    /**
     * Compteurs d'un joueur lus dans son fichier, sans les garder en mémoire ; null s'il n'a pas de fichier.
     * À appeler hors du fil principal.
     */
    public Map<String, Integer> readFile(UUID uuid) {
        File playerFile = new File(dataFolder, uuid.toString() + ".yml");
        if (!playerFile.exists()) {
            return null;
        }
        Map<String, Integer> progressMap = new java.util.HashMap<>();
        ConfigurationSection progressSection = YamlConfiguration.loadConfiguration(playerFile).getConfigurationSection("progress");
        if (progressSection != null) {
            for (String key : progressSection.getKeys(false)) {
                progressMap.put(key, progressSection.getInt(key));
            }
        }
        return progressMap;
    }

    public boolean isCompleted(UUID uuid, ConfiguredAdvancement advConfig) {
        return getProgression(uuid, advConfig.getFullId()) >= advConfig.getAmount();
    }

    /**
     * Ajoute {@code amount} au compteur, sans dépasser {@code max} ni descendre sous 0, en une seule opération : deux
     * fils qui comptent en même temps pour le même joueur n'écrasent jamais l'un l'autre.
     *
     * @return {valeur avant, valeur après}
     */
    static int[] addCapped(Map<String, Integer> progress, String id, int amount, int max) {
        int[] change = new int[2];
        progress.compute(id, (key, value) -> {
            int before = value == null ? 0 : value;
            int after = before >= max ? before : Math.max(0, Math.min((int) Math.min((long) before + amount, Integer.MAX_VALUE), max));
            change[0] = before;
            change[1] = after;
            return value == null && after == 0 ? null : after;
        });
        return change;
    }

    /**
     * Rien ne compte tant que le progrès parent n'est pas terminé. Peut être appelé depuis n'importe quel fil (les
     * événements de jeu arrivent des fils des régions) ; ce qui touche UltimateAdvancementAPI repasse par le fil principal.
     */
    public void incrementProgression(Player player, ConfiguredAdvancement advConfig, int amount) {
        UUID uuid = player.getUniqueId();
        Map<String, Integer> progress = playerProgressCache.get(uuid);
        if (progress == null) {
            // un joueur déjà parti ne recharge pas son fichier en mémoire (rien ne l'en retirerait plus)
            if (!player.isOnline() || !loadIfAbsent(uuid)) {
                return; // ou progression pas encore lue en base : rien ne compte avant son arrivée
            }
            progress = playerProgressCache.get(uuid);
            if (progress == null) {
                return;
            }
        }
        String fullId = advConfig.getFullId();
        int maxProgress = advConfig.getAmount();
        Integer current = progress.get(fullId);
        if (current != null && current >= maxProgress) {
            return; // Déjà complété : le cas courant d'un grand compteur terminé
        }
        String parentId = advConfig.getParentFullId();
        if (parentId != null) {
            ConfiguredAdvancement parent = plugin.getAdvancementManager().getConfigured(parentId);
            if (parent == null || progress.getOrDefault(parentId, 0) < parent.getAmount()) {
                return;
            }
        }

        int[] change = addCapped(progress, fullId, amount, maxProgress);
        if (change[1] == change[0]) {
            return;
        }
        if (net != null) {
            net.recordGain(uuid, fullId, change[1] - change[0], maxProgress);
        } else {
            dirty.add(uuid);
        }
        show(uuid, fullId, change[1], change[1] >= maxProgress);
    }

    // --- AFFICHAGE CHEZ LE CLIENT (UltimateAdvancementAPI) ---

    /**
     * Montre au client une progression déjà comptée : toast et récompenses tout de suite si le progrès est terminé,
     * sinon au prochain passage de l'affichage groupé.
     */
    private void show(UUID uuid, String advancementId, int progress, boolean completed) {
        if (!completed) {
            if (plugin.getAdvancementManager().getAdvancement(advancementId) != null) {
                // compute : la carte retirée par le passage de l'affichage ne reçoit plus rien après coup
                pendingVisual.compute(uuid, (key, pending) -> {
                    Map<String, Integer> map = pending != null ? pending : new HashMap<>();
                    map.put(advancementId, progress);
                    return map;
                });
            }
            return;
        }
        Runnable grant = () -> {
            Player player = plugin.getServer().getPlayer(uuid);
            Advancement advancement = plugin.getAdvancementManager().getAdvancement(advancementId);
            if (player == null || advancement == null) {
                return;
            }
            // celles qui attendaient partent dans la même mise à jour de l'onglet
            Map<String, Integer> pending = pendingVisual.remove(uuid);
            int max = advancement.getMaxProgression();
            // L'API ne donne le toast et la récompense que si la valeur qu'elle a gardée était sous le maximum. Une valeur
            // d'avant le plafond (ou d'une autre quantité) peut déjà y être, et la barre la lit alors comme terminée : elle
            // est ramenée sous le maximum, sans bruit, juste avant la vraie fin.
            if (advancement.getProgression(player) >= max) {
                advancement.setProgression(player, max - 1, false);
            }
            advancement.setProgression(player, max);
            if (pending != null) {
                pending.remove(advancementId);
                showPending(player, pending);
            }
        };
        if (SHProgress.onServerThread()) {
            grant.run();
        } else {
            deferred.computeIfAbsent(uuid, k -> new ConcurrentLinkedQueue<>()).add(grant);
            plugin.runOnServerThread(() -> runDeferred(uuid));
        }
    }

    /**
     * Joue toutes les mises à jour laissées par les fils des régions. À l'arrêt du plugin, c'est à PluginDisableEvent
     * qu'elles passent : UltimateAdvancementAPI retire les onglets du plugin à cet événement (HIGHEST), et dans onDisable
     * le plugin n'est plus actif, le toast ne peut plus être programmé et la récompense ne part pas.
     */
    public void runAllDeferred() {
        deferred.keySet().forEach(this::runDeferred);
    }

    /** Joue sur le fil principal les mises à jour que les fils des régions ont laissées pour ce joueur. */
    public void runDeferred(UUID uuid) {
        Queue<Runnable> queue = deferred.get(uuid);
        if (queue == null) {
            return;
        }
        Runnable task;
        while ((task = queue.poll()) != null) {
            try {
                task.run();
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.WARNING, "Progrès non montré à " + uuid, e);
            }
        }
    }

    private void showPending(Player player, Map<String, Integer> pending) {
        for (Map.Entry<String, Integer> entry : pending.entrySet()) {
            Advancement advancement = plugin.getAdvancementManager().getAdvancement(entry.getKey());
            int bar = plugin.getAdvancementManager().barOf(entry.getKey(), entry.getValue());
            if (advancement == null || bar < 0) {
                continue;
            }
            try {
                // la barre plafonnée n'a pas bougé : le client montre déjà cette valeur, pas de nouvel envoi de l'onglet entier
                if (advancement.getProgression(player) != bar) {
                    advancement.setProgression(player, bar);
                }
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.WARNING, "Progrès " + entry.getKey() + " non montré à " + player.getName(), e);
            }
        }
    }

    /**
     * Passage de l'affichage groupé, sur le fil principal. Le délai suivant est relu à chaque passage : il se règle
     * avec /shprogress reload.
     */
    private void scheduleVisualFlush() {
        long seconds = Math.max(1L, plugin.getConfig().getLong("affichage.rafraichissement-secondes", DEFAULT_REFRESH_SECONDS));
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            try {
                flushVisual();
            } finally {
                scheduleVisualFlush();
            }
        }, seconds * 20L);
    }

    private void flushVisual() {
        for (UUID uuid : pendingVisual.keySet()) {
            Map<String, Integer> pending = pendingVisual.remove(uuid);
            Player player = plugin.getServer().getPlayer(uuid);
            if (pending == null || player == null) {
                continue;
            }
            showPending(player, pending);
        }
    }

    // --- TÂCHE DE SAUVEGARDE AUTOMATIQUE ---

    private void startAutoSaveTask() {
        new BukkitRunnable() {
            @Override
            public void run() {
                for (UUID uuid : dirty) {
                    savePlayerData(uuid);
                }
            }
        }.runTaskTimerAsynchronously(plugin, 20 * 60 * 5, 20 * 60 * 5); // Toutes les 5 minutes
    }
}
