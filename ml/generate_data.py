"""Βήμα 1: 10.000 συνθετικές επιλογές υπευθύνων (2.000 περιστατικά × 5 ενέργειες).

    python ml/generate_data.py      -> ml/data/action_choices.csv

Το label κληρώνεται από πιθανότητα, δεν βγαίνει από σταθερό κανόνα: δύο ίδια
περιστατικά μπορούν να έχουν διαφορετική απόφαση, όπως δύο άνθρωποι.
"""
import csv
import json
import math
from pathlib import Path

import numpy as np

HERE = Path(__file__).parent
SEED = 20261022
N_CASES, N_SHOWN = 2000, 5
AREAS = ("island", "city", "mountain")
GOALS = ("fast", "cheap", "lasting")
COLUMNS = ("case_id category severity stars recurrence_30d days_since price_tier area_type "
           "guest_present manager_goal action_id label").split()

FAST = {"apology_call", "loan_equipment", "room_change", "goodwill_gift", "replace_linen", "quiet_hours",
        "location_info", "manager_meeting", "buffet_timing"}
LASTING = {"deep_clean", "contractor", "preventive_check", "team_training", "service_protocol", "extra_shift",
           "supplier_review", "menu_refresh", "soundproof", "replace_furniture", "listing_update", "local_guide",
           "partner_access", "price_adjust"}
# Έχουν νόημα μόνο όσο ο επισκέπτης βρίσκεται στο κατάλυμα.
NEEDS_GUEST = {"room_change", "loan_equipment", "manager_meeting", "goodwill_gift", "replace_linen", "quiet_hours"}
AFTER_STAY = {"partial_refund", "listing_update", "pre_arrival_note", "price_adjust"}


def load_catalogue():
    return json.loads((HERE / "actions.json").read_text("utf8"))


def preference_effects(case, action):
    """ΟΙ ΥΠΟΘΕΣΕΙΣ ΜΑΣ: τι κάνει έναν υπεύθυνο να εγκρίνει μια ενέργεια.

    Θετικό = πιο πιθανή έγκριση, αρνητικό = λιγότερο πιθανή (μονάδες log-odds).
    Άλλαξε ελεύθερα τους αριθμούς και ξανατρέξε generate_data.py και train.py.
    """
    a, score = action["id"], 0.0
    if case["guest_present"]:
        score += 1.5 * (a in NEEDS_GUEST) - 0.9 * (a in AFTER_STAY)
    else:
        score += 0.9 * (a in AFTER_STAY) - 1.8 * (a in NEEDS_GUEST)
    if case["manager_goal"] == "fast":
        score += 1.2 * (a in FAST) - action["minutes"] / 60
    elif case["manager_goal"] == "cheap":
        score += 0.6 - action["cost"] / 35
    else:
        score += 1.3 * (a in LASTING) - 0.5 * (a in FAST)
    if case["recurrence_30d"] >= 3:                      # επαναλαμβάνεται: λύσε την αιτία
        score += 0.9 * (a in LASTING) - 0.4 * (a in FAST)
    if case["severity"] == 3:
        score += 0.7 * (a in {"fix_equipment", "deep_clean", "contractor", "room_change"})
        score -= 0.7 * (a in {"goodwill_gift", "pre_arrival_note"})
    if case["stars"] <= 2:                               # θυμωμένος επισκέπτης: πρώτα επαφή
        score += 0.6 * (a in {"apology_call", "partial_refund", "manager_meeting"})
    if case["price_tier"] == 3:                          # ακριβό κατάλυμα: το κόστος μετρά λιγότερο
        score += action["cost"] / 150
    if case["area_type"] == "island" and a == "contractor":   # δύσκολα βρίσκεται τεχνικός
        score -= 0.8
    if case["days_since"] > 30:
        score -= 0.6 * (a in {"apology_call", "partial_refund"})
    return score


def build_cases(rng, catalogue):
    props = list(json.loads((HERE / "properties.json").read_text("utf8")).values())
    cases = []
    for i in range(N_CASES):
        prop = props[rng.integers(len(props))]
        severity = int(rng.choice([2, 3], p=[0.62, 0.38]))
        guest = int(rng.random() < 0.4)
        cases.append(dict(
            case_id=f"c{i + 1:04d}",
            category=str(rng.choice(catalogue["categories"])),
            severity=severity,
            stars=int(rng.choice([1, 2, 3, 4, 5], p=[.24, .31, .27, .13, .05] if severity == 3 else [.10, .22, .32, .25, .11])),
            # Μετρά και το ίδιο το περιστατικό, όπως στο app, άρα ξεκινά από 1.
            recurrence_30d=int(rng.choice([1, 2, 3, 4, 5], p=[.40, .25, .17, .11, .07])),
            days_since=int(rng.integers(0, 6) if guest else min(60, int(rng.exponential(18)))),
            price_tier=prop["price_tier"], area_type=prop["area_type"],
            guest_present=guest, manager_goal=str(rng.choice(GOALS)),
        ))
    return cases


def generate(seed=SEED):
    """Επιστρέφει τις γραμμές και την πραγματική πιθανότητα της καθεμίας (για το θεωρητικό όριο)."""
    rng, catalogue = np.random.default_rng(seed), load_catalogue()
    base = {(c, a["id"]): float(rng.normal(-0.1, 0.45))
            for a in catalogue["actions"] for c in a["categories"]}
    for category, action_id in catalogue["defaults"].items():
        base[category, action_id] += 0.6                 # η συνηθισμένη ενέργεια έχει προβάδισμα
    rows, truth = [], []
    for case in build_cases(rng, catalogue):
        pool = [a for a in catalogue["actions"] if case["category"] in a["categories"]]
        for k in rng.permutation(len(pool))[:N_SHOWN]:
            action = pool[k]
            p = 1 / (1 + math.exp(-(base[case["category"], action["id"]] + preference_effects(case, action))))
            rows.append({**case, "action_id": action["id"], "label": "right" if rng.random() < p else "left"})
            truth.append(p)
    return rows, truth


def write_csv(rows, path):
    with open(path, "w", newline="", encoding="utf8") as f:
        w = csv.DictWriter(f, COLUMNS, lineterminator="\n")
        w.writeheader()
        w.writerows(rows)


if __name__ == "__main__":
    data, _ = generate()
    write_csv(data, HERE / "data" / "action_choices.csv")
    print(len(data), "γραμμές, right =", round(sum(r["label"] == "right" for r in data) / len(data), 3))
