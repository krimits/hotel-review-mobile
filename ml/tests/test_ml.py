import csv
import json
import sys
import tempfile
import unittest
from collections import defaultdict
from pathlib import Path

ML = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ML))

import generate_data as gen  # noqa: E402
import train  # noqa: E402
from knn import FULL, KnnRecommender, encode, match  # noqa: E402

CSV = ML / "data" / "action_choices.csv"
BASE = dict(severity=2, stars=3, recurrence_30d=1, days_since=0, price_tier=2, area_type="city",
            guest_present=1, manager_goal="fast")


class DataTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        with open(CSV, encoding="utf8") as f:
            cls.rows = list(csv.DictReader(f))

    def test_ten_thousand_complete_rows_within_range(self):
        self.assertEqual(len(self.rows), 10_000)
        limits = dict(severity=(2, 3), stars=(1, 5), recurrence_30d=(1, 5), days_since=(0, 60),
                      price_tier=(1, 3), guest_present=(0, 1))
        for r in self.rows:
            self.assertTrue(all(r.values()))
            for name, (lo, hi) in limits.items():
                self.assertTrue(lo <= int(r[name]) <= hi, (name, r))
            self.assertIn(r["area_type"], gen.AREAS)
            self.assertIn(r["manager_goal"], gen.GOALS)
            self.assertIn(r["label"], ("right", "left"))

    def test_each_case_shows_five_different_actions_of_its_category(self):
        catalogue = {a["id"]: a for a in gen.load_catalogue()["actions"]}
        shown = defaultdict(list)
        for r in self.rows:
            self.assertIn(r["category"], catalogue[r["action_id"]]["categories"])
            shown[r["case_id"]].append(r["action_id"])
        self.assertEqual(len(shown), 2000)
        self.assertTrue(all(len(v) == 5 == len(set(v)) for v in shown.values()))

    def test_right_share_is_balanced(self):
        share = sum(r["label"] == "right" for r in self.rows) / len(self.rows)
        self.assertTrue(.35 <= share <= .60, share)

    def test_file_is_reproducible(self):
        with tempfile.TemporaryDirectory() as d:
            gen.write_csv(gen.generate()[0], Path(d) / "again.csv")
            self.assertEqual((Path(d) / "again.csv").read_bytes(), CSV.read_bytes())

    def test_catalogue(self):
        c = gen.load_catalogue()
        for category in c["categories"]:
            n = sum(category in a["categories"] for a in c["actions"])
            self.assertTrue(7 <= n <= 8, (category, n))
            self.assertTrue(any(a["id"] == c["defaults"][category] and category in a["categories"] for a in c["actions"]))


class KnnTest(unittest.TestCase):
    def test_match_by_hand(self):
        a = encode(BASE)
        self.assertEqual(match(a, a), 1)
        # αστέρια 3→5 = 2/4, μέρες 0→30 = 30/60, άλλη περιοχή = 1 → μέση απόκλιση 2/8
        self.assertAlmostEqual(match(a, encode({**BASE, "stars": 5, "days_since": 30, "area_type": "island"})), 1 - 2 / 8)
        opposite = dict(severity=3, stars=5, recurrence_30d=5, days_since=60, price_tier=1, area_type="island",
                        guest_present=0, manager_goal="lasting")
        far = dict(BASE, stars=1, price_tier=3)
        self.assertEqual(match(encode(far), encode(opposite)), 0)

    def test_weighted_vote_by_hand(self):
        a = encode(BASE)
        near = encode({**BASE, "guest_present": 0})                      # match 7/8
        far = encode({**BASE, "guest_present": 0, "area_type": "island"})  # match 6/8
        out = encode({**BASE, "guest_present": 0, "area_type": "island", "manager_goal": "cheap"})
        m = KnnRecommender(3, {"x": ["A", "B", "C"]}).fit(
            [("x", near, {"A": 1}), ("x", far, {"A": 0, "B": 1}), ("x", a, {"B": 0}), ("x", out, {"C": 1})])
        s = {name: (p, n) for name, p, n in m.scores("x", a)}
        self.assertEqual(s["A"], (7 / 13, 2))         # (7·1 + 6·0) / (7 + 6)
        self.assertEqual(s["B"], (6 / 14, 2))         # (6·1 + 8·0) / (6 + 8)
        self.assertEqual(s["C"], (1.0, 0))            # το μόνο που την είδε είναι εκτός των K
        self.assertEqual([r[0] for r in m.recommend("x", a)], ["A", "B", "C"])

    def test_ties_keep_the_older_example(self):
        a = encode(BASE)
        m = KnnRecommender(1, {"x": ["A"]}).fit([("x", a, {"A": 1}), ("x", a, {"A": 0})])
        self.assertEqual(m.scores("x", a)[0][1], 1)


class TrainingTest(unittest.TestCase):
    def test_no_case_is_in_two_splits(self):
        tagged = [(i,) for i in range(2000)]
        parts = [set(p) for p in train.split(tagged)]
        self.assertEqual([len(p) for p in parts], [1200, 400, 400])
        self.assertEqual(len(set.union(*parts)), 2000)

    def test_auc(self):
        self.assertEqual(train.auc([.1, .2, .3, .4], [0, 0, 1, 1]), 1)
        self.assertEqual(train.auc([.5, .5, .5, .5], [0, 1, 0, 1]), .5)

    def test_exported_files_match_the_data(self):
        catalogue = gen.load_catalogue()
        exported = json.loads((ML / "model" / "knn_model.json").read_text("utf8"))
        actions = {c: [a["id"] for a in catalogue["actions"] if c in a["categories"]] for c in catalogue["categories"]}
        a, b, test = train.split(train.load_cases())
        model = KnnRecommender(exported["k"], actions).fit(a + b)
        self.assertEqual(json.loads(json.dumps(train.export_model(model, a + b, catalogue))), exported)
        cases = json.loads((ML / "model" / "golden_cases.json").read_text("utf8"))
        self.assertEqual(json.loads(json.dumps(train.golden(model, test))), cases)
        self.assertEqual(len(cases), 50)
        self.assertTrue(all(len(c["top5"]) == 5 for c in cases))


if __name__ == "__main__":
    unittest.main()
