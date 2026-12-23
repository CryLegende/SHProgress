-- Tables de SHProgress. Le plugin les crée seul au démarrage si l'utilisateur a le droit CREATE ;
-- ce fichier sert à les créer à la main et à ne donner à l'utilisateur que les droits de lecture et d'écriture.
--
-- Utilisation (base bo_net pour les essais multi-Opale) :
--   mysql -u root < sql/schema.sql   puis remplacer CHANGE_ME par le mot de passe de config.yml

CREATE DATABASE IF NOT EXISTS bo_net;

CREATE TABLE IF NOT EXISTS bo_net.shprogress_progress (
    uuid         CHAR(36)     NOT NULL,          -- uuid « hors ligne » du joueur, le même sur tous les serveurs
    advancement  VARCHAR(128) NOT NULL,          -- identifiant du progrès : <arbre>/<progrès>
    progress     INT          NOT NULL DEFAULT 0, -- progression, augmentée par « progress = LEAST(progress + gain, quantité) »
    PRIMARY KEY (uuid, advancement)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

CREATE TABLE IF NOT EXISTS bo_net.shprogress_rewards (
    uuid         CHAR(36)     NOT NULL,
    advancement  VARCHAR(128) NOT NULL,
    claimed_at   BIGINT       NOT NULL,           -- heure de la récompense (ms), la ligne est créée par INSERT IGNORE
    PRIMARY KEY (uuid, advancement)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

CREATE TABLE IF NOT EXISTS bo_net.shprogress_first (
    advancement  VARCHAR(128) NOT NULL PRIMARY KEY, -- une ligne par progrès : le premier joueur du serveur à l'avoir terminé
    uuid         CHAR(36)     NULL,              -- vide quand quelqu'un l'a terminé sans que l'on sache qui était le premier
    name         VARCHAR(32)  NULL,
    done_at      BIGINT       NOT NULL DEFAULT 0  -- heure (ms), 0 quand elle n'est pas connue
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;
-- un progrès déjà terminé par quelqu'un n'a plus de premier à trouver : sa place est prise, sans nom
INSERT IGNORE INTO bo_net.shprogress_first (advancement) SELECT DISTINCT advancement FROM bo_net.shprogress_rewards;

CREATE USER IF NOT EXISTS 'shprogress'@'127.0.0.1' IDENTIFIED BY 'CHANGE_ME';
GRANT SELECT, INSERT, UPDATE ON bo_net.shprogress_progress TO 'shprogress'@'127.0.0.1';
GRANT SELECT, INSERT, DELETE ON bo_net.shprogress_rewards TO 'shprogress'@'127.0.0.1';
GRANT SELECT, INSERT, UPDATE ON bo_net.shprogress_first TO 'shprogress'@'127.0.0.1';
