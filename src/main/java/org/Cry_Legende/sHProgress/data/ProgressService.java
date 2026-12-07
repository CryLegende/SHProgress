package org.Cry_Legende.sHProgress.data;

import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.Cry_Legende.sHProgress.SHProgress;
import org.Cry_Legende.sHProgress.data.ProgressStore.Gain;
import org.Cry_Legende.sHProgress.data.ProgressStore.Loaded;
import org.Cry_Legende.sHProgress.network.NetBus;
import org.Cry_Legende.sHProgress.tab.Viewers;
import org.Cry_Legende.sHProgress.tree.ConfiguredAdvancement;
import org.Cry_Legende.sHProgress.tree.TreeManager;
import org.Cry_Legende.sHProgress.tree.Trees;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.IllegalPluginAccessException;

import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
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

    /** Récompense réservée en base dont le paiement attend le fil principal. */
    private record Payout(UUID uuid, String advancement) {
    }

    private final SHProgress plugin;
    private final TreeManager trees;
    private final ProgressStore store;
    private final NetBus bus;
    private final Viewers viewers;
    private final GainWriter writer;
    private final ScheduledThreadPoolExecutor db;
    private final Map<UUID, PlayerProgress> players = new ConcurrentHashMap<>();
    /** Écriture de départ en cours pour chaque joueur qui vient de quitter ce serveur. */
    private final Map<UUID, CompletableFuture<Void>> departures = new ConcurrentHashMap<>();
    private final Map<Long, Payout> handedOver = new ConcurrentHashMap<>();
    private final AtomicLong payoutIds = new AtomicLong();

    public ProgressService(SHProgress plugin, TreeManager trees, ProgressStore store, NetBus bus, Viewers viewers) {
        this.plugin = plugin;
        this.trees = trees;
        this.store = store;
        this.bus = bus;
        this.viewers = viewers;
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
     * Inscrit l'écriture de départ auprès de SHNetwork et lance l'écriture régulière des gains.
     *
     * @param flushTicks intervalle entre deux écritures, en ticks
     */
    public void start(long flushTicks) {
        bus.registerSaveTask(player -> depart(player.getUniqueId()));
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
    public int progression(UUID uuid, String advancementId) {
        PlayerProgress data = players.get(uuid);
        Counters counters = data == null ? null : data.counters();
        return counters == null ? 0 : counters.get(advancementId);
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
     * Un joueur arrive : sa progression est lue en base une fois que le serveur qu'il quitte a fini d'écrire la sienne,
     * puis remise sur le fil principal. Tant qu'elle n'est pas lue, rien ne compte pour lui.
     */
    public void join(Player player) {
        PlayerProgress data = new PlayerProgress(player.getUniqueId(), player.getName());
        players.put(data.uuid(), data);
        Duration wait = Duration.ofSeconds(Math.max(0, plugin.getConfig().getInt("reseau.attente-depart-secondes", 30)));
        load(data.uuid(), wait, loaded -> applyLoaded(data, loaded));
    }

    private void load(UUID uuid, Duration wait, Consumer<Loaded> applied) {
        // le départ de ce serveur encore en cours d'écriture (reconnexion rapide) passe avant la lecture ; une écriture
        // régulière en cours est devant elle sur le fil des écritures
        CompletableFuture<Void> previous = departures.remove(uuid);
        CompletableFuture<Boolean> barrier = bus.awaitSaved(uuid, wait);
        CompletableFuture<Boolean> ready = previous == null ? barrier
            : barrier.thenCombine(previous.handle((v, e) -> null), (saved, ignored) -> saved);
        ready.whenComplete((saved, error) -> {
            if (error != null || !Boolean.TRUE.equals(saved)) {
                plugin.getLogger().warning("Départ de " + uuid + " non confirmé par l'autre serveur, progression lue telle qu'elle est en base.");
            }
            io(() -> read(uuid, applied, 1));
        });
    }

    private void read(UUID uuid, Consumer<Loaded> applied, int attempt) {
        try {
            Loaded loaded = store.loadPlayer(uuid);
            bus.sync(() -> applied.accept(loaded));
        } catch (SQLException e) {
            if (attempt < ATTEMPTS) {
                plugin.getLogger().log(Level.WARNING, "Lecture de la progression de " + uuid + " impossible (essai " + attempt + "), nouvel essai : " + e.getMessage());
                later(() -> read(uuid, applied, attempt + 1));
            } else {
                plugin.getLogger().log(Level.SEVERE, "Lecture de la progression de " + uuid + " impossible, rien ne compte pour ce joueur jusqu'à sa prochaine connexion", e);
            }
        }
    }

    /** Progression lue en base (fil principal) : mise en mémoire, récompenses oubliées données, onglets envoyés. */
    private void applyLoaded(PlayerProgress data, Loaded loaded) {
        if (players.get(data.uuid()) != data) {
            return; // parti, ou revenu entre-temps avec un autre état
        }
        Player player = plugin.getServer().getPlayer(data.uuid());
        if (player == null) {
            return;
        }
        Counters counters = Counters.of(loaded.progress());
        data.setCounters(counters);
        // un progrès terminé sans ligne de récompense (arrêt brutal entre l'écriture et la réservation, quantité baissée
        // dans l'arbre, paiement qui n'a pas pu se faire) est récompensé maintenant, sans toast
        for (ConfiguredAdvancement conf : trees.current().configured().values()) {
            if (counters.get(conf.getFullId()) >= conf.getAmount() && !loaded.rewarded().contains(conf.getFullId())) {
                claimReward(data.uuid(), conf, data.name());
            }
        }
        viewers.joined(player, data);
    }

    /**
     * Après un rechargement des arbres : les progrès que la nouvelle quantité termine pour ce joueur, sans qu'ils l'aient
     * été avec l'ancienne, sont récompensés (sans toast). Fil principal.
     */
    public void catchUpRewards(PlayerProgress data, Trees before) {
        Counters counters = data.counters();
        if (counters == null) {
            return;
        }
        for (ConfiguredAdvancement conf : newlyCompleted(counters, before, trees.current())) {
            claimReward(data.uuid(), conf, data.name());
        }
    }

    /** Progrès terminés par ce compteur avec les arbres actuels et qui ne l'étaient pas avec les précédents. */
    static List<ConfiguredAdvancement> newlyCompleted(Counters counters, Trees before, Trees now) {
        List<ConfiguredAdvancement> found = new ArrayList<>();
        for (ConfiguredAdvancement conf : now.configured().values()) {
            int value = counters.get(conf.getFullId());
            if (value < conf.getAmount()) {
                continue;
            }
            ConfiguredAdvancement old = before.configured().get(conf.getFullId());
            if (old == null || value < old.getAmount()) {
                found.add(conf);
            }
        }
        return found;
    }

    /**
     * Le joueur part : il quitte la mémoire, puis une seule écriture de ses gains est mise sur le fil des écritures,
     * avant qu'il arrive sur un autre serveur. Appelé par SHNetwork pendant PlayerQuitEvent et par le plugin lui-même :
     * le second appel rend la même écriture.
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
     * gain et prévenir l'affichage ; rien n'attend. Rien ne compte tant que le progrès parent n'est pas terminé ni tant
     * que la progression du joueur n'est pas lue.
     */
    public void gain(Player player, ConfiguredAdvancement conf, int amount) {
        PlayerProgress data = players.get(player.getUniqueId());
        Counters counters = data == null ? null : data.counters();
        if (counters == null) {
            return;
        }
        String id = conf.getFullId();
        int max = conf.getAmount();
        if (counters.get(id) >= max) {
            return; // Déjà complété : le cas courant d'un grand compteur terminé
        }
        String parentId = conf.getParentFullId();
        if (parentId != null) {
            ConfiguredAdvancement parent = trees.getConfigured(parentId);
            if (parent == null || counters.get(parentId) < parent.getAmount()) {
                return;
            }
        }
        long change = data.count(id, amount, max);
        int before = Counters.before(change);
        int after = Counters.after(change);
        if (after == before) {
            return;
        }
        if (after >= max) {
            viewers.completed(data, conf);
        } else {
            viewers.progressed(data, id);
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
                store.deleteReward(payout.uuid(), payout.advancement());
            } catch (SQLException e) {
                plugin.getLogger().log(Level.SEVERE, "Récompense " + payout.advancement() + " de " + payout.uuid()
                    + " non donnée et sa réservation non reprise : DELETE FROM " + ProgressStore.REWARDS
                    + " WHERE uuid = '" + payout.uuid() + "' AND advancement = '" + payout.advancement() + "'", e);
            }
        }
        handedOver.clear();
    }

    // ------------------------------------------------------------------ récompenses

    /**
     * Réserve la récompense du progrès pour le joueur, puis la donne sur le fil principal si ce serveur est le premier
     * à la réserver. Une base injoignable après plusieurs essais ne donne rien : jamais deux fois.
     */
    public void claimReward(UUID uuid, ConfiguredAdvancement conf, String name) {
        io(() -> claim(uuid, conf, name, 1));
    }

    private void claim(UUID uuid, ConfiguredAdvancement conf, String name, int attempt) {
        try {
            if (!store.claimReward(uuid, conf.getFullId(), System.currentTimeMillis())) {
                return;
            }
        } catch (SQLException e) {
            if (attempt < ATTEMPTS) {
                later(() -> claim(uuid, conf, name, attempt + 1));
            } else {
                plugin.getLogger().log(Level.SEVERE, "Récompense du progrès " + conf.getFullId() + " non donnée à " + name + " : base injoignable", e);
            }
            return;
        }
        // la ligne existe : si le paiement ne peut pas être planifié (plugin arrêté), elle est reprise
        long key = payoutIds.incrementAndGet();
        handedOver.put(key, new Payout(uuid, conf.getFullId()));
        boolean scheduled = false;
        if (plugin.isEnabled()) {
            try {
                plugin.getServer().getScheduler().runTask(plugin, () -> pay(key, uuid, name, conf));
                scheduled = true;
            } catch (IllegalPluginAccessException stopping) {
                // plugin en cours d'arrêt
            }
        }
        if (!scheduled && handedOver.remove(key) != null) {
            release(uuid, conf.getFullId(), 1);
        }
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

    /**
     * Récompense d'un progrès terminé, sur le fil principal. Une commande qui échoue ou vide n'empêche pas les
     * suivantes ni les messages. Un joueur qui n'est plus sur ce serveur ne reçoit rien : la réservation est reprise et
     * sa prochaine arrivée, ici ou ailleurs, donne la récompense.
     */
    private void pay(long key, UUID uuid, String name, ConfiguredAdvancement conf) {
        if (handedOver.remove(key) == null) {
            return; // arrêt : la réservation a déjà été reprise
        }
        Player player = Bukkit.getPlayer(uuid);
        if (player == null) {
            io(() -> release(uuid, conf.getFullId(), 1));
            return;
        }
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
                player.sendMessage(LegacyComponentSerializer.legacyAmpersand().deserialize(msg.replace("%player%", name)));
            }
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
            bus.sync(() -> done.accept(result, error));
        });
    }
}
