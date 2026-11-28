"""FinTwin's own category classifier: a small model trained on labelled,
anonymised transactions (see categories/train.py and docs/ml/category-classifier.md).

It answers payees it is confident about before the language model is asked,
so common payees are sorted locally: faster, free, and the name never leaves
FinTwin. Anything below its confidence threshold goes to Gemini as before.

The model file is trained from real users' data, so it is never committed
(the repo is public). It lives at CATEGORY_MODEL_PATH, default
categories/model/classifier.joblib; without it everything goes to Gemini.
"""
from __future__ import annotations

import logging
import os
import re
import threading
from pathlib import Path

logger = logging.getLogger(__name__)

DEFAULT_PATH = Path(__file__).resolve().parent / "model" / "classifier.joblib"

# Bank wording that says nothing about the payee ("UPI/DR/412345/...", "Paid to")
_NOISE = re.compile(
    r"\b(upi|imps|neft|rtgs|ach|nach|pos|ecom|dr|cr|txn|ref|no|paid|to|from|via|payment|transfer|p2m|p2a)\b"
)
_DIGITS = re.compile(r"\d+")
_NON_WORD = re.compile(r"[^a-z& ]+")
_SPACES = re.compile(r"\s+")


def normalise(payee: str) -> str:
    """The payee text the model sees, the same in training and serving.

    Lower-case, digits and punctuation gone (reference numbers, masked
    account numbers), bank boilerplate words removed, spaces collapsed.
    "UPI/DR/4123/SWIGGY LIMITED/Paid to" -> "swiggy limited".
    """
    s = (payee or "").lower()
    s = _DIGITS.sub(" ", s)
    s = _NON_WORD.sub(" ", s)
    s = _NOISE.sub(" ", s)
    return _SPACES.sub(" ", s).strip()


class _Loaded:
    def __init__(self, bundle: dict):
        self.pipeline = bundle["pipeline"]
        self.threshold = bundle.get("threshold")          # None: never sure
        self.classes = list(self.pipeline.classes_)
        self.meta = bundle.get("meta", {})


_lock = threading.Lock()
_model: _Loaded | None = None
_loaded_from: str | None = None


def _path() -> Path:
    return Path(os.getenv("CATEGORY_MODEL_PATH") or DEFAULT_PATH)


def load(path: Path | None = None) -> _Loaded | None:
    """The trained model, or None when there isn't one (or it can't be read)."""
    global _model, _loaded_from
    p = Path(path) if path else _path()
    with _lock:
        if _loaded_from == str(p):
            return _model
        _loaded_from = str(p)
        _model = None
        if not p.is_file():
            return None
        try:
            import joblib                       # only needed once a model exists
            bundle = joblib.load(p)             # our own file: never load one from elsewhere
            _model = _Loaded(bundle)
            logger.info("Category classifier loaded: %d categories, threshold %s",
                        len(_model.classes), _model.threshold)
        except Exception as e:                  # a bad file must not take the service down
            logger.warning("Category classifier not loaded: %s", type(e).__name__)
            _model = None
        return _model


def reset() -> None:
    """Forget the loaded model (tests, or after replacing the file)."""
    global _model, _loaded_from
    with _lock:
        _model, _loaded_from = None, None


def predict(payees: list[str], path: Path | None = None) -> dict[str, tuple[str, float]]:
    """{payee: (category, confidence)} for the payees the model is sure about.

    Only answers at or above the model's threshold are returned; an empty dict
    when there is no model, no threshold, or nothing clears it.
    """
    m = load(path)
    if m is None or m.threshold is None or not payees:
        return {}
    texts = [normalise(p) for p in payees]
    keep = [i for i, t in enumerate(texts) if len(t) >= 3]
    if not keep:
        return {}
    probs = m.pipeline.predict_proba([texts[i] for i in keep])
    out: dict[str, tuple[str, float]] = {}
    for row, i in zip(probs, keep):
        best = int(row.argmax())
        if row[best] >= m.threshold:
            out[payees[i]] = (m.classes[best], float(row[best]))
    return out


def info(path: Path | None = None) -> dict:
    """What's loaded, for the admin page: no data, just figures."""
    m = load(path)
    if m is None:
        return {"loaded": False}
    return {"loaded": True, "threshold": m.threshold, "categories": m.classes, **m.meta}
