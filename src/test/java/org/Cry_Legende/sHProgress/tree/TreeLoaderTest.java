package org.Cry_Legende.sHProgress.tree;

import com.github.retrooper.packetevents.protocol.advancements.Advancement;
import com.github.retrooper.packetevents.protocol.advancements.AdvancementDisplay;
import com.github.retrooper.packetevents.protocol.advancements.AdvancementType;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.Cry_Legende.sHProgress.tab.PacketEnv;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Le modèle d'onglet construit à partir des fichiers d'arbre : identifiants, critères, barre plafonnée, textes, positions. */
class TreeLoaderTest {

    private static final String TREE = """
        options:
          display_name: "&6Mon arbre"
          description: "&eligne un\\n&eligne deux"
          item: OAK_SAPLING
          minecraft-gui-background: textures/block/dirt.png
          afficher-si: "%a% == b"
        advancements:
          premier:
            type: impossible
            amount: 5000
            display:
              name: "&aPremier"
              item: COAL
              description: "&7Faire\\n&7beaucoup"
              minecraft-gui-frame: CHALLENGE
              minecraft-toast: false
              x: 2
              y: 3
          second:
            type: impossible
            amount: 3
            requirements:
              a:
                type: advancement
                value: mon_arbre.premier
            display:
              name: "Second"
              item: IRON_INGOT
              description: "Texte brut\\nDeux"
          sans_parent:
            type: impossible
            amount: 1
            requirements:
              a:
                type: advancement
                value: mon_arbre.inconnu
        """;

    private final List<String> warnings = new ArrayList<>();
    private TreeLoader loader;
    @TempDir
    Path folder;

    @BeforeEach
    void setUp() {
        PacketEnv.install();
        Logger log = Logger.getAnonymousLogger();
        log.setUseParentHandlers(false);
        log.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                warnings.add(record.getLevel() + " " + record.getMessage());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        loader = new TreeLoader(log, (name, warn) -> ItemStack.builder().type(ItemTypes.getByName("minecraft:" + name.toLowerCase(Locale.ROOT))).amount(1).build());
    }

    private Trees load(String file, String content, int cap) throws IOException {
        Files.writeString(folder.resolve(file), content, StandardCharsets.UTF_8);
        return loader.load(folder.toFile(), cap, PacketEnv.TEXTS);
    }

    private static Advancement advancement(Trees.Node node) {
        return node.holder(0, null).getAdvancement();
    }

    @Test
    void identifiersCriteriaAndCappedBar() throws IOException {
        Trees trees = load("mon_arbre.yml", TREE, 100);
        assertEquals(1, trees.tabs().size());
        Trees.Tab tab = trees.tabs().get("mon_arbre");
        assertEquals("%a% == b", tab.showIf());
        assertEquals("shprogress:mon_arbre/root", tab.nodes().get(0).id().toString());
        Trees.Node first = trees.nodes().get("mon_arbre/premier");
        Trees.Node second = trees.nodes().get("mon_arbre/second");
        assertEquals("shprogress:mon_arbre/premier", first.id().toString());
        assertEquals(100, first.max(), "5000 sur un plafond de 100");
        assertEquals(100, advancement(first).getRequirements().size());
        assertEquals(List.of("0"), advancement(first).getRequirements().get(0));
        assertEquals(List.of("99"), advancement(first).getRequirements().get(99));
        assertEquals(3, second.max());
        assertEquals(3, advancement(second).getRequirements().size());
        assertEquals(first.id(), advancement(second).getParent());
        assertEquals(tab.nodes().get(0).id(), advancement(first).getParent());
        // la barre suit le compteur réel, jamais terminée avant
        assertEquals(50, trees.barOf("mon_arbre/premier", 2500));
        assertEquals(99, trees.barOf("mon_arbre/premier", 4999));
        assertEquals(100, trees.barOf("mon_arbre/premier", 5000));
        assertEquals(2, trees.nodeCount());
        assertEquals(0, first.index());
        assertEquals(1, second.index());
    }

    @Test
    void withoutCapTheBarHasOneCriterionPerUnit() throws IOException {
        Trees trees = load("mon_arbre.yml", TREE, CriteriaCap.fromConfig(0));
        assertEquals(5000, trees.nodes().get("mon_arbre/premier").max());
    }

    @Test
    void rootIsAGoalAlwaysDoneWithItsBackground() throws IOException {
        Trees trees = load("mon_arbre.yml", TREE, 100);
        Trees.Node root = trees.tabs().get("mon_arbre").nodes().get(0);
        assertTrue(root.isRoot());
        AdvancementDisplay display = advancement(root).getDisplay();
        assertEquals(AdvancementType.GOAL, display.getType());
        assertEquals("minecraft:block/dirt", display.getBackground().toString());
        assertFalse(display.isShowToast());
        assertFalse(display.isHidden());
        assertEquals(1, advancement(root).getRequirements().size());
        assertEquals("§6Mon arbre", LegacyComponentSerializer.legacySection().serialize(display.getTitle()));
        assertEquals(expected("§a§eligne un\n§a§eligne deux"), display.getDescription());
    }

    private static net.kyori.adventure.text.Component expected(String legacy) {
        return LegacyComponentSerializer.legacySection().deserialize(legacy);
    }

    private static String plain(net.kyori.adventure.text.Component component) {
        return LegacyComponentSerializer.legacySection().serialize(component);
    }

    @Test
    void descriptionCarriesTheFrameColourOnEveryLine() throws IOException {
        Trees trees = load("mon_arbre.yml", TREE, 100);
        AdvancementDisplay challenge = advancement(trees.nodes().get("mon_arbre/premier")).getDisplay();
        assertEquals(AdvancementType.CHALLENGE, challenge.getType());
        assertEquals(expected("§5§7Faire\n§5§7beaucoup\n§5§f0 §7/ 5\u00a0000"), challenge.getDescription());
        assertFalse(challenge.isShowToast());
        assertEquals("§aPremier", plain(challenge.getTitle()));
        AdvancementDisplay task = advancement(trees.nodes().get("mon_arbre/second")).getDisplay();
        assertEquals(AdvancementType.TASK, task.getType());
        assertTrue(task.isShowToast());
        assertEquals(expected("§aTexte brut\n§aDeux\n§a§f0 §7/ 3"), task.getDescription(), "la couleur du cadre devant chaque ligne");
        assertNull(task.getBackground());
        assertEquals(net.kyori.adventure.text.Component.empty(), TreeLoader.description("", "§a"));
    }

    private static void assertNull(Object value) {
        org.junit.jupiter.api.Assertions.assertNull(value);
    }

    @Test
    void positionsAreTheExplicitOnesOrPlacedAutomatically() throws IOException {
        Trees trees = load("mon_arbre.yml", TREE, 100);
        Trees.Node first = trees.nodes().get("mon_arbre/premier");
        assertEquals(2f, first.holder(0, null).getX());
        assertEquals(3f, first.holder(0, null).getY());
        assertEquals(2f, advancement(first).getDisplay().getX());
        Trees.Node second = trees.nodes().get("mon_arbre/second");
        assertEquals(2f, second.holder(0, null).getX(), "profondeur 2 sous le premier");
    }

    @Test
    void anAdvancementWithoutParentIsNotShownButStaysConfigured() throws IOException {
        Trees trees = load("mon_arbre.yml", TREE, 100);
        assertFalse(trees.nodes().containsKey("mon_arbre/sans_parent"));
        assertNotNull(trees.configured().get("mon_arbre/sans_parent"));
        assertTrue(warnings.stream().anyMatch(w -> w.startsWith("SEVERE") && w.contains("mon_arbre")));
    }

    @Test
    void namesThatAreNotIdentifiersAreEncodedAndReported() throws IOException {
        String tree = TREE.replace("premier:", "Premier Épais:").replace("mon_arbre.premier", "mon_arbre.Premier Épais");
        Trees trees = load("mon_arbre.yml", tree, 100);
        Trees.Node node = trees.nodes().get("mon_arbre/Premier Épais");
        assertEquals("shprogress:mon_arbre/premier_20__e9_pais", node.id().toString());
        assertTrue(warnings.stream().anyMatch(w -> w.contains("Premier Épais")));
    }

    @Test
    void colourCodesAndBackgrounds() {
        assertEquals("§aBonjour §lmonde & &z", TreeLoader.colors("&aBonjour &Lmonde & &z"));
        assertEquals("minecraft:block/x", TreeLoader.background("textures/block/x.png").toString());
        assertEquals("minecraft:block/stone", TreeLoader.background("").toString());
        assertEquals("autre:fond/y", TreeLoader.background("autre:textures/fond/y.png").toString());
    }
}
