import asyncio
import json
import re
from pathlib import Path
from typing import Protocol

import httpx

from app.extraction.schema import Request, Result
from app.notes import NoteEnhanceRequest, NoteEnhanceResult

PROMPT = (Path(__file__).parent / "prompts/extract_v2.md").read_text(encoding="utf-8")
SYSTEM = (
    PROMPT
    + "\nJSON Schema:\n"
    + json.dumps(Result.model_json_schema(), ensure_ascii=False)
)
NOTE_PROMPT = (Path(__file__).parent / "prompts/note_v1.md").read_text(encoding="utf-8")
NOTE_SYSTEM = (
    NOTE_PROMPT
    + "\nJSON Schema:\n"
    + json.dumps(NoteEnhanceResult.model_json_schema(), ensure_ascii=False)
)


class SpeechToTextProvider(Protocol):
    async def transcribe(self, audio: bytes) -> str: ...


class TaskExtractionProvider(Protocol):
    async def extract(self, request: Request, retry: bool) -> str: ...


class Problem(Exception):
    def __init__(self, status, code, message):
        self.status, self.code, self.message = status, code, message


def _is_reasoning_model(model: str) -> bool:
    base = model.strip().lower().rsplit("/", 1)[-1]
    return base.startswith(("gpt-5", "o1", "o3", "o4", "gemini-2.5", "gemini-3", "deepseek-r", "qwq")) or "thinking" in base


def _strip_thinking(text: str) -> str:
    return re.sub(r"(?is)<think>.*?</think>", "", text).strip()


class OpenAICompatible:
    def __init__(self, base, secret, stt, llm):
        self.base, self.secret, self.stt, self.llm = base.rstrip("/"), secret, stt, llm

    async def post(self, path, timeout, **kwargs):
        if not self.base.startswith("https://") or not self.secret:
            raise Problem(503, "NOT_CONFIGURED", "تنظیمات سرویس کامل نیست.")
        headers = {"Authorization": "Bearer " + self.secret}
        try:
            async with httpx.AsyncClient(headers=headers, timeout=timeout) as client:
                async with asyncio.timeout(timeout):
                    response = await client.post(self.base + path, **kwargs)
                    response.raise_for_status()
                    return response.json()
        except (httpx.TimeoutException, TimeoutError):
            raise Problem(
                504, "PROVIDER_TIMEOUT", "زمان پردازش بیش از حد مجاز شد."
            ) from None
        except httpx.HTTPStatusError as exc:
            if exc.response.status_code == 402:
                raise Problem(
                    402, "PROVIDER_CREDIT", "اعتبار سرویس تمام شده است."
                ) from None
            if exc.response.status_code < 500 and exc.response.status_code != 429:
                raise Problem(
                    502, "PROVIDER_REJECTED", "درخواست از طرف سرویس پذیرفته نشد."
                ) from None
        except (httpx.RequestError, ValueError):
            pass
        raise Problem(502, "PROVIDER_UNAVAILABLE", "سرویس موقتاً در دسترس نیست.")

    async def transcribe(self, audio, prompt: str = ""):
        data = {"language": "fa", "model": self.stt}
        if prompt:
            data["prompt"] = prompt[:450]
        try:
            result = await self.post(
                "/audio/transcriptions",
                120,
                files={"file": ("audio.wav", audio, "audio/wav")},
                data=data,
            )
        except Problem as exc:
            if exc.status == 502 and self.stt in ("gpt-4o-transcribe", "gpt-4o-mini-transcribe"):
                fallback_data = {"language": "fa", "model": "whisper-1"}
                if prompt:
                    fallback_data["prompt"] = prompt[:450]
                result = await self.post(
                    "/audio/transcriptions",
                    120,
                    files={"file": ("audio.wav", audio, "audio/wav")},
                    data=fallback_data,
                )
            else:
                raise
        return result.get("text") if isinstance(result, dict) else None

    def _chat_payload(self, system: str, user: str, include_json_format: bool = True) -> dict:
        payload = {
            "model": self.llm,
            "max_completion_tokens": 8192,
            "messages": [
                {"role": "system", "content": system},
                {"role": "user", "content": user},
            ],
        }
        if include_json_format:
            payload["response_format"] = {"type": "json_object"}
        if not _is_reasoning_model(self.llm):
            payload["temperature"] = 0
        return payload

    async def _chat_with_fallback(self, system: str, user: str) -> dict:
        try:
            return await self.post(
                "/chat/completions",
                90,
                json=self._chat_payload(system, user, include_json_format=True),
            )
        except Problem as exc:
            if exc.code == "PROVIDER_REJECTED":
                return await self.post(
                    "/chat/completions",
                    90,
                    json=self._chat_payload(system, user, include_json_format=False),
                )
            raise

    async def extract(self, request, retry):
        system = SYSTEM + (
            "\nپاسخ پیشین ساختار معتبر نداشت؛ طبق قرارداد اصلاح کن." if retry else ""
        )
        result = await self._chat_with_fallback(system, request.model_dump_json())
        try:
            return _strip_thinking(result["choices"][0]["message"]["content"])
        except (IndexError, TypeError, KeyError):
            return ""

    async def enhance_note(self, request: NoteEnhanceRequest, retry: bool) -> str:
        system = NOTE_SYSTEM + (
            "\nپاسخ پیشین ساختار معتبر نداشت؛ طبق قرارداد اصلاح کن." if retry else ""
        )
        result = await self._chat_with_fallback(system, request.model_dump_json())
        try:
            return _strip_thinking(result["choices"][0]["message"]["content"])
        except (IndexError, TypeError, KeyError):
            return ""
