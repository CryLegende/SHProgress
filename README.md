<div align="center">

<img src="assets/logo.png" alt="SkyHand" width="140">

# SHProgress

*Un plugin pour créer des arbres de progrès personnalisés.*

<img src="https://img.shields.io/badge/Paper-26.3-f2a900?style=for-the-badge" alt="Paper 26.3"> <img src="https://img.shields.io/badge/Java-25-e76f00?style=for-the-badge" alt="Java 25"> <img src="https://img.shields.io/badge/SkyHand-Opale-3aa655?style=for-the-badge" alt="SkyHand Opale">

</div>

---

## Présentation

Un plugin pour créer des arbres de progrès personnalisés.

Chaque fichier de `trees/` est un onglet du menu des progrès (touche L). L'onglet est envoyé au client par paquets : positions, icônes, cadres, fonds, toasts et barres de progression sont ceux du fichier.

- **Le vrai compte** du joueur est écrit sous chaque progrès (« 750 / 5 000 »), mis à jour quand il ouvre l'écran.
- **Des paliers** (`compteur`) lisent le même compteur : 5 000, puis 50 000, puis 500 000 créatures, comptées une seule fois.
- **Des progrès lus ailleurs** : `placeholder` suit un nombre de PlaceholderAPI (niveau d'île, métier, ventes), `zone` un endroit du monde.
- **Le premier joueur du serveur** à terminer un progrès y laisse son pseudo et la date. Le staff (`shprogress.bypass.premier`) ne prend jamais cette place.
- **Des progrès secrets** (`secret`) s'affichent « ??? » avec un indice : leur titre, leur description et leur icône ne partent chez le joueur que lorsqu'il les réussit.

Toutes les options d'un arbre sont expliquées dans [`documentation.yml`](src/main/resources/documentation.yml), que le plugin réécrit dans son dossier à chaque démarrage.

L'option `options.afficher-si: "A == B"` (ou `!=`) ne montre l'onglet qu'aux joueurs pour qui la condition est vraie. Les placeholders de PlaceholderAPI y sont remplacés s'il est présent, et la casse est ignorée. Un onglet caché apparaît dès que la condition devient vraie, au plus tard à la prochaine commande `/shprogress progress` lancée pour ce joueur. Dans les récompenses, `%player%` est remplacé par le nom du joueur dans les commandes comme dans les messages.

Les progrès du jeu (onglets Histoire, Nether, Aventure...) sont cachés par un datapack que le plugin écrit lui-même, sauf ceux des recettes : le livre de recettes se débloque comme d'habitude.

Utilisé sur : **Opale**.

## Dépendances

- Obligatoires : `packetevents`, une base MariaDB
- Optionnelles : `PlaceholderAPI` (progrès `placeholder`, conditions `si` et `options.afficher-si`), `WildStacker` (progrès `killentity` : une pile tuée d'un coup compte chacune de ses créatures, sinon chaque mort vaut 1)

## Commandes

| Commande | Alias | Description | Permission |
|---|---|---|---|
| `/shprogress progress <joueur> <arbre/progrès> <quantité>` | `/shp` | Fait progresser un joueur connecté (utilisé par SHCrates). | `shprogress.admin.progress` |
| `/shprogress reload` | `/shp` | Recharge `config.yml`, `messages.yml` et tous les arbres, puis renvoie les onglets aux joueurs connectés, sans toast ; un progrès que les nouveaux arbres terminent est récompensé comme à leur arrivée. Un fichier illisible annule le rechargement : la configuration, les textes et les arbres actuels restent actifs et le fichier fautif est indiqué. Les options qui demandent un redémarrage sont nommées. | `shprogress.admin.reload` |
| `/shprogress info <joueur>` | `/shp` | Progrès terminés par arbre et progrès les plus avancés d'un joueur, connecté ou non. Lecture seule. | `shprogress.admin.info` |
| `/shprogress clearfirst <arbre/progrès>` | `/shp` | Retire le nom du premier joueur du serveur d'un progrès. Personne d'autre ne prend sa place. | `shprogress.admin.clearfirst` |

## Permissions

| Permission | Description | Par défaut |
|---|---|---|
| `shprogress.admin` | Toute l'administration (parent des quatre permissions suivantes). | `op` |
| `shprogress.admin.progress` | Permet de faire progresser un joueur dans un objectif. | `op` |
| `shprogress.admin.reload` | Permet de recharger `config.yml`, `messages.yml` et les arbres. | `op` |
| `shprogress.admin.info` | Permet de consulter la progression d'un joueur. | `op` |
| `shprogress.admin.clearfirst` | Permet de retirer le nom du premier joueur du serveur d'un progrès. | `op` |
| `shprogress.bypass.premier` | À donner au staff : ce joueur n'est jamais noté comme premier du serveur. | `op` |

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
| `affichage.delai-onglets-ticks` | Délai entre l'arrivée d'un joueur et l'envoi des arbres à son client |
| `affichage.plafond-criteres` | Cases de la petite barre du jeu, donc critères envoyés au client par progrès, au plus (10 par défaut, 0 = aucun plafond) |
| `affichage.bulles-si` | Condition (`A == B`, `A != B`, placeholders) pour qu'un joueur voie la bulle d'un progrès terminé ; vide, toujours |
| `affichage.icone-secret` | Icône d'un progrès secret pas encore réussi |
| `releves.secondes` | Intervalle entre deux lectures des progrès `placeholder` |
| `recompenses.grouper-des`, `commandes-groupe`, `commandes-sautees`, `intervalle-ticks` | Récompenses de plusieurs progrès terminés d'un coup |
| `cacher-progres-vanilla` | Cache les progrès du jeu, sauf les recettes (redémarrage) |

Les clés sous `affichage:`, `releves:` et `recompenses:` se rechargent avec `/shprogress reload`.

## Progression et récompenses

La progression de chaque joueur est dans la base, partagée par tous les serveurs. Les compteurs sont gardés en mémoire pendant la partie, puis ajoutés à la base par `progression = LEAST(progression + gain, quantité)` toutes les `base-de-donnees.sauvegarde-secondes` secondes, au départ du joueur et à l'arrêt : une valeur écrite entre-temps par un autre serveur n'est jamais écrasée. À l'arrivée d'un joueur, sa progression est lue hors du fil principal ; tant qu'elle ne l'est pas, rien ne compte pour lui.

La ligne `(joueur, progrès)` de `shprogress_rewards` est créée par `INSERT IGNORE` quand le progrès se termine : le serveur qui la crée donne les commandes et les messages de récompense, jamais deux fois. Si le paiement ne peut pas se faire (joueur parti, plugin arrêté), la ligne est supprimée et la récompense est donnée à la prochaine arrivée du joueur : un progrès terminé à l'arrivée d'un joueur sans ligne de récompense est récompensé alors, sans toast ; le même contrôle se refait pour les joueurs connectés après `/shprogress reload`. L'utilisateur de la base a donc besoin du droit DELETE sur `shprogress_rewards`. Toutes les écritures passent par un seul fil, attendu à l'arrêt ; les gains qui n'ont pas pu être écrits sont réessayés puis, à l'arrêt, écrits dans la console.

Plusieurs progrès terminés d'un coup (`recompenses.grouper-des`, 3 par défaut), par exemple un onglet ou un palier ajouté que le joueur avait déjà atteint, sont annoncés par une seule ligne et un seul son, sans toast. Leurs commandes de récompense sont lancées quand même, l'une après l'autre, sauf les sons.

Le compteur d'un progrès à paliers vaut au moins le total des statistiques du jeu une fois son premier palier terminé : un joueur ne recommence jamais de zéro un palier ajouté après coup, et il reçoit à son arrivée ceux qu'il a déjà dépassés.

Un progrès `placeholder` est lu à l'arrivée du joueur, à l'ouverture de son onglet, puis toutes les `releves.secondes` secondes ; une zone est regardée chaque seconde. Un progrès terminé, ou dont le parent ne l'est pas, n'est pas lu. Chaque tick ne regarde qu'un vingtième des joueurs.

Le premier joueur d'un progrès est noté par `INSERT IGNORE` dans `shprogress_first`, donc une seule fois même si deux joueurs le terminent au même instant. À la création de la table, tout progrès déjà terminé par quelqu'un prend sa ligne sans nom : personne ne sait qui était le premier, et aucun faux nom ne s'affiche.

Si `plugins/SHProgress/playerdata/` contient des fichiers `<uuid>.yml`, ils sont repris au démarrage : tout est lu d'abord (un fichier illisible n'écrit rien et désactive le plugin avec la cause), les compteurs et les récompenses des progrès terminés sont écrits en une transaction, relus et comparés ligne par ligne aux fichiers avant validation, puis les fichiers sont supprimés. Relancée après une suppression inachevée, la reprise passe sans rien compter deux fois.

Tables (créées au démarrage, ou à la main avec [`sql/schema.sql`](sql/schema.sql)) :

| Table | Colonnes | Rôle |
|---|---|---|
| `shprogress_progress` | `uuid`, `advancement`, `progress` | Compteur de chaque progrès (clé : joueur + `arbre/progrès`) |
| `shprogress_rewards` | `uuid`, `advancement`, `claimed_at` | Récompenses déjà données (clé : joueur + `arbre/progrès`) |
| `shprogress_first` | `advancement`, `uuid`, `name`, `done_at` | Premier joueur du serveur de chaque progrès (clé : `arbre/progrès`), sans nom quand il n'est pas connu |

## Ce que reçoit le client

Le client reçoit un critère par case de la petite barre du jeu. Une case par unité ferait peser 5 000 critères à un progrès de 5 000 : `affichage.plafond-criteres: 10` en envoie 10 au plus, et la barre montre le compteur ramené proportionnellement (750 sur 1 500 s'affiche 5/10, 1 499 sur 1 500 s'affiche 9/10). Un progrès commencé montre au moins 1 et la barre n'est pleine qu'au dernier point. Le vrai compte est écrit dessous, dans la description. Les compteurs, les quantités et les récompenses ne changent pas, et changer le plafond ne retire aucun progrès terminé.

- **À l'arrivée du joueur**, et après un rechargement : un seul paquet silencieux, avec les onglets visibles et leurs barres. Les textes y sont les mêmes pour tous, donc déjà prêts.
- **Pendant qu'il joue** : rien, sauf un progrès terminé, qui part tout de suite avec son toast.
- **Quand il ouvre l'écran ou change d'onglet** : le client prévient le serveur (`advancement_tab`), qui renvoie les seuls progrès de cet onglet dont le compte ou le premier joueur a changé. Rien ne part quand rien n'a changé.

Un progrès déjà terminé part sans l'option de toast : un client Bedrock (Geyser) en afficherait un pour chacun à chaque connexion.

Identifiants des progrès côté client : `shprogress:<arbre>/<progrès>` en minuscules ; un nom qui ne peut pas servir d'identifiant (espace, accent...) est écrit avec le code de chaque caractère concerné, et la console le signale au chargement. Un secret s'appelle `secret_<numéro>`.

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
