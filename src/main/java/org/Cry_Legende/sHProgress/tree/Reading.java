package org.Cry_Legende.sHProgress.tree;

import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Ce qu'un progrès relève lui-même, sans attendre un évènement du jeu : des placeholders (type « placeholder ») ou la
 * présence du joueur dans un volume du monde (type « zone »).
 *
 * @param placeholders les placeholders de « value », vide pour une zone
 * @param rule         ce que l'on compte avec eux
 * @param target       texte cherché (« egal »)
 * @param atLeast      nombre à atteindre (« au-moins »)
 * @param zone         le volume, null pour des placeholders
 * @param condition    zone : condition de plus « A == B » (« si »), null sans condition
 * @param seconds      secondes entre deux relevés, 0 pour l'intervalle de config.yml
 */
public record Reading(List<String> placeholders, Rule rule, String target, double atLeast, Zone zone, String condition, int seconds) {

    /** Somme des valeurs, la plus grande, ou nombre de placeholders égaux à un texte ou arrivés à un nombre. */
    public enum Rule { SUM, MAX, EQUAL, AT_LEAST }

    /** Une boîte (deux coins, blocs entiers compris) ou une boule quand {@code radius} est positif. */
    public record Zone(String world, double x1, double y1, double z1, double x2, double y2, double z2, double radius) {

        public boolean contains(double x, double y, double z) {
            if (radius > 0) {
                double dx = x - x1;
                double dy = y - y1;
                double dz = z - z1;
                return dx * dx + dy * dy + dz * dz <= radius * radius;
            }
            return x >= x1 && x < x2 && y >= y1 && y < y2 && z >= z1 && z < z2;
        }
    }

    public static final String PLACEHOLDER = "placeholder";
    public static final String ZONE = "zone";
    private static final Pattern TOKEN = Pattern.compile("%[^%\\s]+%");
    private static final Pattern GROUPED = Pattern.compile("-?\\d{1,3}(,\\d{3})+(\\.\\d+)?");

    /** Le relevé d'un progrès, ou null pour un autre type ou des options illisibles (signalées par {@code warn}). */
    static Reading of(String type, ConfigurationSection config, Consumer<String> warn) {
        int seconds = Math.max(0, config.getInt("releve-secondes", 0));
        String value = config.getString("value", "");
        if (type.equals(ZONE)) {
            Zone zone = zone(value.trim().split("\\s+"));
            if (zone == null) {
                warn.accept("value : « monde x y z rayon » ou « monde x1 y1 z1 x2 y2 z2 » attendu, « " + value + " » trouvé");
                return null;
            }
            return new Reading(List.of(), Rule.SUM, null, 0, zone, config.getString("si"), Math.max(1, seconds));
        }
        if (!type.equals(PLACEHOLDER)) {
            return null;
        }
        List<String> placeholders = new ArrayList<>();
        Matcher matcher = TOKEN.matcher(value);
        while (matcher.find()) {
            placeholders.add(matcher.group());
        }
        if (placeholders.isEmpty()) {
            warn.accept("value : aucun placeholder %…% dans « " + value + " »");
            return null;
        }
        String target = config.getString("egal");
        Rule rule = target != null ? Rule.EQUAL : config.isSet("au-moins") ? Rule.AT_LEAST
            : "max".equalsIgnoreCase(config.getString("calcul")) ? Rule.MAX : Rule.SUM;
        return new Reading(List.copyOf(placeholders), rule, target, config.getDouble("au-moins"), null, null, seconds);
    }

    private static Zone zone(String[] parts) {
        if (parts.length != 5 && parts.length != 7) {
            return null;
        }
        double[] n = new double[parts.length - 1];
        try {
            for (int i = 0; i < n.length; i++) {
                n[i] = Double.parseDouble(parts[i + 1]);
            }
        } catch (NumberFormatException e) {
            return null;
        }
        if (n.length == 4) {
            return n[3] > 0 ? new Zone(parts[0], n[0], n[1], n[2], n[0], n[1], n[2], n[3]) : null;
        }
        // les deux coins sont des blocs : le second compte en entier
        return new Zone(parts[0], Math.min(n[0], n[3]), Math.min(n[1], n[4]), Math.min(n[2], n[5]),
            Math.max(n[0], n[3]) + 1, Math.max(n[1], n[4]) + 1, Math.max(n[2], n[5]) + 1, 0);
    }

    /**
     * Valeur des placeholders pour un joueur, ou -1 quand aucun ne donne de nombre (plugin absent, données pas encore
     * lues) : le compteur ne bouge alors pas.
     *
     * @param resolve remplace un placeholder par sa valeur pour ce joueur
     */
    public int value(UnaryOperator<String> resolve) {
        double total = 0;
        boolean any = rule == Rule.EQUAL;
        for (String placeholder : placeholders) {
            String text = resolve.apply(placeholder);
            if (rule == Rule.EQUAL) {
                total += text != null && text.trim().equalsIgnoreCase(target.trim()) ? 1 : 0;
                continue;
            }
            double number = number(text);
            if (Double.isNaN(number)) {
                continue;
            }
            any = true;
            switch (rule) {
                case MAX -> total = Math.max(total, number);
                case AT_LEAST -> total += number >= atLeast ? 1 : 0;
                default -> total += number;
            }
        }
        return any ? (int) Math.max(0, Math.min(Integer.MAX_VALUE, Math.floor(total))) : -1;
    }

    /** Nombre écrit dans un placeholder : couleurs, espaces et milliers ignorés, oui et non valent 1 et 0. NaN sinon. */
    static double number(String text) {
        if (text == null) {
            return Double.NaN;
        }
        String clean = text.replaceAll("[§&][0-9a-fk-orxA-FK-ORX]", "").replaceAll("[\\s\\u00a0\\u202f]", "").toLowerCase(Locale.ROOT);
        switch (clean) {
            case "oui", "yes", "true" -> {
                return 1;
            }
            case "non", "no", "false" -> {
                return 0;
            }
            default -> {
            }
        }
        clean = GROUPED.matcher(clean).matches() ? clean.replace(",", "") : clean.replace(',', '.');
        // un mot (« chargement… ») n'est pas un nombre ; NaN et Infinity non plus
        if (clean.isEmpty() || !(Character.isDigit(clean.charAt(0)) || clean.charAt(0) == '-')) {
            return Double.NaN;
        }
        try {
            return Double.parseDouble(clean);
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }
}
