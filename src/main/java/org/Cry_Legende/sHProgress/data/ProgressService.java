package org.Cry_Legende.sHProgress.data;

import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.Cry_Legende.sHProgress.SHProgress;
import org.Cry_Legende.sHProgress.data.ProgressStore.Gain;
import org.Cry_Legende.sHProgress.data.ProgressStore.Loaded;
import org.Cry_Legende.sHProgress.network.NetBus;
import org.Cry_Legende.sHProgress.tab.Viewers;
import org.Cry_Legende.sHProgress.tree.ConfiguredAdvancement;
import org.Cry_Legende.sHProgress.tree.TreeManager;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.sql.SQLException;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.logging.Level;

/**
 * Progression des joueurs connectés, partagée entre les serveurs par la base. Les compteurs vivent en mémoire pendant
 * la partie ; ici se trouvent leur lecture à l'arrivée du joueur, l'ajout des gains en base par incrément atomique à
 * intervalle régulier, au départ du joueur et à l'arrêt, et la réservation en base de chaque récompense.
 *
 * <p>Les événements du jeu arrivent des fils des régions : {@link #gain} ne fait que compter et noter. Aucune autre
 * méthode ne touche la base sur le fil principal ni sur le fil du bus.</p>
 */
public final class ProgressService {

    private static final int ATTEMPTS = 3;
    private static final long RETRY_TICKS = 100L;

    private final SHProgress plugin;
    private final TreeManager trees;
    private final ProgressStore store;
    private final NetBus bus;
    private final Viewers viewers;
    private final Map<UUID, PlayerProgress> players = new ConcurrentHashMap<>();
    /** Écriture de départ en cours pour chaque joueur qui vient de quitter ce serveur. */
    private final Map<UUID, CompletableFuture<Void>> departures = new ConcurrentHashMap<>();

    public ProgressService(SHProgress plugin, TreeManager trees, ProgressStore store, NetBus bus, Viewers viewers) {
        this.plugin = plugin;
        this.trees = trees;
        this.store = store;
        this.bus = bus;
        this.viewers = viewers;
    }

    /**
     * Inscrit l'écriture de départ auprès de SHNetwork et lance l'écriture régulière des gains.
     *
     * @param flushTicks intervalle entre deux écritures, en ticks
     */
    public void start(long flushTicks) {
        bus.registerSaveTask(player -> depart(player.getUniqueId()));
        plugin.getServer().getScheduler().runTaskTimerAsynchronously(plugin, this::flushPending, flushTicks, flushTicks);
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

    // ------------------------------------------------------------------ fils d'écriture

    /** Fil d'écriture : le planificateur asynchrone de Bukkit, ou le fil courant quand le plugin s'arrête. */
    private void io(Runnable task) {
        if (plugin.isEnabled()) {
            try {
                plugin.getServer().getScheduler().runTaskAsynchronously(plugin, task);
                return;
            } catch (RuntimeException ignored) {
                // plugin en cours de désactivation : la tâche tourne ici
            }
        }
        task.run();
    }

    private void later(Runnable task) {
        if (plugin.isEnabled()) {
            try {
                plugin.getServer().getScheduler().runTaskLaterAsynchronously(plugin, task, RETRY_TICKS);
                return;
            } catch (RuntimeException ignored) {
                // plugin en cours de désactivation : plus de nouvelle tentative
            }
        }
        plugin.getLogger().severe("Base de la progression injoignable pendant l'arrêt du plugin, une opération est abandonnée.");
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
        // un départ de ce serveur encore en cours d'écriture (reconnexion rapide) passe avant la lecture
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
        // dans l'arbre) est récompensé maintenant, sans toast
        for (ConfiguredAdvancement conf : trees.current().configured().values()) {
            if (counters.get(conf.getFullId()) >= conf.getAmount() && !loaded.rewarded().contains(conf.getFullId())) {
                claimReward(data.uuid(), conf, data.name());
            }
        }
        viewers.joined(player, data);
    }

    /** Le joueur part : ses gains sont écrits avant qu'il arrive sur un autre serveur. */
    public void quit(UUID uuid) {
        depart(uuid);
        PlayerProgress data = players.remove(uuid);
        if (data != null) {
            // un gain noté entre le prélèvement du départ et le retrait du joueur
            Map<String, Gain> left = data.gains().drain();
            if (!left.isEmpty()) {
                io(() -> {
                    try {
                        write(uuid, left);
                    } catch (SQLException e) {
                        plugin.getLogger().log(Level.SEVERE, "Progression de " + uuid + " non écrite au départ, gains perdus : " + left, e);
                    }
                });
            }
        }
    }

    /**
     * Écrit en base ce qui reste à écrire pour le joueur qui part. Appelé par SHNetwork pendant PlayerQuitEvent et par
     * le plugin lui-même : le second appel rend la même écriture.
     */
    public CompletableFuture<Void> depart(UUID uuid) {
        CompletableFuture<Void> future = departures.compute(uuid, (id, running) -> running != null ? running : startDeparture(id));
        future.whenComplete((v, e) -> departures.remove(uuid, future));
        return future;
    }

    private CompletableFuture<Void> startDeparture(UUID uuid) {
        PlayerProgress data = players.get(uuid);
        Map<String, Gain> gains = data == null ? Map.of() : data.gains().drain();
        if (gains.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        CompletableFuture<Void> future = new CompletableFuture<>();
        io(() -> {
            try {
                write(uuid, gains);
                future.complete(null);
            } catch (SQLException e) {
                plugin.getLogger().log(Level.SEVERE, "Progression de " + uuid + " non écrite au départ, gains perdus : " + gains, e);
                future.completeExceptionally(e);
            }
        });
        return future;
    }

    // ------------------------------------------------------------------ comptage

    /**
     * Ajoute {@code amount} au compteur du joueur pour ce progrès, sans dépasser la quantité ni descendre sous 0. Appelé
     * depuis n'importe quel fil (les événements de jeu arrivent des fils des régions) : ne fait que compter, noter le
     * gain et prévenir l'affichage ; rien n'attend. Rien ne compte tant que le progrès parent n'est pas
     * terminé ni tant que la progression du joueur n'est pas lue.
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

    /** Écrit les gains avec quelques essais rapprochés. */
    private void write(UUID uuid, Map<String, Gain> gains) throws SQLException {
        SQLException last = null;
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            try {
                store.add(uuid, gains);
                return;
            } catch (SQLException e) {
                last = e;
                if (attempt < ATTEMPTS) {
                    try {
                        Thread.sleep(500L);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }
        throw last;
    }

    /** Écriture régulière, sur un fil asynchrone. Un échec remet les gains en attente pour le prochain passage. */
    public void flushPending() {
        for (PlayerProgress data : players.values()) {
            Map<String, Gain> gains = data.gains().drain();
            if (gains.isEmpty()) {
                continue;
            }
            try {
                store.add(data.uuid(), gains);
            } catch (SQLException e) {
                data.gains().restore(gains);
                plugin.getLogger().log(Level.WARNING, "Écriture de la progression de " + data.uuid() + " impossible, nouvel essai au prochain passage : " + e.getMessage());
            }
        }
    }

    /** Arrêt du plugin : écrit tout ce qui reste, en attendant la fin. */
    public void flushAll() {
        for (PlayerProgress data : players.values()) {
            Map<String, Gain> gains = data.gains().drain();
            if (gains.isEmpty()) {
                continue;
            }
            try {
                write(data.uuid(), gains);
            } catch (SQLException e) {
                plugin.getLogger().log(Level.SEVERE, "Progression de " + data.uuid() + " non écrite à l'arrêt, gains perdus : " + gains, e);
            }
        }
        for (CompletableFuture<Void> departure : departures.values().toArray(new CompletableFuture[0])) {
            try {
                departure.get(10, TimeUnit.SECONDS);
            } catch (Exception ignored) {
                // l'échec est déjà dans la console
            }
        }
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
            if (store.claimReward(uuid, conf.getFullId(), System.currentTimeMillis())) {
                bus.sync(() -> pay(name, conf));
            }
        } catch (SQLException e) {
            if (attempt < ATTEMPTS) {
                later(() -> claim(uuid, conf, name, attempt + 1));
            } else {
                plugin.getLogger().log(Level.SEVERE, "Récompense du progrès " + conf.getFullId() + " non donnée à " + name + " : base injoignable", e);
            }
        }
    }

    /**
     * Récompense d'un progrès terminé, sur le fil principal. Une commande qui échoue ou vide n'empêche pas les
     * suivantes ni les messages.
     */
    private void pay(String name, ConfiguredAdvancement conf) {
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
        Player player = Bukkit.getPlayerExact(name);
        for (String msg : conf.getRewardMessages()) {
            if (msg != null && !msg.isEmpty() && player != null) {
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
