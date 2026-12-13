import json

import pytest
from app.extraction.schema import Request
from app.extraction.validator import validate


def resolve(span, **changes):
    data = Request(transcript=span, now_local="2026-12-13T16:00:00+03:30")
    raw = dict(
        schema_version="2.0",
        intent="create_tasks",
        tasks=[
            dict(
                client_temp_id="item",
                title="خرید",
                source_span=span,
                confidence=0.9,
                **changes,
            )
        ],
    )
    return validate(json.dumps(raw), data).tasks[0]


@pytest.mark.parametrize(
    ("phrase", "day"),
    [
        ("امروز", "2026-12-13"),
        ("امشب", "2026-12-13"),
        ("فردا", "2026-12-14"),
        ("پس‌فردا", "2026-12-15"),
        ("شنبه", "2026-12-19"),
        ("سه‌شنبه", "2026-12-15"),
        ("بیست‌وپنجم ماه", "2026-12-16"),
        ("اول ماه بعد", "2026-12-22"),
        ("جمعه", "2026-12-18"),
        ("۱۴۰۵/۱۰/۰۲", "2026-12-23"),
        ("۱۴۰۴/۱۲/۳۰", None),
        ("هفته آینده", None),
        ("بعداً", None),
    ],
)
def test_recording_time_wins_over_guessed_date(phrase, day):
    assert resolve(phrase + " خرید کنم", due_date="2030-01-01").due_date == day


def test_time_without_invention():
    assert resolve("امشب خرید کنم", due_time="20:00").due_time is None
    assert resolve("ساعت ۹ شب خرید کنم").due_time == "21:00"
    ambiguous = resolve("فردا ساعت ۹ خرید کنم", due_time="09:00")
    assert ambiguous.due_time is None and ambiguous.ambiguities
