package org.Cry_Legende.sHProgress.data;

import org.Cry_Legende.sHProgress.tree.ConfiguredAdvancement;
import org.Cry_Legende.sHProgress.tree.Counter;
import org.Cry_Legende.sHProgress.tree.ObjectiveIndex;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Coût d'un événement de jeu : recherche du progrès, compteur, gain noté. Affiche les nanosecondes par événement. */
class EventCostTest {

    private static final String[] NAMES = {"COAL_ORE", "IRON_ORE", "DIAMOND_ORE", "NETHERRACK", "STONE", "COBBLESTONE", "DIRT", "GRASS_BLOCK",
        "OAK_LOG", "SAND", "GRAVEL", "ANDESITE", "DIORITE", "GRANITE", "DEEPSLATE", "OBSIDIAN"};

    private static ConfiguredAdvancement advancement(String id, String value, int amount) {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("type", "blockbreak");
        yaml.set("value", value);
        yaml.set("amount", amount);
        return new ConfiguredAdvancement("tree", id, yaml);
    }

    @Test
    void oneMillionBlockBreaks() {
        List<ConfiguredAdvancement> all = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            all.add(advancement("p" + i, NAMES[i % NAMES.length] + "," + NAMES[(i * 7 + 3) % NAMES.length], 1_000_000));
        }
        all.add(advancement("tout", "any", 1_000_000));
        ObjectiveIndex index = ObjectiveIndex.build(all, true);
        PlayerProgress player = new PlayerProgress(UUID.randomUUID(), "Test");
        player.setCounters(new Counters());
        String[] events = new String[4096];
        Random random = new Random(42);
        for (int i = 0; i < events.length; i++) {
            events[i] = random.nextInt(10) == 0 ? "UNKNOWN_BLOCK_" + (i % 5) : NAMES[random.nextInt(NAMES.length)];
        }

        long counted = 0;
        long finished = 0;
        for (int round = 0; round < 2; round++) {
            long start = System.nanoTime();
            int total = round == 0 ? 300_000 : 1_000_000;
            for (int i = 0; i < total; i++) {
                for (ConfiguredAdvancement target : index.get(events[i & 4095])) {
                    // même chemin que ProgressService.gain, sans le joueur ni les arbres
                    Counter counter = target.getCounter();
                    if (player.counters().get(counter.id()) >= counter.cap()) {
                        continue;
                    }
                    long change = player.count(counter.id(), 1, counter.cap());
                    for (ConfiguredAdvancement tier : counter.tiers()) {
                        if (Counters.before(change) < tier.getAmount() && Counters.after(change) >= tier.getAmount()) {
                            finished++;
                        }
                    }
                    counted++;
                }
            }
            long elapsed = System.nanoTime() - start;
            if (round == 1) {
                System.out.printf("[SHProgress] %d événements (3,5 progrès touchés en moyenne) : %.1f ns par événement%n", total, (double) elapsed / total);
                // marge très large : le but est de voir l'ordre de grandeur, pas de faire échouer une machine chargée
                assertTrue((double) elapsed / total < 5_000, "un événement coûte moins de 5 µs");
            }
        }
        assertTrue(counted > 0 && finished < 25);
    }
}
