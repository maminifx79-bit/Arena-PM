"""Explicit opt-in outside CI. A single paid extraction with synthetic text."""

import os

import pytest
from fastapi.testclient import TestClient

from app.main import app


@pytest.mark.skipif(
    os.getenv("RUN_LIVE_TESTS") != "1" or bool(os.getenv("CI")),
    reason="Paid external API disabled",
)
def test_live_extraction():
    with TestClient(app) as client:
        result = client.post(
            "/v1/tasks/extract",
            json={
                "transcript": "فردا قبض برق رو پرداخت کنم، شنبه خرید کنم و دوشنبه با علی تماس بگیرم.",
                "now_local": "2026-12-13T10:00:00+03:30",
            },
            headers={"Authorization": "Bearer " + os.environ["APP_TOKEN"]},
        )
        assert result.status_code == 200
        assert [t["due_date"] for t in result.json()["tasks"]] == [
            "2026-12-14",
            "2026-12-19",
            "2026-12-14",
        ]
