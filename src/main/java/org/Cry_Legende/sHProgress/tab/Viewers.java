package org.Cry_Legende.sHProgress.tab;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.advancements.AdvancementProgress;
import com.github.retrooper.packetevents.resources.ResourceLocation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAdvancements;
import org.Cry_Legende.sHProgress.SHProgress;
import org.Cry_Legende.sHProgress.data.Counters;
import org.Cry_Legende.sHProgress.data.PlayerProgress;
import org.Cry_Legende.sHProgress.data.ProgressService;
import org.Cry_Legende.sHProgress.tree.ConfiguredAdvancement;
import org.Cry_Legende.sHProgress.tree.CriteriaCap;
import org.Cry_Legende.sHProgress.tree.TreeManager;
import org.Cry_Legende.sHProgress.tree.Trees;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.ToIntFunction;
import java.util.logging.Level;

/**
 * Ce que les clients voient : l'onglet de chaque joueur, ses barres et ses toasts, envoyés par paquets depuis le fil
 * principal. Les fils des régions ne font que noter ({@link #completed}, {@link #progressed}) : une tâche vide la file
 * des progrès terminés à chaque tick (rien à faire quand elle est vide) et un passage groupé envoie les barres en cours
 * toutes les {@code affichage.rafraichissement-secondes}.
 */
public final class Viewers {

    private static final long DEFAULT_REFRESH_SECONDS = 10L;

    private record Completion(PlayerProgress data, ConfiguredAdvancement conf) {
    }

    private final SHProgress plugin;
    private final TreeManager trees;
    private final ConcurrentLinkedQueue<Completion> completions = new ConcurrentLinkedQueue<>();
    private ProgressService service;

    public Viewers(SHProgress plugin, TreeManager trees) {
        this.plugin = plugin;
        this.trees = trees;
    }

    public void bind(ProgressService progress) {
        this.service = progress;
    }

    /** Lance la tâche des fins de progrès et le passage groupé des barres. */
    public void start() {
        plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
        scheduleFlush();
    }

    // ------------------------------------------------------------------ notes des fils de région

    /** Un progrès vient de se terminer (n'importe quel fil) : son toast part au prochain tick. */
    public void completed(PlayerProgress data, ConfiguredAdvancement conf) {
        completions.add(new Completion(data, conf));
    }

    /** Le compteur d'un progrès a bougé (n'importe quel fil) : sa barre part au prochain passage. */
    public void progressed(PlayerProgress data, String advancementId) {
        data.viewer().mark(advancementId);
    }

    // ------------------------------------------------------------------ tâches du fil principal

    private void tick() {
        if (completions.isEmpty()) {
            return;
        }
        Completion completion;
        while ((completion = completions.poll()) != null) {
            try {
                complete(completion);
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.WARNING, "Progrès " + completion.conf().getFullId() + " non montré à " + completion.data().name(), e);
            }
        }
    }

    /** Fin d'un progrès : récompense, puis toast et barres en attente dans un seul paquet. */
    private void complete(Completion completion) {
        PlayerProgress data = completion.data();
        ConfiguredAdvancement conf = completion.conf();
        service.claimReward(data.uuid(), conf, data.name());
        Player player = Bukkit.getPlayer(data.uuid());
        Viewer viewer = data.viewer();
        Trees sent = viewer.sent;
        if (player == null || sent == null || service.get(data.uuid()) != data) {
            return;
        }
        Trees.Node node = sent.nodes().get(conf.getFullId());
        if (node == null || !viewer.shownTabs.contains(node.tab())) {
            return;
        }
        Map<ResourceLocation, AdvancementProgress> changed = new HashMap<>();
        viewer.shown[node.index()] = node.max();
        changed.put(node.id(), TabPackets.progress(node.max(), node.max()));
        // les barres en cours partent avec lui : l'onglet n'est envoyé qu'une fois
        collectBars(data, sent, changed, node);
        send(player, TabPackets.update(changed, true));
    }

    private void scheduleFlush() {
        long seconds = Math.max(1L, plugin.getConfig().getLong("affichage.rafraichissement-secondes", DEFAULT_REFRESH_SECONDS));
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            try {
                flushBars();
            } finally {
                scheduleFlush();
            }
        }, seconds * 20L);
    }

    /** Passage groupé : les barres en cours de chaque joueur, sans toast. */
    private void flushBars() {
        for (PlayerProgress data : service.online()) {
            Viewer viewer = data.viewer();
            Trees sent = viewer.sent;
            if (sent == null || viewer.pending.isEmpty()) {
                continue;
            }
            Player player = Bukkit.getPlayer(data.uuid());
            if (player == null) {
                continue;
            }
            Map<ResourceLocation, AdvancementProgress> changed = new HashMap<>();
            collectBars(data, sent, changed, null);
            if (!changed.isEmpty()) {
                send(player, TabPackets.update(changed, false));
            }
        }
    }

    /**
     * Barres en cours dont la valeur montrée n'est plus la bonne. Un progrès terminé n'est pas pris ici : il part avec
     * son toast.
     */
    private void collectBars(PlayerProgress data, Trees sent, Map<ResourceLocation, AdvancementProgress> changed, Trees.Node except) {
        Viewer viewer = data.viewer();
        Counters counters = data.counters();
        if (counters == null) {
            return;
        }
        Iterator<String> ids = viewer.pending.keySet().iterator();
        while (ids.hasNext()) {
            String id = ids.next();
            // retiré avant d'être lu : un compteur qui bouge après la lecture remet son progrès en attente
            ids.remove();
            Trees.Node node = sent.nodes().get(id);
            if (node == null || node == except || !viewer.shownTabs.contains(node.tab())) {
                continue;
            }
            int bar = CriteriaCap.bar(counters.get(id), node.conf().getAmount(), sent.cap());
            if (bar >= node.max() || bar == viewer.shown[node.index()]) {
                continue;
            }
            viewer.shown[node.index()] = bar;
            changed.put(node.id(), TabPackets.progress(node.max(), bar));
        }
    }

    // ------------------------------------------------------------------ onglets

    /** La progression du joueur vient d'être lue : ses onglets partent une fois le délai depuis son arrivée écoulé. */
    public void joined(Player player, PlayerProgress data) {
        // jamais avant le deuxième tick : le serveur envoie son propre paquet « reset » au premier
        long delay = Math.max(2L, plugin.getConfig().getLong("affichage.delai-onglets-ticks", 100L));
        long elapsed = (System.nanoTime() - data.joinedAt()) / 50_000_000L;
        long remaining = delay - elapsed;
        if (remaining <= 0) {
            first(player, data);
        } else {
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> first(player, data), remaining);
        }
    }

    private void first(Player player, PlayerProgress data) {
        if (player.isOnline() && service.get(data.uuid()) == data && data.viewer().sent == null) {
            sendAll(player, data, false);
        }
    }

    /**
     * Envoie à tous les joueurs connectés leurs onglets, un joueur par tick : l'onglet entier repart chez chacun, à 200
     * joueurs tout d'un coup ce serait un tick de plusieurs dizaines de millisecondes.
     *
     * @param removeOld vrai après un rechargement des arbres (le client a encore les anciens progrès, ils sont retirés
     *                  dans le même paquet) ; faux après un rechargement des datapacks (le serveur a vidé le client)
     * @param before    les arbres d'avant un rechargement des arbres : un progrès que la nouvelle quantité termine est alors
     *                  récompensé (sans toast) comme à l'arrivée du joueur ; null sinon
     */
    public void resyncAll(boolean removeOld, Trees before) {
        long delay = 1L;
        for (Player player : Bukkit.getOnlinePlayers()) {
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> resync(player, removeOld, before), delay++);
        }
    }

    private void resync(Player player, boolean removeOld, Trees before) {
        PlayerProgress data = player.isOnline() ? service.get(player.getUniqueId()) : null;
        if (data == null) {
            return;
        }
        if (before != null) {
            service.catchUpRewards(data, before);
        }
        if (data.counters() != null && data.viewer().sent != null) {
            sendAll(player, data, removeOld);
        }
    }

    /** Premier envoi ou renvoi complet, silencieux : un paquet avec les onglets visibles et la barre de chaque progrès. */
    private void sendAll(Player player, PlayerProgress data, boolean removeOld) {
        Trees now = trees.current();
        Viewer viewer = data.viewer();
        Counters counters = data.counters();
        if (counters == null) {
            return;
        }
        Set<ResourceLocation> removed = Set.of();
        Set<String> keep = Set.of();
        if (viewer.sent != null) {
            if (removeOld) {
                removed = idsOf(viewer.sent, viewer.shownTabs);
            }
            keep = new HashSet<>(viewer.shownTabs); // un onglet déjà montré le reste : sa condition n'est évaluée que tant qu'il est caché
        }
        List<Trees.Tab> tabs = new ArrayList<>();
        for (Trees.Tab tab : now.tabs().values()) {
            if (keep.contains(tab.id()) || visible(player, tab.showIf())) {
                tabs.add(tab);
            }
        }
        // les fils des régions notent dès que « sent » est posé : tout ce qui bouge après la remise à zéro est relu
        int[] shown = new int[now.nodeCount()];
        viewer.shown = shown;
        viewer.shownTabs.clear();
        tabs.forEach(tab -> viewer.shownTabs.add(tab.id()));
        viewer.sent = now;
        viewer.pending.clear();
        send(player, TabPackets.tabs(tabs, removed, barOf(now, counters, shown)));
    }

    private static ToIntFunction<Trees.Node> barOf(Trees now, Counters counters, int[] shown) {
        return node -> {
            int bar = CriteriaCap.bar(counters.get(node.conf().getFullId()), node.conf().getAmount(), now.cap());
            shown[node.index()] = bar;
            return bar;
        };
    }

    private static Set<ResourceLocation> idsOf(Trees sent, Set<String> tabIds) {
        Set<ResourceLocation> ids = new HashSet<>();
        for (String tab : tabIds) {
            Trees.Tab known = sent.tabs().get(tab);
            if (known != null) {
                ids.addAll(known.ids());
            }
        }
        return ids;
    }

    /**
     * Montre les onglets cachés dont la condition est devenue vraie (après une progression donnée par commande). La
     * condition d'un onglet déjà montré n'est plus évaluée.
     */
    public void refreshVisibility(Player player) {
        if (!SHProgress.onServerThread()) {
            // l'état envoyé aux clients n'est lu et écrit que par le fil principal
            plugin.runOnServerThread(() -> refreshVisibility(player));
            return;
        }
        PlayerProgress data = service.get(player.getUniqueId());
        Counters counters = data == null ? null : data.counters();
        Viewer viewer = data == null ? null : data.viewer();
        Trees sent = viewer == null ? null : viewer.sent;
        if (sent == null || counters == null || sent != trees.current()) {
            return; // rien n'est encore parti, ou un renvoi complet est en route
        }
        List<Trees.Tab> shownNow = null;
        for (Trees.Tab tab : sent.tabs().values()) {
            if (tab.showIf().isEmpty() || viewer.shownTabs.contains(tab.id()) || !visible(player, tab.showIf())) {
                continue;
            }
            if (shownNow == null) {
                shownNow = new ArrayList<>();
            }
            shownNow.add(tab);
            viewer.shownTabs.add(tab.id());
        }
        if (shownNow != null) {
            send(player, TabPackets.tabs(shownNow, Set.of(), barOf(sent, counters, viewer.shown)));
        }
    }

    /** Arrêt du plugin : retire les onglets chez les joueurs connectés. */
    public void removeAll() {
        for (PlayerProgress data : service.online()) {
            Viewer viewer = data.viewer();
            Trees sent = viewer.sent;
            Player player = Bukkit.getPlayer(data.uuid());
            if (sent != null && player != null) {
                send(player, TabPackets.remove(idsOf(sent, viewer.shownTabs)));
            }
        }
    }

    /** Condition « A == B » ou « A != B » (placeholders du joueur) pour montrer un onglet ; absente = toujours. */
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

    private void send(Player player, WrapperPlayServerUpdateAdvancements packet) {
        try {
            PacketEvents.getAPI().getPlayerManager().sendPacket(player, packet);
        } catch (RuntimeException e) {
            plugin.getLogger().log(Level.WARNING, "Onglet impossible à envoyer à " + player.getName() + " : " + e.getMessage());
        }
    }
}
