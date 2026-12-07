package org.Cry_Legende.sHProgress;

import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import org.Cry_Legende.sHProgress.command.ShProgressCommand;
import org.Cry_Legende.sHProgress.data.LegacyImport;
import org.Cry_Legende.sHProgress.data.ProgressService;
import org.Cry_Legende.sHProgress.data.ProgressStore;
import org.Cry_Legende.sHProgress.listeners.BlockBreakListener;
import org.Cry_Legende.sHProgress.listeners.BlockPlaceListener;
import org.Cry_Legende.sHProgress.listeners.CraftItemListener;
import org.Cry_Legende.sHProgress.listeners.EntityKillListener;
import org.Cry_Legende.sHProgress.listeners.PlayerConnectionListener;
import org.Cry_Legende.sHProgress.listeners.PlayerConsumeListener;
import org.Cry_Legende.sHProgress.network.LocalBus;
import org.Cry_Legende.sHProgress.network.NetBus;
import org.Cry_Legende.sHProgress.network.ShNetworkBus;
import org.Cry_Legende.sHProgress.tab.Viewers;
import org.Cry_Legende.sHProgress.tree.ServerIcons;
import org.Cry_Legende.sHProgress.tree.Trees;
import org.Cry_Legende.sHProgress.tree.TreeManager;
import org.bukkit.Bukkit;
import org.bukkit.advancement.Advancement;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.permissions.Permission;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

public final class SHProgress extends JavaPlugin {

    /**
     * Fil principal du serveur, relevé à l'activation. Avec les ticks de mondes et de régions en parallèle (DivineMC),
     * les fils des régions sont aussi des fils de tick : Bukkit.isPrimaryThread() y répond vrai, il ne sert donc pas
     * à les distinguer.
     */
    private static volatile Thread serverThread;
    private static SHProgress instance;
    private TreeManager trees;
    private Viewers viewers;
    private ProgressService progress;
    private ProgressStore store;
    private Messages messages;
    // config.yml lu par ConfigFiles (options nouvelles du jar ajoutées au fichier du serveur)
    private volatile FileConfiguration config;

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
        // Un chargement à chaud n'enregistre pas les permissions du plugin : on déclare celles qui manquent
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
        setupDefaultConfig();

        this.trees = new TreeManager(this, new ServerIcons());
        Trees loaded = trees.load();

        openStore();
        if (!importLegacyFiles()) {
            return;
        }

        NetBus bus = openBus();
        this.viewers = new Viewers(this, trees);
        this.progress = new ProgressService(this, trees, store, bus, viewers);
        viewers.bind(progress);

        ShProgressCommand command = new ShProgressCommand(this);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS,
            event -> event.registrar().register("shprogress", "Arbres de progrès", List.of("shp"), command));
        registerListeners();

        long flushTicks = Math.max(1, getConfig().getInt("base-de-donnees.sauvegarde-secondes", 60)) * 20L;
        progress.start(flushTicks);
        viewers.start();
        // joueurs déjà connectés (chargement à chaud) : ils ne déclenchent pas PlayerJoinEvent
        for (Player player : Bukkit.getOnlinePlayers()) {
            progress.join(player);
        }
        warnVisibleGameAdvancements();
        getLogger().info(loaded.nodes().size() + " progrès dans " + loaded.tabs().size() + " arbres, progression des joueurs en base.");
    }

    @Override
    public void onDisable() {
        if (viewers != null) {
            // récompenses des progrès terminés au dernier tick, puis onglets retirés chez les joueurs connectés
            viewers.drainRewards();
            viewers.removeAll();
        }
        if (progress != null) {
            getLogger().info("Écriture finale de la progression des joueurs...");
            progress.flushAll();
        }
        if (store != null) {
            store.close();
        }
    }

    /** Ouvre la base. Sans elle le plugin démarre quand même, sauf s'il doit reprendre des fichiers de joueurs. */
    private void openStore() {
        store = new ProgressStore(
            getConfig().getString("base-de-donnees.url"),
            getConfig().getString("base-de-donnees.utilisateur"),
            getConfig().getString("base-de-donnees.mot-de-passe"),
            Math.max(250, getConfig().getInt("base-de-donnees.delai-ms", 3000)));
        try {
            store.createTables();
        } catch (SQLException e) {
            getLogger().warning("Tables de la progression non vérifiées (base injoignable ou droits manquants) : " + e.getMessage());
        }
    }

    /** Reprend les fichiers playerdata/ dans la base. Faux, plugin désactivé, si la reprise échoue : les fichiers restent. */
    private boolean importLegacyFiles() {
        try {
            LegacyImport.Result result = LegacyImport.run(getDataFolder().toPath(), store,
                (id, value) -> {
                    var conf = trees.getConfigured(id);
                    return conf != null && value >= conf.getAmount();
                }, System.currentTimeMillis());
            if (result != null) {
                getLogger().info("Reprise des fichiers de joueurs : " + result.players() + " joueurs, " + result.rows()
                    + " lignes de progression, " + result.rewards() + " récompenses marquées comme données, "
                    + result.files() + " fichiers supprimés.");
            }
            return true;
        } catch (LegacyImport.Failure e) {
            getLogger().severe("Reprise des fichiers de joueurs impossible, plugin désactivé, fichiers intacts : " + e.getMessage());
            store.close();
            store = null;
            getServer().getPluginManager().disablePlugin(this);
            return false;
        }
    }

    /** SHNetwork, quand il est là et que reseau.actif est vrai : attend l'écriture du serveur que le joueur quitte. */
    private NetBus openBus() {
        if (getConfig().getBoolean("reseau.actif", true) && Bukkit.getPluginManager().isPluginEnabled("SHNetwork")) {
            try {
                NetBus bus = ShNetworkBus.open();
                getLogger().info("SHNetwork détecté : un joueur attend l'écriture du serveur qu'il quitte.");
                return bus;
            } catch (RuntimeException | LinkageError e) {
                getLogger().severe("SHNetwork présent mais inutilisable, aucune attente au départ des joueurs : " + e);
            }
        }
        return new LocalBus(this);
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
        pm.registerEvents(new PlayerConnectionListener(progress, viewers), this);
        pm.registerEvents(new BlockBreakListener(this), this);
        pm.registerEvents(new BlockPlaceListener(this), this);
        pm.registerEvents(new CraftItemListener(this), this);
        pm.registerEvents(new EntityKillListener(this), this);
        pm.registerEvents(new PlayerConsumeListener(this), this);
    }

    /** Un progrès du jeu encore affiché : le datapack qui les cache n'est pas chargé. */
    private void warnVisibleGameAdvancements() {
        if (!getConfig().getBoolean("cacher-progres-vanilla", true)) {
            return;
        }
        List<String> visible = new ArrayList<>();
        for (Iterator<Advancement> it = Bukkit.advancementIterator(); it.hasNext(); ) {
            Advancement advancement = it.next();
            if (advancement.getKey().getNamespace().equals("minecraft") && advancement.getDisplay() != null) {
                visible.add(advancement.getKey().toString());
            }
        }
        if (!visible.isEmpty()) {
            getLogger().warning(visible.size() + " progrès du jeu restent visibles alors que cacher-progres-vanilla est vrai (datapack "
                + VanillaPack.NAME + " non chargé ?). Les 5 premiers : " + String.join(", ", visible.subList(0, Math.min(5, visible.size()))));
        }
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

    public TreeManager trees() {
        return trees;
    }

    public ProgressService progress() {
        return progress;
    }

    public Viewers viewers() {
        return viewers;
    }

    public Messages getMessages() {
        return messages;
    }
}
