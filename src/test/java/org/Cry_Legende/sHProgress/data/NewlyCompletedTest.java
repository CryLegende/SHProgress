package org.Cry_Legende.sHProgress.data;

import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import org.Cry_Legende.sHProgress.tab.PacketEnv;
import org.Cry_Legende.sHProgress.tree.ConfiguredAdvancement;
import org.Cry_Legende.sHProgress.tree.TreeLoader;
import org.Cry_Legende.sHProgress.tree.Trees;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Après un rechargement qui baisse une quantité : seuls les progrès que la nouvelle quantité termine sont récompensés. */
class NewlyCompletedTest {

    @TempDir
    Path folder;

    private Trees load(int amount) throws IOException {
        PacketEnv.install();
        Files.writeString(folder.resolve("t.yml"), "options:\n  display_name: T\nadvancements:\n  a:\n    type: impossible\n    amount: " + amount
            + "\n  b:\n    type: impossible\n    amount: 10\n", StandardCharsets.UTF_8);
        return new TreeLoader(Logger.getAnonymousLogger(),
            (name, warn) -> ItemStack.builder().type(ItemTypes.getByName("minecraft:" + name.toLowerCase(Locale.ROOT))).amount(1).build())
            .load(folder.toFile(), 100);
    }

    @Test
    void onlyWhatTheLowerAmountNowCompletes() throws IOException {
        Trees before = load(100);
        Trees now = load(50);
        Counters counters = Counters.of(Map.of("t/a", 60, "t/b", 10));
        List<ConfiguredAdvancement> found = ProgressService.newlyCompleted(counters, before, now);
        assertEquals(1, found.size());
        assertEquals("t/a", found.get(0).getFullId());
    }

    @Test
    void nothingForAProgressDoneBeforeOrStillOpen() throws IOException {
        Trees before = load(100);
        Trees now = load(50);
        assertTrue(ProgressService.newlyCompleted(Counters.of(Map.of("t/a", 100)), before, now).isEmpty());
        assertTrue(ProgressService.newlyCompleted(Counters.of(Map.of("t/a", 40)), before, now).isEmpty());
        assertTrue(ProgressService.newlyCompleted(new Counters(), before, now).isEmpty());
    }
}
