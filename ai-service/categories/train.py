"""Train FinTwin's category classifier on the anonymised training export.

    cd ai-service
    python -I -m categories.train --data ../training-export-2026-12-01/categories.jsonl
    python -I -m categories.train --synthetic        # made-up payees, to try the pipeline

Writes categories/model/classifier.joblib (git-ignored: it's learned from
real users' data and the repo is public) and prints how good it is. The
walk-through is docs/ml/category-classifier.md.

The steps, in order:
  1. load    – read the JSON lines; keep rows whose category is one the model may answer
  2. label   – trust a row's category more when a person chose or confirmed it
  3. split   – hold out whole users, so the test asks "does it work for someone new?"
  4. fit     – hashed character n-grams → TF-IDF → logistic regression
  5. measure – accuracy, and precision at each confidence level
  6. pick    – the lowest confidence where at least 97% of answers are right
  7. save    – the pipeline, the threshold and the figures (no data)
"""
from __future__ import annotations

import argparse
import json
import random
import sys
from collections import Counter
from datetime import date
from pathlib import Path

from categories.classifier import DEFAULT_PATH, normalise
from categories.names import CATEGORIES

# The categories this model may answer: the same ones the language model is
# offered. People, own-account transfers and income are decided by rules.
ALLOWED = set(CATEGORIES)

# Where a row's category came from (Categorized.* in the backend), and how far
# to trust it as a label. A person's choice is worth most; a brand rule is
# right almost always; a guess from a shop word less so.
SOURCE_WEIGHT = {
    "USER": 3.0, "LEARNED": 2.0, "BRAND": 1.0, "MERCHANT_REF": 0.5,
    "SHOP_WORD": 0.5, "LLM": 1.0, "PROVIDED": 0.5,
    # Sorted automatically by the sorting agent, which includes this model's own
    # answers: learning from those would only teach it its own mistakes. They
    # count once a person has reviewed them (REVIEW_WEIGHT below).
    "LLM_AUTO": 0.0,
}
REVIEW_WEIGHT = {"CORRECTED": 3.0, "CONFIRMED": 3.0, "APPLIED": 2.0}

TARGET_PRECISION = 0.97     # of the answers it's "sure" about, at least this share must be right
MIN_SURE_ANSWERS = 20       # …measured on at least this many held-out answers
MIN_ROWS = 200              # below this, there isn't enough to learn from


# ── 1. load ────────────────────────────────────────────────────────────────

def load_rows(path: Path) -> list[dict]:
    rows = []
    with open(path, encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if not line:
                continue
            r = json.loads(line)
            if r.get("category") not in ALLOWED or r.get("direction") == "in":
                continue
            text = normalise(r.get("merchant") or "")
            if len(text) < 3:
                continue
            rows.append({"user": r.get("user") or "?", "text": text, "category": r["category"],
                         "method": r.get("method"), "review": r.get("review")})
    return rows


# ── 2. label ───────────────────────────────────────────────────────────────

def weight(row: dict) -> float:
    """How much this row counts when the model learns."""
    if row.get("review") in REVIEW_WEIGHT:
        return REVIEW_WEIGHT[row["review"]]
    return SOURCE_WEIGHT.get(row.get("method") or "", 0.0)


def dedupe(rows: list[dict]) -> list[dict]:
    """One row per (user, payee text): a daily chai shouldn't count 300 times."""
    best: dict[tuple, dict] = {}
    for r in rows:
        key = (r["user"], r["text"])
        if key not in best or weight(r) > weight(best[key]):
            best[key] = r
    return [r for r in best.values() if weight(r) > 0]


# ── 3. split ───────────────────────────────────────────────────────────────

def split_by_user(rows: list[dict], test_share: float = 0.25, seed: int = 7):
    """Whole users go to either training or testing, never both."""
    users = sorted({r["user"] for r in rows})
    random.Random(seed).shuffle(users)
    n_test = max(1, round(len(users) * test_share)) if len(users) > 1 else 0
    test_users = set(users[:n_test])
    train = [r for r in rows if r["user"] not in test_users]
    test = [r for r in rows if r["user"] in test_users]
    if not test:                                   # one user only: fall back to a row split
        random.Random(seed).shuffle(train)
        cut = int(len(train) * (1 - test_share))
        train, test = train[:cut], train[cut:]
    return train, test


# ── 4. fit ─────────────────────────────────────────────────────────────────

def build_pipeline():
    """Text in, category probabilities out.

    HashingVectorizer turns "swiggy limited" into counts of its 2–4 letter
    pieces (" sw", "swi", "wig", …), each hashed to one of 2^17 slots. Hashing
    means the model keeps no list of words, so no payee text is stored in it.
    TF-IDF then down-weights pieces that appear everywhere ("ltd", "pvt").
    LogisticRegression learns one weight per slot per category.
    """
    from sklearn.feature_extraction.text import HashingVectorizer, TfidfTransformer
    from sklearn.linear_model import LogisticRegression
    from sklearn.pipeline import Pipeline
    return Pipeline([
        ("pieces", HashingVectorizer(analyzer="char_wb", ngram_range=(2, 4), n_features=2 ** 17,
                                     alternate_sign=False, norm=None)),
        ("tfidf", TfidfTransformer(sublinear_tf=True)),
        ("model", LogisticRegression(C=8.0, max_iter=3000, class_weight="balanced")),
    ])


# ── 5 & 6. measure and pick ────────────────────────────────────────────────

def precision_at(probs, truth, classes, threshold: float) -> tuple[float, int]:
    """Of the answers with confidence ≥ threshold, the share that are right, and how many."""
    right = total = 0
    for row, want in zip(probs, truth):
        best = int(row.argmax())
        if row[best] >= threshold:
            total += 1
            right += classes[best] == want
    return (right / total if total else 0.0), total


def pick_threshold(probs, truth, classes) -> float | None:
    """The lowest confidence at which answers are right often enough, or None."""
    for t in [x / 100 for x in range(50, 100)]:
        p, n = precision_at(probs, truth, classes, t)
        if n >= MIN_SURE_ANSWERS and p >= TARGET_PRECISION:
            return t
    return None


# ── made-up data, to try the pipeline without real users ───────────────────

SYNTHETIC = {
    "Food": ["swiggy", "zomato", "dominos pizza", "haldiram", "chai point", "cafe coffee day", "burger king", "kfc"],
    "Groceries": ["bigbasket", "blinkit", "zepto", "dmart", "more supermarket", "fresh vegetables", "kirana store"],
    "Transport": ["uber india", "ola cabs", "rapido", "indian oil", "hp petrol pump", "fastag", "metro card"],
    "Shopping": ["amazon", "flipkart", "myntra", "ajio", "croma", "decathlon", "lenskart"],
    "Bills": ["airtel", "jio prepaid", "bescom", "tata play", "act fibernet", "mahanagar gas"],
    "Entertainment": ["netflix", "bookmyshow", "spotify", "pvr cinemas", "hotstar"],
    "Health": ["apollo pharmacy", "medplus", "practo", "cult fit", "city hospital", "tata 1mg"],
    "Travel": ["irctc", "makemytrip", "indigo airlines", "oyo rooms", "goibibo"],
    "Investments": ["groww", "zerodha", "kuvera", "upstox", "coin by zerodha"],
    "EMI": ["bajaj finance", "hdfc loan emi", "home credit", "tvs credit"],
    "Education": ["byjus", "unacademy", "coursera", "school fees"],
    "Housing": ["nobroker rent", "society maintenance", "urban company"],
}


def synthetic_rows(users: int = 40, seed: int = 3) -> list[dict]:
    """Made-up labelled rows: each user pays a random mix of brands, written the way banks write them."""
    rnd = random.Random(seed)
    rows = []
    for u in range(users):
        for cat, names in SYNTHETIC.items():
            for name in rnd.sample(names, k=min(len(names), rnd.randint(2, 5))):
                bank = rnd.choice(["UPI/DR/{n}/{p}", "{p} PVT LTD", "POS {n} {p}", "Paid to {p}", "{p}"])
                rows.append({"user": f"u{u}", "category": cat, "method": rnd.choice(["BRAND", "USER", "LEARNED"]),
                             "review": None,
                             "text": normalise(bank.format(n=rnd.randint(1000, 99999), p=name.upper()))})
    return rows


# ── 7. the whole run ───────────────────────────────────────────────────────

def train(rows: list[dict], out: Path | None, min_rows: int = MIN_ROWS) -> dict:
    rows = dedupe(rows)
    if len(rows) < min_rows:
        raise SystemExit(f"Only {len(rows)} usable rows; at least {min_rows} are needed. Collect more labels first.")
    train_rows, test_rows = split_by_user(rows)
    pipe = build_pipeline()
    pipe.fit([r["text"] for r in train_rows], [r["category"] for r in train_rows],
             model__sample_weight=[weight(r) for r in train_rows])

    classes = list(pipe.classes_)
    probs = pipe.predict_proba([r["text"] for r in test_rows])
    truth = [r["category"] for r in test_rows]
    accuracy, _ = precision_at(probs, truth, classes, 0.0)
    threshold = pick_threshold(probs, truth, classes)
    sure_precision, sure_count = precision_at(probs, truth, classes, threshold) if threshold else (0.0, 0)

    mistakes = Counter()
    for row, want in zip(probs, truth):
        got = classes[int(row.argmax())]
        if got != want:
            mistakes[(want, got)] += 1

    report = {
        "trained": date.today().isoformat(),
        "rows": len(rows), "users": len({r["user"] for r in rows}),
        "trainRows": len(train_rows), "testRows": len(test_rows),
        "accuracy": round(accuracy, 3),
        "threshold": threshold,
        "surePrecision": round(sure_precision, 3),
        "sureShare": round(sure_count / len(test_rows), 3) if test_rows else 0.0,
        "perCategory": dict(Counter(r["category"] for r in rows)),
        "topMistakes": [f"{w} taken for {g}: {n}" for (w, g), n in mistakes.most_common(5)],
    }

    # Fit again on everything for the saved model: the held-out users were for measuring only
    final = build_pipeline()
    final.fit([r["text"] for r in rows], [r["category"] for r in rows],
              model__sample_weight=[weight(r) for r in rows])
    if out is not None:
        import joblib
        out.parent.mkdir(parents=True, exist_ok=True)
        joblib.dump({"pipeline": final, "threshold": threshold, "meta": report}, out, compress=3)
        (out.with_suffix(".json")).write_text(json.dumps(report, indent=2))
    return report


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    src = ap.add_mutually_exclusive_group(required=True)
    src.add_argument("--data", type=Path, help="categories.jsonl from scripts/export-training-data.sh")
    src.add_argument("--synthetic", action="store_true", help="made-up payees, to try the pipeline")
    ap.add_argument("--out", type=Path, default=DEFAULT_PATH)
    ap.add_argument("--dry-run", action="store_true", help="measure only, don't save")
    a = ap.parse_args(argv)

    rows = synthetic_rows() if a.synthetic else load_rows(a.data)
    out = None if a.dry_run else (a.out if not a.synthetic or a.out != DEFAULT_PATH else a.out.with_name("synthetic.joblib"))
    report = train(rows, out)
    print(json.dumps(report, indent=2))
    if report["threshold"] is None:
        print(f"\nNot sure enough yet: no confidence level gave {TARGET_PRECISION:.0%} right answers "
              f"on {MIN_SURE_ANSWERS}+ held-out rows. The model is saved but will never act alone.", file=sys.stderr)
    if out:
        print(f"\nSaved {out}", file=sys.stderr)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
