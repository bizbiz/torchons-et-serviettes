"""Regle `uncertain` : cadence inferee de l'historique, classement, libelle.

Extrait de recurrence.py (pure reorganisation). Une tache `uncertain` n'a pas
d'echeance : on infere sa cadence des completions et on la classe d'apres elle.
`recurrence.py` re-exporte ces noms, les imports existants restent valides.
"""

from __future__ import annotations

from datetime import date, datetime, timedelta, timezone
from statistics import median

# --- Constantes recurrence "uncertain" (v0.14) ---

# Intervalle par defaut tant qu'on a moins de 2 completions pour une tache
# uncertain. Choisi sur la base du cas canonique "lessive" (~7j).
COLD_START_INTERVAL_DAYS = 7

# K = nombre de cycles de l'intervalle infere dans la fenetre d'observation.
# Fenetre = K * inferred_interval. Permet une adaptation auto aux changements
# de cadence. Voir compute_inferred_interval_days().
INFERENCE_CYCLES = 5

# Plafond du score de ranking d/i pour eviter qu'une tache oubliee depuis
# 6 mois ecrase tout. Au-dela de 2x la cadence, toutes les taches sont
# egalement "tres en retard", le tie-break par d resoud.
UNCERTAIN_SCORE_CAP = 2.0


def compute_uncertain_countdown_label(
    last_completed: datetime | None,
    today: date,
) -> str:
    """Libelle factuel FR pour une tache 'uncertain' (Q9).

    Retourne :
    - "Pas encore faite" si jamais completee
    - "Fait aujourd'hui" si completee aujourd'hui
    - "Fait hier" si completee hier
    - "Fait il y a N j" sinon
    """
    if last_completed is None:
        return "Pas encore faite"
    delta = (today - last_completed.date()).days
    if delta <= 0:
        return "Fait aujourd'hui"
    if delta == 1:
        return "Fait hier"
    return f"Fait il y a {delta} j"


def compute_inferred_interval_days(
    completion_times: list[datetime],
    absent_days_per_gap: list[int] | None = None,
) -> float | None:
    """Infere la cadence effective d'une tache 'uncertain' a partir de son
    historique de completions (Q5, Q6.1 gamma, Q6.2 freeze).

    Algorithme (2 passes) :
      1. Calcule les intervalles bruts entre completions consecutives triees
         chronologiquement (en jours calendaires).
      2. Si absent_days_per_gap est fourni (freeze respecte, Q6.2) : soustrait
         les jours absents de chaque intervalle. Les intervalles effectifs
         <= 0 sont clampes a une petite valeur pour ne pas fausser la mediane.
      3. Pass 1 : mediane sur tous les intervalles effectifs.
      4. Pass 2 : ne garde que les intervalles dont la completion de FIN est
         posterieure a (now - INFERENCE_CYCLES * mediane_pass1). Recalcule
         la mediane. Si la fenetre est vide, garde la pass 1.

    Retourne None si moins de 2 completions (cold start, Q4). Le caller
    basculera alors sur COLD_START_INTERVAL_DAYS pour le ranking.

    Parametres :
    - completion_times : datetimes de completion, dans N'IMPORTE QUEL ordre
      (on trie ici).
    - absent_days_per_gap : pour chaque paire consecutive (i, i+1) apres tri,
      nombre de jours absents. Longueur = len(completions) - 1. None si le
      freeze ne s'applique pas (tache non requires_home ou freeze off).
    """
    if not completion_times or len(completion_times) < 2:
        return None

    ordered = sorted(completion_times)
    gaps_days: list[float] = []
    ends: list[datetime] = []
    for i in range(1, len(ordered)):
        start = ordered[i - 1]
        end = ordered[i]
        raw = (end - start).total_seconds() / 86400.0
        absent = 0
        if absent_days_per_gap is not None and i - 1 < len(absent_days_per_gap):
            absent = max(0, absent_days_per_gap[i - 1])
        effective = max(0.1, raw - absent)
        gaps_days.append(effective)
        ends.append(end)

    if not gaps_days:
        return None

    pass1 = float(median(gaps_days))

    now = datetime.now(timezone.utc)
    cutoff = now - timedelta(days=INFERENCE_CYCLES * pass1)
    windowed = [g for g, end in zip(gaps_days, ends) if end >= cutoff]
    if not windowed:
        return pass1
    return float(median(windowed))
