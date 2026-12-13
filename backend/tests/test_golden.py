import json
from pathlib import Path

from app.extraction.schema import Request


def test_golden_inputs_and_expectations():
    golden = (
        Path(__file__).resolve().parents[2]
        / "test-data/extraction-golden/persian.jsonl"
    )
    rows = [
        json.loads(line) for line in golden.read_text(encoding="utf-8").splitlines()
    ]
    assert len({r["transcript"] for r in rows}) == len(rows) >= 100
    assert len({r["id"] for r in rows}) == len(rows)
    for row in rows:
        request = Request.model_validate(row)
        expected = row["expected"]
        assert len(expected["tasks"]) == expected["count"]
        for task in expected["tasks"]:
            assert task.get("project_id") in {None, *(p.id for p in request.projects)}
