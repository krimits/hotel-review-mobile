"""Βήμα 3: βάζει το ίδιο εκπαιδευμένο μοντέλο στο Web και στο Android.

    python ml/embed_model.py

Web: μέσα στο index.html, ανάμεσα στα σημάδια KNN_MODEL (το app ανοίγει με διπλό κλικ και το CSP
απαγορεύει αιτήματα δικτύου, άρα δεν γίνεται fetch). Android: αντίγραφο στα assets.
"""
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ASSET = ROOT / "android-app/app/src/main/assets/knn_model.json"
MARKED = re.compile(r"(/\*KNN_MODEL_START\*/).*?(/\*KNN_MODEL_END\*/)", re.S)

if __name__ == "__main__":
    text = (ROOT / "ml/model/knn_model.json").read_text("utf8").strip()
    assert "</" not in text
    page = ROOT / "index.html"
    html, n = MARKED.subn(lambda m: m[1] + text + m[2], page.read_text("utf8"))
    assert n == 1, "Δεν βρέθηκαν τα σημάδια KNN_MODEL στο index.html"
    page.write_text(html, "utf8")
    ASSET.parent.mkdir(parents=True, exist_ok=True)
    ASSET.write_text(text + "\n", "utf8")
    print(f"{len(text) / 1024:.0f} KB → index.html, {ASSET.relative_to(ROOT)}")
