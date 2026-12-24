package org.Cry_Legende.sHProgress;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/** PlaceholderAPI, facultatif : sans lui un texte reste tel qu'il est écrit. Fil principal. */
public final class Papi {

    private static final Set<String> FAILED = ConcurrentHashMap.newKeySet();

    private Papi() {
    }

    public static String fill(Player player, String text) {
        if (text.indexOf('%') < 0 || !Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            return text;
        }
        return me.clip.placeholderapi.PlaceholderAPI.setPlaceholders(player, text);
    }

    /**
     * Comme {@link #test}, mais le placeholder en panne d'un autre plugin n'arrête ni l'affichage, ni les récompenses qui suivent :
     * la console le dit une fois par condition, et c'est {@code inFault} qui répond.
     */
    public static boolean test(Player player, String condition, boolean inFault) {
        try {
            return test(player, condition);
        } catch (RuntimeException | LinkageError e) {
            if (FAILED.add(condition)) {
                Logger.getLogger("SHProgress").log(Level.WARNING, "Condition « " + condition + " » illisible, un placeholder est en panne (signalé une seule fois)", e);
            }
            return inFault;
        }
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
