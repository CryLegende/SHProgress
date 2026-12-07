package org.Cry_Legende.sHProgress.data;

import org.Cry_Legende.sHProgress.data.ProgressStore.ImportResult;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.stream.Stream;

/**
 * Reprise des fichiers playerdata/ (une progression par joueur) dans la base, au démarrage. Tout ou rien : un fichier
 * illisible n'écrit rien ; la base reçoit les compteurs et les récompenses des progrès terminés en une transaction,
 * relue et comparée ligne par ligne aux fichiers avant d'être validée ; les fichiers ne sont supprimés qu'ensuite.
 * Relancée après une suppression qui n'a pas abouti, elle passe sans rien compter deux fois.
 */
public final class LegacyImport {

    /** Reprise impossible : la cause est dans le message, aucun fichier n'a été touché. */
    public static final class Failure extends Exception {

        public Failure(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** Ce qui a été repris, et les fichiers supprimés. */
    public record Result(int players, int rows, int rewards, int files) {
    }

    private LegacyImport() {
    }

    /**
     * @param dataFolder dossier du plugin (playerdata/ et le fichier de reprise de l'ancien système s'y trouvent)
     * @param completed  vrai si la valeur termine le progrès (identifiant, valeur) selon les arbres chargés
     * @return null quand il n'y a rien à reprendre
     */
    public static Result run(Path dataFolder, ProgressStore store, BiPredicate<String, Integer> completed, long now) throws Failure {
        Path folder = dataFolder.resolve("playerdata");
        Path marker = dataFolder.resolve("migration-customadvancements.txt");
        List<Path> files = new ArrayList<>();
        if (Files.isDirectory(folder)) {
            try (Stream<Path> list = Files.list(folder)) {
                list.filter(p -> Files.isRegularFile(p) && player(p) != null).sorted().forEach(files::add);
            } catch (IOException e) {
                throw new Failure("playerdata/ illisible : " + e.getMessage(), e);
            }
        }
        if (files.isEmpty()) {
            cleanUp(folder, marker, files);
            return null;
        }

        Map<UUID, Map<String, Integer>> data = new LinkedHashMap<>();
        for (Path file : files) {
            data.put(player(file), read(file));
        }

        ImportResult result;
        try {
            result = store.importProgress(data, completed, now);
        } catch (SQLException e) {
            throw new Failure("base de la progression : " + e.getMessage(), e);
        }
        int deleted = cleanUp(folder, marker, files);
        return new Result(result.players(), result.rows(), result.rewards(), deleted);
    }

    /** Joueur d'un fichier « <uuid>.yml », ou null pour tout autre fichier. */
    static UUID player(Path file) {
        String name = file.getFileName().toString();
        if (!name.endsWith(".yml")) {
            return null;
        }
        try {
            return UUID.fromString(name.substring(0, name.length() - ".yml".length()));
        } catch (IllegalArgumentException notAPlayer) {
            return null;
        }
    }

    private static Map<String, Integer> read(Path file) throws Failure {
        String label = "playerdata/" + file.getFileName();
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.loadFromString(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException | InvalidConfigurationException e) {
            throw new Failure(label + " illisible : " + firstLine(e.getMessage()), e);
        }
        Map<String, Integer> progress = new LinkedHashMap<>();
        ConfigurationSection section = yaml.getConfigurationSection("progress");
        if (section != null) {
            for (String key : section.getKeys(false)) {
                Object value = section.get(key);
                if (!(value instanceof Number number)) {
                    throw new Failure(label + " illisible : le compteur « " + key + " » n'est pas un nombre", null);
                }
                progress.put(key, number.intValue());
            }
        }
        return progress;
    }

    private static String firstLine(String message) {
        if (message == null) {
            return "erreur inconnue";
        }
        String text = message.replaceAll("\\s*\\R\\s*", " ").trim();
        return text.length() > 200 ? text.substring(0, 200) + "..." : text;
    }

    /**
     * Supprime les fichiers repris, les restes d'écriture, le dossier devenu vide et le fichier de reprise de l'ancien
     * système. Ce qui ne peut pas l'être reste en place : la reprise suivante passera sans rien changer.
     *
     * @return nombre de fichiers de joueurs supprimés
     */
    private static int cleanUp(Path folder, Path marker, List<Path> files) {
        int deleted = 0;
        for (Path file : files) {
            if (delete(file)) {
                deleted++;
            }
        }
        if (Files.isDirectory(folder)) {
            try (Stream<Path> list = Files.list(folder)) {
                list.filter(p -> p.getFileName().toString().endsWith(".yml.tmp")).forEach(LegacyImport::delete);
            } catch (IOException ignored) {
                // le dossier reste, il sera vidé au prochain démarrage
            }
            try (Stream<Path> rest = Files.list(folder)) {
                if (rest.findAny().isEmpty()) {
                    delete(folder);
                }
            } catch (IOException ignored) {
                // idem
            }
        }
        delete(marker);
        return deleted;
    }

    private static boolean delete(Path path) {
        try {
            return Files.deleteIfExists(path);
        } catch (IOException e) {
            return false;
        }
    }
}
