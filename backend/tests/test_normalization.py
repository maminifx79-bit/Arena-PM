import json
from pathlib import Path

import pytest

from app.normalization import key, normalize

cases = Path(__file__).resolve().parents[2] / "test-data/normalization-cases.json"


@pytest.mark.parametrize("case", json.loads(cases.read_text(encoding="utf-8")))
def test_persian_comparison(case):
    assert normalize(case["input"]) == case["normalized"]
    assert key(case["input"]) == case["key"]
    assert normalize(case["normalized"]) == case["normalized"]
