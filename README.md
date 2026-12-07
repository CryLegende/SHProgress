<div align="center">

<img src="assets/logo.png" alt="SkyHand" width="140">

# SHProgress

*Un plugin pour créer des arbres de progrès personnalisés.*

<img src="https://img.shields.io/badge/Paper-26.3-f2a900?style=for-the-badge" alt="Paper 26.3"> <img src="https://img.shields.io/badge/Java-25-e76f00?style=for-the-badge" alt="Java 25"> <img src="https://img.shields.io/badge/SkyHand-Opale-3aa655?style=for-the-badge" alt="SkyHand Opale">

</div>

---

## Présentation

Un plugin pour créer des arbres de progrès personnalisés.

Chaque fichier de `trees/` est un onglet du menu des progrès (touche L). L'onglet est envoyé au client par paquets : positions, icônes, cadres, fonds, toasts et barres de progression sont ceux du fichier. L'option `options.afficher-si: "A == B"` (ou `!=`) ne montre l'onglet qu'aux joueurs pour qui la condition est vraie. Les placeholders de PlaceholderAPI y sont remplacés s'il est présent, et la casse est ignorée. Un onglet caché apparaît dès que la condition devient vraie, au plus tard à la prochaine commande `/shprogress progress` lancée pour ce joueur. Dans les récompenses, `%player%` est remplacé par le nom du joueur dans les commandes comme dans les messages.

Les progrès du jeu (onglets Histoire, Nether, Aventure...) sont cachés par un datapack que le plugin écrit lui-même, sauf ceux des recettes : le livre de recettes se débloque comme d'habitude.

Utilisé sur : **Opale**.

## Dépendances

- Obligatoires : `packetevents`, une base MariaDB
- Optionnelles : `SHNetwork` (un joueur attend l'écriture du serveur qu'il quitte avant que sa progression soit lue), `PlaceholderAPI` (placeholders dans `options.afficher-si`)

## Commandes

| Commande | Alias | Description | Permission |
|---|---|---|---|
| `/shprogress progress <joueur> <arbre/progrès> <quantité>` | `/shp` | Fait progresser un joueur connecté (utilisé par SHCrates). | `shprogress.admin.progress` |
| `/shprogress reload` | `/shp` | Recharge `config.yml`, `messages.yml` et tous les arbres, puis renvoie les onglets aux joueurs connectés, sans toast ni récompense. Un fichier illisible annule le rechargement : la configuration, les textes et les arbres actuels restent actifs et le fichier fautif est indiqué. Les options qui demandent un redémarrage sont nommées. | `shprogress.admin.reload` |
| `/shprogress info <joueur>` | `/shp` | Progrès terminés par arbre et progrès les plus avancés d'un joueur, connecté ou non. Lecture seule. | `shprogress.admin.info` |

## Permissions

| Permission | Description | Par défaut |
|---|---|---|
| `shprogress.admin` | Toute l'administration (parent des trois permissions suivantes). | `op` |
| `shprogress.admin.progress` | Permet de faire progresser un joueur dans un objectif. | `op` |
| `shprogress.admin.reload` | Permet de recharger `config.yml`, `messages.yml` et les arbres. | `op` |
| `shprogress.admin.info` | Permet de consulter la progression d'un joueur. | `op` |

## Configuration

Fichiers par défaut, avec des valeurs d'exemple. Cliquez sur un fichier pour l'ouvrir :

<pre>
plugins/SHProgress/
├── <a href="src/main/resources/config.yml">config.yml</a>
├── <a href="src/main/resources/messages.yml">messages.yml</a>
├── <a href="src/main/resources/default_tree.yml">default_tree.yml</a>
├── <a href="src/main/resources/documentation.yml">documentation.yml</a>
├── trees/
└── datapack/
</pre>

Clés de `config.yml`

| Clé | Rôle |
|---|---|
| `base-de-donnees.url`, `utilisateur`, `mot-de-passe`, `delai-ms` | Accès à MariaDB (redémarrage) |
| `base-de-donnees.sauvegarde-secondes` | Intervalle entre deux écritures des gains en base (redémarrage) |
| `reseau.actif` | Avec SHNetwork, un joueur qui arrive attend l'écriture du serveur qu'il quitte (redémarrage) |
| `reseau.attente-depart-secondes` | Attente maximale de cette écriture |
| `affichage.delai-onglets-ticks` | Délai entre l'arrivée d'un joueur et l'envoi des arbres à son client |
| `affichage.rafraichissement-secondes` | Intervalle entre deux envois des barres en cours ; un progrès terminé part tout de suite |
| `affichage.plafond-criteres` | Nombre maximal de critères envoyés au client par progrès (100 par défaut, 0 = aucun plafond) |
| `cacher-progres-vanilla` | Cache les progrès du jeu, sauf les recettes (redémarrage) |

Les clés sous `affichage:` se rechargent avec `/shprogress reload`.

## Progression et récompenses

La progression de chaque joueur est dans la base, partagée par tous les serveurs. Les compteurs sont gardés en mémoire pendant la partie, puis ajoutés à la base par `progression = LEAST(progression + gain, quantité)` toutes les `base-de-donnees.sauvegarde-secondes` secondes, au départ du joueur et à l'arrêt : une valeur écrite entre-temps par un autre serveur n'est jamais écrasée. À l'arrivée d'un joueur, sa progression est lue hors du fil principal ; tant qu'elle ne l'est pas, rien ne compte pour lui.

La ligne `(joueur, progrès)` de `shprogress_rewards` est créée par `INSERT IGNORE` quand le progrès se termine : le serveur qui la crée donne les commandes et les messages de récompense, jamais deux fois. Si le paiement ne peut pas se faire (joueur parti, plugin arrêté), la ligne est supprimée et la récompense est donnée à la prochaine arrivée du joueur : un progrès terminé à l'arrivée d'un joueur sans ligne de récompense est récompensé alors, sans toast ; le même contrôle se refait pour les joueurs connectés après `/shprogress reload`. L'utilisateur de la base a donc besoin du droit DELETE sur `shprogress_rewards`. Toutes les écritures passent par un seul fil, attendu à l'arrêt ; les gains qui n'ont pas pu être écrits sont réessayés puis, à l'arrêt, écrits dans la console.

Si `plugins/SHProgress/playerdata/` contient des fichiers `<uuid>.yml`, ils sont repris au démarrage : tout est lu d'abord (un fichier illisible n'écrit rien et désactive le plugin avec la cause), les compteurs et les récompenses des progrès terminés sont écrits en une transaction, relus et comparés ligne par ligne aux fichiers avant validation, puis les fichiers sont supprimés. Relancée après une suppression inachevée, la reprise passe sans rien compter deux fois.

Tables (créées au démarrage, ou à la main avec [`sql/schema.sql`](sql/schema.sql)) :

| Table | Colonnes | Rôle |
|---|---|---|
| `shprogress_progress` | `uuid`, `advancement`, `progress` | Compteur de chaque progrès (clé : joueur + `arbre/progrès`) |
| `shprogress_rewards` | `uuid`, `advancement`, `claimed_at` | Récompenses déjà données (clé : joueur + `arbre/progrès`) |

## Barre des progrès

Le client reçoit un critère par unité de la quantité d'un progrès : sans plafond, un progrès de 5 000 pèse 5 000 critères. Avec `affichage.plafond-criteres: 100`, il en reçoit au plus 100 et la barre montre le compteur réel ramené proportionnellement : 750 sur 1 500 s'affiche 50/100, 1 499 sur 1 500 s'affiche 99/100, et la barre n'atteint 100/100 qu'au dernier point. Un progrès commencé montre au moins 1. Les compteurs, les quantités des arbres, les textes et les récompenses restent ceux du jeu : le progrès se termine à sa quantité réelle. Un progrès dont la quantité ne dépasse pas le plafond garde une unité par critère.

Le premier envoi d'un joueur et les renvois (rechargement, rechargement des datapacks) sont silencieux. Ensuite seuls les progrès dont la barre change sont envoyés, groupés toutes les `affichage.rafraichissement-secondes` secondes ; un progrès qui se termine part tout de suite avec son toast. La barre d'un joueur est recalculée à partir de son compteur réel à chaque envoi complet : changer le plafond ne retire aucun progrès terminé et n'en redonne aucune récompense.

Identifiants des progrès côté client : `shprogress:<arbre>/<progrès>` en minuscules ; un nom qui ne peut pas servir d'identifiant (espace, accent...) est écrit avec le code de chaque caractère concerné, et la console le signale au chargement.

## Compilation

Java 25 et Maven :

```bash
mvn clean package
```

Le jar est généré dans `target/`.

---

<div align="center">

<sub>Développé par <b>Cry_Legende</b> pour le serveur <b>SkyHand</b> · Tous droits réservés</sub>

</div>
