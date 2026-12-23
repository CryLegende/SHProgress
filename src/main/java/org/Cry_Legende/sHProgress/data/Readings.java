package org.Cry_Legende.sHProgress.data;

import org.Cry_Legende.sHProgress.Papi;
import org.Cry_Legende.sHProgress.SHProgress;
import org.Cry_Legende.sHProgress.tree.Counter;
import org.Cry_Legende.sHProgress.tree.Reading;
import org.Cry_Legende.sHProgress.tree.Trees;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.logging.Level;

/**
 * Progrès que le plugin relève lui-même : placeholders et zones ({@link Reading}). Tout se passe sur le fil principal.
 * Chaque joueur est regardé une fois par seconde, un vingtième des joueurs par tick : une zone l'est à chaque fois, un
 * placeholder seulement quand son intervalle est écoulé. Un compteur fini, ou dont le parent ne l'est pas, n'est pas lu.
 */
public final class Readings {

    private static final int TICKS = 20;

    private final SHProgress plugin;
    private final ProgressService service;
    private List<PlayerProgress> turn = List.of();
    private long ticks;
    // compteurs dont le relevé a déjà échoué : signalés une seule fois
    private final Set<String> failed = new HashSet<>();

    Readings(SHProgress plugin, ProgressService service) {
        this.plugin = plugin;
        this.service = service;
    }

    /** Un tick : la part des joueurs dont c'est le tour. */
    public void tick() {
        int slice = (int) (ticks % TICKS);
        long second = ticks++ / TICKS;
        if (slice == 0) {
            turn = new ArrayList<>();
            service.online().forEach(turn::add);
        }
        for (int i = turn.size() * slice / TICKS; i < turn.size() * (slice + 1) / TICKS; i++) {
            PlayerProgress data = turn.get(i);
            Trees trees = data.viewer().sent();
            if (trees == null || trees.read().length == 0 || service.get(data.uuid()) != data) {
                continue; // pas encore arrivé, ou déjà parti
            }
            Player player = Bukkit.getPlayer(data.uuid());
            if (player != null) {
                read(player, data, trees, null, second, false);
            }
        }
    }

    /** Relève tous les placeholders d'un onglet ({@code tab}), ou de tous (null), sans attendre leur intervalle. */
    public void readNow(Player player, PlayerProgress data, Trees trees, String tab, boolean quiet) {
        read(player, data, trees, tab, -1, quiet);
    }

    private void read(Player player, PlayerProgress data, Trees trees, String tab, long second, boolean quiet) {
        Counters counters = data.counters();
        if (counters == null) {
            return;
        }
        int interval = 0;
        for (Counter counter : trees.read()) {
            Reading reading = counter.first().getReading();
            int known = counters.get(counter.id());
            if (known >= counter.cap()) {
                continue;
            }
            if (second < 0) {
                // relevé demandé : les placeholders seulement, une zone compte des secondes
                if (reading.zone() != null || tab != null && !tab.equals(counter.first().getTabId())) {
                    continue;
                }
            } else {
                int seconds = reading.seconds();
                if (seconds == 0) {
                    seconds = interval != 0 ? interval : (interval = Math.max(1, plugin.getConfig().getInt("releves.secondes", 30)));
                }
                // le décalage par joueur répartit les lectures sur tout l'intervalle
                if ((second + (data.uuid().hashCode() & 0xFFFF)) % seconds != 0) {
                    continue;
                }
            }
            if (!service.open(counters, counter)) {
                continue;
            }
            int gain;
            try {
                gain = reading.zone() != null ? inside(player, reading) : reading.value(text -> Papi.fill(player, text)) - known;
            } catch (RuntimeException e) {
                // placeholder d'un autre plugin en échec : les autres progrès sont quand même relevés
                if (failed.add(counter.id())) {
                    plugin.getLogger().log(Level.WARNING, "Relevé de " + counter.id() + " impossible (signalé une seule fois)", e);
                }
                continue;
            }
            if (gain > 0) {
                service.raise(data, counter, gain, quiet);
            }
        }
    }

    /** Secondes passées dans la zone depuis le dernier relevé : 0 si le joueur n'y est pas ou si sa condition est fausse. */
    private static int inside(Player player, Reading reading) {
        Reading.Zone zone = reading.zone();
        return zone.contains(player.getX(), player.getY(), player.getZ()) && zone.world().equals(player.getWorld().getName())
            && Papi.test(player, reading.condition()) ? reading.seconds() : 0;
    }
}
