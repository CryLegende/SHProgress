package org.Cry_Legende.sHProgress.advancement;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** L'index par nom donne exactement les progrès que l'ancien parcours de tous les progrès du type donnait, dans le même ordre. */
class ObjectiveIndexTest {

    private static final String[] NAMES = {"COAL_ORE", "IRON_ORE", "DIAMOND_ORE", "NETHERRACK", "ZOMBIE", "SKELETON", "CARROTS", "DIRT"};

    private static ConfiguredAdvancement advancement(String id, String value) {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("type", "blockbreak");
        yaml.set("value", value);
        yaml.set("amount", 5);
        return new ConfiguredAdvancement("tree", id, yaml);
    }

    @Test
    void valuesAreSplitUppercasedAndStripped() {
        ConfiguredAdvancement adv = advancement("a", " coal_ore , minecraft:Iron_Ore,any ");
        assertEquals(java.util.Set.of("COAL_ORE", "IRON_ORE", "ANY"), adv.getValues());
        assertEquals("tree/a", adv.getFullId());
        assertEquals(null, adv.getParentFullId());
    }

    @Test
    void parentFullIdIsPrecomputed() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("type", "blockbreak");
        yaml.set("value", "COAL_ORE");
        yaml.set("requirements.r.type", "advancement");
        yaml.set("requirements.r.value", "tree.charbon");
        assertEquals("tree/charbon", new ConfiguredAdvancement("tree", "fer", yaml).getParentFullId());
    }

    @Test
    void indexMatchesTheLinearScanForBothKindsOfType() {
        Random random = new Random(7);
        for (int round = 0; round < 300; round++) {
            List<ConfiguredAdvancement> list = new ArrayList<>();
            int count = 1 + random.nextInt(8);
            for (int i = 0; i < count; i++) {
                StringBuilder value = new StringBuilder();
                int parts = 1 + random.nextInt(3);
                for (int p = 0; p < parts; p++) {
                    if (p > 0) {
                        value.append(random.nextBoolean() ? "," : " , ");
                    }
                    int pick = random.nextInt(NAMES.length + 2);
                    String name = pick < NAMES.length ? NAMES[pick] : pick == NAMES.length ? "any" : "minecraft:" + NAMES[random.nextInt(NAMES.length)].toLowerCase(Locale.ROOT);
                    value.append(name);
                }
                list.add(advancement("a" + i, value.toString()));
            }
            ObjectiveIndex withAny = ObjectiveIndex.build(list, true);
            ObjectiveIndex exact = ObjectiveIndex.build(list, false);
            List<String> probes = new ArrayList<>(List.of(NAMES));
            probes.add("STONE");
            probes.add("ANY");
            for (String probe : probes) {
                // l'ancien parcours : « any » accepte tout (sauf le nom ANY lui-même, qu'aucun bloc ne porte), sinon le nom exact
                List<ConfiguredAdvancement> expectedAny = new ArrayList<>();
                List<ConfiguredAdvancement> expectedExact = new ArrayList<>();
                for (ConfiguredAdvancement adv : list) {
                    if (adv.getValues().contains("ANY") || adv.getValues().contains(probe)) {
                        expectedAny.add(adv);
                    }
                    if (adv.getValues().contains(probe)) {
                        expectedExact.add(adv);
                    }
                }
                assertArrayEquals(expectedAny.toArray(), withAny.get(probe), "any, " + probe + ", tour " + round);
                assertArrayEquals(expectedExact.toArray(), exact.get(probe), "exact, " + probe + ", tour " + round);
            }
        }
    }

    @Test
    void emptyIndexFindsNothing() {
        assertEquals(0, ObjectiveIndex.empty().get("COAL_ORE").length);
    }
}
