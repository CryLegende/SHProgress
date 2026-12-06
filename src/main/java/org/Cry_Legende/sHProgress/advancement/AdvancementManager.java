package org.Cry_Legende.sHProgress.advancement;

import com.fren_gor.ultimateAdvancementAPI.AdvancementTab;
import com.fren_gor.ultimateAdvancementAPI.UltimateAdvancementAPI;
import com.fren_gor.ultimateAdvancementAPI.advancement.Advancement;
import com.fren_gor.ultimateAdvancementAPI.advancement.BaseAdvancement;
import com.fren_gor.ultimateAdvancementAPI.advancement.RootAdvancement;
import com.fren_gor.ultimateAdvancementAPI.advancement.display.AdvancementDisplay;
import com.fren_gor.ultimateAdvancementAPI.advancement.display.AdvancementFrameType;
import com.fren_gor.ultimateAdvancementAPI.events.PlayerLoadingCompletedEvent;
import org.Cry_Legende.sHProgress.NomsJeu;
import org.Cry_Legende.sHProgress.SHProgress;
import org.Cry_Legende.sHProgress.data.PlayerDataManager;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

public class AdvancementManager {

    /** Types d'objectif dont le mot-clé « any » compte pour tout nom de bloc, d'objet ou de créature. */
    private static final Set<String> TYPES_WITH_ANY = Set.of("blockbreak", "craftitem", "killentity");

    /**
     * Tout ce que les arbres chargés ont produit. Un rechargement construit un nouvel exemplaire à côté puis le
     * publie d'un coup : les événements lus depuis plusieurs fils ne voient jamais des tables à moitié remplies.
     */
    private static final class Trees {
        static final Trees EMPTY = new Trees();

        final Map<String, ConfiguredAdvancement> configured = new LinkedHashMap<>();
        // identifiant en minuscules -> progrès, pour /shprogress progress qui ignore la casse
        final Map<String, ConfiguredAdvancement> configuredLower = new HashMap<>();
        final Map<String, Advancement> registered = new HashMap<>();
        // progrès chargés de chaque arbre, dans l'ordre des fichiers
        final Map<String, List<ConfiguredAdvancement>> byTab = new HashMap<>();
        // un index par type d'objectif (blockbreak, killentity...) pour ne pas tout parcourir à chaque événement
        final Map<String, ObjectiveIndex> index = new HashMap<>();
        final Map<String, RootAdvancement> roots = new HashMap<>();
        final Map<String, AdvancementTab> tabs = new HashMap<>();
        /** Condition « A == B » ou « A != B » (placeholders du joueur) pour montrer un onglet ; absente = toujours. */
        final Map<String, String> showIf = new HashMap<>();
        /** Plafond de critères par progrès chez le client, tel que lu au chargement : les progrès enregistrés l'ont déjà appliqué. */
        int cap = Integer.MAX_VALUE;

        /** Dernière étape du chargement : classe les progrès enregistrés par arbre et par type d'objectif. */
        void finish() {
            Map<String, List<ConfiguredAdvancement>> byType = new HashMap<>();
            for (ConfiguredAdvancement adv : configured.values()) {
                // putIfAbsent : à casse près, le premier progrès chargé l'emporte, comme la recherche linéaire d'avant
                configuredLower.putIfAbsent(adv.getFullId().toLowerCase(Locale.ROOT), adv);
                if (registered.containsKey(adv.getFullId())) {
                    byTab.computeIfAbsent(adv.getTabId(), k -> new ArrayList<>()).add(adv);
                    byType.computeIfAbsent(adv.getType(), k -> new ArrayList<>()).add(adv);
                }
            }
            byType.forEach((type, list) -> index.put(type, ObjectiveIndex.build(list, TYPES_WITH_ANY.contains(type))));
        }
    }

    private static final ConfiguredAdvancement[] NO_ADVANCEMENTS = new ConfiguredAdvancement[0];

    private final SHProgress plugin;
    private final UltimateAdvancementAPI api;
    private volatile Trees trees = Trees.EMPTY;
    // Avec SHNetwork : onglets que le client a fini de charger avant que la progression soit lue en base
    private final Map<UUID, Set<String>> awaitingData = new ConcurrentHashMap<>();

    public AdvancementManager(SHProgress plugin, UltimateAdvancementAPI api) {
        this.plugin = plugin;
        this.api = api;
    }

    public void loadAdvancementTrees() {
        if (!trees.registered.isEmpty()) {
            api.unregisterPluginAdvancementTabs();
        }
        // construit à part, publié d'un coup : un événement lu pendant le rechargement voit l'ancien état ou le nouveau
        Trees next = new Trees();
        next.cap = CriteriaCap.fromConfig(plugin.getConfig().getInt("affichage.plafond-criteres", CriteriaCap.DEFAULT));

        File treesFolder = new File(plugin.getDataFolder(), "trees");
        if (!treesFolder.exists() || !treesFolder.isDirectory()) {
            plugin.getLogger().severe("Le dossier 'trees' est introuvable. Impossible de charger les progrès.");
            trees = next;
            return;
        }

        File[] treeFiles = treesFolder.listFiles((dir, name) -> name.toLowerCase(Locale.ROOT).endsWith(".yml"));
        if (treeFiles == null || treeFiles.length == 0) {
            plugin.getLogger().info("Aucun fichier d'arbre (.yml) trouvé dans le dossier /trees/. Aucun progrès ne sera chargé.");
            trees = next;
            return;
        }

        for (File treeFile : treeFiles) {
            loadSingleTree(treeFile, next);
        }
        next.finish();
        trees = next;

        plugin.getLogger().info("Chargement de " + (next.registered.size() - next.roots.size()) + " progrès terminé pour " + next.roots.size() + " arbres.");
    }

    private void loadSingleTree(File treeFile, Trees next) {
        String tabId = treeFile.getName().replace(".yml", "");
        FileConfiguration config = YamlConfiguration.loadConfiguration(treeFile);


        ConfigurationSection options = config.getConfigurationSection("options");
        if (options == null) {
            plugin.getLogger().warning("Le fichier '" + treeFile.getName() + "' n'a pas de section 'options'. L'onglet sera ignoré.");
            return;
        }

        List<ConfiguredAdvancement> advancementsToProcess = new ArrayList<>();
        ConfigurationSection advancementsSection = config.getConfigurationSection("advancements");
        if (advancementsSection != null) {
            for (String key : advancementsSection.getKeys(false)) {
                ConfigurationSection advSection = advancementsSection.getConfigurationSection(key);
                if (advSection == null) {
                    plugin.getLogger().warning("Progrès '" + key + "' de l'arbre '" + tabId + "' ignoré : bloc invalide.");
                    continue;
                }
                ConfiguredAdvancement configuredAdv = new ConfiguredAdvancement(tabId, key, advSection);
                checkNames(treeFile.getName(), key, configuredAdv);
                advancementsToProcess.add(configuredAdv);
                next.configured.put(configuredAdv.getFullId(), configuredAdv);
            }
        }
        Map<String, float[]> positions = layout(advancementsToProcess);

        next.showIf.put(tabId, options.getString("afficher-si", ""));
        AdvancementTab tab = api.createAdvancementTab(tabId);
        float[] rootPos = positions.getOrDefault("root", new float[]{0, 0});
        AdvancementDisplay rootDisplay = new AdvancementDisplay.Builder(material(options.getString("item", "OAK_SAPLING")), color(options.getString("display_name", "Arbre de Progrès")))
            .description(lines(options.getString("description", "")))
            .frame(AdvancementFrameType.GOAL)
            .coords(rootPos[0], rootPos[1])
            .build();

        RootAdvancement root = new RootAdvancement(tab, "root", rootDisplay, options.getString("minecraft-gui-background", "textures/block/stone.png"));
        next.registered.put(tabId + "/root", root);
        next.roots.put(tabId, root);

        Set<BaseAdvancement> childAdvancements = new HashSet<>();
        int lastSize;
        do {
            lastSize = advancementsToProcess.size();
            Iterator<ConfiguredAdvancement> iterator = advancementsToProcess.iterator();
            while (iterator.hasNext()) {
                ConfiguredAdvancement confAdv = iterator.next();
                Advancement parent = next.registered.get(tabId + "/" + confAdv.getParentId());
                if (parent == null) {
                    continue;
                }
                float[] pos = positions.getOrDefault(confAdv.getId(), new float[]{1, 0});
                AdvancementDisplay display = new AdvancementDisplay.Builder(material(confAdv.getDisplayItem()), color(confAdv.getDisplayName()))
                    .description(lines(confAdv.getDescription()))
                    .frame(frame(confAdv.getFrameType()))
                    .showToast(confAdv.isToast())
                    .announceChat(confAdv.isAnnounceToChat())
                    .coords(pos[0], pos[1])
                    .build();

                // la quantité réelle reste celle du progrès ; le client ne reçoit que la barre plafonnée
                BaseAdvancement advancement = new BaseAdvancement(confAdv.getId(), display, parent, CriteriaCap.max(confAdv.getAmount(), next.cap)) {
                    @Override
                    public void onGrant(Player player, boolean giveRewards) {
                        // Synchronisation silencieuse (connexion) : ni toast, ni annonce, ni récompense
                        if (giveRewards) {
                            super.onGrant(player, true);
                        }
                    }

                    @Override
                    public void giveReward(Player player) {
                        // Avec SHNetwork, la récompense n'est donnée que si ce serveur la réserve en base
                        plugin.getPlayerDataManager().giveReward(player, confAdv.getFullId(), () -> pay(player, confAdv));
                    }
                };
                childAdvancements.add(advancement);
                next.registered.put(confAdv.getFullId(), advancement);
                iterator.remove();
            }
        } while (lastSize > advancementsToProcess.size() && !advancementsToProcess.isEmpty());

        if (!advancementsToProcess.isEmpty()) {
            plugin.getLogger().severe("Impossible de charger les progrès suivants pour l'arbre '" + tabId + "' (dépendances manquantes ou circulaires):");
            advancementsToProcess.forEach(adv -> plugin.getLogger().severe("- " + adv.getId()));
        }

        tab.registerAdvancements(root, childAdvancements);
        next.tabs.put(tabId, tab);
        // L'onglet part chez le client après le terrain : un onglet pèse jusqu'à ~450 Kio et partait juste avant le
        // premier chunk. UltimateAdvancementAPI renvoie l'onglet entier à chaque changement de progression, même pas
        // encore affiché : la synchronisation attend donc aussi, puis le client reçoit l'état final en une fois.
        tab.registerEvent(PlayerLoadingCompletedEvent.class, e -> {
            Player player = e.getPlayer();
            long delay = Math.max(0, plugin.getConfig().getLong("affichage.delai-onglets-ticks", 100));
            Runnable sync = () -> {
                if (!player.isOnline() || !tab.isActive()) {
                    return;
                }
                syncPlayer(player, tabId);
                show(trees, player, tabId, tab);
            };
            if (delay == 0) {
                sync.run();
            } else {
                Bukkit.getScheduler().runTaskLater(plugin, sync, delay);
            }
        });
    }

    /**
     * Récompense d'un progrès terminé, sur le fil principal. Une commande qui échoue ou vide n'empêche pas les
     * suivantes ni les messages.
     */
    private void pay(Player player, ConfiguredAdvancement conf) {
        String name = player.getName();
        for (String cmd : conf.getRewardCommands()) {
            if (cmd == null || cmd.isBlank()) {
                continue;
            }
            try {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd.replace("%player%", name));
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.WARNING, "Commande de récompense « " + cmd + " » de " + conf.getFullId() + " en échec pour " + name, e);
            }
        }
        for (String msg : conf.getRewardMessages()) {
            if (msg != null && !msg.isEmpty()) {
                player.sendMessage(color(msg.replace("%player%", name)));
            }
        }
    }

    /** Montre les onglets dont la condition est devenue vraie (après une progression donnée par commande). */
    public void refreshVisibility(Player player) {
        Trees current = trees;
        for (Map.Entry<String, AdvancementTab> en : current.tabs.entrySet()) {
            if (!current.showIf.getOrDefault(en.getKey(), "").isEmpty()) {
                show(current, player, en.getKey(), en.getValue());
            }
        }
    }

    static boolean visible(Player player, String condition) {
        if (condition == null || condition.isBlank()) {
            return true;
        }
        boolean equals = condition.contains(" == ");
        String op = equals ? " == " : " != ";
        int at = condition.indexOf(op);
        if (at < 0) {
            return true;
        }
        String left = condition.substring(0, at);
        String right = condition.substring(at + op.length());
        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            left = me.clip.placeholderapi.PlaceholderAPI.setPlaceholders(player, left);
            right = me.clip.placeholderapi.PlaceholderAPI.setPlaceholders(player, right);
        }
        return left.trim().equalsIgnoreCase(right.trim()) == equals;
    }

    private void show(Trees current, Player player, String tabId, AdvancementTab tab) {
        if (!player.isOnline() || !tab.isActive()) {
            return;
        }
        try {
            // un onglet déjà montré le reste : sa condition (placeholders) n'est évaluée que tant qu'il est caché
            if (!tab.isShownTo(player) && visible(player, current.showIf.get(tabId))) {
                tab.showTab(player);
            }
        } catch (RuntimeException e) {
            plugin.getLogger().warning("Onglet impossible à afficher pour " + player.getName() + " : " + e.getMessage());
        }
    }

    /**
     * Placement automatique : x = profondeur dans l'arbre, y = une ligne par feuille,
     * chaque parent centré sur ses enfants. Les coordonnées écrites dans le YML restent prioritaires.
     */
    private Map<String, float[]> layout(List<ConfiguredAdvancement> advancements) {
        Map<String, List<ConfiguredAdvancement>> children = new LinkedHashMap<>();
        for (ConfiguredAdvancement adv : advancements) {
            children.computeIfAbsent(adv.getParentId(), k -> new ArrayList<>()).add(adv);
        }
        Map<String, float[]> positions = new HashMap<>();
        place("root", 0, children, positions, new float[]{0});
        for (ConfiguredAdvancement adv : advancements) {
            if (adv.getX() != null) {
                positions.put(adv.getId(), new float[]{adv.getX(), adv.getY()});
            }
        }
        return positions;
    }

    private float place(String id, int depth, Map<String, List<ConfiguredAdvancement>> children, Map<String, float[]> positions, float[] nextRow) {
        if (positions.containsKey(id)) {
            return positions.get(id)[1];
        }
        positions.put(id, new float[]{depth, 0}); // protège contre les boucles
        List<ConfiguredAdvancement> kids = children.getOrDefault(id, List.of());
        float y;
        if (kids.isEmpty()) {
            y = nextRow[0]++;
        } else {
            float first = place(kids.get(0).getId(), depth + 1, children, positions, nextRow);
            float last = first;
            for (int i = 1; i < kids.size(); i++) {
                last = place(kids.get(i).getId(), depth + 1, children, positions, nextRow);
            }
            y = (first + last) / 2f;
        }
        positions.put(id, new float[]{depth, y});
        return y;
    }

    /**
     * Pousse la progression enregistrée par SHProgress vers UltimateAdvancementAPI, sans toast ni récompense.
     */
    private void syncPlayer(Player player, String tabId) {
        Trees current = trees;
        RootAdvancement root = current.roots.get(tabId);
        if (root == null) {
            return;
        }
        PlayerDataManager data = plugin.getPlayerDataManager();
        UUID uuid = player.getUniqueId();
        // Un progrès terminé au tick précédent passe d'abord, avec son toast et sa récompense : la synchronisation
        // silencieuse poserait sinon la valeur finale, et la mise à jour en attente ne changerait plus rien
        data.runDeferred(uuid);
        root.grant(player, false);
        if (!data.loadIfAbsent(uuid)) {
            // Progression pas encore lue en base : elle est poussée à son arrivée (syncAwaiting)
            awaitingData.computeIfAbsent(uuid, k -> ConcurrentHashMap.newKeySet()).add(tabId);
            if (!data.isLoaded(uuid)) {
                return;
            }
            awaitingData.computeIfPresent(uuid, (id, tabs) -> {
                tabs.remove(tabId);
                return tabs.isEmpty() ? null : tabs;
            });
        }
        for (ConfiguredAdvancement conf : current.byTab.getOrDefault(tabId, List.of())) {
            Advancement adv = current.registered.get(conf.getFullId());
            if (adv == null) {
                continue;
            }
            // la barre de l'API reprend toujours le compteur réel : une valeur d'une autre échelle (plafond ou quantité
            // changés, progression d'avant le plafond) est réécrite ici, sans toast ni récompense
            int target = CriteriaCap.bar(data.getProgression(uuid, conf.getFullId()), conf.getAmount(), current.cap);
            if (adv.getProgression(player) != target) {
                adv.setProgression(player, target, false);
            }
        }
    }

    /** La progression du joueur vient d'être lue en base : les onglets déjà chargés par son client se synchronisent. */
    public void syncAwaiting(Player player) {
        Set<String> tabs = awaitingData.remove(player.getUniqueId());
        if (tabs == null) {
            return;
        }
        for (String tabId : tabs) {
            try {
                syncPlayer(player, tabId);
            } catch (RuntimeException e) {
                plugin.getLogger().warning("Synchronisation impossible pour " + player.getName() + " : " + e.getMessage());
            }
        }
    }

    public void forgetAwaiting(UUID uuid) {
        awaitingData.remove(uuid);
    }

    /**
     * Après un rechargement : les joueurs déjà connectés ne déclenchent pas PlayerLoadingCompletedEvent. Un joueur
     * par tick : l'onglet entier repart chez chacun, à 200 joueurs tout d'un coup ce serait un tick de plusieurs
     * dizaines de millisecondes.
     */
    public void syncOnlinePlayers() {
        long delay = 1L;
        for (Player player : Bukkit.getOnlinePlayers()) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> syncAllTabs(player), delay++);
        }
    }

    private void syncAllTabs(Player player) {
        if (!player.isOnline()) {
            return;
        }
        Trees current = trees;
        for (String tabId : current.roots.keySet()) {
            try {
                syncPlayer(player, tabId);
            } catch (RuntimeException e) {
                plugin.getLogger().warning("Synchronisation impossible pour " + player.getName() + " : " + e.getMessage());
            }
            AdvancementTab tab = current.tabs.get(tabId);
            if (tab != null) {
                show(current, player, tabId, tab);
            }
        }
    }

    /**
     * Signale dans la console un bloc, un objet ou une créature inconnus dans « value » (faute de frappe, nom changé
     * par une mise à jour de Minecraft) : le progrès se charge quand même, cette valeur ne compte simplement jamais.
     */
    private void checkNames(String file, String key, ConfiguredAdvancement adv) {
        boolean entity = adv.getType().equals("killentity");
        if (!entity && !List.of("blockbreak", "blockplace", "craftitem", "consume").contains(adv.getType())) {
            return;
        }
        String where = "trees/" + file + " (advancements." + key + ".value)";
        for (String raw : adv.getValue().split(",")) {
            String name = raw.trim();
            if (name.isEmpty() || name.equalsIgnoreCase("any")) {
                continue;
            }
            if (entity) {
                NomsJeu.entite(name, plugin.getLogger(), where);
            } else {
                NomsJeu.materiau(name, plugin.getLogger(), where);
            }
        }
    }

    private Material material(String name) {
        Material material = Material.matchMaterial(name);
        if (material == null || !material.isItem()) {
            plugin.getLogger().warning("Objet inconnu '" + name + "', STONE utilisé à la place.");
            return Material.STONE;
        }
        return material;
    }

    private static AdvancementFrameType frame(String name) {
        try {
            return AdvancementFrameType.valueOf(name);
        } catch (IllegalArgumentException e) {
            return AdvancementFrameType.TASK;
        }
    }

    private static String color(String text) {
        return ChatColor.translateAlternateColorCodes('&', text);
    }

    private static List<String> lines(String text) {
        return Arrays.asList(color(text).split("\n"));
    }

    public Advancement getAdvancement(String fullId) {
        return trees.registered.get(fullId);
    }

    public ConfiguredAdvancement getConfigured(String fullId) {
        return trees.configured.get(fullId);
    }

    /**
     * Valeur de la barre (nombre de critères faits chez le client) pour un compteur réel de ce progrès, ou -1 si le
     * progrès n'est plus dans les arbres chargés.
     */
    public int barOf(String fullId, int real) {
        Trees current = trees;
        ConfiguredAdvancement conf = current.configured.get(fullId);
        return conf == null ? -1 : CriteriaCap.bar(real, conf.getAmount(), current.cap);
    }

    /** Le progrès d'identifiant « arbre/progrès », sans tenir compte de la casse (commande /shprogress progress). */
    public ConfiguredAdvancement findConfigured(String fullId) {
        return trees.configuredLower.get(fullId.toLowerCase(Locale.ROOT));
    }

    /**
     * Progrès du type d'objectif qui comptent pour ce nom de bloc, d'objet ou de créature (nom d'énumération en
     * majuscules, comme {@code Material.name()}). Jamais null ; le tableau ne doit pas être modifié.
     */
    public ConfiguredAdvancement[] lookup(String type, String name) {
        ObjectiveIndex index = trees.index.get(type);
        return index == null ? NO_ADVANCEMENTS : index.get(name);
    }

    /** Nombre d'arbres (onglets) chargés. */
    public int getTreeCount() {
        return trees.roots.size();
    }

    public Collection<ConfiguredAdvancement> getConfiguredAdvancements() {
        return trees.configured.values();
    }

    public List<String> getAdvancementIds() {
        return new ArrayList<>(trees.registered.keySet());
    }
}
