"""The admin briefing: FinTwin's figures for the day, in a few plain sentences.

The backend works out every number and the list of things that need the
admin's attention (AdminBriefingService); this only words them. The prompt
holds counts and agent hit rates, never any user's data.
"""
from __future__ import annotations

import logging
import re

import requests
from fastapi import APIRouter
from fastapi.concurrency import run_in_threadpool
from pydantic import BaseModel, Field

from utils.llm_client import ask

logger = logging.getLogger(__name__)
router = APIRouter()

MAX_FACTS = 30
MAX_CHARS = 200


class BriefingRequest(BaseModel):
    facts: list[str] = Field(default_factory=list, max_length=MAX_FACTS)
    attention: list[str] = Field(default_factory=list, max_length=MAX_FACTS)


def _clip(items: list[str]) -> list[str]:
    return [re.sub(r"\s+", " ", str(i)).strip()[:MAX_CHARS] for i in items if str(i).strip()]


def prompt(facts: list[str], attention: list[str]) -> str:
    lines = "\n".join(f"- {f}" for f in facts)
    todo = "\n".join(f"- {a}" for a in attention) or "- nothing"
    return f"""You write the morning briefing for the person who runs FinTwin, a personal finance app.

Today's figures:
{lines}

Needs attention:
{todo}

Write 2 to 4 short sentences in plain English: how things stand, then what to look at first.
Use only the figures above, exactly as given; don't invent numbers, causes or trends.
No greeting, no headings, no bullet points, no advice about investing."""


def write_briefing(facts: list[str], attention: list[str]) -> str | None:
    facts, attention = _clip(facts), _clip(attention)
    if not facts:
        return None
    try:
        text = ask(prompt(facts, attention), max_tokens=220, timeout=25, temperature=0.2, feature="admin_briefing")
    except (RuntimeError, requests.exceptions.RequestException) as e:
        logger.info("Briefing not written: %s", type(e).__name__)
        return None
    text = (text or "").strip()
    return text[:900] or None


@router.post("/admin/briefing")
async def briefing(req: BriefingRequest):
    """{"summary": "..."}, or {"summary": null} when the model isn't available."""
    return {"summary": await run_in_threadpool(write_briefing, req.facts, req.attention)}
