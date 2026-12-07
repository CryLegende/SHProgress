package org.Cry_Legende.sHProgress;

import io.papermc.paper.ServerBuildInfo;
import io.papermc.paper.plugin.bootstrap.BootstrapContext;
import io.papermc.paper.plugin.bootstrap.PluginBootstrap;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Exécuté avant le chargement des datapacks : cache les progrès du jeu (cacher-progres-vanilla) par un datapack écrit
 * dans le dossier du plugin.
 */
public final class SHProgressBootstrap implements PluginBootstrap {

    @Override
    public void bootstrap(BootstrapContext context) {
        var log = context.getLogger();
        Path dataDir = context.getDataDirectory();
        if (!hideVanilla(dataDir)) {
            return;
        }
        VanillaPack pack = new VanillaPack(dataDir.resolve("datapack"));
        try {
            int[] format = packFormat(log::warn);
            int written = pack.update(format);
            log.info("{} progrès du jeu cachés par le datapack (format {}.{}).", written, format[0], format[1]);
        } catch (IOException | RuntimeException e) {
            log.error("Datapack des progrès du jeu impossible à mettre à jour : {}", e.toString());
            // un datapack déjà écrit reste chargé ; sans lui, les progrès du jeu restent visibles
            if (!Files.exists(pack.dir().resolve("pack.mcmeta"))) {
                return;
            }
        }
        context.getLifecycleManager().registerEventHandler(LifecycleEvents.DATAPACK_DISCOVERY, event -> {
            try {
                event.registrar().discoverPack(pack.dir(), VanillaPack.NAME, c -> c.autoEnableOnServerStart(true));
            } catch (IOException e) {
                log.error("Datapack des progrès du jeu non chargé : {}", e.getMessage());
            }
        });
    }

    /** Valeur de cacher-progres-vanilla lue dans le config.yml du serveur : vraie quand le fichier ou la clé manque. */
    static boolean hideVanilla(Path dataDir) {
        Path file = dataDir.resolve("config.yml");
        if (!Files.isRegularFile(file)) {
            return true;
        }
        try {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.loadFromString(Files.readString(file, StandardCharsets.UTF_8));
            return yaml.getBoolean("cacher-progres-vanilla", true);
        } catch (IOException | InvalidConfigurationException e) {
            return true;
        }
    }

    private static int[] packFormat(java.util.function.Consumer<String> warn) {
        String version = null;
        try {
            version = ServerBuildInfo.buildInfo().minecraftVersionId();
        } catch (RuntimeException | LinkageError ignored) {
            // version inconnue : le premier version.json qui donne un format sert
        }
        int[] format = VanillaPack.serverPackFormat(version, warn);
        if (format != null) {
            return format;
        }
        warn.accept("Format des datapacks du serveur introuvable : 121.0 utilisé.");
        return new int[] {121, 0};
    }
}
