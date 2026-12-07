package org.Cry_Legende.sHProgress.tree;

import java.util.Locale;

/**
 * Identifiants du jeu à partir des noms écrits dans les arbres : minuscules, et tout caractère qu'un identifiant ne
 * peut pas porter (espace, accent...) est écrit « _ » + son code en hexadécimal + « _ ». Le résultat ne dépend que du
 * nom : il est le même à chaque chargement.
 */
final class ResourceIds {

    private ResourceIds() {
    }

    static boolean allowed(char c) {
        return (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '-' || c == '.' || c == '/';
    }

    /** Vrai si le nom, une fois en minuscules, est déjà un chemin valide. */
    static boolean valid(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        for (int i = 0; i < lower.length(); i++) {
            if (!allowed(lower.charAt(i))) {
                return false;
            }
        }
        return !lower.isEmpty();
    }

    static String path(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        StringBuilder out = new StringBuilder(lower.length());
        lower.codePoints().forEach(cp -> {
            if (cp < 128 && allowed((char) cp)) {
                out.append((char) cp);
            } else {
                out.append('_').append(Integer.toHexString(cp)).append('_');
            }
        });
        return out.length() == 0 ? "_" : out.toString();
    }
}
