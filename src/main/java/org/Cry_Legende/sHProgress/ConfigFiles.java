package org.Cry_Legende.sHProgress;

import org.Cry_Legende.socle.FichierConfig;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * Lecture stricte de config.yml et messages.yml : un fichier illisible lève une erreur au lieu de donner une
 * configuration vide en silence. Les options du jar absentes du fichier du serveur y sont ajoutées
 * ({@link FichierConfig}) et une clé encore absente prend la valeur de celui du jar.
 */
public final class ConfigFiles {

    /** Fichier de configuration illisible. */
    public static final class ReadError extends Exception {
        private final String file;

        ReadError(String file, Throwable cause) {
            super(cause);
            this.file = file;
        }

        public String file() {
            return file;
        }

        /** La ligne et le problème, sans le nom du fichier. */
        public String detail() {
            return getCause() == null || getCause().getMessage() == null ? String.valueOf(getCause()) : getCause().getMessage();
        }
    }

    private ConfigFiles() {
    }

    /**
     * Le fichier du dossier du plugin (créé depuis le jar s'il manque), complété des options nouvelles du jar, avec les
     * valeurs du jar par défaut.
     */
    public static YamlConfiguration read(JavaPlugin plugin, String name) throws ReadError {
        try {
            return FichierConfig.charger(plugin, name);
        } catch (InvalidConfigurationException e) {
            // FichierConfig ajoute le nom du fichier au message : la cause garde le texte de l'analyseur seul
            throw new ReadError(name, e.getCause() != null ? e.getCause() : e);
        } catch (IOException e) {
            throw new ReadError(name, e);
        }
    }

    /** Vérifie qu'un fichier YAML se lit sans erreur ; {@code label} est le nom affiché dans le message d'erreur. */
    public static void check(File file, String label) throws ReadError {
        try {
            FichierConfig.lire(file.toPath());
        } catch (InvalidConfigurationException e) {
            throw new ReadError(label, e.getCause() != null ? e.getCause() : e);
        } catch (IOException e) {
            throw new ReadError(label, e);
        }
    }

    /** La copie du jar seule. */
    public static YamlConfiguration bundled(JavaPlugin plugin, String name) {
        YamlConfiguration yaml = new YamlConfiguration();
        try (InputStream in = plugin.getResource(name)) {
            if (in != null) {
                yaml.load(new InputStreamReader(in, StandardCharsets.UTF_8));
            }
        } catch (IOException | InvalidConfigurationException e) {
            plugin.getLogger().warning("\"" + name + "\" du jar illisible : " + e.getMessage());
        }
        return yaml;
    }
}
