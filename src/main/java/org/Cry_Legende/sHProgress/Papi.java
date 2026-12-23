package org.Cry_Legende.sHProgress;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/** PlaceholderAPI, facultatif : sans lui un texte reste tel qu'il est écrit. Fil principal. */
public final class Papi {

    private Papi() {
    }

    public static String fill(Player player, String text) {
        if (text.indexOf('%') < 0 || !Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            return text;
        }
        return me.clip.placeholderapi.PlaceholderAPI.setPlaceholders(player, text);
    }

    /** Condition « A == B » ou « A != B » (placeholders du joueur, casse ignorée) ; absente ou illisible = vraie. */
    public static boolean test(Player player, String condition) {
        if (condition == null || condition.isBlank()) {
            return true;
        }
        boolean equals = condition.contains(" == ");
        String op = equals ? " == " : " != ";
        int at = condition.indexOf(op);
        if (at < 0) {
            return true;
        }
        String left = fill(player, condition.substring(0, at));
        String right = fill(player, condition.substring(at + op.length()));
        return left.trim().equalsIgnoreCase(right.trim()) == equals;
    }
}
