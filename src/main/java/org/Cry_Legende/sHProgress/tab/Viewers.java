package org.Cry_Legende.sHProgress.tab;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerCommon;
import com.github.retrooper.packetevents.protocol.advancements.AdvancementHolder;
import com.github.retrooper.packetevents.protocol.advancements.AdvancementProgress;
import com.github.retrooper.packetevents.resources.ResourceLocation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAdvancements;
import org.Cry_Legende.sHProgress.Papi;
import org.Cry_Legende.sHProgress.SHProgress;
import org.Cry_Legende.sHProgress.data.PlayerProgress;
import org.Cry_Legende.sHProgress.data.ProgressService;
import org.Cry_Legende.sHProgress.tree.ConfiguredAdvancement;
import org.Cry_Legende.sHProgress.tree.First;
import org.Cry_Legende.sHProgress.tree.TreeManager;
import org.Cry_Legende.sHProgress.tree.Trees;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.logging.Level;
import java.util.stream.Collectors;

/**
 * Ce que les clients voient : les onglets de chaque joueur, ses comptes, ses barres et ses toasts, envoyés par paquets
 * depuis le fil principal. Rien ne part pendant qu'un joueur mine ou chasse : ses comptes sont envoyés quand il ouvre un
 * onglet, et seulement ceux qui ont changé depuis la dernière fois. Un progrès terminé part tout de suite, avec son toast.
 * Les fils des régions et le fil réseau ne font que noter ({@link #completed}, {@link #opened}) : une tâche vide les deux
 * files à chaque tick, sans rien faire quand elles sont vides.
 */
public final class Viewers {

    private record Completion(PlayerProgress data, ConfiguredAdvancement conf) {
    }

    private final SHProgress plugin;
    private final TreeManager trees;
    private final ConcurrentLinkedQueue<Completion> completions = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<PlayerProgress> openings = new ConcurrentLinkedQueue<>();
    private final PacketListenerCommon openedTabs = new OpenedTabs(this);
    private ProgressService service;

    public Viewers(SHProgress plugin, TreeManager trees) {
        this.plugin = plugin;
        this.trees = trees;
    }

    public void bind(ProgressService progress) {
        this.service = progress;
    }

    /** Écoute l'ouverture des onglets et lance la tâche qui vide les files. */
    public void start() {
        PacketEvents.getAPI().getEventManager().registerListener(openedTabs);
        plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    // ------------------------------------------------------------------ notes des autres fils

    /** Un progrès vient de se terminer (n'importe quel fil) : son toast part au prochain tick. */
    public void completed(PlayerProgress data, ConfiguredAdvancement conf) {
        completions.add(new Completion(data, conf));
    }

    /** Un joueur ouvre un onglet (fil réseau) : ses comptes partent au prochain tick, une seule fois par tick. */
    void opened(UUID uuid, String rootId) {
        PlayerProgress data = service.get(uuid);
        if (data != null && data.viewer().opened.getAndSet(rootId) == null) {
            openings.add(data);
        }
    }

    // ------------------------------------------------------------------ tâche du fil principal

    private void tick() {
        PlayerProgress opening;
        while ((opening = openings.poll()) != null) {
            try {
                open(opening, opening.viewer().opened.getAndSet(null));
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.WARNING, "Onglet non mis à jour pour " + opening.name(), e);
            }
        }
        service.readings().tick();
        completePending();
    }

    /** Onglet ouvert : ses placeholders sont relevés, puis les textes et les barres qui ont changé partent. */
    private void open(PlayerProgress data, String rootId) {
        Viewer viewer = data.viewer();
        Trees sent = viewer.sent;
        Player player = Bukkit.getPlayer(data.uuid());
        Trees.Tab tab = sent == null || rootId == null ? null : sent.byRoot(rootId);
        if (tab == null || player == null || service.get(data.uuid()) != data || !viewer.shownTabs.contains(tab.id())) {
            return; // onglet d'un autre plugin, ou pas encore envoyé
        }
        service.readings().readNow(player, data, sent, tab.id(), false);
        // le toast d'un progrès que ce relevé termine part avant que son texte soit remis
        completePending();
        refresh(player, data, tab, null, false);
    }

    private void completePending() {
        if (completions.isEmpty()) {
            return;
        }
        Map<PlayerProgress, List<ConfiguredAdvancement>> byPlayer = new LinkedHashMap<>();
        Completion completion;
        while ((completion = completions.poll()) != null) {
            byPlayer.computeIfAbsent(completion.data(), data -> new ArrayList<>(2)).add(completion.conf());
        }
        byPlayer.forEach((data, confs) -> {
            try {
                complete(data, confs);
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.WARNING, "Progrès " + confs.stream().map(ConfiguredAdvancement::getFullId).toList()
                    + " non montrés à " + data.name(), e);
            }
        });
    }

    /** Fin d'un ou plusieurs progrès d'un joueur : récompense, puis toast. */
    private void complete(PlayerProgress data, List<ConfiguredAdvancement> confs) {
        Player player = Bukkit.getPlayer(data.uuid());
        service.reward(player, data, confs, true);
        if (player == null || service.get(data.uuid()) != data) {
            return;
        }
        Viewer viewer = data.viewer();
        Trees sent = viewer.sent;
        if (sent != null) {
            Set<Trees.Node> nodes = confs.stream().map(conf -> sent.nodes().get(conf.getFullId()))
                .filter(node -> node != null && viewer.shownTabs.contains(node.tab())).collect(Collectors.toSet());
            if (confs.size() >= service.groupFrom() || !service.toasts(player)) {
                // plusieurs d'un coup, ou un joueur à qui « bulles-si » les épargne : ils passent à « terminé » sans toast
                eachTab(sent, nodes, tab -> refresh(player, data, tab, nodes, false));
            } else if (!nodes.isEmpty()) {
                toast(player, data, sent, nodes);
            }
        }
        // le premier palier terminé, les suivants partent du total des statistiques du jeu
        for (ConfiguredAdvancement conf : confs) {
            if (conf.getCounter().tiers().length > 1) {
                service.resume(player, data, conf.getCounter(), false);
            }
        }
    }

    private void toast(Player player, PlayerProgress data, Trees sent, Set<Trees.Node> nodes) {
        Set<Trees.Node> secrets = nodes.stream().filter(node -> node.conf().isSecret()).collect(Collectors.toSet());
        // le toast montre le titre que le client connaît : celui d'un secret part juste avant
        eachTab(sent, secrets, tab -> refresh(player, data, tab, secrets, true));
        Map<ResourceLocation, AdvancementProgress> done = new HashMap<>();
        for (Trees.Node node : nodes) {
            done.put(node.id(), TabPackets.progress(node.max(), node.max()));
            if (node.conf().getAmount() == 1) {
                data.viewer().written[node.index()] = 1; // sans compte, son texte est déjà le bon
            }
        }
        send(player, TabPackets.toast(done));
    }

    private static void eachTab(Trees sent, Set<Trees.Node> nodes, java.util.function.Consumer<Trees.Tab> action) {
        nodes.stream().map(Trees.Node::tab).distinct().forEach(tab -> action.accept(sent.tabs().get(tab)));
    }

    // ------------------------------------------------------------------ progrès d'un onglet

    /**
     * Renvoie en silence les progrès d'un onglet dont le texte n'est plus le bon : compte du joueur, premier du serveur.
     * Rien ne part quand rien n'a changé. Un progrès retiré du client emporte ses enfants : ils sont remis avec lui.
     *
     * @param only   les progrès à renvoyer, ou null pour tous ceux dont le texte a changé
     * @param reveal vrai pour les secrets de {@code only} qui viennent d'être réussis : leur vrai titre, sans leur barre,
     *               que le toast remplit
     */
    private void refresh(Player player, PlayerProgress data, Trees.Tab tab, Set<Trees.Node> only, boolean reveal) {
        Viewer viewer = data.viewer();
        boolean[] resent = new boolean[viewer.written.length];
        Set<ResourceLocation> removed = new HashSet<>();
        Batch batch = new Batch();
        for (Trees.Node node : tab.nodes()) {
            if (node.isRoot()) {
                continue;
            }
            int i = node.index();
            int count = service.shownCount(data, node.conf());
            boolean own = only != null ? only.contains(node)
                : node.written(count) != viewer.written[i] || service.shownFirst(node.conf()) != viewer.firsts[i];
            boolean withParent = node.parent() >= 0 && resent[node.parent()];
            if (!own && !withParent) {
                continue;
            }
            resent[i] = true;
            if (!withParent) {
                removed.add(node.id());
            }
            batch.add(viewer, node, count, service.shownFirst(node.conf()), own && reveal);
        }
        if (!removed.isEmpty()) {
            send(player, TabPackets.silent(batch.added, removed, batch.progress));
        }
    }

    /** Progrès à ajouter chez un client : leur aspect et leur barre, notés dans {@link Viewer}. */
    private final class Batch {

        final List<AdvancementHolder> added = new ArrayList<>();
        final Map<ResourceLocation, AdvancementProgress> progress = new HashMap<>();

        void add(Viewer viewer, Trees.Node node, int count, First first, boolean reveal) {
            int written = node.written(count);
            added.add(reveal ? node.revealed(first) : node.holder(written, first));
            progress.put(node.id(), TabPackets.progress(node.max(), reveal ? 0 : node.bar(count, viewer.sent.cap())));
            viewer.written[node.index()] = written;
            viewer.firsts[node.index()] = first;
        }

        /**
         * Un onglet entier, à l'arrivée du joueur. Un progrès en cours part avec sa barre et le texte commun « 0 sur… »,
         * que l'ouverture de l'onglet met à jour : les textes sont ainsi les mêmes pour tous et déjà prêts.
         */
        void add(PlayerProgress data, Trees.Tab tab) {
            Viewer viewer = data.viewer();
            for (Trees.Node node : tab.nodes()) {
                if (node.isRoot()) {
                    added.add(node.holder(0, null));
                    progress.put(node.id(), TabPackets.progress(node.max(), node.max()));
                    continue;
                }
                int count = service.shownCount(data, node.conf());
                int written = count >= node.conf().getAmount() ? node.conf().getAmount() : 0;
                First first = service.shownFirst(node.conf());
                added.add(node.holder(written, first));
                progress.put(node.id(), TabPackets.progress(node.max(), node.bar(count, viewer.sent.cap())));
                viewer.written[node.index()] = written;
                viewer.firsts[node.index()] = first;
            }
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
            service.arrive(player, data);
            sendAll(player, data, false);
        }
    }

    /**
     * Envoie à tous les joueurs connectés leurs onglets, un joueur par tick : l'onglet entier repart chez chacun, à 200
     * joueurs tout d'un coup ce serait un tick de plusieurs dizaines de millisecondes.
     *
     * @param newTrees vrai après un rechargement des arbres : le client a encore les anciens progrès, ils sont retirés dans
     *                 le même paquet, et un progrès que les nouveaux arbres terminent est récompensé (sans toast) comme à
     *                 l'arrivée du joueur ; faux après un rechargement des datapacks (le serveur a vidé le client)
     */
    public void resyncAll(boolean newTrees) {
        long delay = 1L;
        for (Player player : Bukkit.getOnlinePlayers()) {
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> resync(player, newTrees), delay++);
        }
    }

    private void resync(Player player, boolean newTrees) {
        PlayerProgress data = player.isOnline() ? service.get(player.getUniqueId()) : null;
        if (data == null || data.counters() == null || data.viewer().sent == null) {
            return; // pas encore arrivé : son premier envoi prend les nouveaux arbres
        }
        if (newTrees) {
            service.arrive(player, data);
        }
        sendAll(player, data, newTrees);
    }

    /** Premier envoi ou renvoi complet, silencieux : un paquet avec les onglets visibles et la barre de chaque progrès. */
    private void sendAll(Player player, PlayerProgress data, boolean removeOld) {
        Trees now = trees.current();
        Viewer viewer = data.viewer();
        if (data.counters() == null) {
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
        viewer.written = new int[now.nodeCount()];
        viewer.firsts = new First[now.nodeCount()];
        viewer.shownTabs.clear();
        viewer.sent = now;
        Batch batch = new Batch();
        for (Trees.Tab tab : now.tabs().values()) {
            if (keep.contains(tab.id()) || Papi.test(player, tab.showIf(), false)) {
                viewer.shownTabs.add(tab.id());
                batch.add(data, tab);
            }
        }
        send(player, TabPackets.silent(batch.added, removed, batch.progress));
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
        Viewer viewer = data == null ? null : data.viewer();
        Trees sent = viewer == null ? null : viewer.sent;
        if (sent == null || data.counters() == null || sent != trees.current()) {
            return; // rien n'est encore parti, ou un renvoi complet est en route
        }
        Batch batch = new Batch();
        for (Trees.Tab tab : sent.tabs().values()) {
            if (tab.showIf().isEmpty() || viewer.shownTabs.contains(tab.id()) || !Papi.test(player, tab.showIf(), false)) {
                continue;
            }
            viewer.shownTabs.add(tab.id());
            batch.add(data, tab);
        }
        if (!batch.added.isEmpty()) {
            send(player, TabPackets.silent(batch.added, Set.of(), batch.progress));
        }
    }

    /** Arrêt du plugin : retire les onglets chez les joueurs connectés. */
    public void removeAll() {
        PacketEvents.getAPI().getEventManager().unregisterListener(openedTabs);
        for (PlayerProgress data : service.online()) {
            Viewer viewer = data.viewer();
            Trees sent = viewer.sent;
            Player player = Bukkit.getPlayer(data.uuid());
            if (sent != null && player != null) {
                send(player, TabPackets.remove(idsOf(sent, viewer.shownTabs)));
            }
        }
    }

    private void send(Player player, WrapperPlayServerUpdateAdvancements packet) {
        try {
            PacketEvents.getAPI().getPlayerManager().sendPacket(player, packet);
        } catch (RuntimeException e) {
            plugin.getLogger().log(Level.WARNING, "Onglet impossible à envoyer à " + player.getName() + " : " + e.getMessage());
        }
    }
}
