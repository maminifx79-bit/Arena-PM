import io
import json
import secrets
from uuid import uuid4
import wave

from fastapi.testclient import TestClient
import pytest

from app.main import create_app
from app.providers import Problem


class Fake:
    def __init__(self):
        self.calls = 0
        self.text = "خرید و تماس"
        self.result = {
            "schema_version": "2.0",
            "intent": "create_tasks",
            "tasks": [
                {
                    "title": t,
                    "client_temp_id": str(i),
                    "source_span": t,
                    "confidence": 0.9,
                }
                for i, t in enumerate(["خرید", "تماس"])
            ],
        }

    async def extract(self, request, retry):
        self.calls += 1
        return json.dumps(self.result)

    async def transcribe(self, audio):
        self.calls += 1
        return self.text


@pytest.fixture
def setup(tmp_path):
    token = secrets.token_urlsafe(40)
    ai = Fake()

    def client(**kwargs):
        env = {
            "DATA_DIR": str(tmp_path),
            "APP_TOKEN": token,
            "STT_USD_PER_MINUTE": "0.1",
            "INPUT_USD_PER_MILLION": "1",
            "OUTPUT_USD_PER_MILLION": "1",
            **kwargs,
        }
        return TestClient(
            create_app(env, ai), headers={"Authorization": "Bearer " + token}
        )

    return client, ai


def wave_bytes():
    output = io.BytesIO()
    with wave.open(output, "wb") as audio:
        audio.setparams((1, 2, 16000, 0, "NONE", "NONE"))
        audio.writeframes(bytes(32000))
    return output.getvalue()


def send(client, rid, audio):
    return client.post(
        "/v1/speech/transcribe",
        files={"audio": ("a.wav", audio)},
        headers={"Idempotency-Key": f"{rid}:0"},
        data={"request_id": rid, "segment_index": 0, "segment_count": 1},
    )


context = {"now_local": "2026-12-13T10:00:00+03:30"}
body = {**context, "transcript": "خرید و تماس"}
url = "/v1/tasks/extract"


def test_auth_rate_size_and_privacy(setup):
    make, ai = setup
    with make(RATE_LIMIT_PER_MINUTE=2) as api:
        denied = api.get("/v1/usage", headers={"Authorization": "wrong"})
        assert (
            denied.status_code == 401
            and denied.headers["content-type"] == "application/problem+json"
        )
        assert api.post(url, content=bytes(300000)).status_code == 413
        invalid = api.post(url, json={"transcript": "sensitive-title"})
        assert invalid.status_code == 422 and "sensitive-title" not in invalid.text
        assert api.get("/v1/providers").status_code == 429
        assert ai.calls == 0


def test_audio_and_idempotence(setup):
    make, ai = setup
    with make() as api:
        rid = str(uuid4())
        assert send(api, rid, b"bad").json()["code"] == "AUDIO_CORRUPT"
        result = send(api, rid, wave_bytes())
        assert result.status_code == 200 and result.json()["duration_ms"] == 1000
        assert send(api, rid, wave_bytes()).json() == result.json()
        assert ai.calls == 1
        assert api.get("/v1/usage").json()["estimated_cost_usd"] == 0.1


def test_combined(setup):
    make, ai = setup
    with make() as api:
        response = api.post(
            "/v1/voice/process",
            files={"audio": ("a.wav", wave_bytes())},
            data={
                "request_id": str(uuid4()),
                "context": json.dumps(context),
                "offline_transcript": "متن آفلاین خرید و تماس",
            },
        )
        assert len(response.json()["result"]["tasks"]) == 2
        assert ai.calls == 2


def test_budget(setup):
    make, ai = setup
    with make(MONTHLY_BUDGET_USD=0) as api:
        r = api.post(url, json=body)
        assert r.status_code == 402 and r.json()["code"] == "BUDGET_EXCEEDED"
        assert ai.calls == 0


def test_retry_invalid(setup):
    make, ai = setup
    ai.result = {}
    with make() as api:
        r = api.post(url, json=body)
        assert r.status_code == 422 and r.json()["code"] == "EXTRACTION_FAILED"
        assert ai.calls == 3


def test_timeout(setup):
    make, ai = setup

    async def fail(*args):
        ai.calls += 1
        raise Problem(504, "PROVIDER_TIMEOUT", "زمان تمام شد")

    ai.extract = fail
    with make() as api:
        assert api.post(url, json=body).status_code == 504
        assert ai.calls == 3


def test_fields_and_hallucinations(setup):
    make, ai = setup
    ai.result["tasks"][0].update(
        title="ساختگی",
        source_span="ساختگی",
        confidence=1.5,
        unknown="abcd",
        project={"project_id": "missing"},
        due_time="29:99",
        due_date="2026-02-30",
        recurrence_rule="FREQ=NEVER",
    )
    ai.result["tasks"][1]["title"] = " "
    with make() as api:
        result = api.post(url, json=body).json()
        (task,) = result["tasks"]
        assert task["project"]["project_id"] is None
        assert task["due_time"] is task["due_date"] is task["recurrence_rule"] is None
        assert task["confidence"] == 0.25 and "unknown" not in task
        assert {x["field"] for x in task["ambiguities"]} == {
            "title",
            "source_span",
            "confidence",
            "project",
            "due_time",
            "due_date",
            "recurrence_rule",
        }
        assert result["clarification_questions"][0]["field"] == "title"


def test_ambiguous_and_explicit(setup):
    make, ai = setup
    projects = [dict(id=i, name=i, aliases=["خرید"]) for i in ["first", "second"]]
    with make() as api:
        for n in [1, 2]:
            task = api.post(url, json={**body, "projects": projects[:n]}).json()[
                "tasks"
            ][0]
            assert task["project"]["project_id"] == ("first" if n == 1 else None)
            if n == 2:
                assert task["project"]["candidate_project_ids"] == ["first", "second"]


def test_unknown_target(setup):
    make, ai = setup
    ai.result.update(
        intent="delete_task", command={"action": "delete", "target_task_id": "foreign"}
    )
    with make() as api:
        result = api.post(url, json=body).json()
        assert (
            result["intent"] == "needs_clarification"
            and result["command"] is None
            and not result["tasks"]
        )


def test_thirty_one_warn_without_silent_loss(setup):
    make, ai = setup
    ai.result["tasks"] = [
        dict(ai.result["tasks"][0], client_temp_id=str(i)) for i in range(31)
    ]
    with make() as api:
        result = api.post(url, json=body).json()
        assert len(result["tasks"]) == 31 and result["clarification_questions"]


def test_solar_recurrence_subtasks_and_extended_commands(setup):
    make, ai = setup
    ai.result = {
        "schema_version": "2.0",
        "intent": "create_tasks",
        "tasks": [
            {
                "client_temp_id": "1",
                "title": "ارسال صورت وضعیت",
                "source_span": "خرید و تماس",
                "confidence": 0.9,
                "recurrence_rule": "FREQ=MONTHLY;BYMONTHDAY=-1;X-CAL=SOLAR",
                "subtasks": ["جمع‌آوری ارقام", "  ", "ارسال فایل"],
            }
        ],
    }
    with make() as api:
        result = api.post(url, json=body).json()
        task = result["tasks"][0]
        assert task["recurrence_rule"] == "FREQ=MONTHLY;BYMONTHDAY=-1;X-CAL=SOLAR"
        assert task["subtasks"] == ["جمع‌آوری ارقام", "ارسال فایل"]

        ai.result = {
            "schema_version": "2.0",
            "intent": "copy_task",
            "tasks": [],
            "command": {
                "action": "copy",
                "target_task_id": "t1",
                "changes": {"status": "IN_PROGRESS", "add_tags": ["فوری"]},
            },
        }
        copied = api.post(
            url,
            json={**body, "open_tasks_for_commands": [{"id": "t1", "title": "گزارش"}]},
        ).json()
        assert copied["intent"] == "copy_task"
        assert copied["command"]["changes"]["status"] == "IN_PROGRESS"
