package org.Cry_Legende.sHProgress.data;

import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.Cry_Legende.sHProgress.SHProgress;
import org.Cry_Legende.sHProgress.data.ProgressStore.Gain;
import org.Cry_Legende.sHProgress.data.ProgressStore.Loaded;
import org.Cry_Legende.sHProgress.tab.Viewers;
import org.Cry_Legende.sHProgress.tree.ConfiguredAdvancement;
import org.Cry_Legende.sHProgress.tree.Counter;
import org.Cry_Legende.sHProgress.tree.First;
import org.Cry_Legende.sHProgress.tree.TreeManager;
import org.Cry_Legende.sHProgress.tree.Trees;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.IllegalPluginAccessException;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.logging.Level;

/**
 * Progression des joueurs connectés, partagée entre les serveurs par la base. Les compteurs vivent en mémoire pendant
 * la partie ; ici se trouvent leur lecture à l'arrivée du joueur, l'ajout des gains en base par incrément atomique à
 * intervalle régulier, au départ du joueur et à l'arrêt, et la réservation en base de chaque récompense.
 *
 * <p>Les événements du jeu arrivent des fils des régions : {@link #gain} ne fait que compter et noter. Toutes les
 * écritures et lectures en base passent par un seul fil, arrêté et attendu à l'arrêt du plugin : une écriture
 * commencée n'est jamais abandonnée, et deux écritures ne se chevauchent jamais.</p>
 */
public final class ProgressService {

    private static final int ATTEMPTS = 3;
    private static final long RETRY_MS = 5_000L;
    /** Attente maximale, à l'arrêt, de ce que le fil des écritures a encore à faire. */
    private static final long SHUTDOWN_WAIT_MS = 10_000L;
    /** Temps maximal de l'écriture finale des gains à l'arrêt. */
    private static final long FINAL_WRITE_MS = 10_000L;

    /** Permission des joueurs (le staff) qui ne sont jamais notés comme premier du serveur. */
    private static final String NEVER_FIRST = "shprogress.bypass.premier";

    /** Récompense réservée en base dont le paiement attend le fil principal ; {@code first} : le joueur est le premier du serveur. */
    private record Payout(UUID uuid, String name, ConfiguredAdvancement conf, boolean first) {
    }

    /**
     * Progrès qu'un joueur vient de terminer, à récompenser ensemble.
     *
     * @param live      vrai s'il les termine maintenant ; faux s'il les avait déjà atteints avant que le plugin le voie
     * @param canBeLead vrai si ce joueur peut être noté comme premier du serveur
     */
    private record Batch(UUID uuid, String name, List<ConfiguredAdvancement> confs, boolean live, boolean canBeLead) {
    }

    private final SHProgress plugin;
    private final TreeManager trees;
    private final ProgressStore store;
    private final Viewers viewers;
    private final GainWriter writer;
    private final ScheduledThreadPoolExecutor db;
    private final Map<UUID, PlayerProgress> players = new ConcurrentHashMap<>();
    /** Écriture de départ en cours pour chaque joueur qui vient de quitter ce serveur. */
    private final Map<UUID, CompletableFuture<Void>> departures = new ConcurrentHashMap<>();
    private final Map<Long, Payout> handedOver = new ConcurrentHashMap<>();
    private final AtomicLong payoutIds = new AtomicLong();
    /** Premier joueur de chaque progrès, lu au démarrage ; absent tant que personne ne l'a terminé. */
    private final Map<String, First> firsts = new ConcurrentHashMap<>();
    private final Readings readings;

    public ProgressService(SHProgress plugin, TreeManager trees, ProgressStore store, Viewers viewers) {
        this.plugin = plugin;
        this.trees = trees;
        this.store = store;
        this.viewers = viewers;
        this.readings = new Readings(plugin, this);
        this.writer = new GainWriter(store, plugin.getLogger(), ATTEMPTS, 500L);
        this.db = new ScheduledThreadPoolExecutor(1, task -> {
            Thread thread = new Thread(task, "SHProgress-base");
            thread.setDaemon(true);
            return thread;
        });
        // les nouveaux essais en attente passent avant l'arrêt : une réservation à reprendre ne reste pas dans la base
        db.setContinueExistingPeriodicTasksAfterShutdownPolicy(false);
    }

    /**
     * Lit les premiers joueurs connus et lance l'écriture régulière des gains.
     *
     * @param flushTicks intervalle entre deux écritures, en ticks
     */
    public void start(long flushTicks) {
        try {
            firsts.putAll(store.loadFirsts());
        } catch (SQLException e) {
            plugin.getLogger().warning("Premiers joueurs des progrès non lus, leurs noms ne s'affichent pas : " + e.getMessage());
        }
        long period = flushTicks * 50L;
        db.scheduleWithFixedDelay(this::flushPending, period, period, TimeUnit.MILLISECONDS);
    }

    /** Le joueur connecté, ou null. */
    public PlayerProgress get(UUID uuid) {
        return players.get(uuid);
    }

    public Iterable<PlayerProgress> online() {
        return players.values();
    }

    /** Compteur réel du joueur pour ce progrès (0 tant que sa progression n'est pas lue). */
    public int progression(UUID uuid, ConfiguredAdvancement conf) {
        PlayerProgress data = players.get(uuid);
        Counters counters = data == null ? null : data.counters();
        return counters == null ? 0 : counters.get(conf.getCounter().id());
    }

    /**
     * Compte à montrer au joueur. Un progrès terminé dont la fin n'est pas encore traitée garde une unité de moins : c'est
     * son toast, au même tick ou au suivant, qui le fait passer à « terminé ».
     */
    public int shownCount(PlayerProgress data, ConfiguredAdvancement conf) {
        int count = data.counters().get(conf.getCounter().id());
        return count >= conf.getAmount() && !data.rewarded().contains(conf.getFullId()) ? conf.getAmount() - 1 : count;
    }

    public Readings readings() {
        return readings;
    }

    /** Le premier joueur à montrer pour ce progrès, ou null quand il n'y en a pas ou que l'on ne sait pas qui c'est. */
    public First shownFirst(ConfiguredAdvancement conf) {
        First first = conf.keepsFirst() ? firsts.get(conf.getFullId()) : null;
        return first == null || first.name() == null ? null : first;
    }

    /** Copie des compteurs d'un joueur en mémoire, ou null si ses données ne sont pas encore lues. */
    public Map<String, Integer> snapshot(UUID uuid) {
        PlayerProgress data = players.get(uuid);
        Counters counters = data == null ? null : data.counters();
        return counters == null ? null : counters.snapshot();
    }

    // ------------------------------------------------------------------ fil des écritures

    /** Passe la tâche au fil des écritures ; le plugin arrêté, elle tourne sur le fil courant. */
    private void io(Runnable task) {
        try {
            db.execute(task);
        } catch (RejectedExecutionException stopped) {
            task.run();
        }
    }

    private void later(Runnable task) {
        try {
            db.schedule(task, RETRY_MS, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException stopped) {
            plugin.getLogger().severe("Base de la progression injoignable pendant l'arrêt du plugin, une opération est abandonnée.");
        }
    }

    // ------------------------------------------------------------------ arrivée et départ

    /**
     * Un joueur arrive : sa progression est lue en base, puis remise sur le fil principal. Tant qu'elle n'est pas lue, rien ne compte pour lui.
     */
    public void join(Player player) {
        PlayerProgress data = new PlayerProgress(player.getUniqueId(), player.getName());
        players.put(data.uuid(), data);
        load(data.uuid(), loaded -> applyLoaded(data, loaded));
    }

    private void load(UUID uuid, Consumer<Loaded> applied) {
        // le départ de ce serveur encore en cours d'écriture (reconnexion rapide) passe avant la lecture ; une écriture
        // régulière en cours est devant elle sur le fil des écritures
        CompletableFuture<Void> previous = departures.remove(uuid);
        if (previous == null) {
            io(() -> read(uuid, applied, 1));
            return;
        }
        previous.whenComplete((saved, error) -> io(() -> read(uuid, applied, 1)));
    }

    private void read(UUID uuid, Consumer<Loaded> applied, int attempt) {
        try {
            Loaded loaded = store.loadPlayer(uuid);
            plugin.runOnServerThread(() -> applied.accept(loaded));
        } catch (SQLException e) {
            if (attempt < ATTEMPTS) {
                plugin.getLogger().log(Level.WARNING, "Lecture de la progression de " + uuid + " impossible (essai " + attempt + "), nouvel essai : " + e.getMessage());
                later(() -> read(uuid, applied, attempt + 1));
            } else {
                plugin.getLogger().log(Level.SEVERE, "Lecture de la progression de " + uuid + " impossible, rien ne compte pour ce joueur jusqu'à sa prochaine connexion", e);
            }
        }
    }

    /** Progression lue en base (fil principal) : mise en mémoire, puis onglets envoyés une fois le délai d'arrivée écoulé. */
    private void applyLoaded(PlayerProgress data, Loaded loaded) {
        if (players.get(data.uuid()) != data) {
            return; // parti, ou revenu entre-temps avec un autre état
        }
        Player player = plugin.getServer().getPlayer(data.uuid());
        if (player == null) {
            return;
        }
        data.rewarded().addAll(loaded.rewarded());
        data.setCounters(Counters.of(loaded.progress()));
        viewers.joined(player, data);
    }

    /**
     * Juste avant d'envoyer ses onglets à un joueur, à son arrivée ou après un rechargement des arbres (fil principal) : ses
     * totaux et ses placeholders sont relevés, puis tout progrès terminé sans ligne de récompense est récompensé, sans
     * toast : palier ou progrès ajouté que le joueur avait déjà atteint, quantité baissée dans l'arbre, arrêt brutal entre
     * l'écriture et la réservation, paiement qui n'a pas pu se faire.
     */
    public void arrive(Player player, PlayerProgress data) {
        Trees now = trees.current();
        for (Counter counter : now.tiered()) {
            resume(player, data, counter, true);
        }
        readings.readNow(player, data, now, null, true);
        Counters counters = data.counters();
        List<ConfiguredAdvancement> owed = new ArrayList<>();
        for (ConfiguredAdvancement conf : now.configured().values()) {
            if (done(counters, conf) && !data.rewarded().contains(conf.getFullId())) {
                owed.add(conf);
            }
        }
        reward(player, data, owed, false);
    }

    /**
     * Paliers qui partagent un compteur : une fois le premier terminé, le compteur vaut au moins le total des statistiques
     * du jeu. Il s'arrêtait à la quantité du premier palier avant que les suivants existent, et ne comptait pas avant que
     * son parent soit terminé.
     */
    public void resume(Player player, PlayerProgress data, Counter counter, boolean quiet) {
        int known = data.counters().get(counter.id());
        if (known < counter.tiers()[0].getAmount() || known >= counter.cap()) {
            return;
        }
        int total = GameTotals.of(player, counter.first());
        if (total > known) {
            raise(data, counter, total - known, quiet);
        }
    }

    private static boolean done(Counters counters, ConfiguredAdvancement conf) {
        return counters.get(conf.getCounter().id()) >= conf.getAmount();
    }

    /** Vrai si ce compteur peut avancer : le progrès parent du premier palier est terminé, ou il n'en a pas. */
    boolean open(Counters counters, Counter counter) {
        String parentId = counter.first().getParentFullId();
        if (parentId == null) {
            return true;
        }
        ConfiguredAdvancement parent = trees.getConfigured(parentId);
        return parent != null && done(counters, parent);
    }

    /**
     * Le joueur part : il quitte la mémoire, puis une seule écriture de ses gains est mise sur le fil des écritures,
     * avant qu'il arrive sur un autre serveur. Un second appel rend la même écriture.
     */
    public CompletableFuture<Void> depart(UUID uuid) {
        PlayerProgress data = players.remove(uuid);
        if (data == null) {
            CompletableFuture<Void> running = departures.get(uuid);
            return running != null ? running : CompletableFuture.completedFuture(null);
        }
        CompletableFuture<Void> future = new CompletableFuture<>();
        departures.put(uuid, future);
        future.whenComplete((v, e) -> departures.remove(uuid, future));
        io(() -> {
            Map<String, Gain> gains = data.gains().drain();
            if (gains.isEmpty()) {
                future.complete(null);
                return;
            }
            try {
                writer.write(uuid, gains);
                future.complete(null);
            } catch (SQLException e) {
                writer.orphan(uuid, gains);
                plugin.getLogger().log(Level.SEVERE, "Progression de " + uuid + " non écrite au départ, gains gardés pour un nouvel essai : " + e.getMessage());
                future.completeExceptionally(e);
            }
        });
        return future;
    }

    // ------------------------------------------------------------------ comptage

    /**
     * Ajoute {@code amount} au compteur du joueur pour ce progrès, sans dépasser la quantité ni descendre sous 0. Appelé
     * depuis n'importe quel fil (les événements de jeu arrivent des fils des régions) : ne fait que compter, noter le
     * gain et prévenir l'affichage d'un progrès terminé ; rien n'attend et rien ne part au client. Rien ne compte tant que
     * le progrès parent n'est pas terminé ni tant que la progression du joueur n'est pas lue.
     */
    public void gain(Player player, ConfiguredAdvancement conf, int amount) {
        PlayerProgress data = players.get(player.getUniqueId());
        Counters counters = data == null ? null : data.counters();
        if (counters == null) {
            return;
        }
        Counter counter = conf.getCounter();
        int known = counters.get(counter.id());
        if (known >= counter.cap() || !open(counters, counter)) {
            return; // Déjà complété : le cas courant d'un grand compteur terminé
        }
        raise(data, counter, amount < 0 ? Math.max(amount, reached(counter, known) - known) : amount, false);
    }

    /** Quantité du dernier palier terminé : un retrait par commande ne défait jamais un progrès obtenu. */
    private static int reached(Counter counter, int value) {
        int reached = 0;
        for (ConfiguredAdvancement tier : counter.tiers()) {
            if (value >= tier.getAmount()) {
                reached = tier.getAmount();
            }
        }
        return reached;
    }

    /**
     * Ajoute {@code amount} à un compteur et prévient l'affichage de chaque palier que cet ajout termine. N'importe quel fil.
     *
     * @param quiet vrai avant le premier envoi des onglets : les progrès terminés sont alors récompensés ensemble
     */
    void raise(PlayerProgress data, Counter counter, int amount, boolean quiet) {
        long change = data.count(counter.id(), amount, counter.cap());
        int before = Counters.before(change);
        int after = Counters.after(change);
        if (quiet || after <= before) {
            return;
        }
        for (ConfiguredAdvancement tier : counter.tiers()) {
            if (before < tier.getAmount() && after >= tier.getAmount()) {
                viewers.completed(data, tier);
            }
        }
    }

    // ------------------------------------------------------------------ écriture

    /**
     * Écriture régulière, sur le fil des écritures : d'abord les gains de joueurs partis restés en attente, puis ceux des
     * joueurs connectés. Un échec remet les gains en attente pour le prochain passage.
     */
    private void flushPending() {
        try {
            writer.retryOrphans();
            for (PlayerProgress data : players.values()) {
                Map<String, Gain> gains = data.gains().drain();
                if (gains.isEmpty()) {
                    continue;
                }
                try {
                    store.add(data.uuid(), gains);
                } catch (SQLException e) {
                    // si le joueur part entre-temps, son départ (derrière cette écriture) reprend ces gains
                    data.gains().restore(gains);
                    plugin.getLogger().log(Level.WARNING, "Écriture de la progression impossible, nouvel essai au prochain passage : " + e.getMessage());
                    return;
                }
            }
        } catch (RuntimeException e) {
            plugin.getLogger().log(Level.WARNING, "Écriture régulière de la progression en échec", e);
        }
    }

    /**
     * Arrêt du plugin : le fil des écritures finit ce qu'il a commencé (attente limitée), puis les gains qui restent sont
     * écrits en un seul essai par joueur dans un budget total ; ce qui n'a pas pu l'être est écrit dans la console.
     * Les paiements de récompense qui n'ont pas pu se faire sont annulés pour être redonnés à la prochaine arrivée.
     */
    public void shutdown() {
        db.shutdown();
        try {
            if (!db.awaitTermination(SHUTDOWN_WAIT_MS, TimeUnit.MILLISECONDS)) {
                plugin.getLogger().severe("Le fil des écritures n'a pas fini en " + SHUTDOWN_WAIT_MS / 1000 + " s, arrêt forcé.");
                db.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            db.shutdownNow();
        }
        Map<UUID, Map<String, Gain>> remaining = new HashMap<>();
        for (PlayerProgress data : players.values()) {
            Map<String, Gain> gains = data.gains().drain();
            if (!gains.isEmpty()) {
                remaining.put(data.uuid(), gains);
            }
        }
        writer.finalWrite(remaining, FINAL_WRITE_MS);
        // paiements remis au fil principal mais jamais joués : la réservation est reprise
        for (Payout payout : handedOver.values()) {
            try {
                store.deleteReward(payout.uuid(), payout.conf().getFullId());
            } catch (SQLException e) {
                plugin.getLogger().log(Level.SEVERE, "Récompense " + payout.conf().getFullId() + " de " + payout.uuid()
                    + " non donnée et sa réservation non reprise : DELETE FROM " + ProgressStore.REWARDS
                    + " WHERE uuid = '" + payout.uuid() + "' AND advancement = '" + payout.conf().getFullId() + "'", e);
            }
        }
        handedOver.clear();
    }

    // ------------------------------------------------------------------ récompenses

    /**
     * Récompense les progrès qu'un joueur vient de terminer (fil principal) : chacun est réservé en base, puis payé sur le
     * fil principal si ce serveur est le premier à le réserver. Une base injoignable après plusieurs essais ne donne rien :
     * jamais deux fois.
     *
     * @param live vrai s'il les termine maintenant ; faux s'il les avait déjà atteints avant que le plugin le voie : on ne
     *             sait alors pas qui était le premier du serveur
     */
    public void reward(Player player, PlayerProgress data, List<ConfiguredAdvancement> confs, boolean live) {
        if (confs.isEmpty()) {
            return;
        }
        confs.forEach(conf -> data.rewarded().add(conf.getFullId()));
        Batch batch = new Batch(data.uuid(), data.name(), List.copyOf(confs), live, player != null && !player.hasPermission(NEVER_FIRST));
        io(() -> claim(batch, 1));
    }

    private void claim(Batch batch, int attempt) {
        Map<Long, Payout> won = new LinkedHashMap<>();
        List<ConfiguredAdvancement> confs = batch.confs();
        for (int i = 0; i < confs.size(); i++) {
            ConfiguredAdvancement conf = confs.get(i);
            try {
                if (store.claimReward(batch.uuid(), conf.getFullId(), System.currentTimeMillis())) {
                    won.put(payoutIds.incrementAndGet(), new Payout(batch.uuid(), batch.name(), conf, claimFirst(batch, conf)));
                }
            } catch (SQLException e) {
                Batch rest = new Batch(batch.uuid(), batch.name(), confs.subList(i, confs.size()), batch.live(), batch.canBeLead());
                if (attempt < ATTEMPTS) {
                    later(() -> claim(rest, attempt + 1));
                } else {
                    plugin.getLogger().log(Level.SEVERE, "Récompense de " + rest.confs().stream().map(ConfiguredAdvancement::getFullId).toList()
                        + " non donnée à " + batch.name() + " : base injoignable", e);
                }
                break;
            }
        }
        if (won.isEmpty()) {
            return;
        }
        // les lignes existent : si le paiement ne peut pas être planifié (plugin arrêté), elles sont reprises
        handedOver.putAll(won);
        boolean scheduled = false;
        if (plugin.isEnabled()) {
            try {
                plugin.getServer().getScheduler().runTask(plugin, () -> payAll(won));
                scheduled = true;
            } catch (IllegalPluginAccessException stopping) {
                // plugin en cours d'arrêt
            }
        }
        if (!scheduled) {
            won.forEach((key, payout) -> {
                if (handedOver.remove(key) != null) {
                    release(payout.uuid(), payout.conf().getFullId(), 1);
                }
            });
        }
    }

    /**
     * Note le premier joueur du serveur pour ce progrès. La place est prise sans nom par un joueur qui l'avait déjà atteint
     * (on ne sait pas quand) et pour un progrès « premier: false » : le remettre à vrai plus tard ne donne pas la place à
     * quelqu'un d'autre. Le staff ne la prend jamais.
     *
     * @return vrai si ce joueur est le premier
     */
    private boolean claimFirst(Batch batch, ConfiguredAdvancement conf) {
        String id = conf.getFullId();
        if (!batch.canBeLead() || firsts.containsKey(id)) {
            return false;
        }
        boolean named = batch.live() && conf.keepsFirst();
        First first = named ? new First(batch.name(), System.currentTimeMillis()) : First.UNKNOWN;
        try {
            if (store.claimFirst(id, named ? batch.uuid() : null, first.name(), first.at())) {
                firsts.put(id, first);
                return named;
            }
            firsts.putAll(store.loadFirsts()); // déjà noté : par un autre serveur, ou la lecture du démarrage a manqué
        } catch (SQLException e) {
            plugin.getLogger().warning("Premier joueur de " + id + " non noté : " + e.getMessage());
        }
        return false;
    }

    /** Retire le nom du premier joueur d'un progrès (commande du staff). Faux quand aucun nom n'est affiché. */
    public boolean clearFirst(ConfiguredAdvancement conf) {
        if (shownFirst(conf) == null) {
            return false;
        }
        firsts.put(conf.getFullId(), First.UNKNOWN);
        io(() -> {
            try {
                store.clearFirst(conf.getFullId());
            } catch (SQLException e) {
                plugin.getLogger().log(Level.WARNING, "Nom du premier joueur de " + conf.getFullId() + " non retiré de la base, il reviendra au redémarrage", e);
            }
        });
        return true;
    }

    /** Reprend la réservation d'une récompense non donnée : elle sera redonnée à la prochaine arrivée du joueur. */
    private void release(UUID uuid, String advancement, int attempt) {
        try {
            store.deleteReward(uuid, advancement);
        } catch (SQLException e) {
            if (attempt < ATTEMPTS) {
                later(() -> release(uuid, advancement, attempt + 1));
            } else {
                plugin.getLogger().log(Level.SEVERE, "Récompense " + advancement + " de " + uuid + " non donnée et sa réservation non reprise : DELETE FROM "
                    + ProgressStore.REWARDS + " WHERE uuid = '" + uuid + "' AND advancement = '" + advancement + "'", e);
            }
        }
    }

    /** « affichage.bulles-si » : ce joueur reçoit les toasts de ses progrès. */
    public boolean toasts(Player player) {
        return org.Cry_Legende.sHProgress.Papi.test(player, plugin.getConfig().getString("affichage.bulles-si", ""));
    }

    /** À partir de combien de progrès terminés d'un coup une seule ligne remplace leurs messages et leurs toasts. */
    public int groupFrom() {
        return Math.max(2, plugin.getConfig().getInt("recompenses.grouper-des", 3));
    }

    /**
     * Paiement des récompenses réservées, sur le fil principal. Un groupe donne les siennes l'une après l'autre, sans leurs
     * sons ni leurs messages : le joueur lit une ligne et entend un son.
     */
    private void payAll(Map<Long, Payout> payouts) {
        Payout any = payouts.values().iterator().next();
        Player player = Bukkit.getPlayer(any.uuid());
        // un joueur déjà reparti : chaque réservation est reprise par pay()
        if (player == null || payouts.size() < groupFrom()) {
            payouts.forEach((key, payout) -> pay(key, payout, false));
            return;
        }
        long interval = Math.max(1, plugin.getConfig().getLong("recompenses.intervalle-ticks", 10));
        long delay = 0;
        for (Map.Entry<Long, Payout> entry : payouts.entrySet()) {
            if (commands(entry.getValue().conf(), true).isEmpty()) {
                handedOver.remove(entry.getKey()); // rien d'autre à donner que son message
                continue;
            }
            delay += interval;
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> pay(entry.getKey(), entry.getValue(), true), delay);
        }
        for (String cmd : plugin.getConfig().getStringList("recompenses.commandes-groupe")) {
            run(cmd, any.name(), "un groupe de progrès");
        }
        player.sendMessage(plugin.getMessages().get("groupe", "%nombre%", String.valueOf(payouts.size())));
    }

    /**
     * Récompense d'un progrès terminé. Une commande qui échoue ou vide n'empêche pas les suivantes ni les messages. Un
     * joueur qui n'est plus sur ce serveur ne reçoit rien : la réservation est reprise et sa prochaine arrivée, ici ou
     * ailleurs, donne la récompense.
     */
    private void pay(long key, Payout payout, boolean grouped) {
        if (handedOver.remove(key) == null) {
            return; // arrêt : la réservation a déjà été reprise
        }
        ConfiguredAdvancement conf = payout.conf();
        Player player = Bukkit.getPlayer(payout.uuid());
        if (player == null) {
            io(() -> release(payout.uuid(), conf.getFullId(), 1));
            return;
        }
        commands(conf, grouped).forEach(cmd -> run(cmd, payout.name(), conf.getFullId()));
        if (grouped) {
            return;
        }
        for (String msg : conf.getRewardMessages()) {
            if (msg != null && !msg.isEmpty()) {
                player.sendMessage(LegacyComponentSerializer.legacyAmpersand().deserialize(msg.replace("%player%", payout.name())));
            }
        }
        if (payout.first()) {
            player.sendMessage(plugin.getMessages().get("premier-du-serveur"));
        }
    }

    /** Commandes de récompense d'un progrès ; dans un groupe, sans celles de {@code recompenses.commandes-sautees} (les sons). */
    private List<String> commands(ConfiguredAdvancement conf, boolean grouped) {
        List<String> skipped = grouped ? plugin.getConfig().getStringList("recompenses.commandes-sautees") : List.of();
        return conf.getRewardCommands().stream()
            .filter(cmd -> cmd != null && !cmd.isBlank() && !skipped.contains(cmd.trim().split("\\s+", 2)[0]))
            .toList();
    }

    private void run(String cmd, String name, String source) {
        try {
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd.replace("%player%", name));
        } catch (RuntimeException e) {
            plugin.getLogger().log(Level.WARNING, "Commande de récompense « " + cmd + " » de " + source + " en échec pour " + name, e);
        }
    }

    // ------------------------------------------------------------------ lecture hors ligne

    /**
     * Progression d'un joueur lue en base hors du fil principal ; la suite est rappelée sur le fil principal avec la
     * progression, ou avec l'erreur.
     */
    public void readProgress(UUID uuid, BiConsumer<Map<String, Integer>, SQLException> done) {
        io(() -> {
            Map<String, Integer> progress = null;
            SQLException failure = null;
            try {
                progress = store.load(uuid);
            } catch (SQLException e) {
                failure = e;
            }
            Map<String, Integer> result = progress;
            SQLException error = failure;
            plugin.runOnServerThread(() -> done.accept(result, error));
        });
    }
}
