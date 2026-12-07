"""The admin briefing words the backend's figures; it never invents them."""

from unittest.mock import patch

from fastapi.testclient import TestClient

import app as app_module
from admin import briefing as b

client = TestClient(app_module.app)
KEY = {"x-internal-key": "test-internal-key"}


def test_the_prompt_holds_only_the_given_figures():
    p = b.prompt(["12 users; 2 joined in the last day"], ["1 support ticket has waited more than 2 days"])
    assert "12 users" in p and "waited more than 2 days" in p
    assert "don't invent numbers" in p


def test_no_facts_means_no_summary():
    assert b.write_briefing([], ["x"]) is None


def test_the_route_returns_the_models_words():
    with patch.object(b, "ask", return_value="  Quiet day: 12 users, 2 new. Look at the old ticket first.  "):
        r = client.post("/admin/briefing", json={"facts": ["12 users"], "attention": ["old ticket"]}, headers=KEY)
    assert r.status_code == 200
    assert r.json()["summary"] == "Quiet day: 12 users, 2 new. Look at the old ticket first."


def test_a_model_failure_returns_null_not_an_error():
    with patch.object(b, "ask", side_effect=RuntimeError("down")):
        r = client.post("/admin/briefing", json={"facts": ["12 users"]}, headers=KEY)
    assert r.status_code == 200 and r.json()["summary"] is None


def test_it_needs_the_internal_key():
    assert client.post("/admin/briefing", json={"facts": ["x"]}).status_code in (401, 403)
