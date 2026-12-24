"""k-NN recommender, τα 5 βήματα του μαθήματος:

1. προφίλ → 2. match με κάθε παλιό περιστατικό → 3. κρατάμε τα K πιο όμοια
→ 4. ψηφίζουν όσα είδαν την ενέργεια, με βάρος το match → 5. top 5.

match = 1 − μέση απόκλιση (κάθε απόκλιση στην κλίμακα 0–1). Όλα υπολογίζονται σε
ακέραια εξηκοστά, ώστε Python, JavaScript και Kotlin να βρίσκουν τους ίδιους γείτονες.
"""
import numpy as np

UNIT = 60
AREAS = ("island", "city", "mountain")
GOALS = ("fast", "cheap", "lasting")
# Αριθμητικά: UNIT / εύρος τιμών. Κατηγορικά: ίδιο = 0, διαφορετικό = UNIT.
NUMERIC = (("severity", 60), ("stars", 15), ("recurrence_30d", 15), ("days_since", 1), ("price_tier", 30))
NOMINAL = ("area_type", "guest_present", "manager_goal")
FEATURES = tuple(n for n, _ in NUMERIC) + NOMINAL
FULL = UNIT * len(FEATURES)
SCALE = np.array([s for _, s in NUMERIC])


def encode(case):
    """Προφίλ → 8 ακέραιοι, με τη σειρά του FEATURES."""
    return [int(case[n]) for n, _ in NUMERIC] + [
        AREAS.index(case["area_type"]), int(case["guest_present"]), GOALS.index(case["manager_goal"])]


def distances(profiles, x):
    profiles, x, n = np.asarray(profiles), np.asarray(x), len(NUMERIC)
    return (np.abs(profiles[:, :n] - x[:n]) * SCALE).sum(1) + UNIT * (profiles[:, n:] != x[n:]).sum(1)


def match(a, b):
    return 1 - int(distances([a], b)[0]) / FULL


class KnnRecommender:
    def __init__(self, k, actions):
        """actions: {category: [action_id, ...]} με τη σειρά του καταλόγου."""
        self.k, self.actions = k, actions

    def fit(self, cases):
        """cases: [(category, profile, {action_id: 0/1})]. Εκπαίδευση = αποθήκευση παραδειγμάτων."""
        self.memory = {}
        for category, ids in self.actions.items():
            own = [c for c in cases if c[0] == category]
            votes = np.array([[v.get(a, -1) for a in ids] for _, _, v in own])   # -1 = δεν την είδε
            seen = votes >= 0
            base = np.where(seen, votes, 0).sum(0) / np.maximum(seen.sum(0), 1)
            self.memory[category] = np.array([p for _, p, _ in own]), votes, base
        return self

    def neighbours(self, category, profile):
        d = distances(self.memory[category][0], profile)
        order = np.argsort(d, kind="stable")[:self.k]       # ισοβαθμία: προηγείται το παλιότερο παράδειγμα
        return order, FULL - d[order]

    def scores(self, category, profile):
        """[(action_id, πιθανότητα έγκρισης, πλήθος ψήφων)] με τη σειρά του καταλόγου."""
        _, votes, base = self.memory[category]
        idx, w = self.neighbours(category, profile)
        out = []
        for j, a in enumerate(self.actions[category]):
            seen = votes[idx, j] >= 0
            total = int(w[seen].sum())
            yes = int(w[votes[idx, j] == 1].sum())
            # Κανείς γείτονας δεν την είδε: γενικό ποσοστό έγκρισης, και κατατάσσεται τελευταία.
            out.append((a, yes / total if total else float(base[j]), int(seen.sum()) if total else 0))
        return out

    def recommend(self, category, profile, top=5):
        s = self.scores(category, profile)
        return sorted(s, key=lambda r: (r[2] == 0, -r[1], -r[2]))[:top]      # stable → σειρά καταλόγου
