"""Βήμα 2: διαχωρισμός ανά περιστατικό, επιλογή K στο validation, μία μέτρηση στο test.

    python ml/train.py     -> ml/model/knn_model.json, ml/model/golden_cases.json, ml/REPORT.md
"""
import csv
import json
from pathlib import Path

import numpy as np

import generate_data as gen
from knn import AREAS, FEATURES, FULL, GOALS, NUMERIC, UNIT, KnnRecommender, encode

HERE = Path(__file__).parent
KS = (1, 3, 5, 10, 15, 25, 40, 80)
SPLIT_SEED, BOOT_SEED, BOOTSTRAPS = 7, 11, 2000


def load_cases(path=HERE / "data" / "action_choices.csv"):
    grouped = {}
    with open(path, encoding="utf8") as f:
        for row in csv.DictReader(f):
            entry = grouped.setdefault(row["case_id"], (row["category"], encode(row), {}))
            entry[2][row["action_id"]] = int(row["label"] == "right")
    return list(grouped.values())


def split(cases, seed=SPLIT_SEED):
    """60/20/20 ανά περιστατικό: οι 5 γραμμές του ίδιου περιστατικού μένουν μαζί."""
    order = np.random.default_rng(seed).permutation(len(cases))
    a, b = int(.6 * len(cases)), int(.8 * len(cases))
    return [[cases[i] for i in sorted(part)] for part in (order[:a], order[a:b], order[b:])]


def auc(scores, labels):
    scores, labels = np.asarray(scores), np.asarray(labels)
    _, inverse, counts = np.unique(scores, return_inverse=True, return_counts=True)
    ranks = (np.cumsum(counts) - (counts - 1) / 2)[inverse]
    pos = labels == 1
    n1, n0 = pos.sum(), (~pos).sum()
    return float((ranks[pos].sum() - n1 * (n1 + 1) / 2) / (n1 * n0))


def evaluate(scorer, cases, ranker=None):
    """Κατατάσσει μόνο τις 5 ενέργειες με γνωστή απόφαση. Επιστρέφει ανά περιστατικό p@1, p@3, σκορ, labels."""
    p1, p3, scores, labels = [], [], [], []
    for i, case in enumerate(cases):
        s = scorer(i, case)
        if ranker is None:
            shown = sorted(case[2], key=lambda a: -s[a])
        else:
            ranked = ranker(i, case)
            shown = [a for a in ranked if a in case[2]]
        hits = [case[2][a] for a in shown]
        p1.append(hits[0]); p3.append(np.mean(hits[:3]))
        scores.append([s[a] for a in shown]); labels.append(hits)
    return tuple(map(np.array, (p1, p3, scores, labels)))


def model_scorer(model):
    def scorer(_, case):
        # Ενέργειες χωρίς ψήφους μπαίνουν τελευταίες, όπως και στη recommend().
        return {a: p if n else p - 1 for a, p, n in model.scores(case[0], case[1])}
    return scorer


def model_ranker(model):
    def ranker(_, case):
        # Χρησιμοποιούμε την πλήρη κατάταξη του recommend() (ισοβαθμίες: ψήφοι → σειρά καταλόγου).
        return [a for a, _, _ in model.recommend(case[0], case[1], top=len(model.actions[case[0]]))]
    return ranker


def interval(fn, n):
    rng = np.random.default_rng(BOOT_SEED)
    values = [fn(rng.integers(0, n, n)) for _ in range(BOOTSTRAPS)]
    return np.percentile(values, [2.5, 97.5])


def summary(result):
    p1, p3, s, y = result
    out = {}
    for name, fn in (("p1", lambda i: p1[i].mean()), ("p3", lambda i: p3[i].mean()),
                     ("auc", lambda i: auc(s[i].ravel(), y[i].ravel()))):
        out[name] = (float(fn(np.arange(len(p1)))), *map(float, interval(fn, len(p1))))
    return out


def chart(curve, best):
    """Μία σειρά: precision@1 στο validation για κάθε K."""
    w, h, left, right, top, bottom = 640, 300, 56, 24, 48, 48
    lo, hi = .60, .85
    x = lambda i: left + i * (w - left - right) / (len(curve) - 1)
    y = lambda v: h - bottom - (v - lo) / (hi - lo) * (h - top - bottom)
    font = 'font-family="system-ui,sans-serif"'
    s = [f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {w} {h}" role="img" aria-label="precision@1 στο validation για κάθε K">',
         f'<rect width="{w}" height="{h}" fill="#fcfcfb"/>',
         f'<text x="{left}" y="24" {font} font-size="14" font-weight="600" fill="#0b0b0b">precision@1 στο validation ανά K (ο άξονας ξεκινά από {lo:.0%})</text>']
    for t in (.60, .65, .70, .75, .80, .85):
        s.append(f'<line x1="{left}" x2="{w - right}" y1="{y(t):.1f}" y2="{y(t):.1f}" stroke="#e1e0d9"/>'
                 f'<text x="{left - 8}" y="{y(t) + 4:.1f}" {font} font-size="12" text-anchor="end" fill="#898781">{t:.0%}</text>')
    points = " ".join(f"{x(i):.1f},{y(v):.1f}" for i, (_, v) in enumerate(curve))
    s.append(f'<polyline points="{points}" fill="none" stroke="#2a78d6" stroke-width="2" stroke-linejoin="round"/>')
    for i, (k, v) in enumerate(curve):
        s.append(f'<circle cx="{x(i):.1f}" cy="{y(v):.1f}" r="{6 if k == best else 4}" fill="#2a78d6" stroke="#fcfcfb" stroke-width="2"/>'
                 f'<text x="{x(i):.1f}" y="{h - bottom + 20}" {font} font-size="12" text-anchor="middle" fill="#52514e">K={k}</text>')
        if k == best:
            s.append(f'<text x="{x(i):.1f}" y="{y(v) - 12:.1f}" {font} font-size="12" font-weight="600" text-anchor="middle" fill="#0b0b0b">{v:.1%}</text>')
    return "\n".join(s) + "\n</svg>\n"


def export_model(model, cases, catalogue):
    """Συμπαγές JSON: κάθε περιστατικό είναι [8 χαρακτηριστικά..., ψήφος ανά ενέργεια] (-1 = δεν την είδε)."""
    memory = {}
    for category in catalogue["categories"]:
        profiles, votes, base = model.memory[category]
        memory[category] = {"actions": model.actions[category], "base": [float(b) for b in base],
                            "cases": [[*map(int, p), *map(int, v)] for p, v in zip(profiles, votes)]}
    return {"version": 1, "k": model.k, "unit": UNIT, "features": FEATURES, "scales": [s for _, s in NUMERIC],
            "areas": AREAS, "goals": GOALS, "defaults": catalogue["defaults"],
            "properties": json.loads((HERE / "properties.json").read_text("utf8")),
            "actions": catalogue["actions"], "memory": memory, "trainedOn": len(cases)}


def golden(model, cases, n=50):
    out = []
    for i in np.linspace(0, len(cases) - 1, n).astype(int):
        category, profile, _ = cases[i]
        idx, w = model.neighbours(category, profile)
        out.append({"category": category, "profile": profile,
                    "neighbours": [[int(a), int(b)] for a, b in zip(idx, w)],
                    "top5": [[a, p, v] for a, p, v in model.recommend(category, profile)]})
    return out


def main():
    catalogue = gen.load_catalogue()
    actions = {c: [a["id"] for a in catalogue["actions"] if c in a["categories"]] for c in catalogue["categories"]}
    cases = load_cases()
    train, val, test = split(cases)

    curve = []
    for k in KS:
        val_model = KnnRecommender(k, actions).fit(train)
        p1, p3, s, y = evaluate(model_scorer(val_model), val, ranker=model_ranker(val_model))
        curve.append((k, float(p1.mean()), float(p3.mean()), auc(s.ravel(), y.ravel())))
    best = max(curve, key=lambda r: (r[1], r[3]))[0]

    final_cases = train + val
    model = KnnRecommender(best, actions).fit(final_cases)
    knn = evaluate(model_scorer(model), test, ranker=model_ranker(model))
    popular = evaluate(lambda _, c: dict(zip(actions[c[0]], model.memory[c[0]][2])), test)

    # Τυχαία επιλογή: η αναμενόμενη τιμή είναι το ποσοστό right κάθε περιστατικού.
    rate = np.array([np.mean(list(c[2].values())) for c in test])
    random_p1 = (float(rate.mean()), *map(float, interval(lambda i: rate[i].mean(), len(test))))
    # Θεωρητικό όριο: κατάταξη με την πραγματική πιθανότητα της γεννήτριας.
    rows, truth = gen.generate()
    lookup = {}
    for r, p in zip(rows, truth):
        lookup.setdefault(r["case_id"], {})[r["action_id"]] = p
    order = np.random.default_rng(SPLIT_SEED).permutation(len(cases))
    test_truth = [list(lookup.values())[i] for i in sorted(order[int(.8 * len(cases)):])]
    oracle = evaluate(lambda i, _: test_truth[i], test)

    results = {name: summary(r) for name, r in (("knn", knn), ("popular", popular), ("oracle", oracle))}
    diff = knn[0].astype(float) - popular[0]
    lift = (float(diff.mean()), *map(float, interval(lambda i: diff[i].mean(), len(test))))
    # Η παλιά σταθερή ενέργεια κρίνεται μόνο όπου εμφανίστηκε, άρα και το k-NN στα ίδια περιστατικά.
    has = np.array([catalogue["defaults"][c[0]] in c[2] for c in test])
    fixed = np.array([c[2][catalogue["defaults"][c[0]]] for c in test if catalogue["defaults"][c[0]] in c[2]])

    out = HERE / "model"
    exported = export_model(model, final_cases, catalogue)
    (out / "knn_model.json").write_text(json.dumps(exported, ensure_ascii=False, separators=(",", ":")) + "\n", "utf8")
    (out / "golden_cases.json").write_text(json.dumps(golden(model, test), separators=(",", ":")) + "\n", "utf8")
    (out / "k_curve.svg").write_text(chart([(k, p) for k, p, _, _ in curve], best), "utf8")

    pct = lambda t: f"{t[0]:.1%} ({t[1]:.1%}–{t[2]:.1%})"
    num = lambda t: f"{t[0]:.3f} ({t[1]:.3f}–{t[2]:.3f})"
    line = lambda name, r: f"| {name} | {pct(r['p1'])} | {pct(r['p3'])} | {num(r['auc'])} |"
    verdict = ("Το k-NN ξεπερνά τη δημοφιλέστερη ενέργεια: το διάστημα της διαφοράς δεν περιλαμβάνει το 0."
               if lift[1] > 0 else "Η διαφορά από τη δημοφιλέστερη ενέργεια **δεν είναι ξεκάθαρη**: το διάστημα περιλαμβάνει το 0.")
    table = "\n".join(f"| {k}{' ← επιλογή' if k == best else ''} | {a:.1%} | {b:.1%} | {c:.3f} |" for k, a, b, c in curve)
    (HERE / "REPORT.md").write_text(f"""# Αποτελέσματα του k-NN recommender

Παράγεται από το `python ml/train.py`. Τα δεδομένα είναι **συνθετικά**: τα νούμερα δείχνουν αν το μοντέλο
έμαθε τις υποθέσεις της `preference_effects()`, όχι αν θα συμφωνούσαν πραγματικοί υπεύθυνοι.

## Διαχωρισμός

{len(cases)} περιστατικά × 5 ενέργειες: {len(train)} train, {len(val)} validation, {len(test)} test, **ανά περιστατικό**.
Το K επιλέχθηκε στο validation. Το test μετρήθηκε μία φορά, με μνήμη train + validation.

## Επιλογή K (validation)

![precision@1 για κάθε K](model/k_curve.svg)

| K | precision@1 | precision@3 | AUC |
|---|---|---|---|
{table}

## Τελική μέτρηση (test, 95% bootstrap ανά περιστατικό)

| Μέθοδος | precision@1 | precision@3 | AUC |
|---|---|---|---|
{line(f"**k-NN (K={best})**", results["knn"])}
{line("Δημοφιλέστερη ενέργεια της κατηγορίας", results["popular"])}
| Τυχαία επιλογή (αναμενόμενη τιμή) | {pct(random_p1)} | {pct(random_p1)} | 0.500 |
{line("Θεωρητικό όριο (γνωστές πιθανότητες)", results["oracle"])}

Διαφορά k-NN − δημοφιλέστερη στο precision@1: **{lift[0] * 100:+.1f} μονάδες** ({lift[1] * 100:+.1f} έως {lift[2] * 100:+.1f}). {verdict}

**Παλιά σταθερή ενέργεια:** στα {int(has.sum())} περιστατικά του test όπου εμφανίστηκε, εγκρίθηκε στο {fixed.mean():.1%}.
Η πρώτη πρόταση του k-NN στα ίδια περιστατικά εγκρίθηκε στο {knn[0][has].mean():.1%}.

*precision@1: πόσο συχνά η πρώτη πρόταση ήταν «right». Κατατάσσονται μόνο οι 5 ενέργειες με γνωστή απόφαση.*
""", "utf8")
    print((HERE / "REPORT.md").read_text("utf8"))


if __name__ == "__main__":
    main()
