package org.Cry_Legende.sHProgress;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Le datapack qui cache les progrès du jeu : liste prise dans le jar du serveur, recettes laissées, seul ce qui change est écrit. */
class VanillaPackTest {

    private static final String NEVER = "{\"criteria\":{\"impossible\":{\"trigger\":\"minecraft:impossible\"}}}";
    private static final List<String> ENTRIES = List.of("story/root.json", "story/mine_stone.json", "nether/root.json", "adventure/kill_a_mob.json",
        "recipes/building_blocks/stone.json", "recipes/root.json");

    @TempDir
    Path work;

    private URLClassLoader loaderOverJar() throws IOException {
        Path jar = work.resolve("server.jar");
        try (OutputStream out = Files.newOutputStream(jar); ZipOutputStream zip = new ZipOutputStream(out)) {
            for (String entry : ENTRIES) {
                zip.putNextEntry(new ZipEntry("data/minecraft/advancement/" + entry));
                zip.write("{\"display\":{}}".getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            zip.putNextEntry(new ZipEntry("data/minecraft/loot_table/x.json"));
            zip.write("{}".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return new URLClassLoader(new URL[] {jar.toUri().toURL()}, null);
    }

    @Test
    void everyAdvancementButRecipesIsReplacedByAnImpossibleOne() throws IOException {
        Path dir = work.resolve("datapack");
        try (URLClassLoader loader = loaderOverJar()) {
            assertEquals(4, new VanillaPack(dir).update(new int[] {121, 0}, loader));
        }
        Path root = dir.resolve("data/minecraft/advancement");
        assertEquals(NEVER, Files.readString(root.resolve("story/root.json")));
        assertEquals(NEVER, Files.readString(root.resolve("adventure/kill_a_mob.json")));
        assertFalse(Files.exists(root.resolve("recipes")), "les recettes se débloquent comme avant");
        assertTrue(Files.readString(dir.resolve("pack.mcmeta")).contains("\"min_format\":[121,0]"));
    }

    @Test
    void onlyWhatChangesIsWrittenAndExtraFilesAreRemoved() throws IOException {
        Path dir = work.resolve("datapack");
        Path root = dir.resolve("data/minecraft/advancement");
        try (URLClassLoader loader = loaderOverJar()) {
            new VanillaPack(dir).update(new int[] {121, 0}, loader);
            Path kept = root.resolve("story/root.json");
            FileTime old = FileTime.fromMillis(1_000_000_000L);
            Files.setLastModifiedTime(kept, old);
            Files.writeString(root.resolve("story/disparu.json"), "{}");
            Files.createDirectories(root.resolve("ancien"));
            Files.writeString(root.resolve("ancien/x.json"), "{}");
            Files.writeString(root.resolve("story/mine_stone.json"), "autre chose");
            new VanillaPack(dir).update(new int[] {121, 0}, loader);
            assertEquals(old, Files.getLastModifiedTime(kept), "un fichier inchangé n'est pas réécrit");
            assertFalse(Files.exists(root.resolve("story/disparu.json")));
            assertFalse(Files.exists(root.resolve("ancien")));
            assertEquals(NEVER, Files.readString(root.resolve("story/mine_stone.json")));
        }
    }

    @Test
    void aServerWithoutKnownAdvancementsIsAnError() throws IOException {
        try (URLClassLoader empty = new URLClassLoader(new URL[0], null)) {
            assertThrows(IOException.class, () -> VanillaPack.gameAdvancements(empty));
        }
    }

    @Test
    void theOptionIsReadRawAndDefaultsToTrue() throws IOException {
        assertTrue(SHProgressBootstrap.hideVanilla(work));
        Files.writeString(work.resolve("config.yml"), "cacher-progres-vanilla: false\n");
        assertFalse(SHProgressBootstrap.hideVanilla(work));
        Files.writeString(work.resolve("config.yml"), "affichage:\n  rafraichissement-secondes: 10\n");
        assertTrue(SHProgressBootstrap.hideVanilla(work));
        Files.writeString(work.resolve("config.yml"), "ceci: [illisible\n");
        assertTrue(SHProgressBootstrap.hideVanilla(work));
    }
}
