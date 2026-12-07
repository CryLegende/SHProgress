package org.Cry_Legende.sHProgress;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.net.JarURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Datapack qui remplace chaque progrès du jeu, sauf ceux des recettes, par un progrès sans affichage, sans parent et
 * qui ne se déclenche jamais : l'onglet du jeu disparaît, plus aucune annonce ni toast du jeu, et le livre de
 * recettes se débloque comme avant. La liste vient du jar du serveur lui-même, donc suit chaque version du jeu.
 */
final class VanillaPack {

    static final String NAME = "progres-vanilla";
    private static final String ADVANCEMENTS = "data/minecraft/advancement";
    // un progrès qui existe dans toutes les versions : sert à retrouver le jar du serveur
    private static final String KNOWN = ADVANCEMENTS + "/story/root.json";
    private static final String NEVER = "{\"criteria\":{\"impossible\":{\"trigger\":\"minecraft:impossible\"}}}";

    private final Path dir;

    VanillaPack(Path dir) {
        this.dir = dir;
    }

    Path dir() {
        return dir;
    }

    /**
     * Met le datapack à jour : seuls les fichiers qui changent sont écrits, ceux en trop sont supprimés.
     *
     * @return nombre de progrès remplacés
     */
    int update(int[] format) throws IOException {
        return update(format, serverClassLoader());
    }

    int update(int[] format, ClassLoader serverLoader) throws IOException {
        Set<String> paths = gameAdvancements(serverLoader);
        if (paths.isEmpty()) {
            throw new IOException("aucun progrès trouvé dans le jar du serveur");
        }
        writeIfChanged(dir.resolve("pack.mcmeta"), packMeta(format));
        Path root = dir.resolve(ADVANCEMENTS);
        for (String path : paths) {
            writeIfChanged(root.resolve(path), NEVER);
        }
        removeOthers(root, paths);
        return paths.size();
    }

    /** Chemins (sans extension ni dossier de départ) des progrès du jeu, hors recettes. */
    static Set<String> gameAdvancements(ClassLoader serverLoader) throws IOException {
        URL known = serverLoader.getResource(KNOWN);
        if (known == null) {
            throw new IOException(KNOWN + " introuvable dans le jar du serveur");
        }
        Set<String> paths = new TreeSet<>();
        URLConnection connection = known.openConnection();
        if (connection instanceof JarURLConnection jar) {
            try (FileSystem fs = FileSystems.newFileSystem(Path.of(jar.getJarFileURL().toURI()))) {
                collect(fs.getPath("/" + ADVANCEMENTS), paths);
            } catch (java.net.URISyntaxException e) {
                throw new IOException(e);
            }
        } else {
            // serveur lancé depuis un dossier de classes : le dossier des progrès est à côté du progrès connu
            Path file = Path.of(java.net.URI.create(known.toString()));
            collect(file.getParent().getParent(), paths);
        }
        return paths;
    }

    private static void collect(Path root, Set<String> paths) throws IOException {
        try (Stream<Path> walk = Files.walk(root)) {
            walk.filter(p -> p.toString().endsWith(".json") && Files.isRegularFile(p)).forEach(p -> {
                String relative = root.relativize(p).toString().replace('\\', '/');
                if (!relative.startsWith("recipes/")) {
                    paths.add(relative);
                }
            });
        }
    }

    private static void writeIfChanged(Path file, String content) throws IOException {
        if (Files.isRegularFile(file) && content.equals(Files.readString(file, StandardCharsets.UTF_8))) {
            return;
        }
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    private static void removeOthers(Path root, Set<String> keep) throws IOException {
        if (!Files.isDirectory(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : walk.sorted(java.util.Comparator.reverseOrder()).toList()) {
                if (p.equals(root)) {
                    continue;
                }
                if (Files.isDirectory(p)) {
                    try (Stream<Path> inside = Files.list(p)) {
                        if (inside.findAny().isEmpty()) {
                            Files.delete(p);
                        }
                    }
                } else if (!keep.contains(root.relativize(p).toString().replace('\\', '/'))) {
                    Files.delete(p);
                }
            }
        }
    }

    private static ClassLoader serverClassLoader() {
        return org.bukkit.Bukkit.class.getClassLoader();
    }

    /** Format des datapacks du serveur, lu dans le version.json de son jar : {majeur, mineur}, ou null s'il est introuvable. */
    static int[] serverPackFormat(String minecraftVersion, Consumer<String> warn) {
        try {
            Enumeration<URL> urls = serverClassLoader().getResources("version.json");
            int[] first = null;
            while (urls.hasMoreElements()) {
                URL url = urls.nextElement();
                try (InputStream in = url.openStream()) {
                    JsonElement parsed = JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8));
                    JsonObject version = parsed.getAsJsonObject();
                    JsonObject pack = version.getAsJsonObject("pack_version");
                    if (pack == null || !pack.has("data_major")) {
                        continue;
                    }
                    int[] format = {pack.get("data_major").getAsInt(), pack.has("data_minor") ? pack.get("data_minor").getAsInt() : 0};
                    if (minecraftVersion != null && version.has("id") && minecraftVersion.equals(version.get("id").getAsString())) {
                        return format;
                    }
                    if (first == null) {
                        first = format;
                    }
                } catch (IOException | RuntimeException ignored) {
                    // un autre version.json du classpath : on continue
                }
            }
            return first;
        } catch (IOException | RuntimeException e) {
            warn.accept("version.json du serveur illisible : " + e.getMessage());
            return null;
        }
    }

    static String packMeta(int[] format) {
        JsonArray version = new JsonArray();
        version.add(format[0]);
        version.add(format[1]);
        JsonObject meta = new JsonObject();
        meta.addProperty("description", "Progrès du jeu cachés (SHProgress)");
        meta.add("min_format", version);
        meta.add("max_format", version.deepCopy());
        JsonObject root = new JsonObject();
        root.add("pack", meta);
        return root.toString();
    }
}
