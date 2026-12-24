package org.Cry_Legende.sHProgress.command;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.Cry_Legende.sHProgress.ConfigFiles;
import org.Cry_Legende.sHProgress.SHProgress;
import org.Cry_Legende.sHProgress.data.ProgressService;
import org.Cry_Legende.sHProgress.tab.Viewers;
import org.Cry_Legende.sHProgress.tree.ConfiguredAdvancement;
import org.Cry_Legende.sHProgress.tree.TreeManager;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.util.StringUtil;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public final class ShProgressCommand implements BasicCommand {

    private static final List<String> SUBCOMMANDS = List.of("progress", "reload", "info", "clearfirst");
    /** Options lues une seule fois au démarrage : les relire demande un redémarrage. */
    private static final List<String> RESTART_KEYS = List.of("base-de-donnees.url", "base-de-donnees.utilisateur",
        "base-de-donnees.mot-de-passe", "base-de-donnees.delai-ms", "base-de-donnees.sauvegarde-secondes",
        "cacher-progres-vanilla");

    private final SHProgress plugin;
    private final TreeManager trees;
    private final ProgressService progress;
    private final Viewers viewers;

    public ShProgressCommand(SHProgress plugin) {
        this.plugin = plugin;
        this.trees = plugin.trees();
        this.progress = plugin.progress();
        this.viewers = plugin.viewers();
    }

    /** Visible dès qu'une sous-commande est permise. */
    @Override
    public boolean canUse(CommandSender sender) {
        return !allowedSubcommands(sender).isEmpty();
    }

    @Override
    public void execute(CommandSourceStack source, String[] args) {
        CommandSender sender = source.getSender();
        List<String> allowed = allowedSubcommands(sender);
        if (allowed.isEmpty()) {
            send(sender, "no-permission");
            return;
        }
        if (args.length == 0) {
            send(sender, "usage", "%subcommands%", String.join("|", allowed));
            return;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "progress" -> handleProgress(sender, args);
            case "reload" -> handleReload(sender);
            case "info" -> handleInfo(sender, args);
            case "clearfirst" -> handleClearFirst(sender, args);
            default -> send(sender, "unknown-subcommand", "%subcommands%", String.join("|", allowed));
        }
    }

    /** Les sous-commandes que l'expéditeur a le droit d'utiliser, dans l'ordre d'affichage. */
    private List<String> allowedSubcommands(CommandSender sender) {
        List<String> allowed = new ArrayList<>();
        for (String name : SUBCOMMANDS) {
            if (sender.hasPermission("shprogress.admin." + name)) {
                allowed.add(name);
            }
        }
        return allowed;
    }

    /**
     * Relit config.yml, messages.yml et chaque arbre de trees/. Tout est lu avant le moindre remplacement : si un
     * fichier est illisible, la configuration, les textes et les arbres actuels restent actifs. La base n'est pas
     * touchée. Les onglets des joueurs connectés sont renvoyés ensuite, un joueur par tick.
     */
    private void handleReload(CommandSender sender) {
        if (!sender.hasPermission("shprogress.admin.reload")) {
            send(sender, "no-permission");
            return;
        }
        YamlConfiguration loadedConfig;
        YamlConfiguration loadedMessages;
        try {
            loadedConfig = ConfigFiles.read(plugin, "config.yml");
            loadedMessages = ConfigFiles.read(plugin, "messages.yml");
            File[] files = new File(plugin.getDataFolder(), "trees").listFiles((dir, name) -> name.toLowerCase(Locale.ROOT).endsWith(".yml"));
            if (files != null) {
                for (File tree : files) {
                    ConfigFiles.check(tree, "trees/" + tree.getName());
                }
            }
        } catch (ConfigFiles.ReadError e) {
            plugin.getLogger().severe("Reload annulé, " + e.file() + " illisible : " + e.detail());
            send(sender, "reload-error", "%file%", e.file(), "%error%", e.detail());
            return;
        }

        FileConfiguration before = plugin.getConfig();
        plugin.applyConfig(loadedConfig);
        plugin.getMessages().apply(loadedMessages);
        trees.load();
        viewers.resyncAll(true);

        send(sender, "reloaded", "%trees%", String.valueOf(trees.getTreeCount()),
            "%advancements%", String.valueOf(trees.getConfiguredAdvancements().size()));
        List<String> restart = new ArrayList<>();
        for (String key : RESTART_KEYS) {
            if (!String.valueOf(before.get(key)).equals(String.valueOf(loadedConfig.get(key)))) {
                restart.add(key);
            }
        }
        if (!restart.isEmpty()) {
            send(sender, "reload-restart", "%keys%", String.join(", ", restart));
        }
    }

    /** Progrès terminés par arbre et progrès les plus avancés d'un joueur, en lecture seule. */
    private void handleInfo(CommandSender sender, String[] args) {
        if (!sender.hasPermission("shprogress.admin.info")) {
            send(sender, "no-permission");
            return;
        }
        if (args.length != 2) {
            send(sender, "info-usage");
            return;
        }
        Player online = Bukkit.getPlayerExact(args[1]);
        if (online != null) {
            Map<String, Integer> snapshot = progress.snapshot(online.getUniqueId());
            if (snapshot == null) {
                send(sender, "info-loading", "%player%", online.getName());
            } else {
                showInfo(sender, online.getName(), snapshot);
            }
            return;
        }
        // Le réseau identifie les joueurs par leur UUID hors ligne ; la casse exacte du pseudo en fait partie
        OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(args[1]);
        String name = cached != null && cached.getName() != null ? cached.getName() : args[1];
        UUID uuid = UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
        progress.readProgress(uuid, (stored, error) -> {
            if (error != null) {
                plugin.getLogger().warning("Lecture de la progression de " + name + " impossible : " + error.getMessage());
                send(sender, "info-error", "%player%", name);
            } else if (stored.isEmpty()) {
                send(sender, "info-no-data", "%player%", name);
            } else {
                showInfo(sender, name, stored);
            }
        });
    }

    private void showInfo(CommandSender sender, String name, Map<String, Integer> stored) {
        Map<String, int[]> perTree = new LinkedHashMap<>();
        List<ConfiguredAdvancement> inProgress = new ArrayList<>();
        int done = 0;
        int total = 0;
        for (ConfiguredAdvancement advancement : trees.getConfiguredAdvancements()) {
            int amount = Math.max(1, advancement.getAmount());
            int current = value(stored, advancement);
            int[] counts = perTree.computeIfAbsent(advancement.getTabId(), key -> new int[2]);
            counts[1]++;
            total++;
            if (current >= amount) {
                counts[0]++;
                done++;
            } else if (current > 0) {
                inProgress.add(advancement);
            }
        }
        send(sender, "info-header", "%player%", name, "%done%", String.valueOf(done), "%total%", String.valueOf(total));
        perTree.forEach((tree, counts) -> send(sender, "info-tree", "%tree%", tree,
            "%done%", String.valueOf(counts[0]), "%total%", String.valueOf(counts[1])));
        inProgress.sort(Comparator.comparingDouble((ConfiguredAdvancement advancement) ->
            (double) value(stored, advancement) / Math.max(1, advancement.getAmount())).reversed());
        for (ConfiguredAdvancement advancement : inProgress.subList(0, Math.min(3, inProgress.size()))) {
            send(sender, "info-current", "%advancement%", advancement.getFullId(),
                "%progress%", String.valueOf(value(stored, advancement)),
                "%amount%", String.valueOf(advancement.getAmount()));
        }
    }

    private static int value(Map<String, Integer> stored, ConfiguredAdvancement advancement) {
        return stored.getOrDefault(advancement.getCounter().id(), 0);
    }

    /** Retire le nom du premier joueur du serveur d'un progrès (tricheur, pseudo déplacé). La place reste prise. */
    private void handleClearFirst(CommandSender sender, String[] args) {
        if (!sender.hasPermission("shprogress.admin.clearfirst")) {
            send(sender, "no-permission");
            return;
        }
        if (args.length != 2) {
            send(sender, "clearfirst-usage");
            return;
        }
        ConfiguredAdvancement advancement = trees.findConfigured(args[1]);
        if (advancement == null) {
            send(sender, "unknown-advancement", "%advancement%", args[1]);
            return;
        }
        send(sender, progress.clearFirst(advancement) ? "clearfirst-done" : "clearfirst-none", "%advancement%", advancement.getFullId());
    }

    private void handleProgress(CommandSender sender, String[] args) {
        if (!sender.hasPermission("shprogress.admin.progress")) {
            send(sender, "no-permission");
            return;
        }
        if (args.length != 4) {
            send(sender, "progress-usage");
            return;
        }
        // Depuis la console (SHCrates à chaque box ouverte), pas de message de retour
        grant(sender, args[1], args[2], args[3], sender instanceof Player);
    }

    private void grant(CommandSender sender, String playerName, String advancementId, String rawAmount, boolean feedback) {
        Player target = Bukkit.getPlayerExact(playerName);
        if (target == null) {
            send(sender, "player-offline", "%player%", playerName);
            return;
        }
        ConfiguredAdvancement advConfig = trees.findConfigured(advancementId);
        if (advConfig == null) {
            send(sender, "unknown-advancement", "%advancement%", advancementId);
            return;
        }
        int amount;
        try {
            amount = Integer.parseInt(rawAmount);
        } catch (NumberFormatException e) {
            send(sender, "invalid-amount");
            return;
        }
        if (progress.snapshot(target.getUniqueId()) == null) {
            send(sender, "info-loading", "%player%", target.getName()); // rien ne compte encore pour lui
            return;
        }

        int before = progress.progression(target.getUniqueId(), advConfig);
        // Un onglet caché (options.afficher-si) s'affiche dès que sa condition devient vraie
        viewers.refreshVisibility(target);
        progress.gain(target, advConfig, amount);
        int after = progress.progression(target.getUniqueId(), advConfig);

        if (feedback) {
            String key = amount < 0 ? "progress-removed" : after > before ? "progress-gained"
                : after >= advConfig.getAmount() ? "progress-already-done" : "progress-locked";
            send(sender, key, "%gained%", String.valueOf(after - before), "%player%", target.getName(),
                "%advancement%", advConfig.getFullId(), "%progress%", String.valueOf(after), "%amount%", String.valueOf(advConfig.getAmount()));
        }
    }

    private void send(CommandSender sender, String key, String... replacements) {
        sender.sendMessage(plugin.getMessages().get(key, replacements));
    }

    @Override
    public Collection<String> suggest(CommandSourceStack source, String[] args) {
        CommandSender sender = source.getSender();
        int index = Math.max(0, args.length - 1);
        String typed = args.length == 0 ? "" : args[args.length - 1];
        if (index == 0) {
            return StringUtil.copyPartialMatches(typed, allowedSubcommands(sender), new ArrayList<>());
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (!sender.hasPermission("shprogress.admin." + sub)) {
            return List.of();
        }
        if (index == 1 && (sub.equals("progress") || sub.equals("info"))) {
            List<String> names = new ArrayList<>();
            Bukkit.getOnlinePlayers().forEach(p -> names.add(p.getName()));
            return StringUtil.copyPartialMatches(typed, names, new ArrayList<>());
        }
        if (index == 2 && sub.equals("progress") || index == 1 && sub.equals("clearfirst")) {
            return StringUtil.copyPartialMatches(typed, trees.getAdvancementIds(), new ArrayList<>());
        }
        return List.of();
    }
}
