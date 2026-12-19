import io
import json
import secrets
from uuid import uuid4
import wave

from fastapi.testclient import TestClient
import pytest

from app.main import create_app


class FakeNoteAI:
    def __init__(self):
        self.calls = 0
        self.text = "امروز درباره برنامه فروش صحبت کردیم و فردا گزارش بفرستیم"
        self.note_result = {
            "schema_version": "1.0",
            "corrected_transcript": "امروز درباره برنامهٔ فروش صحبت کردیم و فردا گزارش بفرستیم.",
            "suggested_title": "جلسه برنامه فروش",
            "formatted_body": "امروز دربارهٔ برنامهٔ فروش صحبت کردیم و فردا گزارش بفرستیم.",
            "summary": "بررسی برنامه فروش و ارسال گزارش فردا.",
            "extracted_tasks": [
                {
                    "title": "ارسال گزارش فروش",
                    "due_date": "2026-12-14",
                    "due_time": None,
                    "priority": "high",
                    "project_id": "p1",
                    "section_name": "فروش",
                },
                {
                    "title": "کار با پروژه و زمان جعلی",
                    "due_date": "bad-date",
                    "due_time": "25:99",
                    "priority": "normal",
                    "project_id": "unknown-project",
                },
            ],
        }

    async def extract(self, request, retry):
        self.calls += 1
        return "{}"

    async def transcribe(self, audio):
        self.calls += 1
        return self.text

    async def enhance_note(self, request, retry):
        self.calls += 1
        return json.dumps(self.note_result, ensure_ascii=False)


@pytest.fixture
def note_api(tmp_path):
    token = secrets.token_urlsafe(40)
    ai = FakeNoteAI()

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


def test_enhance_note_validates_fields_and_strips_hallucinations(note_api):
    make, ai = note_api
    payload = {
        "now_local": "2026-12-13T10:00:00+03:30",
        "timezone": "Asia/Tehran",
        "mode": "smart_format",
        "transcript": "امروز درباره برنامه فروش صحبت کردیم و فردا گزارش بفرستیم",
        "projects": [{"id": "p1", "name": "کاری"}],
    }
    with make() as api:
        response = api.post("/v1/notes/enhance", json=payload)
        assert response.status_code == 200
        data = response.json()
        assert data["suggested_title"] == "جلسه برنامه فروش"
        assert len(data["extracted_tasks"]) == 2
        first, second = data["extracted_tasks"]
        assert first["project_id"] == "p1"
        assert first["due_date"] == "2026-12-14"
        assert first["due_time"] is None
        assert second["project_id"] is None
        assert second["due_date"] is None
        assert second["due_time"] is None
        assert ai.calls == 1


def test_process_note_voice_roundtrip(note_api):
    make, ai = note_api
    context = {
        "now_local": "2026-12-13T10:00:00+03:30",
        "timezone": "Asia/Tehran",
        "mode": "dictation",
        "projects": [{"id": "p1", "name": "کاری"}],
    }
    with make() as api:
        response = api.post(
            "/v1/notes/process",
            files={"audio": ("note.wav", wave_bytes())},
            data={
                "request_id": str(uuid4()),
                "context": json.dumps(context),
                "offline_transcript": "متن آفلاین",
            },
        )
        assert response.status_code == 200
        body = response.json()
        assert body["transcript"] == ai.text
        assert body["result"]["formatted_body"].startswith("امروز")
        assert ai.calls == 2


def test_enhance_note_rejects_empty_transcript_and_retries_invalid(note_api):
    make, ai = note_api
    with make() as api:
        empty = api.post(
            "/v1/notes/enhance",
            json={"now_local": "2026-12-13T10:00:00+03:30", "transcript": "   "},
        )
        assert empty.status_code == 422
        assert empty.json()["code"] == "TRANSCRIPT_EMPTY"

        rich = api.post(
            "/v1/notes/enhance",
            json={
                "now_local": "2026-12-13T10:00:00+03:30",
                "timezone": "Asia/Tehran",
                "mode": "smart_format",
                "transcript": "امروز درباره برنامه فروش صحبت کردیم",
                "offline_transcript": "امروز در باره برنامه فروش صحبت کردیم",
                "projects": [{"id": "p1", "name": "کاری"}],
                "sections_by_project": {"p1": ["فروش"]},
                "today_solar": "1405/09/22",
                "today_weekday": "یکشنبه",
            },
        )
        assert rich.status_code == 200

        ai.note_result = {}
        invalid = api.post(
            "/v1/notes/enhance",
            json={"now_local": "2026-12-13T10:00:00+03:30", "transcript": "سلام"},
        )
        assert invalid.status_code == 422
        assert invalid.json()["code"] == "EXTRACTION_FAILED"
        assert ai.calls == 4


def test_enhance_note_validates_recurrence_tags_and_subtasks(note_api):
    make, ai = note_api
    ai.note_result = {
        "schema_version": "1.0",
        "corrected_transcript": "هرماه یکم گزارش فروش بفرستم با تگ مالی.",
        "suggested_title": "گزارش ماهانه",
        "formatted_body": "هرماه یکم گزارش فروش بفرستم با تگ مالی.",
        "summary": None,
        "extracted_tasks": [
            {
                "title": "ارسال گزارش فروش",
                "due_date": "2026-12-22",
                "due_time": None,
                "priority": "high",
                "project_id": "p1",
                "recurrence_rule": "FREQ=MONTHLY;BYMONTHDAY=1;X-CAL=SOLAR",
                "tags": ["@مالی", "فروش"],
                "subtasks": ["جمع‌آوری آمار", "تایید مدیر"],
            },
            {
                "title": "کار با تکرار نامعتبر",
                "due_date": "2026-12-22",
                "recurrence_rule": "INVALID_RULE",
            },
        ],
    }
    with make() as api:
        res = api.post(
            "/v1/notes/enhance",
            json={
                "now_local": "2026-12-13T10:00:00+03:30",
                "timezone": "Asia/Tehran",
                "mode": "extract_tasks",
                "transcript": "هرماه یکم گزارش فروش بفرستم با تگ مالی.",
                "projects": [{"id": "p1", "name": "کاری"}],
            },
        )
        assert res.status_code == 200
        tasks = res.json()["extracted_tasks"]
        assert tasks[0]["recurrence_rule"] == "FREQ=MONTHLY;BYMONTHDAY=1;X-CAL=SOLAR"
        assert tasks[0]["tags"] == ["مالی", "فروش"]
        assert tasks[0]["subtasks"] == ["جمع‌آوری آمار", "تایید مدیر"]
        assert tasks[1]["recurrence_rule"] is None

