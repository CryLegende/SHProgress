package org.Cry_Legende.sHProgress.tree;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * Textes que le plugin ajoute dans l'onglet (messages.yml, section « onglet ») : compte du joueur, premier du serveur,
 * progrès secrets. Lus à chaque chargement des arbres.
 */
public record Texts(String count, String first, String firstUndated, DateTimeFormatter date, String secretTitle, String secretNoHint, String secretIcon) {

    /** Espace insécable : un nombre ou une date n'est jamais coupé en bout de ligne. */
    static final char NO_BREAK = '\u00a0';

    /** « 5000 » écrit « 5 000 ». */
    public static String number(int value) {
        String digits = Integer.toString(value);
        StringBuilder out = new StringBuilder(digits.length() + 3);
        for (int i = 0; i < digits.length(); i++) {
            if (i > 0 && (digits.length() - i) % 3 == 0 && digits.charAt(i - 1) != '-') {
                out.append(NO_BREAK);
            }
            out.append(digits.charAt(i));
        }
        return out.toString();
    }

    String countLine(int count, int total) {
        return count().replace("%compte%", number(count)).replace("%total%", number(total));
    }

    String firstLine(First known) {
        if (known.at() <= 0) {
            return firstUndated().replace("%joueur%", known.name());
        }
        // la date reste avec le mot qui la précède (« le 23/12/2026 »)
        return first().replace("%joueur%", known.name()).replace(" %date%", NO_BREAK + "%date%")
            .replace("%date%", date().format(Instant.ofEpochMilli(known.at()).atZone(ZoneId.systemDefault())));
    }
}
