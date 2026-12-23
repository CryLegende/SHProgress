package org.Cry_Legende.sHProgress.data;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.Cry_Legende.sHProgress.tree.First;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;

/**
 * Progression des joueurs en MariaDB, partagée par tous les serveurs (HikariCP et le pilote MariaDB viennent de
 * {@link org.Cry_Legende.sHProgress.SHProgressLoader}).
 *
 * <p>Toutes les méthodes bloquent : à appeler hors du fil principal et hors du fil du bus.</p>
 */
public class ProgressStore {

    public static final String PROGRESS = "shprogress_progress";
    public static final String REWARDS = "shprogress_rewards";
    public static final String FIRSTS = "shprogress_first";

    /** Gain en attente d'écriture : la somme ajoutée et la quantité qui termine le progrès (plafond). */
    public record Gain(int amount, int cap) {
    }

    /** Résultat de la reprise des fichiers : joueurs, lignes de progression et récompenses marquées. */
    public record ImportResult(int players, int rows, int rewards) {
    }

    /** Ce que la base sait d'un joueur à son arrivée. */
    public record Loaded(Map<String, Integer> progress, Set<String> rewarded) {
    }

    /** Relecture de la reprise différente de ce que les fichiers contiennent : rien n'est écrit. */
    public static final class ImportMismatch extends SQLException {

        public ImportMismatch(String message) {
            super(message);
        }
    }

    private final HikariDataSource pool;

    public ProgressStore(String url, String user, String password, int timeoutMs) {
        HikariConfig hikari = new HikariConfig();
        hikari.setPoolName("SHProgress");
        hikari.setJdbcUrl(url);
        hikari.setUsername(user);
        hikari.setPassword(password);
        hikari.setDriverClassName("org.mariadb.jdbc.Driver");
        hikari.addDataSourceProperty("connectTimeout", String.valueOf(timeoutMs));
        hikari.addDataSourceProperty("socketTimeout", String.valueOf(timeoutMs));
        hikari.setMaximumPoolSize(3);
        hikari.setMinimumIdle(1);
        hikari.setConnectionTimeout(timeoutMs);
        // le serveur démarre même si la base est absente : les lectures et écritures échouent alors une à une
        hikari.setInitializationFailTimeout(-1);
        hikari.setKeepaliveTime(60_000);
        this.pool = new HikariDataSource(hikari);
    }

    /** Pour les tests : une source de données déjà configurée. */
    ProgressStore(HikariDataSource pool) {
        this.pool = pool;
    }

    /** Crée les tables si elles manquent. Des tables déjà là ne demandent aucun droit CREATE à l'utilisateur. */
    public void createTables() throws SQLException {
        try (Connection c = pool.getConnection(); Statement st = c.createStatement()) {
            if (!exists(st, PROGRESS)) {
                st.executeUpdate("CREATE TABLE IF NOT EXISTS " + PROGRESS + " ("
                    + "uuid CHAR(36) NOT NULL, "
                    + "advancement VARCHAR(128) NOT NULL, "
                    + "progress INT NOT NULL DEFAULT 0, "
                    + "PRIMARY KEY (uuid, advancement)"
                    + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci");
            }
            if (!exists(st, REWARDS)) {
                st.executeUpdate("CREATE TABLE IF NOT EXISTS " + REWARDS + " ("
                    + "uuid CHAR(36) NOT NULL, "
                    + "advancement VARCHAR(128) NOT NULL, "
                    + "claimed_at BIGINT NOT NULL, "
                    + "PRIMARY KEY (uuid, advancement)"
                    + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci");
            }
            if (!exists(st, FIRSTS)) {
                // un progrès déjà terminé par quelqu'un n'a plus de premier à trouver : sa place est prise, sans nom. La table
                // ne reçoit son nom qu'une fois remplie : arrêtée au milieu, la création recommence au démarrage suivant
                String filling = FIRSTS + "_new";
                st.executeUpdate("DROP TABLE IF EXISTS " + filling);
                st.executeUpdate("CREATE TABLE " + filling + " ("
                    + "advancement VARCHAR(128) NOT NULL PRIMARY KEY, "
                    + "uuid CHAR(36) NULL, "
                    + "name VARCHAR(32) NULL, "
                    + "done_at BIGINT NOT NULL DEFAULT 0"
                    + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci");
                st.executeUpdate("INSERT INTO " + filling + " (advancement) SELECT DISTINCT advancement FROM " + REWARDS);
                st.executeUpdate("ALTER TABLE " + filling + " RENAME TO " + FIRSTS);
            }
        }
    }

    /** Premier joueur noté pour chaque progrès ({@link First#UNKNOWN} quand la place est prise sans que l'on sache par qui). */
    public Map<String, First> loadFirsts() throws SQLException {
        Map<String, First> firsts = new HashMap<>();
        try (Connection c = pool.getConnection(); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT advancement, name, done_at FROM " + FIRSTS)) {
            while (rs.next()) {
                String name = rs.getString(2);
                firsts.put(rs.getString(1), name == null || name.isBlank() ? First.UNKNOWN : new First(name, rs.getLong(3)));
            }
        }
        return firsts;
    }

    /**
     * Note le premier joueur d'un progrès, ou prend la place sans nom ({@code uuid} et {@code name} nuls). Vrai pour le
     * seul appel qui crée la ligne : deux joueurs qui terminent au même instant n'ont jamais la place tous les deux.
     */
    public boolean claimFirst(String advancement, UUID uuid, String name, long at) throws SQLException {
        try (Connection c = pool.getConnection();
             PreparedStatement ps = c.prepareStatement("INSERT IGNORE INTO " + FIRSTS + " (advancement, uuid, name, done_at) VALUES (?, ?, ?, ?)")) {
            ps.setString(1, advancement);
            ps.setString(2, uuid == null ? null : uuid.toString());
            ps.setString(3, name);
            ps.setLong(4, at);
            return ps.executeUpdate() == 1;
        }
    }

    /** Retire le nom du premier joueur d'un progrès ; la place reste prise, personne d'autre ne l'aura. */
    public void clearFirst(String advancement) throws SQLException {
        try (Connection c = pool.getConnection();
             PreparedStatement ps = c.prepareStatement("UPDATE " + FIRSTS + " SET uuid = NULL, name = NULL, done_at = 0 WHERE advancement = ?")) {
            ps.setString(1, advancement);
            ps.executeUpdate();
        }
    }

    private static boolean exists(Statement st, String table) {
        try (ResultSet rs = st.executeQuery("SELECT 1 FROM " + table + " LIMIT 1")) {
            return true;
        } catch (SQLException missing) {
            return false;
        }
    }

    /** Progression enregistrée du joueur : identifiant du progrès -> valeur (vide pour un nouveau joueur). */
    public Map<String, Integer> load(UUID uuid) throws SQLException {
        Map<String, Integer> progress = new HashMap<>();
        try (Connection c = pool.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT advancement, progress FROM " + PROGRESS + " WHERE uuid = ?")) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    progress.put(rs.getString(1), rs.getInt(2));
                }
            }
        }
        return progress;
    }

    /** Progression et récompenses déjà données du joueur, lues sur une seule connexion. */
    public Loaded loadPlayer(UUID uuid) throws SQLException {
        Map<String, Integer> progress = new HashMap<>();
        Set<String> rewarded = new HashSet<>();
        try (Connection c = pool.getConnection()) {
            try (PreparedStatement ps = c.prepareStatement("SELECT advancement, progress FROM " + PROGRESS + " WHERE uuid = ?")) {
                ps.setString(1, uuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        progress.put(rs.getString(1), rs.getInt(2));
                    }
                }
            }
            try (PreparedStatement ps = c.prepareStatement("SELECT advancement FROM " + REWARDS + " WHERE uuid = ?")) {
                ps.setString(1, uuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        rewarded.add(rs.getString(1));
                    }
                }
            }
        }
        return new Loaded(progress, rewarded);
    }

    /**
     * Ajoute des gains à la progression du joueur. Chaque ajout est une seule instruction atomique plafonnée à la
     * quantité du progrès : ce qu'un autre serveur a écrit entre-temps n'est jamais écrasé.
     */
    public void add(UUID uuid, Map<String, Gain> gains) throws SQLException {
        if (gains.isEmpty()) {
            return;
        }
        try (Connection c = pool.getConnection()) {
            c.setAutoCommit(false);
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + PROGRESS + " (uuid, advancement, progress) VALUES (?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE progress = GREATEST(LEAST(progress + ?, ?), 0)")) {
                for (Map.Entry<String, Gain> entry : gains.entrySet()) {
                    Gain gain = entry.getValue();
                    ps.setString(1, uuid.toString());
                    ps.setString(2, entry.getKey());
                    // première écriture : plafonnée comme les suivantes
                    ps.setInt(3, Math.max(0, Math.min(gain.amount(), gain.cap())));
                    ps.setInt(4, gain.amount());
                    ps.setInt(5, gain.cap());
                    ps.addBatch();
                }
                ps.executeBatch();
                c.commit();
            } catch (SQLException e) {
                c.rollback();
                throw e;
            }
        }
    }

    /**
     * Réserve la récompense d'un progrès pour le joueur. Vrai pour le seul serveur qui crée la ligne : c'est lui
     * qui la donne, tous les autres reçoivent faux.
     */
    public boolean claimReward(UUID uuid, String advancement, long now) throws SQLException {
        try (Connection c = pool.getConnection();
             PreparedStatement ps = c.prepareStatement("INSERT IGNORE INTO " + REWARDS + " (uuid, advancement, claimed_at) VALUES (?, ?, ?)")) {
            ps.setString(1, uuid.toString());
            ps.setString(2, advancement);
            ps.setLong(3, now);
            return ps.executeUpdate() == 1;
        }
    }

    /** Reprend une réservation de récompense dont le paiement n'a pas pu être fait : elle sera redonnée à la prochaine arrivée. */
    public void deleteReward(UUID uuid, String advancement) throws SQLException {
        try (Connection c = pool.getConnection();
             PreparedStatement ps = c.prepareStatement("DELETE FROM " + REWARDS + " WHERE uuid = ? AND advancement = ?")) {
            ps.setString(1, uuid.toString());
            ps.setString(2, advancement);
            ps.executeUpdate();
        }
    }

    /**
     * Reprend la progression des fichiers playerdata/ (joueur -> progrès -> valeur) en une seule transaction : chaque
     * compteur positif est ajouté s'il manque, chaque progrès terminé est marqué comme déjà récompensé, puis tout est
     * relu dans la même transaction et comparé ligne par ligne au contenu des fichiers. Une ligne manquante ou une
     * valeur inférieure à celle du fichier annule tout. Relancée après une suppression qui n'a pas abouti, la reprise
     * passe : les lignes déjà là sont égales, ou supérieures si le joueur a joué depuis.
     *
     * @param completed vrai si la valeur termine le progrès (identifiant, valeur)
     * @throws ImportMismatch si la base ne contient pas au moins ce que les fichiers contiennent
     */
    public ImportResult importProgress(Map<UUID, Map<String, Integer>> data, BiPredicate<String, Integer> completed, long now) throws SQLException {
        int players = 0;
        int rows = 0;
        int rewards = 0;
        try (Connection c = pool.getConnection()) {
            c.setAutoCommit(false);
            try {
                try (PreparedStatement progress = c.prepareStatement("INSERT IGNORE INTO " + PROGRESS + " (uuid, advancement, progress) VALUES (?, ?, ?)");
                     PreparedStatement reward = c.prepareStatement("INSERT IGNORE INTO " + REWARDS + " (uuid, advancement, claimed_at) VALUES (?, ?, ?)")) {
                    for (Map.Entry<UUID, Map<String, Integer>> player : data.entrySet()) {
                        for (Map.Entry<String, Integer> entry : player.getValue().entrySet()) {
                            if (entry.getValue() == null || entry.getValue() <= 0) {
                                continue;
                            }
                            progress.setString(1, player.getKey().toString());
                            progress.setString(2, entry.getKey());
                            progress.setInt(3, entry.getValue());
                            progress.addBatch();
                            if (completed.test(entry.getKey(), entry.getValue())) {
                                reward.setString(1, player.getKey().toString());
                                reward.setString(2, entry.getKey());
                                reward.setLong(3, now);
                                reward.addBatch();
                            }
                        }
                        progress.executeBatch();
                        reward.executeBatch();
                    }
                }
                // relecture dans la même transaction, ligne par ligne
                for (Map.Entry<UUID, Map<String, Integer>> player : data.entrySet()) {
                    String uuid = player.getKey().toString();
                    Map<String, Integer> stored = new HashMap<>();
                    Set<String> rewarded = new HashSet<>();
                    try (PreparedStatement ps = c.prepareStatement("SELECT advancement, progress FROM " + PROGRESS + " WHERE uuid = ?")) {
                        ps.setString(1, uuid);
                        try (ResultSet rs = ps.executeQuery()) {
                            while (rs.next()) {
                                stored.put(rs.getString(1), rs.getInt(2));
                            }
                        }
                    }
                    try (PreparedStatement ps = c.prepareStatement("SELECT advancement FROM " + REWARDS + " WHERE uuid = ?")) {
                        ps.setString(1, uuid);
                        try (ResultSet rs = ps.executeQuery()) {
                            while (rs.next()) {
                                rewarded.add(rs.getString(1));
                            }
                        }
                    }
                    boolean any = false;
                    for (Map.Entry<String, Integer> entry : player.getValue().entrySet()) {
                        if (entry.getValue() == null || entry.getValue() <= 0) {
                            continue;
                        }
                        any = true;
                        Integer found = stored.get(entry.getKey());
                        if (found == null) {
                            throw new ImportMismatch("ligne manquante en base : " + uuid + " " + entry.getKey());
                        }
                        if (found < entry.getValue()) {
                            throw new ImportMismatch("valeur inférieure en base pour " + uuid + " " + entry.getKey()
                                + " : fichier " + entry.getValue() + ", base " + found);
                        }
                        rows++;
                        if (completed.test(entry.getKey(), entry.getValue())) {
                            if (!rewarded.contains(entry.getKey())) {
                                throw new ImportMismatch("récompense manquante en base : " + uuid + " " + entry.getKey());
                            }
                            rewards++;
                        }
                    }
                    if (any) {
                        players++;
                    }
                }
                c.commit();
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            }
        }
        return new ImportResult(players, rows, rewards);
    }

    public void close() {
        pool.close();
    }
}
