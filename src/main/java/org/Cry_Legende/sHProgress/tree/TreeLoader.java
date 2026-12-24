package org.Cry_Legende.sHProgress.tree;

import com.github.retrooper.packetevents.protocol.advancements.Advancement;
import com.github.retrooper.packetevents.protocol.advancements.AdvancementDisplay;
import com.github.retrooper.packetevents.protocol.advancements.AdvancementHolder;
import com.github.retrooper.packetevents.protocol.advancements.AdvancementType;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.resources.ResourceLocation;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.Cry_Legende.socle.FichierConfig;
import org.Cry_Legende.socle.NomsJeu;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.FileConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * Lit les fichiers de trees/ et construit les arbres : progrès configurés, index par type d'objectif et modèle
 * d'onglet (progrès, titres, descriptions, icônes, positions) tel que le client le reçoit.
 */
public final class TreeLoader {

    /** Icône d'un objet du jeu, ou celle de la pierre (avec un avertissement) quand il est inconnu. */
    public interface Icons {

        ItemStack icon(String name, Consumer<String> warn);
    }

    public static final String NAMESPACE = "shprogress";
    private static final String ROOT = "root";
    /** Types d'objectif dont le mot-clé « any » compte pour tout nom de bloc, d'objet ou de créature. */
    private static final Set<String> TYPES_WITH_ANY = Set.of("blockbreak", "craftitem", "killentity");
    static final String GREEN = "§a";
    static final String PURPLE = "§5";
    // l'espace d'un nombre (« 5 000 ») ne doit pas couper une ligne
    private static final Pattern THOUSANDS = Pattern.compile("(?<=\\d) (?=\\d{3}(?!\\d))");

    private final Logger log;
    private final Icons icons;

    public TreeLoader(Logger log, Icons icons) {
        this.log = log;
        this.icons = icons;
    }

    /** État du chargement en cours. */
    private static final class Build {
        final Map<String, ConfiguredAdvancement> configured = new LinkedHashMap<>();
        final Map<String, Trees.Node> nodes = new LinkedHashMap<>();
        final Map<String, Trees.Tab> tabs = new LinkedHashMap<>();
        final Map<String, Integer> order = new HashMap<>();
        final Map<String, List<ConfiguredAdvancement>> byType = new HashMap<>();
        final Set<String> usedPaths = new HashSet<>();
        int count;
    }

    public Trees load(File treesFolder, int cap, Texts texts) {
        if (!treesFolder.isDirectory()) {
            log.severe("Le dossier 'trees' est introuvable. Impossible de charger les progrès.");
            return new Trees(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), cap, 0);
        }
        File[] files = treesFolder.listFiles((dir, name) -> name.toLowerCase(Locale.ROOT).endsWith(".yml"));
        if (files == null || files.length == 0) {
            log.info("Aucun fichier d'arbre (.yml) trouvé dans le dossier /trees/. Aucun progrès ne sera chargé.");
            return new Trees(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), cap, 0);
        }
        // ordre des fichiers fixe : l'ordre des onglets du client ne dépend pas du système de fichiers (« ordre » passe avant)
        Arrays.sort(files, java.util.Comparator.comparing(File::getName));
        Build build = new Build();
        for (File file : files) {
            loadTree(file, build, cap, texts);
        }
        return finish(build, cap);
    }

    private Trees finish(Build build, int cap) {
        Map<String, ConfiguredAdvancement> lower = new HashMap<>();
        for (ConfiguredAdvancement adv : build.configured.values()) {
            // putIfAbsent : à casse près, le premier progrès chargé l'emporte
            lower.putIfAbsent(adv.getFullId().toLowerCase(Locale.ROOT), adv);
        }
        Map<String, ObjectiveIndex> index = new HashMap<>();
        build.byType.forEach((type, list) -> index.put(type, ObjectiveIndex.build(list, TYPES_WITH_ANY.contains(type))));
        Map<String, Trees.Tab> tabs = new LinkedHashMap<>();
        build.tabs.values().stream().sorted(Comparator.comparingInt(tab -> build.order.get(tab.id()))).forEach(tab -> tabs.put(tab.id(), tab));
        Trees trees = new Trees(Collections.unmodifiableMap(build.configured), lower, Collections.unmodifiableMap(build.nodes),
            Collections.unmodifiableMap(tabs), index, cap, build.count);
        log.info("Chargement de " + build.nodes.size() + " progrès terminé pour " + build.tabs.size() + " arbres.");
        return trees;
    }

    private void loadTree(File file, Build build, int cap, Texts texts) {
        String tabId = file.getName().substring(0, file.getName().length() - ".yml".length());
        FileConfiguration config;
        try {
            config = FichierConfig.lire(file.toPath());
        } catch (IOException | InvalidConfigurationException e) {
            log.severe("trees/" + e.getMessage() + ". Cet onglet est ignoré.");
            return;
        }
        ConfigurationSection options = config.getConfigurationSection("options");
        if (options == null) {
            log.warning("Le fichier '" + file.getName() + "' n'a pas de section 'options'. L'onglet sera ignoré.");
            return;
        }

        List<ConfiguredAdvancement> pending = new ArrayList<>();
        ConfigurationSection section = config.getConfigurationSection("advancements");
        if (section != null) {
            for (String key : section.getKeys(false)) {
                ConfigurationSection advSection = section.getConfigurationSection(key);
                if (advSection == null) {
                    log.warning("Progrès '" + key + "' de l'arbre '" + tabId + "' ignoré : bloc invalide.");
                    continue;
                }
                if (!advSection.isSet("premier")) {
                    advSection.set("premier", options.getBoolean("premier", true));
                }
                ConfiguredAdvancement adv = new ConfiguredAdvancement(tabId, key, advSection,
                    problem -> log.warning("trees/" + file.getName() + " (advancements." + key + ") : " + problem + ". Ce progrès n'avancera pas seul."));
                checkNames(file.getName(), key, adv);
                pending.add(adv);
                build.configured.put(adv.getFullId(), adv);
            }
        }
        shareCounters(file.getName(), pending);
        Map<String, float[]> positions = layout(pending);

        String tabPath = path(tabId, "arbre", build);
        float[] rootPos = positions.getOrDefault(ROOT, new float[] {0, 0});
        ResourceLocation rootId = new ResourceLocation(NAMESPACE, unique(build, tabPath + "/" + ROOT));
        AdvancementDisplay rootDisplay = new AdvancementDisplay(
            legacy(options.getString("display_name", "Arbre de Progrès")),
            description(options.getString("description", ""), GREEN),
            icons.icon(options.getString("item", "OAK_SAPLING"), log::warning),
            AdvancementType.GOAL,
            background(options.getString("minecraft-gui-background", "textures/block/stone.png")),
            false, false, rootPos[0], rootPos[1]);
        Advancement rootAdvancement = new Advancement(null, rootDisplay, Criteria.requirements(1), false);
        AdvancementHolder rootHolder = new AdvancementHolder(rootId, rootAdvancement, rootPos[0], rootPos[1]);
        Trees.Node root = new Trees.Node(tabId, rootId, rootHolder);

        List<Trees.Node> tabNodes = new ArrayList<>();
        tabNodes.add(root);
        Map<String, Trees.Node> placed = new HashMap<>();
        placed.put(ROOT, root);
        int last;
        do {
            last = pending.size();
            Iterator<ConfiguredAdvancement> iterator = pending.iterator();
            while (iterator.hasNext()) {
                ConfiguredAdvancement conf = iterator.next();
                Trees.Node parent = placed.get(conf.getParentId());
                if (parent == null) {
                    continue;
                }
                float[] pos = positions.getOrDefault(conf.getId(), new float[] {1, 0});
                // l'identifiant d'un secret part au client : son nom dans le fichier dirait ce que c'est
                String name = conf.isSecret() ? "secret_" + tabNodes.size() : path(conf.getId(), "progrès", build);
                ResourceLocation id = new ResourceLocation(NAMESPACE, unique(build, tabPath + "/" + name));
                int max = conf.isSecret() ? 1 : CriteriaCap.max(conf.getAmount(), cap);
                Display display = new Display(conf, id, parent.id(), frame(conf.getFrameType()), icons.icon(conf.getDisplayItem(), log::warning),
                    conf.isSecret() ? icons.icon(texts.secretIcon(), log::warning) : null, max, pos[0], pos[1], texts);
                Trees.Node node = new Trees.Node(conf, tabId, id, build.count++, parent.index(), max, display);
                tabNodes.add(node);
                placed.put(conf.getId(), node);
                build.nodes.put(conf.getFullId(), node);
                if (conf.getCounterOf() == null) {
                    // un palier avance avec le compteur du premier : seul celui-ci est cherché par les évènements
                    build.byType.computeIfAbsent(conf.getType(), k -> new ArrayList<>()).add(conf);
                }
                iterator.remove();
            }
        } while (last > pending.size() && !pending.isEmpty());

        if (!pending.isEmpty()) {
            log.severe("Impossible de charger les progrès suivants pour l'arbre '" + tabId + "' (dépendances manquantes ou circulaires):");
            pending.forEach(adv -> log.severe("- " + adv.getId()));
        }

        Set<ResourceLocation> ids = new HashSet<>();
        for (Trees.Node node : tabNodes) {
            ids.add(node.id());
        }
        build.order.put(tabId, options.getInt("ordre", 0));
        build.tabs.put(tabId, new Trees.Tab(tabId, options.getString("afficher-si", ""), List.copyOf(tabNodes), Set.copyOf(ids)));
    }

    /** Les paliers (« compteur ») rejoignent le compteur de leur premier progrès. */
    private void shareCounters(String file, List<ConfiguredAdvancement> advancements) {
        Map<String, ConfiguredAdvancement> byId = new HashMap<>();
        advancements.forEach(adv -> byId.put(adv.getId(), adv));
        Map<ConfiguredAdvancement, List<ConfiguredAdvancement>> tiers = new LinkedHashMap<>();
        for (ConfiguredAdvancement adv : advancements) {
            if (adv.getCounterOf() == null) {
                continue;
            }
            ConfiguredAdvancement first = byId.get(adv.getCounterOf());
            if (first == null || first.getCounterOf() != null) {
                log.warning("trees/" + file + " (advancements." + adv.getId() + ".compteur) : « " + adv.getCounterOf()
                    + " » n'est pas un progrès de ce fichier, ou c'est lui-même un palier. Ce palier n'avancera pas.");
                continue;
            }
            tiers.computeIfAbsent(first, key -> new ArrayList<>(List.of(key))).add(adv);
        }
        tiers.forEach((first, list) -> {
            Counter shared = new Counter(first, list);
            list.forEach(adv -> adv.share(shared));
        });
    }

    /** Chemin d'identifiant du nom ; prévient dans la console quand il a dû être écrit autrement qu'en minuscules. */
    private String path(String name, String what, Build build) {
        String path = ResourceIds.path(name);
        if (!ResourceIds.valid(name)) {
            log.warning("Nom de " + what + " « " + name + " » impossible comme identifiant du jeu, écrit « " + path + " ».");
        }
        return path;
    }

    /** Un chemin encore inutilisé : deux noms qui donnent le même identifiant reçoivent un numéro. */
    private String unique(Build build, String path) {
        String candidate = path;
        for (int i = 2; !build.usedPaths.add(candidate); i++) {
            candidate = path + "_" + i;
        }
        if (!candidate.equals(path)) {
            log.warning("Identifiant « " + path + " » déjà pris par un autre nom, écrit « " + candidate + " ».");
        }
        return candidate;
    }

    // ------------------------------------------------------------------ textes

    /** Texte du fichier (« & » pour les couleurs) en composant. */
    static Component legacy(String text) {
        return LegacyComponentSerializer.legacySection().deserialize(colors(text));
    }

    /**
     * Description d'un progrès : la couleur du cadre devant chaque ligne, lignes jointes par un retour à la ligne.
     * Vide quand le texte l'est.
     */
    static Component description(String text, String frameColor) {
        String colored = THOUSANDS.matcher(colors(text)).replaceAll(String.valueOf(Texts.NO_BREAK));
        if (colored.isEmpty()) {
            return Component.empty();
        }
        StringBuilder joined = new StringBuilder();
        String[] lines = colored.split("\n");
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) {
                joined.append('\n');
            }
            joined.append(frameColor).append(lines[i]);
        }
        return LegacyComponentSerializer.legacySection().deserialize(joined.toString());
    }

    /** « &a » devient « §a » comme le faisait le jeu pour les codes couleur et de mise en forme. */
    static String colors(String text) {
        if (text == null) {
            return "";
        }
        char[] chars = text.toCharArray();
        for (int i = 0; i + 1 < chars.length; i++) {
            if (chars[i] == '&' && "0123456789AaBbCcDdEeFfKkLlMmNnOoRrXx".indexOf(chars[i + 1]) > -1) {
                chars[i] = '§';
                chars[i + 1] = Character.toLowerCase(chars[i + 1]);
            }
        }
        return new String(chars);
    }

    /**
     * Fond de l'onglet : « textures/block/x.png » devient l'identifiant d'asset « minecraft:block/x » (sans « textures/ »
     * ni « .png »).
     */
    static ResourceLocation background(String texture) {
        String namespace = "minecraft";
        String path = texture == null ? "" : texture.trim();
        int colon = path.indexOf(':');
        if (colon > 0) {
            namespace = path.substring(0, colon);
            path = path.substring(colon + 1);
        }
        if (path.startsWith("textures/")) {
            path = path.substring("textures/".length());
        }
        if (path.endsWith(".png")) {
            path = path.substring(0, path.length() - ".png".length());
        }
        if (path.isEmpty() || !ResourceIds.valid(namespace) || !ResourceIds.valid(path)) {
            return new ResourceLocation("minecraft", "block/stone");
        }
        return new ResourceLocation(namespace.toLowerCase(Locale.ROOT), path.toLowerCase(Locale.ROOT));
    }

    private static AdvancementType frame(String name) {
        try {
            return AdvancementType.valueOf(name);
        } catch (IllegalArgumentException e) {
            return AdvancementType.TASK;
        }
    }

    // ------------------------------------------------------------------ placement

    /**
     * Placement automatique : x = profondeur dans l'arbre, y = une ligne par feuille, chaque parent centré sur ses
     * enfants. Les coordonnées écrites dans le YML restent prioritaires.
     */
    static Map<String, float[]> layout(List<ConfiguredAdvancement> advancements) {
        Map<String, List<ConfiguredAdvancement>> children = new LinkedHashMap<>();
        for (ConfiguredAdvancement adv : advancements) {
            children.computeIfAbsent(adv.getParentId(), k -> new ArrayList<>()).add(adv);
        }
        Map<String, float[]> positions = new HashMap<>();
        place(ROOT, 0, children, positions, new float[] {0});
        for (ConfiguredAdvancement adv : advancements) {
            if (adv.getX() != null) {
                positions.put(adv.getId(), new float[] {adv.getX(), adv.getY()});
            }
        }
        return positions;
    }

    private static float place(String id, int depth, Map<String, List<ConfiguredAdvancement>> children, Map<String, float[]> positions, float[] nextRow) {
        if (positions.containsKey(id)) {
            return positions.get(id)[1];
        }
        positions.put(id, new float[] {depth, 0}); // protège contre les boucles
        List<ConfiguredAdvancement> kids = children.getOrDefault(id, List.of());
        float y;
        if (kids.isEmpty()) {
            y = nextRow[0]++;
        } else {
            float first = place(kids.get(0).getId(), depth + 1, children, positions, nextRow);
            float last = first;
            for (int i = 1; i < kids.size(); i++) {
                last = place(kids.get(i).getId(), depth + 1, children, positions, nextRow);
            }
            y = (first + last) / 2f;
        }
        positions.put(id, new float[] {depth, y});
        return y;
    }

    /**
     * Signale dans la console un bloc, un objet ou une créature inconnus dans « value » (faute de frappe, nom changé
     * par une mise à jour de Minecraft) : le progrès se charge quand même, cette valeur ne compte simplement jamais.
     */
    private void checkNames(String file, String key, ConfiguredAdvancement adv) {
        boolean entity = adv.getType().equals("killentity");
        if (!entity && !List.of("blockbreak", "blockplace", "craftitem", "consume").contains(adv.getType())) {
            return;
        }
        String where = "trees/" + file + " (advancements." + key + ".value)";
        for (String raw : adv.getValue().split(",")) {
            String name = raw.trim();
            if (name.isEmpty() || name.equalsIgnoreCase("any")) {
                continue;
            }
            if (entity) {
                NomsJeu.entite(name, log, where);
            } else {
                NomsJeu.materiau(name, log, where);
            }
        }
    }
}
