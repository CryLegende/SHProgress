package org.Cry_Legende.sHProgress.tree;

import com.github.retrooper.packetevents.protocol.advancements.AdvancementDisplay;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.Cry_Legende.sHProgress.tab.PacketEnv;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Compte du joueur, premier du serveur, paliers qui partagent un compteur, secrets et ordre des onglets. */
class TabContentTest {

    private static final String TIERS = """
        options:
          display_name: "Chasse"
        advancements:
          zombies:
            type: impossible
            amount: 5000
            display:
              name: "Tueur I"
              item: COAL
              description: "Tuez 5 000 zombies"
          zombies3:
            compteur: zombies
            amount: 500000
            premier: false
            display:
              name: "Tueur III"
              item: COAL
              description: "Tuez 500 000 zombies"
          zombies2:
            compteur: zombies
            amount: 50000
            requirements:
              a:
                type: advancement
                value: chasse.zombies
            display:
              name: "Tueur II"
              item: COAL
              description: "Tuez 50 000 zombies"
          perdu:
            compteur: inconnu
            amount: 3
        """;
    private static final String SECRETS = """
        options:
          display_name: "Secrets"
          ordre: 2
        advancements:
          houe_en_or:
            secret: true
            type: impossible
            amount: 10
            display:
              name: "Le vrai titre"
              item: IRON_INGOT
              description: "La vraie description"
              indice: "Un indice"
          sans_indice:
            secret: true
            type: impossible
            display:
              name: "Autre"
              item: IRON_INGOT
              description: "Autre description"
        """;

    private final List<String> warnings = new ArrayList<>();
    @TempDir
    Path folder;
    private Trees trees;

    @BeforeEach
    void load() throws IOException {
        PacketEnv.install();
        Files.writeString(folder.resolve("chasse.yml"), TIERS, StandardCharsets.UTF_8);
        Files.writeString(folder.resolve("a_secrets.yml"), SECRETS, StandardCharsets.UTF_8);
        Files.writeString(folder.resolve("vide.yml"), "options:\n  display_name: V\n  ordre: 1\n", StandardCharsets.UTF_8);
        Logger log = Logger.getAnonymousLogger();
        log.setUseParentHandlers(false);
        log.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                warnings.add(record.getMessage());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        trees = new TreeLoader(log, (name, warn) -> ItemStack.builder().type(ItemTypes.getByName("minecraft:" + name.toLowerCase(Locale.ROOT))).amount(1).build())
            .load(folder.toFile(), 10, PacketEnv.TEXTS);
    }

    private Trees.Node node(String id) {
        return trees.nodes().get(id);
    }

    private static AdvancementDisplay display(Trees.Node node, int written, First first) {
        return node.holder(written, first).getAdvancement().getDisplay();
    }

    private static String text(AdvancementDisplay display) {
        return PlainTextComponentSerializer.plainText().serialize(display.getDescription()).replace('\u00a0', ' ');
    }

    @Test
    void theRealCountIsWrittenUnderTheDescription() {
        assertEquals("Tuez 5 000 zombies\n0 / 5 000", text(display(node("chasse/zombies"), 0, null)));
        assertEquals("Tuez 5 000 zombies\n750 / 5 000", text(display(node("chasse/zombies"), 750, null)));
        assertEquals("Tuez 5 000 zombies\n5 000 / 5 000", text(display(node("chasse/zombies"), 5000, null)));
        assertTrue(PlainTextComponentSerializer.plainText().serialize(display(node("chasse/zombies"), 750, null).getDescription()).contains("5\u00a0000"),
            "un nombre n'est jamais coupé en bout de ligne");
        // la barre du jeu reste petite : 10 cases pour 5 000
        assertEquals(10, node("chasse/zombies").max());
        assertEquals(1, node("chasse/zombies").bar(750, 10));
        assertEquals(9, node("chasse/zombies").bar(4999, 10));
        assertEquals(10, node("chasse/zombies").bar(5000, 10));
    }

    @Test
    void theFirstPlayerIsNamedWithItsDateWhenKnown() {
        long at = LocalDate.of(2026, 12, 24).atTime(18, 30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        assertEquals("Tuez 5 000 zombies\n12 / 5 000\nPremier : Luchu_u, le 24/12/2026", text(display(node("chasse/zombies"), 12, new First("Luchu_u", at))));
        assertTrue(PlainTextComponentSerializer.plainText().serialize(display(node("chasse/zombies"), 12, new First("Luchu_u", at)).getDescription())
            .endsWith("Luchu_u, le\u00a024/12/2026"), "la date n'est jamais séparée de « le »");
        assertEquals("Tuez 5 000 zombies\n0 / 5 000\nPremier : Luchu_u", text(display(node("chasse/zombies"), 0, new First("Luchu_u", 0))));
        assertTrue(node("chasse/zombies").conf().keepsFirst());
        assertFalse(node("chasse/zombies3").conf().keepsFirst());
    }

    @Test
    void theTwoCommonLooksAreSharedUntilTheFirstPlayerChanges() {
        Trees.Node node = node("chasse/zombies");
        assertSame(node.holder(0, null), node.holder(0, null));
        assertSame(node.holder(5000, null), node.holder(5000, null));
        First first = new First("Luchu_u", 0);
        assertNotSame(node.holder(0, null), node.holder(0, first));
        assertSame(node.holder(0, first), node.holder(0, first));
    }

    @Test
    void aFinishedProgressNeverCarriesTheToastOption() {
        assertTrue(display(node("chasse/zombies"), 0, null).isShowToast());
        assertTrue(display(node("chasse/zombies"), 750, null).isShowToast());
        assertFalse(display(node("chasse/zombies"), 5000, null).isShowToast(), "Geyser montre un toast pour chaque progrès terminé qu'il reçoit");
    }

    @Test
    void tiersShareTheCounterOfTheFirst() {
        Counter counter = node("chasse/zombies").conf().getCounter();
        assertEquals("chasse/zombies", counter.id());
        assertEquals(500000, counter.cap());
        assertSame(counter, node("chasse/zombies2").conf().getCounter());
        assertSame(counter, node("chasse/zombies3").conf().getCounter());
        assertEquals(List.of("chasse/zombies", "chasse/zombies2", "chasse/zombies3"),
            java.util.Arrays.stream(counter.tiers()).map(ConfiguredAdvancement::getFullId).toList(), "du plus petit au plus grand");
        assertEquals(1, trees.tiered().length);
        assertEquals(3, trees.index.get("impossible").get("NONE").length, "le premier palier et les deux secrets, pas les autres paliers");
        assertTrue(warnings.stream().anyMatch(w -> w.contains("perdu.compteur") && w.contains("inconnu")));
        assertEquals(3, node("chasse/perdu").conf().getCounter().cap(), "un palier sans premier garde son propre compteur");
    }

    @Test
    void nothingTrueLeavesForASecretNotYetFound() {
        Trees.Node secret = node("a_secrets/houe_en_or");
        AdvancementDisplay hidden = display(secret, secret.written(4), null);
        assertEquals("???", PlainTextComponentSerializer.plainText().serialize(hidden.getTitle()));
        assertEquals("Un indice", text(hidden));
        assertEquals(ItemTypes.BOOK, hidden.getIcon().getType());
        assertEquals("shprogress:a_secrets/secret_1", secret.id().toString(), "l'identifiant ne dit rien non plus");
        assertEquals(1, secret.max(), "ni sa quantité");
        assertEquals(0, secret.bar(9, 10));
        assertEquals("Un indice\nPremier : Luchu_u", text(display(secret, 0, new First("Luchu_u", 0))));
        assertEquals("Un secret du serveur, à vous de le trouver.", text(display(node("a_secrets/sans_indice"), 0, null)));
    }

    @Test
    void aSecretShowsItsRealFaceOnceDone() {
        Trees.Node secret = node("a_secrets/houe_en_or");
        AdvancementDisplay revealed = secret.revealed(null).getAdvancement().getDisplay();
        assertEquals("Le vrai titre", PlainTextComponentSerializer.plainText().serialize(revealed.getTitle()));
        assertTrue(revealed.isShowToast());
        assertEquals("La vraie description\n10 / 10", text(revealed));
        assertEquals(ItemTypes.IRON_INGOT, revealed.getIcon().getType());
        assertEquals(10, secret.written(10));
        assertEquals("La vraie description\n10 / 10", text(display(secret, 10, null)));
        assertEquals(1, secret.bar(10, 10));
    }

    @Test
    void tabsFollowTheirOrderThenTheirFileName() {
        assertEquals(List.of("chasse", "vide", "a_secrets"), List.copyOf(trees.tabs().keySet()));
        assertEquals("chasse", trees.byRoot("shprogress:chasse/root").id());
        assertEquals(null, trees.byRoot("minecraft:story/root"));
    }

    @Test
    void numbersAreGroupedByThree() {
        assertEquals("0", Texts.number(0));
        assertEquals("999", Texts.number(999));
        assertEquals("1\u00a0000", Texts.number(1000));
        assertEquals("151\u00a0649\u00a0369", Texts.number(151649369));
    }
}
