# Architecture — vue d'ensemble de Torchons & Serviettes

Version anglaise : [`architecture.md`](architecture.md).

Torchons & Serviettes est une application de tâches ménagères collaboratives pour un foyer
(2 membres ou plus), avec gamification et partage équitable (« fair-share »). Ce document
donne la carte : les couches, la surface d'API, les règles de récurrence et d'urgence, l'ordre
de déploiement client/serveur et le modèle d'appareils. Chaque section renvoie au détail.

## Architecture

- **Backend** FastAPI (Python) : API REST, synchronisation hors ligne et authentification JWT.
- **Android** Kotlin natif : Jetpack Compose, Room et Retrofit.
- **Base de données** PostgreSQL 16 : UUID partout, suppressions logiques (soft delete) et
  `change_log` pour la synchronisation.
- **Contextes** : une tâche en porte plusieurs. Ils ont remplacé les catégories et les
  pièces, supprimées en base. Règles de visibilité, deux drapeaux et suggestions :
  [`contexts.fr.md`](contexts.fr.md).
- **Tâche solo** (un seul assigné) : visible par lui seul, quel que soit son créateur. Toute
  route ou opération `/sync` qui lit ou écrit une tâche, ou une ligne qui y pointe, passe par
  `visible_tasks` / `visible_to` (`backend/app/utils/scoping.py`) ;
  `tests/test_solo_task_privacy.py` balaie toutes les routes GET.
- **Notifications de validation** : par REST (`send_completion_event`) et par `/sync`
  (`send_sync_completions`, une par membre et par appel). L'application valide par `/sync`.
- **Canaux de notification** : chaque push nomme son canal Android (`channel_id`, ids dans
  `services/push_channels.py`, recréés par l'app au démarrage dans
  `notifications/NotificationChannels.kt`) : 9 canaux en 3 groupes (rappels, activité du
  foyer, demandes). Un id qui change se change des deux côtés. Chaque type a son interrupteur
  `notif_*` dans `user_settings`, réglé depuis l'écran « Notifications ».
- **À faire aujourd'hui** (délégations) : un membre confie une tâche à d'autres membres qui la
  voient. Écriture par `/sync` (table `task_delegations` : `INSERT`
  `{"task_id", "recipient_ids"}`, `DELETE` pour annuler, par l'auteur seul), lecture par
  `GET /delegations` ; toute validation datée de son jour ou après la solde. Notification
  groupée après 5 minutes de calme et rappels à 12 h, 16 h et 20 h (heure de Paris), état
  gardé en base (`services/delegation_push.py`). Noyau depuis le 2026-11-18 : pas
  d'interrupteur de foyer, toujours active ; seul l'interrupteur perso des rappels reste.
  Spec : [`plans/a-faire-aujourdhui.md`](plans/a-faire-aujourdhui.md).
- **Cache et hors ligne** : l'application est hors ligne d'abord ; les règles du cache Room, du
  rafraîchissement et de l'état dérivé sont dans
  [`cache-conventions.fr.md`](cache-conventions.fr.md).
- **Modules et découverte progressive** : un registre à deux niveaux (noyau et modules),
  décrit dans [`module-registry.fr.md`](module-registry.fr.md).

## API

Base : `/api`.

| Groupe | Routes |
|--------|--------|
| Auth | `GET /auth/me`, `/auth/users` — jetons émis par `/onboarding`, `/pairing`, `/recovery` |
| Tâches | `GET/POST/PUT/DELETE /tasks` |
| Contextes | `GET /catalog/contexts` (catégories et pièces : couche de compatibilité) |
| Validations | `POST /tasks/{id}/complete`, `GET /completions` |
| Synchronisation | `POST /sync` (`tasks`, `task_completions`, `user_settings`, `task_delegations`) |
| À faire aujourd'hui | `GET /delegations` (écritures par `/sync`) |
| Gamification | `GET /leaderboard`, `/streaks`, `/stats/*` |
| Fair-share | `GET /fair-share/status`, `/fair-share/history`, `GET/PUT /fair-share/config` |
| Notifications | `POST/DELETE /notifications/register` |
| Appareils | `GET /devices`, `POST /devices/register`, `/devices/{id}/revoke` |

## Récurrence

La récurrence d'une tâche est un objet JSONB. Cinq types sont vivants :

- `{"type":"interval","every_n_days":3}`
- `{"type":"monthly_variable","days_per_month":{"1":30,...}}` — 12 mois, de 1 à 365 jours.
- `{"type":"uncertain"}` — cadence inférée, aucune échéance affichée.
- `{"type":"calendar","months":[5],"day":15,"grace_days":0}` — ancré sur le calendrier et non
  sur la dernière validation : aucune dérive. Voir
  [`contexts.fr.md`](contexts.fr.md) § Récurrence calendaire.
- `{"type":"anniversary","every_n_months":12}` — ancré sur la première validation vivante
  (`first_completed_at`), même section. La liste des types est `LIVING_RULE_TYPES` côté
  backend et `RecurrenceTypes.LIVING` côté Kotlin, gardée par un test.

À la normalisation, `weekdays` et `custom` deviennent `interval`, et `monthly` devient
`calendar` (12 mois). Les lignes anciennes ont été converties par la migration `d4ec241658ca`.
`/sync` refuse tout type hors `LIVING_RULE_TYPES` (conflit `op_error`).

## Urgence

Modèle déterministe fondé sur `due_date` (il n'y a plus de demi-vie). La `due_date` vaut la
dernière validation plus l'intervalle, ou `created_at` si la tâche n'a jamais été faite.
L'état est :

- **Rouge** : `today > due_date`.
- **Orange** : `due_date - window <= today <= due_date`, avec
  `window = floor(intervalle * 0.10)` (7 j donne 0, 30 j donne 3, 60 j donne 6), plafonnée à
  7 j pour `calendar` et `anniversary` (backend et `TaskUrgencyCalculator.kt`).
- **Vert** : tout le reste.

La `tolerance` (STRICT / NORMAL / SOUPLE) ne change ni l'état ni le « en retard ». Elle sert
seulement de niveau de priorité pour le sélecteur « la plus urgente » de l'accueil : niveau
Strict, puis Normal, puis Souple (en cascade), puis repli sur les Orange à plat. Le tri à
l'intérieur d'un niveau se fait par ratio retard / intervalle décroissant.

**Gel pendant une absence.** Une tâche gèle si au moins un de ses contextes demande « Il faut
être sur place » et qu'aucun ne dit « Ça continue sans nous », et seulement si le foyer a le gel
activé (`home_freeze_enabled`) ; une tâche sans contexte ne gèle pas. La règle vit dans
`backend/app/services/task_flags.py` et a une copie côté app, `util/AbsenceFreeze.kt` (feuille
« Pendant une absence »). Les deux sont testées contre la même table,
`shared/test-vectors/absence_freeze.json` (toutes les combinaisons de 0 à 2 contextes) : changer
la règle, c'est changer la table, et les deux suites échouent tant que les deux côtés ne suivent
pas.

**Quels jours gèlent (décidé le 12/12/2026).** Le gel recule `today` du nombre de jours
`confirmed_absent` de `presence_days` écoulés depuis la dernière validation de la tâche
(`absent_days_since_last_completion`, `services/presence.py`). **Un jour sans ligne compte
présent** : avant cette date il comptait absent, et un foyer où plus personne n'enregistrait de
présence voyait ses tâches « sur place » repoussées sans fin (draps de 14 j faits il y a 10 j,
affichés « dans 13 j »). Tout calcul d'absence suit la même règle (liste des tâches, rythme
inféré d'une tâche incertaine, historique du retard). Trois sources écrivent la présence :

- **Valider une tâche qui gèle** écrit le jour local (Europe/Paris) de `completed_at` comme
  présent, source `completion` (`record_presence_from_completion`), par l'API de validation
  (seule ou collective) comme par l'op `/sync` (hors ligne, éventuellement antidatée). Une ligne
  `confirmed_absent` du même jour passe en présent : faire sur place une tâche qui exige d'être
  là prouve la présence. Une ligne déjà présente garde sa source. Un jour futur n'est pas écrit.
- **Le Wi-Fi maison** à l'ouverture (`POST /presence/checkin`) : présent pour aujourd'hui.
- **La question « étiez-vous absents ? »** : à l'ouverture de l'app, gel du foyer actif et
  module Absences allumé, `POST /presence/open-check` (hors Wi-Fi aussi) crée le prompt
  `RESOLVE_PRESENCE` pour les **30 derniers jours** (hier compris) sans ligne après le dernier jour
  connu (`services/presence_question.py`) : « On ne vous a pas vus à la maison du 3 au 11/12 :
  étiez-vous absents ? ». « Absents » écrit `confirmed_absent` (le gel s'applique après coup),
  « présents » écrit présent, « jour par jour » ouvre le calendrier. Refuser ne règle rien : la
  question revient à l'ouverture suivante. Le check-in Wi-Fi crée le même prompt.

Côté app, à chaque ouverture : si le gel du foyer est actif et que le nom du Wi-Fi est illisible
(permission de localisation absente), une fenêtre explique pourquoi (détection d'absence) ;
son interrupteur, éteint, coupe le gel de **tout** le foyer (`PUT /foyers/{id}`, réservé aux
admins), allumé il lance la demande de permission, et un refus la ramène à l'ouverture suivante.
Valider une tâche qui gèle sur un Wi-Fi absent des réseaux maison du membre propose de l'ajouter
(`HomeNetworkSuggestions`) ; « non » est mémorisé sur le téléphone, par nom de réseau.

**Points d'une validation : bonus/malus (copie côté app depuis le 14/12/2026).** Le serveur
calcule le multiplicateur (`backend/app/services/bonus_malus.py`, `compute_multiplier`) : bonus
fixe en retard au-delà du seuil de la tolérance, malus en rampe en avance, plancher 1 pt, 0 pour
une tâche à un seul assigné. L'app en garde une copie, `util/BonusMalus.kt`, pour que la ligne
💰 et la feuille ⓘ des points restent justes hors ligne : `CompletionChecks.preview` demande au
serveur et, sans réponse, calcule depuis Room (validations en attente comprises) et la config du
foyer mise en cache (`BonusConfigCache`, défauts tant qu'elle n'a jamais été lue). Les deux côtés
sont testés contre `shared/test-vectors/bonus_malus.json`, comme le gel. Pour
`monthly_variable`, le délai (date prévue et intervalle du cycle) est celui du mois de la
DERNIÈRE validation, des deux côtés (décidé le 14/12/2026 ; `monthly_variable_days`, pas de
saut au changement de mois ; mois absent : moyenne entière). Le serveur lit ce mois en UTC, les
écrans de l'app dans le fuseau du téléphone : une validation entre minuit local et minuit UTC
un dernier jour de mois peut diverger.

## Ordre de synchronisation

Un client qui émet un **nouveau type** d'opération `/sync` exige que le gestionnaire serveur
correspondant soit déployé **avant** l'APK qui l'émet. Sinon le serveur rejette l'opération et
le client reste bloqué dans sa file de nouvelles tentatives. Un ajout se déploie donc serveur
d'abord ; un retrait, APK d'abord.

**Garde-fou de version** : le serveur peut retirer une version d'APK de la circulation
(`MIN_APP_VERSION_CODE`, réponse 426 sur les routes de données, écran terminal côté
application). Il est inactif tant que le seuil vaut 0. Lever un seuil bloque d'un coup tous
les téléphones en dessous, et les APK sont installés hors boutique : l'ordre d'activation
n'est pas négociable. Détail : [`version-gate.fr.md`](version-gate.fr.md).

**Où tourne quoi** : le champ `version` de `/api/health` est une chaîne recopiée à la main ;
elle a menti dans les deux sens. Ce qui identifie le code servi est `code_fingerprint`, un
sha256 des fichiers `.py` exécutés, calculé au démarrage
(`backend/app/utils/code_fingerprint.py`) et recalculable depuis une référence git par
`scripts/fingerprint_of_ref.py`. `bash scripts/deployed_versions.sh` compare les deux pour
chaque environnement.

**Déployer** : la prod se déploie par `gh workflow run deploy.yml -f confirm=deploy` (code de
`main`, se propose sans s'exécuter seul) ; un environnement de test peut recevoir l'arbre de
travail, donc du non commité. Vérifier ce qui tourne, les pièges mesurés et la lecture d'une
trace de l'APK minifié : [`self-hosting.fr.md`](self-hosting.fr.md).

**Contrat de `/sync`** (depuis la v0.48.0) :
- une op déjà traitée est reconnue par son `client_op_id` (`processed_ops`) et rend la même
  réponse ; `dropped: true` dit que le serveur l'a acquittée sans rien écrire (doublon de
  réalisation écarté) et l'app retire alors sa ligne locale ;
- une modification de tâche n'est périmée (`stale_update`) que face au changement d'un AUTRE
  écrivain postérieur à sa mise en file, jamais face aux ops du même appareil
  (`backend/app/api/sync_stale.py`) ;
- seuls les champs qui changent vraiment sont écrits et journalisés, avec leur ancienne valeur ;
  un enregistrement sans changement ne crée aucune ligne de `change_log`
  (`services/task_update_diff.py`) ;
- le pull coupe à 500 lignes et répond `has_more` ; son curseur est la dernière ligne parcourue ;
- `server_version` se numérote `MAX + 1` et se retente sur collision dans un point de
  sauvegarde (`utils/changelog.py`) : les versions suivent l'ordre des validations ;
- les écritures « ma valeur » rejouables (votes, présence, modules…) prennent un verrou
  consultatif de transaction (`utils/row_lock.py`), par tâche pour les votes.

## Codes d'erreur

Toute réponse de statut >= 400 porte l'en-tête `X-Error-Id: E-7K3QX` (`E-` puis 5 caractères
de `23456789ABCDEFGHJKMNPQRSTVWXYZ`, tirés au hasard). Un corps JSON objet reçoit aussi
`"error_id"` avec la même valeur ; les clés existantes (`detail`, `code`) ne changent pas.
Cela couvre `HTTPException`, `LocalizedHTTPException`, 422, le 426 du version gate et les
exceptions non gérées, qui répondent `{"detail": "internal_error", "error_id": ...}` (ni
trace, ni message). Implémentation : `ErrorIdMiddleware`, `backend/app/utils/error_ids.py`,
au plus externe.

Chaque erreur écrit une ligne `request_error error_id=E-7K3QX status=404 method=POST
path=/api/... user_id=<uuid ou -> detail=...` (WARNING pour 4xx, ERROR avec trace pour 5xx).
Ni corps, ni jeton, ni en-tête n'y figurent ; une erreur 422 garde l'emplacement et le type.

Retrouver un code à partir d'une capture : `journalctl CONTAINER_NAME=ts_api_prod | grep E-7K3QX`
sur le serveur prod, `docker logs ts_api_beta 2>&1 | grep E-7K3QX` (via `ssh fanless`) pour la
beta. Les logs de prod vont dans journald : ils survivent à un déploiement et sont gardés 16 jours
au plus ; `docker logs` ne montre que le conteneur en cours, que chaque déploiement recrée.

## Appareils

Le JWT n'a pas d'`exp`, et c'est assumé : une application de foyer ne redemande pas un code
toutes les semaines. Ce qui le rend révocable est la table `devices` : chaque appel
authentifié vérifie que l'appareil du jeton n'est pas révoqué.

Deux règles à ne pas casser :

- **Le `device_id` vit dans un DataStore exclu de la sauvegarde automatique d'Android**
  (`res/xml/data_extraction_rules.xml` et `full_backup_content.xml`, les deux ensemble,
  `minSdk` valant 26). Le remettre dans `torchons_prefs` ferait partager une identité à deux
  téléphones issus d'une même sauvegarde, et l'échec est silencieux.
- **L'adoption d'une identité neuve ne vaut que pour un `device_id` inconnu, jamais révoqué**,
  sinon un téléphone coupé se redonne un accès.

Décisions, mesures et pièges : [`appareils.fr.md`](appareils.fr.md).
