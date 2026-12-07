"""FinTwin's own category classifier: training, the confidence gate, and
answering sure payees before the language model is asked."""

from unittest.mock import patch

import pytest

from categories import classifier, suggest as s, train


@pytest.fixture(scope="module")
def model_path(tmp_path_factory):
    path = tmp_path_factory.mktemp("model") / "classifier.joblib"
    report = train.train(train.synthetic_rows(users=12), path, min_rows=50)
    assert report["threshold"] is not None
    return path


@pytest.fixture(autouse=True)
def fresh():
    classifier.reset()
    yield
    classifier.reset()


def test_bank_wording_is_stripped_the_same_way_everywhere():
    assert classifier.normalise("UPI/DR/412345/SWIGGY LIMITED/Paid to") == "swiggy limited"
    assert classifier.normalise("POS 4411 XXXX1234 BIGBASKET") == "xxxx bigbasket"
    assert classifier.normalise("") == ""


def test_rows_from_people_income_or_unknown_categories_are_not_learned(tmp_path):
    f = tmp_path / "c.jsonl"
    f.write_text("\n".join([
        '{"user":"a","merchant":"Swiggy","direction":"out","category":"Food","method":"BRAND"}',
        '{"user":"a","merchant":"Asha Rao","direction":"out","category":"People","method":"PERSON"}',
        '{"user":"a","merchant":"Acme Salary","direction":"in","category":"Food","method":"USER"}',
        '{"user":"a","merchant":"12","direction":"out","category":"Food","method":"USER"}',
    ]))
    rows = train.load_rows(f)
    assert [r["text"] for r in rows] == ["swiggy"]


def test_a_persons_choice_counts_more_and_repeats_count_once():
    rows = [{"user": "a", "text": "chai point", "category": "Food", "method": "SHOP_WORD", "review": None},
            {"user": "a", "text": "chai point", "category": "Food", "method": "USER", "review": "CORRECTED"},
            {"user": "a", "text": "mystery", "category": "Food", "method": "NONE", "review": None}]
    kept = train.dedupe(rows)
    assert len(kept) == 1 and train.weight(kept[0]) == 3.0


def test_users_never_appear_in_both_training_and_testing():
    train_rows, test_rows = train.split_by_user(train.synthetic_rows(users=10))
    assert not {r["user"] for r in train_rows} & {r["user"] for r in test_rows}


def test_too_little_data_is_refused():
    with pytest.raises(SystemExit):
        train.train(train.synthetic_rows(users=1)[:20], None)


def test_the_model_answers_only_what_clears_its_threshold(model_path):
    out = classifier.predict(["UPI/DR/1234/SWIGGY/Paid to", "ZERODHA BROKING LTD", "qq"], path=model_path)
    assert out["UPI/DR/1234/SWIGGY/Paid to"][0] == "Food"
    assert out["ZERODHA BROKING LTD"][0] == "Investments"
    assert "qq" not in out                                   # too short to judge
    assert all(conf >= classifier.load(model_path).threshold for _, conf in out.values())


def test_no_model_means_no_answers(tmp_path):
    assert classifier.predict(["Swiggy"], path=tmp_path / "missing.joblib") == {}
    assert classifier.info(tmp_path / "missing.joblib") == {"loaded": False}


def test_the_model_stores_no_payee_text(model_path):
    raw = model_path.read_bytes()
    for word in (b"swiggy", b"zerodha", b"bigbasket"):
        assert word not in raw


def test_sure_payees_skip_the_language_model(model_path, monkeypatch):
    monkeypatch.setenv("CATEGORY_MODEL_PATH", str(model_path))
    asked = []

    def fake_ask(prompt, **kw):
        asked.append(prompt)
        return '{"1": {"category": "Shopping", "sure": false}}'

    with patch.object(s, "ask", side_effect=fake_ask):
        out = s.suggest(["SWIGGY LIMITED", "Krishna Enterprises"])
    assert out["suggestions"]["SWIGGY LIMITED"] == "Food" and out["sure"]["SWIGGY LIMITED"] is True
    assert out["answeredLocally"] >= 1
    # only the unknown payee went out ("Swiggy" alone is one of the prompt's own examples)
    assert len(asked) == 1 and "Krishna" in asked[0] and "SWIGGY LIMITED" not in asked[0].upper()
