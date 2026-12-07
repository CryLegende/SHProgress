package org.Cry_Legende.sHProgress.tab;

import com.github.retrooper.packetevents.protocol.advancements.AdvancementProgress;
import com.github.retrooper.packetevents.resources.ResourceLocation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAdvancements;
import org.Cry_Legende.sHProgress.tree.Trees;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Les paquets : barre de n critères dont b faits, onglet silencieux, toast seulement à la fin d'un progrès. */
class TabPacketsTest {

    private static long done(AdvancementProgress progress) {
        return progress.getCriteria().values().stream().filter(c -> c.getObtainedTimestamp() != null).count();
    }

    @Test
    void barHasMaxCriteriaAndBarOfThemDone() {
        AdvancementProgress half = TabPackets.progress(100, 50);
        assertEquals(100, half.getCriteria().size());
        assertEquals(50, done(half));
        assertNotNull(half.getCriteria().get("0").getObtainedTimestamp());
        assertEquals(null, half.getCriteria().get("99").getObtainedTimestamp());
        assertEquals(1, TabPackets.progress(1, 1).getCriteria().size());
        assertEquals(0, done(TabPackets.progress(3, 0)));
        assertEquals(3, done(TabPackets.progress(3, 3)));
    }

    @Test
    void emptyAndFullBarsAreSharedBetweenPlayers() {
        assertSame(TabPackets.progress(100, 0), TabPackets.progress(100, -4));
        assertSame(TabPackets.progress(100, 100), TabPackets.progress(100, 150));
    }

    @Test
    void updatesCarryTheToastFlagOnlyWhenAsked() {
        ResourceLocation id = new ResourceLocation("shprogress", "t/a");
        Map<ResourceLocation, AdvancementProgress> changed = Map.of(id, TabPackets.progress(5, 5));
        WrapperPlayServerUpdateAdvancements silent = TabPackets.update(changed, false);
        WrapperPlayServerUpdateAdvancements toast = TabPackets.update(changed, true);
        assertFalse(silent.isShowAdvancements());
        assertTrue(toast.isShowAdvancements());
        assertFalse(toast.isReset());
        assertTrue(toast.getAddedAdvancements().isEmpty());
        assertTrue(toast.getRemovedAdvancements().isEmpty());
        assertEquals(changed, toast.getProgress());
    }

    @Test
    void removalNamesTheIdsAndShowsNothing() {
        ResourceLocation id = new ResourceLocation("shprogress", "t/a");
        WrapperPlayServerUpdateAdvancements packet = TabPackets.remove(Set.of(id));
        assertEquals(Set.of(id), packet.getRemovedAdvancements());
        assertFalse(packet.isShowAdvancements());
        assertFalse(packet.isReset());
        assertTrue(packet.getProgress().isEmpty());
    }

    @Test
    void emptyTreesGiveAnEmptySilentPacket() {
        WrapperPlayServerUpdateAdvancements packet = TabPackets.tabs(Trees.EMPTY.tabs().values(), Set.of(), node -> 0);
        assertTrue(packet.getAddedAdvancements().isEmpty());
        assertFalse(packet.isShowAdvancements());
    }
}
