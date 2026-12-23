package org.Cry_Legende.sHProgress.tab;

import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import com.github.retrooper.packetevents.resources.ResourceLocation;
import com.github.retrooper.packetevents.protocol.advancements.AdvancementHolder;
import com.github.retrooper.packetevents.protocol.advancements.AdvancementProgress;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAdvancements;
import org.Cry_Legende.sHProgress.tree.TreeLoader;
import org.Cry_Legende.sHProgress.tree.Trees;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.ToIntFunction;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Taille des paquets pour un client 26.3 : un arbre synthétique de 111 progrès et 1 332 critères au total (plafond de
 * 100 critères par progrès). Les tailles sont affichées ; les valeurs réelles dépendent des arbres du serveur.
 */
class PacketSizeTest {

    @TempDir
    Path folder;

    private Trees tree() throws IOException {
        StringBuilder yaml = new StringBuilder("options:\n  display_name: \"&6Essai\"\n  item: OAK_SAPLING\n  description: \"&eUn arbre\\n&epour mesurer\"\nadvancements:\n");
        int[] amounts = new int[111];
        for (int i = 0; i < 111; i++) {
            amounts[i] = i < 62 ? 1 : i < 102 ? 10 : i < 110 ? 100 : 70;
        }
        for (int i = 0; i < amounts.length; i++) {
            yaml.append("  prog_").append(i).append(":\n    type: impossible\n    amount: ").append(amounts[i]).append('\n');
            if (i > 0) {
                yaml.append("    requirements:\n      a:\n        type: advancement\n        value: essai.prog_").append(i / 4 == i ? 0 : (i - 1) / 4).append('\n');
            }
            yaml.append("    display:\n      name: \"&aProgrès numéro ").append(i).append("\"\n      item: COAL\n      description: \"&7Casser des blocs\\n&7pour avancer\"\n");
        }
        Files.writeString(folder.resolve("essai.yml"), yaml, StandardCharsets.UTF_8);
        PacketEnv.install();
        return new TreeLoader(Logger.getAnonymousLogger(),
            (name, warn) -> ItemStack.builder().type(ItemTypes.getByName("minecraft:" + name.toLowerCase(Locale.ROOT))).amount(1).build())
            .load(folder.toFile(), 100, PacketEnv.TEXTS);
    }

    @Test
    void fullTabAndSingleUpdates() throws IOException {
        Trees trees = tree();
        int criteria = trees.nodes().values().stream().mapToInt(Trees.Node::max).sum();
        assertEquals(1332, criteria);
        int empty = PacketEnv.size(whole(trees, node -> 0));
        int full = PacketEnv.size(whole(trees, node -> node.conf().getAmount()));
        Trees.Node big = trees.nodes().get("essai/prog_105");
        Trees.Node small = trees.nodes().get("essai/prog_70");
        assertEquals(100, big.max());
        assertEquals(10, small.max());
        int updateBig = update(big, 50, false);
        int updateBigDone = update(big, 100, true);
        int updateSmall = update(small, 5, false);
        System.out.printf("[SHProgress] paquet complet de l'onglet (111 progrès, 1332 critères) : %d octets barres vides, %d octets tout terminé%n", empty, full);
        System.out.printf("[SHProgress] mise à jour d'un progrès de 100 critères : %d octets (50/100), %d octets (terminé, avec toast)%n", updateBig, updateBigDone);
        System.out.printf("[SHProgress] mise à jour d'un progrès de 10 critères : %d octets%n", updateSmall);
        assertTrue(empty > 0 && full >= empty && updateBig > updateSmall);
    }

    private static int update(Trees.Node node, int bar, boolean toast) {
        Map<ResourceLocation, AdvancementProgress> changed = Map.of(node.id(), TabPackets.progress(node.max(), bar));
        return PacketEnv.size(toast ? TabPackets.toast(changed) : TabPackets.silent(List.of(), Set.of(), changed));
    }

    /** Tous les progrès, comme à l'arrivée d'un joueur. */
    private static WrapperPlayServerUpdateAdvancements whole(Trees trees, ToIntFunction<Trees.Node> count) {
        List<AdvancementHolder> added = new ArrayList<>();
        Map<ResourceLocation, AdvancementProgress> progress = new HashMap<>();
        for (Trees.Tab tab : trees.tabs().values()) {
            for (Trees.Node node : tab.nodes()) {
                int value = node.isRoot() ? 0 : count.applyAsInt(node);
                added.add(node.holder(value, null));
                progress.put(node.id(), TabPackets.progress(node.max(), node.bar(value, trees.cap())));
            }
        }
        return TabPackets.silent(added, Set.of(), progress);
    }
}
