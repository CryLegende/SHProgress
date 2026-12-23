package org.Cry_Legende.sHProgress.tree;

import com.github.retrooper.packetevents.protocol.advancements.Advancement;
import com.github.retrooper.packetevents.protocol.advancements.AdvancementDisplay;
import com.github.retrooper.packetevents.protocol.advancements.AdvancementHolder;
import com.github.retrooper.packetevents.protocol.advancements.AdvancementType;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.resources.ResourceLocation;
import net.kyori.adventure.text.Component;

/**
 * Ce que le client montre d'un progrès, sauf sa barre : titre, description, compte du joueur, premier du serveur, icône,
 * cadre et place. Les deux aspects communs à tous les joueurs (rien de fait, terminé) sont gardés prêts ; les autres se
 * construisent quand un joueur ouvre l'onglet.
 *
 * <p>Un progrès terminé part sans l'option de toast : le client Bedrock (Geyser) montre un toast pour chaque progrès
 * terminé qu'il reçoit avec elle, même dans un envoi silencieux.</p>
 */
public final class Display {

    private record Ready(First first, AdvancementHolder untouched, AdvancementHolder done) {
    }

    private final ConfiguredAdvancement conf;
    private final ResourceLocation id;
    private final ResourceLocation parent;
    private final AdvancementType type;
    private final ItemStack icon;
    private final ItemStack secretIcon;
    private final int max;
    private final float x;
    private final float y;
    private final Texts texts;
    private volatile Ready ready;

    Display(ConfiguredAdvancement conf, ResourceLocation id, ResourceLocation parent, AdvancementType type, ItemStack icon,
            ItemStack secretIcon, int max, float x, float y, Texts texts) {
        this.conf = conf;
        this.id = id;
        this.parent = parent;
        this.type = type;
        this.icon = icon;
        this.secretIcon = secretIcon;
        this.max = max;
        this.x = x;
        this.y = y;
        this.texts = texts;
    }

    /**
     * Le progrès tel que le voit un joueur : son compte, et le premier du serveur quand il est connu. Un secret pas
     * encore réussi n'a ni son titre ni sa description ni son icône : rien de vrai ne part au client.
     */
    AdvancementHolder holder(int count, First first) {
        boolean done = count >= conf.getAmount();
        if (count > 0 && !done) {
            return build(count, first, true, conf.isSecret());
        }
        Ready known = ready;
        if (known == null || known.first() != first) {
            known = new Ready(first, build(0, first, true, conf.isSecret()), build(conf.getAmount(), first, false, false));
            ready = known;
        }
        return done ? known.done() : known.untouched();
    }

    /** Un secret que le joueur vient de réussir, avec son vrai titre, juste avant son toast. */
    AdvancementHolder revealed(First first) {
        return build(conf.getAmount(), first, true, false);
    }

    private AdvancementHolder build(int count, First first, boolean toast, boolean hidden) {
        StringBuilder text = new StringBuilder(hidden ? secretText() : conf.getDescription());
        if (!hidden && conf.getAmount() > 1) {
            line(text, texts.countLine(count, conf.getAmount()));
        }
        if (first != null) {
            line(text, texts.firstLine(first));
        }
        AdvancementDisplay display = new AdvancementDisplay(
            TreeLoader.legacy(hidden ? texts.secretTitle() : conf.getDisplayName()),
            description(text.toString()),
            hidden ? secretIcon : icon,
            type, null, toast && conf.isToast(), false, x, y);
        return new AdvancementHolder(id, new Advancement(parent, display, Criteria.requirements(max), false), x, y);
    }

    private String secretText() {
        return conf.getHint().isBlank() ? texts.secretNoHint() : conf.getHint();
    }

    private Component description(String text) {
        return TreeLoader.description(text, type == AdvancementType.CHALLENGE ? TreeLoader.PURPLE : TreeLoader.GREEN);
    }

    private static void line(StringBuilder text, String added) {
        if (added.isBlank()) {
            return; // ligne vidée dans messages.yml : pas affichée
        }
        if (!text.isEmpty()) {
            text.append('\n');
        }
        text.append(added);
    }
}
