package org.Cry_Legende.sHProgress.tree;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Ce que le plugin relève lui-même : nombres écrits par d'autres plugins, règles de comptage, zones. */
class ReadingTest {

    private final List<String> problems = new ArrayList<>();

    private Reading reading(String type, Object... options) {
        YamlConfiguration yaml = new YamlConfiguration();
        for (int i = 0; i < options.length; i += 2) {
            yaml.set((String) options[i], options[i + 1]);
        }
        return Reading.of(type, yaml, problems::add);
    }

    private static int value(Reading reading, Map<String, String> values) {
        return reading.value(placeholder -> values.getOrDefault(placeholder, placeholder));
    }

    @Test
    void numbersAsOtherPluginsWriteThem() {
        assertEquals(1234, Reading.number("1 234"));
        assertEquals(1234567, Reading.number("1,234,567"));
        assertEquals(1234567, Reading.number("§a1\u00a0234\u202f567"));
        assertEquals(12.5, Reading.number("&e12,5"));
        assertEquals(1, Reading.number("Yes"));
        assertEquals(1, Reading.number("oui"));
        assertEquals(0, Reading.number("false"));
        assertEquals(-3, Reading.number("-3"));
        for (String notANumber : new String[] {"", null, "Chargement...", "%shjobs_player_level_mineur%", "NaN", "Infinity", "N/A"}) {
            assertTrue(Double.isNaN(Reading.number(notANumber)), String.valueOf(notANumber));
        }
    }

    @Test
    void sumMaxAndCountRules() {
        String jobs = "%a%,%b%, %c%";
        Map<String, String> levels = Map.of("%a%", "12", "%b%", "3", "%c%", "10");
        assertEquals(25, value(reading("placeholder", "value", jobs), levels));
        assertEquals(12, value(reading("placeholder", "value", jobs, "calcul", "max"), levels));
        assertEquals(2, value(reading("placeholder", "value", jobs, "au-moins", 10), levels));
        assertEquals(1, value(reading("placeholder", "value", "%pose%", "egal", "playersit"), Map.of("%pose%", "PlayerSit")));
        assertEquals(0, value(reading("placeholder", "value", "%pose%", "egal", "playersit"), Map.of("%pose%", "")));
    }

    @Test
    void aValueThatIsNotReadyLeavesTheCounterAlone() {
        assertEquals(-1, value(reading("placeholder", "value", "%a%"), Map.of("%a%", "Chargement...")));
        assertEquals(-1, value(reading("placeholder", "value", "%a%"), Map.of()), "plugin absent : le placeholder reste tel quel");
        assertEquals(7, value(reading("placeholder", "value", "%a%,%b%"), Map.of("%a%", "7", "%b%", "…")), "les autres comptent");
        assertEquals(Integer.MAX_VALUE, value(reading("placeholder", "value", "%a%"), Map.of("%a%", "99999999999999")));
        assertEquals(0, value(reading("placeholder", "value", "%a%"), Map.of("%a%", "-4")));
    }

    @Test
    void aBoxTakesWholeBlocksAndASphereItsRadius() {
        Reading.Zone box = reading("zone", "value", "spawn -180 106 -53 -186 102 -63").zone();
        assertTrue(box.contains(-185.99, 102, -62.5));
        assertTrue(box.contains(-179.01, 106.9, -52.01), "le dernier bloc compte en entier");
        assertFalse(box.contains(-178.9, 103, -60));
        assertFalse(box.contains(-183, 101.9, -60));
        Reading.Zone sphere = reading("zone", "value", "spawn -74.5 45.5 -29.5 3.5").zone();
        assertEquals("spawn", sphere.world());
        assertTrue(sphere.contains(-72, 45, -30));
        assertFalse(sphere.contains(-70, 45, -30));
        assertEquals(1, reading("zone", "value", "spawn 0 0 0 2").seconds());
        assertTrue(problems.isEmpty());
    }

    @Test
    void unreadableOptionsAreReported() {
        assertNull(reading("zone", "value", "spawn 1 2"));
        assertNull(reading("zone", "value", "spawn a b c d"));
        assertNull(reading("zone", "value", "spawn 0 0 0 -1"));
        assertNull(reading("placeholder", "value", "superior_island_level"));
        assertEquals(4, problems.size());
        assertNull(reading("blockbreak", "value", "DIRT"));
        assertEquals(4, problems.size());
    }
}
