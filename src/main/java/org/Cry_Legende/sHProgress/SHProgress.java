package org.Cry_Legende.sHProgress;

import com.fren_gor.ultimateAdvancementAPI.AdvancementMain;
import com.fren_gor.ultimateAdvancementAPI.UltimateAdvancementAPI;
import org.Cry_Legende.sHProgress.advancement.AdvancementManager;
import org.Cry_Legende.sHProgress.command.CommandManager;
import org.Cry_Legende.sHProgress.data.PlayerDataManager;
import org.Cry_Legende.sHProgress.listeners.*;
import org.Cry_Legende.sHProgress.network.NetBus;
import org.Cry_Legende.sHProgress.network.NetworkProgress;
import org.Cry_Legende.sHProgress.network.ProgressDatabase;
import org.Cry_Legende.sHProgress.network.ShNetworkBus;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.permissions.Permission;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.sql.SQLException;
import java.util.logging.Level;

public final class SHProgress extends JavaPlugin {

    /**
     * Fil principal du serveur, relevé à l'activation. Avec les ticks de mondes et de régions en parallèle (DivineMC),
     * les fils des régions sont aussi des fils de tick : Bukkit.isPrimaryThread() y répond vrai, il ne sert donc pas
     * à les distinguer. UltimateAdvancementAPI n'est sûre que sur le fil principal.
     */
    private static volatile Thread serverThread;
    private static SHProgress instance;
    private AdvancementMain advancementMain;
    private UltimateAdvancementAPI api;
    private AdvancementManager advancementManager;
    private PlayerDataManager playerDataManager;
    private Messages messages;
    // config.yml lu par ConfigFiles (options nouvelles du jar ajoutées au fichier du serveur)
    private volatile FileConfiguration config;
    // Non nul seulement avec SHNetwork : progression en base partagée entre les serveurs
    private NetworkProgress network;

    /** Vrai uniquement sur le fil principal du serveur (jamais sur le fil d'un monde ou d'une région). */
    public static boolean onServerThread() {
        return Thread.currentThread() == serverThread;
    }

    /** Exécute la tâche sur le fil principal : tout de suite si on y est, sinon au prochain tick. */
    public void runOnServerThread(Runnable task) {
        if (onServerThread()) {
            task.run();
            return;
        }
        try {
            getServer().getScheduler().runTask(this, task);
        } catch (IllegalPluginAccessException stopping) {
            // plugin en cours d'arrêt : plus rien à montrer
        }
    }

    @Override
    public void onEnable() {
        instance = this;
        serverThread = Thread.currentThread();
        // Un chargement à chaud n'enregistre pas les permissions de plugin.yml : on déclare celles qui manquent
        PluginManager pluginManager = getServer().getPluginManager();
        for (Permission permission : getPluginMeta().getPermissions()) {
            if (pluginManager.getPermission(permission.getName()) == null) {
                pluginManager.addPermission(permission);
            }
        }
        // Un fichier illisible n'empêche pas le démarrage : les valeurs du jar servent jusqu'au prochain reload
        try {
            config = ConfigFiles.read(this, "config.yml");
        } catch (ConfigFiles.ReadError e) {
            getLogger().severe(e.file() + " illisible, valeurs du jar utilisées : " + e.detail());
            config = ConfigFiles.bundled(this, "config.yml");
        }
        this.messages = new Messages(this);

        // Étape 1 : Vérifier la présence de l'API
        if (getServer().getPluginManager().getPlugin("UltimateAdvancementAPI") == null) {
            getLogger().severe("UltimateAdvancementAPI non trouvé ! Le plugin va se désactiver.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        // Étape 2 : Charger l'API de manière sécurisée
        if (!AdvancementMain.isEnabled()) {
            this.advancementMain = new AdvancementMain(this);
            advancementMain.load();
            advancementMain.enableInMemory();
        }

        this.api = UltimateAdvancementAPI.getInstance(this);


        // Étape 3 : Initialiser le gestionnaire de données de sauvegarde
        this.playerDataManager = new PlayerDataManager(this);

        // Étape 4 : Créer la configuration par défaut
        setupDefaultConfig();

        // Étape 5 : Initialiser le gestionnaire de progrès qui lit les fichiers de config
        this.advancementManager = new AdvancementManager(this, api);
        this.advancementManager.loadAdvancementTrees();

        // Étape 5 bis : Passer en mode réseau si SHNetwork est là
        enableNetwork();

        // Étape 6 : Enregistrer les commandes
        CommandManager commandManager = new CommandManager(this);
        getCommand("shprogress").setExecutor(commandManager);
        getCommand("shprogress").setTabCompleter(commandManager);

        // Étape 7 : Enregistrer tous les listeners
        registerListeners();

        // Étape 8 : Cacher les progrès vanilla
        try {
            api.disableVanillaAdvancements();
        } catch (Exception e) {
            getLogger().warning("Impossible de cacher les progrès vanilla : " + e.getMessage());
        }

        // Rechargement du plugin avec des joueurs connectés : ils ne déclenchent plus PlayerLoadingCompletedEvent, leurs onglets
        // repartent d'ici
        if (!getServer().getOnlinePlayers().isEmpty()) {
            advancementManager.syncOnlinePlayers();
        }
    }

    @Override
    public void onDisable() {
        // Sauvegarde de tous les joueurs en ligne avant l'arrêt
        if (playerDataManager != null) {
            getLogger().info("Sauvegarde finale des données de progression...");
            playerDataManager.saveAll();
        }
        if (network != null) {
            network.close();
        }

        if (this.advancementMain != null) {
            this.advancementMain.disable();
        }
    }

    /**
     * Passe en mode réseau si SHNetwork est installé et 'reseau.actif' est vrai. Les classes qui touchent à SHNetwork
     * ne sont résolues qu'ici : sans lui, rien n'est chargé et le plugin garde son fonctionnement d'origine.
     */
    private void enableNetwork() {
        if (!getConfig().getBoolean("reseau.actif", true)) {
            return;
        }
        if (!Bukkit.getPluginManager().isPluginEnabled("SHNetwork")) {
            return;
        }
        ProgressDatabase db = null;
        try {
            NetBus bus = ShNetworkBus.open();
            db = new ProgressDatabase(
                getConfig().getString("reseau.base-de-donnees.url"),
                getConfig().getString("reseau.base-de-donnees.utilisateur"),
                getConfig().getString("reseau.base-de-donnees.mot-de-passe"),
                Math.max(250, getConfig().getInt("reseau.base-de-donnees.delai-ms", 3000)));
            try {
                db.createTables();
            } catch (SQLException e) {
                getLogger().log(Level.WARNING, "Tables de la progression non vérifiées (base injoignable ou droits manquants) : " + e.getMessage());
            }
            NetworkProgress progress = new NetworkProgress(this, bus, db);
            network = progress;
            playerDataManager.enableNetwork(progress);
            long flushTicks = Math.max(1, getConfig().getInt("reseau.sauvegarde-secondes", 60)) * 20L;
            progress.start(flushTicks);
            // joueurs déjà connectés (rechargement du plugin) : leur progression est lue en base
            for (Player player : Bukkit.getOnlinePlayers()) {
                playerDataManager.onJoin(player.getUniqueId());
            }
            getLogger().info("SHNetwork détecté : progression des joueurs en base, partagée entre les serveurs.");
        } catch (RuntimeException | LinkageError e) {
            network = null;
            playerDataManager.enableNetwork(null);
            if (db != null) {
                db.close();
            }
            getLogger().log(Level.SEVERE, "SHNetwork présent mais inutilisable, progression dans les fichiers de ce serveur : " + e);
        }
    }

    /** Premier démarrage : installe l'arbre par défaut (identifiants "tree/...", utilisés par SHCrates). */
    private void setupDefaultConfig() {
        File treesFolder = new File(getDataFolder(), "trees");
        if (treesFolder.exists()) {
            return;
        }
        treesFolder.mkdirs();
        saveResource("default_tree.yml", false);
        File exampleFile = new File(getDataFolder(), "default_tree.yml");
        exampleFile.renameTo(new File(treesFolder, "tree.yml"));
    }

    private void registerListeners() {
        PluginManager pm = getServer().getPluginManager();
        pm.registerEvents(new PlayerConnectionListener(this, playerDataManager), this);
        pm.registerEvents(new BlockBreakListener(this), this);
        pm.registerEvents(new BlockPlaceListener(this), this);
        pm.registerEvents(new CraftItemListener(this), this);
        pm.registerEvents(new EntityKillListener(this), this);
        pm.registerEvents(new PlayerConsumeListener(this), this);
    }

    /** config.yml tel que lu au démarrage ou au dernier /shprogress reload réussi. */
    @Override
    public FileConfiguration getConfig() {
        FileConfiguration loaded = config;
        return loaded != null ? loaded : super.getConfig();
    }

    /** Remplace la configuration par un config.yml déjà lu sans erreur. */
    public void applyConfig(FileConfiguration loaded) {
        config = loaded;
    }

    public static SHProgress getInstance() {
        return instance;
    }

    public AdvancementManager getAdvancementManager() {
        return advancementManager;
    }

    public PlayerDataManager getPlayerDataManager() {
        return playerDataManager;
    }

    public Messages getMessages() {
        return messages;
    }
}
