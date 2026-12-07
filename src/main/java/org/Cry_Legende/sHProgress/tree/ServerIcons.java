package org.Cry_Legende.sHProgress.tree;

import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemType;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import org.bukkit.Material;

import java.util.function.Consumer;

/** Icônes des progrès : l'objet du jeu écrit dans l'arbre, la pierre quand il est inconnu. */
public final class ServerIcons implements TreeLoader.Icons {

    @Override
    public ItemStack icon(String name, Consumer<String> warn) {
        Material material = Material.matchMaterial(name);
        if (material == null || !material.isItem()) {
            warn.accept("Objet inconnu '" + name + "', STONE utilisé à la place.");
            material = Material.STONE;
        }
        ItemType type = ItemTypes.getByName(material.getKey().toString());
        if (type == null) {
            type = ItemTypes.STONE;
        }
        return ItemStack.builder().type(type).amount(1).build();
    }
}
