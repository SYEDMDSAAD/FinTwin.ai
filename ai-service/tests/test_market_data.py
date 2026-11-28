import pytest
"""Discover-page market data: AMFI fund list, returns from NAV history, stocks."""
from unittest.mock import MagicMock, patch

from fastapi.testclient import TestClient

import app as app_module
from market import data

NAVALL = """Scheme Code;ISIN Div Payout/ ISIN Growth;ISIN Div Reinvestment;Scheme Name;Net Asset Value;Date

Open Ended Schemes(Equity Scheme - Flexi Cap Fund)

PPFAS Mutual Fund

122639;INF879O01019;-;Parag Parikh Flexi Cap Fund - Regular Plan - Growth;78.1234;21-Sep-2026
122640;INF879O01027;-;Parag Parikh Flexi Cap Fund - Direct Plan - Growth;88.4567;21-Sep-2026

Open Ended Schemes(Debt Scheme - Liquid Fund)

Axis Mutual Fund

112210;INF846K01CX4;-;Axis Liquid Fund - Direct Plan - Growth;2890.11;21-Sep-2026
112211;INF846K01CY2;-;Axis Liquid Fund - Wound up;N.A.;21-Sep-2026
"""


# The format AMFI serves now: plan and option in their own columns
NAVALL_8 = """Scheme Code;ISIN Div Payout/ ISIN Growth;ISIN Div Reinvestment;Scheme Name;Plan;Option;Net Asset Value;Date

Open Ended Schemes(Children\u2019s Fund - Childrens' Fund)

Axis Mutual Fund

135762;INF846K01WO1;-;Axis Children's Fund;Direct Plan;Growth Option;29.9528;21-Sep-2026
135760;INF846K01WK9;-;Axis Children's Fund;Regular Plan;IDCW Option;24.0617;21-Sep-2026
"""


def test_parse_navall_reads_the_current_eight_column_format():
    funds = data.parse_navall(NAVALL_8)
    f = funds["135762"]
    assert f.name == "Axis Children's Fund - Direct Plan - Growth Option"
    assert f.nav == 29.9528 and f.nav_date == "21-Sep-2026"
    assert f.amc == "Axis Mutual Fund" and f.category.startswith("Children")


def test_parse_navall_reads_category_amc_and_skips_dead_schemes():
    funds = data.parse_navall(NAVALL)
    assert set(funds) == {"122639", "122640", "112210"}          # N.A. NAV dropped
    f = funds["122640"]
    assert f.amc == "PPFAS Mutual Fund"
    assert f.category == "Equity Scheme - Flexi Cap Fund"
    assert f.nav == 88.4567 and f.nav_date == "21-Sep-2026" and f.isin == "INF879O01027"
    assert funds["112210"].category == "Debt Scheme - Liquid Fund"


def _with_funds(monkeypatch):
    monkeypatch.setattr(data, "_funds", data.parse_navall(NAVALL))
    monkeypatch.setattr(data, "_funds_loaded_at", 10**12)          # fresh


def test_search_needs_every_word_and_puts_direct_growth_first(monkeypatch):
    _with_funds(monkeypatch)
    hits = data.search_funds("parag flexi")
    assert [h["code"] for h in hits] == ["122640", "122639"]
    assert data.search_funds("parag liquid") == []
    assert data.search_funds("liquid")[0]["amc"] == "Axis Mutual Fund"


def test_returns_are_cagr_from_nav_history():
    # NAV doubled in 3 years -> ~25.99% a year; up 10% in the last year
    history = [
        {"date": "21-09-2026", "nav": "200"},
        {"date": "22-09-2025", "nav": "181.8181"},
        {"date": "21-09-2023", "nav": "100"},
    ]
    r = data.returns_from_history(history)
    assert r["1y"] == 10.0
    assert r["3y"] == 25.99
    assert "5y" not in r                                            # not enough history


def test_a_stalled_history_api_costs_a_number_not_the_request(monkeypatch):
    import requests
    monkeypatch.setattr(data, "_returns_cache", {})
    with patch.object(data.requests, "get", side_effect=requests.exceptions.ReadTimeout()):
        assert data.fund_returns("122640") == {}


def test_stock_search_keeps_indian_equities_only():
    fake = MagicMock()
    fake.quotes = [
        {"symbol": "TMCV.NS", "shortname": "TATA MOTORS", "exchange": "NSI", "quoteType": "EQUITY"},
        {"symbol": "TMCV.BO", "shortname": "Tata Motors", "exchange": "BSE", "quoteType": "EQUITY"},
        {"symbol": "TTM", "shortname": "Tata Motors ADR", "exchange": "NYQ", "quoteType": "EQUITY"},
        {"symbol": "0P0000XVJK.BO", "shortname": "Some fund", "exchange": "BSE", "quoteType": "MUTUALFUND"},
    ]
    with patch("yfinance.Search", return_value=fake):
        hits = data.search_stocks("tata motors")
    assert [(h["symbol"], h["exchange"]) for h in hits] == [("TMCV.NS", "NSE"), ("TMCV.BO", "BSE")]


def test_quotes_add_the_nse_suffix_and_report_change(monkeypatch):
    monkeypatch.setattr(data, "_quote_cache", {})
    ticker = MagicMock()
    ticker.fast_info = {"last_price": 110.0, "previous_close": 100.0}
    with patch("yfinance.Ticker", return_value=ticker) as t:
        q = data.quotes(["tmcv"])
    t.assert_called_with("TMCV.NS")
    assert q == [{"symbol": "TMCV.NS", "price": 110.0, "previousClose": 100.0, "changePct": 10.0}]


client = TestClient(app_module.app)
KEY = {"x-internal-key": "test-internal-key"}


def test_discover_routes_need_the_internal_key_and_answer(monkeypatch):
    _with_funds(monkeypatch)
    assert client.get("/discover/funds/search", params={"q": "parag"}).status_code == 403
    r = client.get("/discover/funds/search", params={"q": "parag"}, headers=KEY)
    assert r.status_code == 200 and r.json()[0]["code"] == "122640"
    monkeypatch.setattr(data, "fund_returns", lambda code: {"1y": 12.3})
    r = client.get("/discover/funds/122640", headers=KEY)
    assert r.json()["returns"] == {"1y": 12.3}
    assert client.get("/discover/funds/999999", headers=KEY).status_code == 404
    assert client.get("/discover/funds/abc", headers=KEY).status_code == 400


# ── Prices on a past date ─────────────────────────────────────────────────────

import pandas as pd  # noqa: E402


def _history(rows):
    idx = pd.to_datetime([d for d, _ in rows])
    return pd.DataFrame({"Close": [p for _, p in rows]}, index=idx)


def test_a_weekend_purchase_takes_the_next_trading_days_close():
    ticker = MagicMock()
    ticker.history.return_value = _history([("2026-03-13", 835.0), ("2026-03-16", 840.6), ("2026-03-17", 845.0)])
    with patch("yfinance.Ticker", return_value=ticker) as t:
        r = data.stock_price_on("hdfcbank", "2026-03-14")          # a Saturday
    t.assert_called_with("HDFCBANK.NS")
    assert r == {"symbol": "HDFCBANK.NS", "date": "2026-03-16", "price": 840.6}


def test_today_before_the_close_uses_the_latest_trade():
    ticker = MagicMock()
    ticker.history.return_value = _history([("2026-09-21", 740.0)])
    with patch("yfinance.Ticker", return_value=ticker):
        assert data.stock_price_on("HDFCBANK.NS", "2026-09-22")["price"] == 740.0


def test_no_price_history_means_no_answer():
    ticker = MagicMock()
    ticker.history.return_value = pd.DataFrame()
    with patch("yfinance.Ticker", return_value=ticker):
        assert data.stock_price_on("NOPE", "2026-01-01") is None


@pytest.fixture(autouse=True)
def _fresh_nav_history():
    data._HISTORY_CACHE.clear()
    yield
    data._HISTORY_CACHE.clear()


def _mfapi(points):
    resp = MagicMock()
    resp.json.return_value = {"data": [{"date": d, "nav": n} for d, n in points]}
    resp.raise_for_status.return_value = None
    return resp


def test_fund_units_are_allotted_at_the_next_business_days_nav():
    with patch.object(data.requests, "get", return_value=_mfapi(
            [("23-09-2025", "86.5"), ("22-09-2025", "86.2413"), ("19-09-2025", "85.9")])):
        assert data.fund_nav_on("122640", "2025-09-20") == {"code": "122640", "date": "2025-09-22", "nav": 86.2413}


def test_fund_nav_survives_one_stalled_attempt():
    import requests
    with patch.object(data.requests, "get", side_effect=[requests.exceptions.ReadTimeout(),
                                                          _mfapi([("22-09-2025", "86.2413")])]):
        assert data.fund_nav_on("122640", "2025-09-22")["nav"] == 86.2413


def test_a_date_before_the_fund_existed_has_no_nav():
    with patch.object(data.requests, "get", return_value=_mfapi([("22-09-2025", "86.2413")])):
        assert data.fund_nav_on("122640", "2010-01-01") is None


def test_price_on_routes_validate_the_date(monkeypatch):
    assert client.get("/discover/stocks/price-on", params={"symbol": "X", "date": "22/09/2026"}, headers=KEY).status_code == 422
    monkeypatch.setattr(data, "stock_price_on", lambda s, d: None)
    assert client.get("/discover/stocks/price-on", params={"symbol": "X", "date": "2026-09-22"}, headers=KEY).status_code == 404


def test_latest_nav_route_skips_return_history(monkeypatch):
    _with_funds(monkeypatch)
    called = []
    monkeypatch.setattr(data, "fund_returns", lambda c: called.append(c) or {})
    r = client.get("/discover/funds/122640/latest", headers=KEY)
    assert r.json() == {"code": "122640", "name": "Parag Parikh Flexi Cap Fund - Direct Plan - Growth",
                        "nav": 88.4567, "date": "21-Sep-2026"}
    assert called == []



def test_monthly_navs_keep_each_months_last_nav_and_cache_the_history():
    resp = _mfapi([("31-10-2026", "90.0"), ("30-10-2026", "89.0"), ("29-09-2026", "85.0"),
                   ("28-08-2026", "80.0"), ("02-09-2026", "81.0")])
    with patch.object(data.requests, "get", return_value=resp) as get:
        assert data.fund_monthly_navs("122640", "2026-09") == [
            {"month": "2026-09", "nav": 85.0}, {"month": "2026-10", "nav": 90.0}]
        data.fund_nav_on("122640", "2026-10-30")
        assert get.call_count == 1


def test_monthly_route_checks_the_code_and_month(monkeypatch):
    monkeypatch.setattr(data, "fund_monthly_navs", lambda c, s: [{"month": s, "nav": 1.0}])
    assert client.get("/discover/funds/abc/monthly", params={"since": "2026-01"}, headers=KEY).status_code == 400
    assert client.get("/discover/funds/1/monthly", params={"since": "2026-1"}, headers=KEY).status_code == 422
    assert client.get("/discover/funds/1/monthly", params={"since": "2026-01"}, headers=KEY).json() == [{"month": "2026-01", "nav": 1.0}]


# ── Fund page charts and collections ────────────────────────────────────────

from datetime import datetime as _dt, timedelta as _td
from market import data as _data


def _series(days, start_nav=10.0, step=0.01):
    base = _dt(2020, 1, 1)
    return [(base + _td(days=i), start_nav + i * step) for i in range(days)]


def test_fund_history_cuts_to_the_range_and_reports_the_change(monkeypatch):
    pts = _series(2000)
    monkeypatch.setattr(_data, "_nav_history", lambda code: pts)
    one_year = _data.fund_history("1", "1Y")
    assert one_year["since"] == "2020-01-01"
    first = _dt.fromisoformat(one_year["points"][0]["date"])
    assert (pts[-1][0] - first).days <= 366
    assert one_year["change"] > 0
    assert len(_data.fund_history("1", "ALL")["points"]) <= _data._MAX_POINTS + 1


def test_fund_history_is_empty_not_an_error_without_navs(monkeypatch):
    monkeypatch.setattr(_data, "_nav_history", lambda code: [])
    assert _data.fund_history("1", "1Y")["points"] == []


def test_thin_keeps_the_last_point():
    pts = list(range(1000))
    out = _data._thin(pts, 100)
    assert out[-1] == 999 and len(out) <= 101


def test_collections_keep_direct_growth_only_and_sort_by_three_year_return(monkeypatch):
    F = _data.Fund
    funds = {
        "1": F("1", "A Nifty 50 Index Fund - Direct Plan - Growth", "A", "Other Scheme - Index Funds", 10, "", ""),
        "2": F("2", "B Nifty 50 Index Fund - Regular Plan - Growth", "B", "Other Scheme - Index Funds", 10, "", ""),
        "3": F("3", "C Sensex Index Fund - Direct Plan - IDCW", "C", "Other Scheme - Index Funds", 10, "", ""),
        "4": F("4", "D Next 50 Index Fund - Direct Plan - Growth", "D", "Other Scheme - Index Funds", 10, "", ""),
    }
    monkeypatch.setattr(_data, "_load_funds", lambda: funds)
    monkeypatch.setattr(_data, "fund_returns", lambda code: {"1": {"3y": 12.0}, "4": {"3y": 18.0}}[code])
    out = _data.fund_collection("index")
    assert [f["code"] for f in out["funds"]] == ["4", "1"]
    assert "not a recommendation" in out["note"]
    assert _data.fund_collection("nope") is None


def test_falls_back_to_mfapi_names_when_amfi_refuses(monkeypatch):
    class Resp:
        def __init__(self, status, body=None, text=""):
            self.status_code, self._body, self.text, self.encoding = status, body, text, None
        def raise_for_status(self):
            if self.status_code >= 400:
                raise RuntimeError(f"{self.status_code} Forbidden")
        def json(self):
            return self._body

    def fake_get(url, timeout=None, headers=None):
        if "amfiindia" in url:
            return Resp(403)
        if url.endswith("/mf"):
            return Resp(200, [{"schemeCode": 122639, "schemeName": "Parag Parikh Flexi Cap Fund - Direct Plan - Growth", "isinGrowth": "INF879O01027"}])
        return Resp(200, {"meta": {"fund_house": "PPFAS Mutual Fund", "scheme_category": "Equity Scheme - Flexi Cap Fund",
                                   "scheme_name": "Parag Parikh Flexi Cap Fund - Direct Plan - Growth"},
                          "data": [{"date": "26-11-2026", "nav": "96.5013"}]})

    monkeypatch.setattr(_data.requests, "get", fake_get)
    monkeypatch.setattr(_data, "_funds", {})
    monkeypatch.setattr(_data, "_latest_cache", {})
    monkeypatch.setattr(_data, "fund_returns", lambda code: {"1y": 12.0})
    funds = _data._load_funds()
    assert funds["122639"].category == "Equity Scheme - Flexi Cap Fund"     # guessed from the name
    assert _data.search_funds("parag")[0]["nav"] is None                    # NAV comes on the fund's page
    d = _data.fund_details("122639")
    assert d["nav"] == 96.5013 and d["amc"] == "PPFAS Mutual Fund" and d["nav_date"] == "26-Nov-2026"
    assert _data.latest_nav("122639") == 96.5013


def test_guess_category_reads_index_before_cap_words():
    assert _data.guess_category("Motilal Oswal Nifty Midcap 150 Index Fund - Direct Plan") == "Other Scheme - Index Funds"
    assert _data.guess_category("Axis ELSS Tax Saver Fund - Direct Growth") == "Equity Scheme - ELSS"
    assert _data.guess_category("Kotak Small Cap Fund - Direct") == "Equity Scheme - Small Cap Fund"
