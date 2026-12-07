package org.Cry_Legende.sHProgress.data;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.Cry_Legende.sHProgress.data.ProgressStore.Gain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiPredicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Reprise des fichiers playerdata/ : tout ou rien, vérifiée, relançable. */
class LegacyImportTest {

    private static final BiPredicate<String, Integer> DONE_AT_10 = (id, value) -> value >= 10;

    private HikariDataSource pool;
    private ProgressStore store;
    @TempDir
    Path data;
    private final UUID first = UUID.randomUUID();
    private final UUID second = UUID.randomUUID();

    @BeforeEach
    void setUp() throws Exception {
        HikariConfig hikari = new HikariConfig();
        hikari.setJdbcUrl("jdbc:h2:mem:shl" + UUID.randomUUID().toString().replace("-", "") + ";MODE=MariaDB;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        hikari.setDriverClassName("org.h2.Driver");
        hikari.setMaximumPoolSize(4);
        pool = new HikariDataSource(hikari);
        store = new ProgressStore(pool);
        store.createTables();
    }

    @AfterEach
    void tearDown() {
        pool.close();
    }

    private Path player(UUID uuid, String yaml) throws IOException {
        Path folder = data.resolve("playerdata");
        Files.createDirectories(folder);
        Path file = folder.resolve(uuid + ".yml");
        Files.writeString(file, yaml, StandardCharsets.UTF_8);
        return file;
    }

    private void twoPlayers() throws IOException {
        player(first, "progress:\n  tree/a: 5\n  tree/b: 10\n  tree/c: 0\n");
        player(second, "progress:\n  tree/a: 10\n");
        Files.writeString(data.resolve("migration-customadvancements.txt"), "fait", StandardCharsets.UTF_8);
    }

    @Test
    void importsVerifiesThenDeletesTheFiles() throws Exception {
        twoPlayers();
        LegacyImport.Result result = LegacyImport.run(data, store, DONE_AT_10, 1L);
        assertNotNull(result);
        assertEquals(2, result.players());
        assertEquals(3, result.rows());
        assertEquals(2, result.rewards());
        assertEquals(2, result.files());
        assertEquals(Map.of("tree/a", 5, "tree/b", 10), store.load(first));
        assertEquals(Map.of("tree/a", 10), store.load(second));
        assertFalse(store.claimReward(first, "tree/b", 2L), "récompense déjà marquée");
        assertFalse(Files.exists(data.resolve("playerdata")));
        assertFalse(Files.exists(data.resolve("migration-customadvancements.txt")));
    }

    @Test
    void anUnreadableFileWritesNothingAndKeepsEveryFile() throws Exception {
        twoPlayers();
        Path broken = player(UUID.randomUUID(), "progress: [pas fermé\n  tree/a: 3\n");
        assertThrows(LegacyImport.Failure.class, () -> LegacyImport.run(data, store, DONE_AT_10, 1L));
        assertTrue(store.load(first).isEmpty());
        assertTrue(store.load(second).isEmpty());
        assertTrue(Files.exists(broken));
        assertTrue(Files.exists(data.resolve("playerdata").resolve(first + ".yml")));
        assertTrue(Files.exists(data.resolve("migration-customadvancements.txt")));
    }

    @Test
    void aCounterThatIsNotANumberIsUnreadable() throws Exception {
        player(first, "progress:\n  tree/a: beaucoup\n");
        LegacyImport.Failure failure = assertThrows(LegacyImport.Failure.class, () -> LegacyImport.run(data, store, DONE_AT_10, 1L));
        assertTrue(failure.getMessage().contains(first + ".yml"));
        assertTrue(Files.exists(data.resolve("playerdata").resolve(first + ".yml")));
    }

    @Test
    void rerunAfterAPartialDeletionChangesNothing() throws Exception {
        twoPlayers();
        assertNotNull(LegacyImport.run(data, store, DONE_AT_10, 1L));
        // la suppression avait échoué pour un seul fichier : il est encore là
        player(second, "progress:\n  tree/a: 10\n");
        LegacyImport.Result again = LegacyImport.run(data, store, DONE_AT_10, 2L);
        assertEquals(1, again.players());
        assertEquals(1, again.rows());
        assertEquals(Map.of("tree/a", 5, "tree/b", 10), store.load(first));
        assertEquals(Map.of("tree/a", 10), store.load(second));
        assertFalse(Files.exists(data.resolve("playerdata")));
    }

    @Test
    void aDifferentValueAlreadyInTheBaseCancelsEverything() throws Exception {
        twoPlayers();
        store.add(second, Map.of("tree/a", new Gain(7, 10)));
        assertThrows(LegacyImport.Failure.class, () -> LegacyImport.run(data, store, DONE_AT_10, 1L));
        assertTrue(store.load(first).isEmpty(), "rien n'est écrit, même pour le joueur sans conflit");
        assertEquals(Map.of("tree/a", 7), store.load(second));
        assertTrue(Files.exists(data.resolve("playerdata").resolve(first + ".yml")));
        assertTrue(Files.exists(data.resolve("playerdata").resolve(second + ".yml")));
    }

    @Test
    void nothingToTakeOverIsNotAnError() throws Exception {
        assertNull(LegacyImport.run(data, store, DONE_AT_10, 1L));
        Files.createDirectories(data.resolve("playerdata"));
        assertNull(LegacyImport.run(data, store, DONE_AT_10, 1L));
        assertFalse(Files.exists(data.resolve("playerdata")), "dossier vide retiré");
    }

    @Test
    void otherFilesInTheFolderStayAndTheFolderWithThem() throws Exception {
        twoPlayers();
        Path note = data.resolve("playerdata").resolve("notes.txt");
        Files.writeString(note, "à garder", StandardCharsets.UTF_8);
        assertNotNull(LegacyImport.run(data, store, DONE_AT_10, 1L));
        assertTrue(Files.exists(note));
        assertFalse(Files.exists(data.resolve("playerdata").resolve(first + ".yml")));
    }
}
