import asyncio
import hashlib
import hmac
import io
import math
import os
import struct
import time
import wave
from collections import OrderedDict
from uuid import UUID

from fastapi import FastAPI, File, Form, Header, Request as HTTPRequest, UploadFile
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from pydantic import ValidationError
from starlette.exceptions import HTTPException

from app.extraction.schema import Context, Request, Result
from app.extraction.validator import validate
from app.limits import Meter
from app.notes import (
    NoteContext,
    NoteEnhanceRequest,
    NoteEnhanceResult,
    validate_note_result,
)
from app.providers import NOTE_SYSTEM, OpenAICompatible, Problem, SYSTEM


def problem(status, code, message):
    return JSONResponse(
        {
            "type": "about:blank",
            "title": code,
            "status": status,
            "code": code,
            "detail": message,
        },
        status_code=status,
        media_type="application/problem+json",
    )


class Guard:
    def __init__(self, app, token, meter, size):
        self.app, self.token, self.meter, self.size = app, token, meter, size

    async def __call__(self, scope, receive, send):
        if scope["type"] != "http" or scope["path"] == "/v1/health":
            return await self.app(scope, receive, send)
        request = HTTPRequest(scope, receive)
        if len(self.token) < 32 or not hmac.compare_digest(
            request.headers.get("authorization", "").encode(),
            ("Bearer " + self.token).encode(),
        ):
            return await problem(401, "UNAUTHORIZED", "توکن معتبر نیست.")(
                scope, receive, send
            )
        try:
            self.meter.rate()
        except Problem as exc:
            return await problem(exc.status, exc.code, exc.message)(
                scope, receive, send
            )
        limit = (
            262144
            if scope["path"] in ("/v1/tasks/extract", "/v1/notes/enhance")
            else self.size + 262144
        )
        length = request.headers.get("content-length", "0")
        if not length.isdecimal() or len(length) > 12 or int(length) > limit:
            return await problem(413, "SIZE_LIMIT", "حجم درخواست بیش از حد مجاز است.")(
                scope, receive, send
            )
        body = bytearray()
        async for chunk in request.stream():
            if len(body) + len(chunk) > limit:
                return await problem(
                    413, "SIZE_LIMIT", "حجم درخواست بیش از حد مجاز است."
                )(scope, receive, send)
            body.extend(chunk)
        consumed = False

        async def replay():
            nonlocal consumed
            if consumed:
                return await receive()
            consumed = True
            return {"type": "http.request", "body": bytes(body), "more_body": False}

        await self.app(scope, replay, send)


def audio_duration(audio):
    try:
        with wave.open(io.BytesIO(audio), "rb") as wav:
            frames = wav.getnframes()
            if (
                (
                    wav.getnchannels(),
                    wav.getsampwidth(),
                    wav.getframerate(),
                    wav.getcomptype(),
                )
                != (1, 2, 16000, "NONE")
                or not 0 < frames <= 300 * 16000
                or len(wav.readframes(frames)) != frames * 2
            ):
                raise ValueError
            return math.ceil(frames / 16)
    except (
        wave.Error,
        EOFError,
        ValueError,
        struct.error,
        RuntimeError,
        OverflowError,
    ):
        raise Problem(
            400, "AUDIO_CORRUPT", "فایل صوتی خراب است. دوباره ضبط کنید."
        ) from None


def create_app(env=None, provider=None):
    env = os.environ if env is None else env
    app = FastAPI(title="Project Manager", version="1.0.0-dev", openapi_url=None)
    stt, llm = env.get("STT_MODEL", ""), env.get("LLM_MODEL", "")
    token = env.get("APP_TOKEN", "")
    size = min(25, int(env.get("MAX_AUDIO_MB", 25))) * 1024**2
    meter = Meter(
        env.get("DATA_DIR", "data"),
        int(env.get("RATE_LIMIT_PER_MINUTE", 20)),
        float(env.get("MONTHLY_BUDGET_USD", 2)),
    )
    cost_stt, cost_in, cost_out = [
        float(env.get(k, "0"))
        for k in [
            "STT_USD_PER_MINUTE",
            "INPUT_USD_PER_MILLION",
            "OUTPUT_USD_PER_MILLION",
        ]
    ]
    if not all(
        math.isfinite(n) and n >= 0 for n in [cost_stt, cost_in, cost_out, meter.budget]
    ):
        raise ValueError("Invalid pricing or budget")
    if any(
        env.get(k, "openai_compatible") != "openai_compatible"
        for k in ("STT_PROVIDER", "LLM_PROVIDER")
    ):
        raise ValueError("Unknown provider")
    ai = provider or OpenAICompatible(
        env.get("OPENAI_BASE_URL", "https://api.openai.com/v1"),
        env.get("OPENAI_API_KEY", ""),
        stt,
        llm,
    )
    app.add_middleware(Guard, token=token, meter=meter, size=size)
    cache = OrderedDict()
    locks = [asyncio.Lock() for _ in range(64)]

    @app.exception_handler(Problem)
    async def problem_error(request, exc):
        return problem(exc.status, exc.code, exc.message)

    @app.exception_handler(HTTPException)
    async def http_error(request, exc):
        return problem(exc.status_code, "HTTP_ERROR", "درخواست معتبر نیست.")

    @app.exception_handler(RequestValidationError)
    async def invalid(request, exc):
        return problem(422, "INVALID_INPUT", "ورودی درخواست معتبر نیست.")

    @app.get("/v1/health")
    async def health():
        return {"status": "ok", "version": app.version}

    @app.get("/v1/providers")
    async def providers():
        return {
            "stt": {"id": "openai_compatible", "models": [stt]},
            "llm": {"id": "openai_compatible", "models": [llm]},
        }

    @app.get("/v1/usage")
    async def usage():
        return meter.usage()

    async def attempt(call, estimate):
        if not estimate or not (
            provider or (env.get("OPENAI_API_KEY") and stt and llm)
        ):
            raise Problem(
                503, "NOT_CONFIGURED", "مدل، هزینه و کلید سرویس را روی سرور تنظیم کنید."
            )
        for index in range(3):
            meter.usage(estimate)
            try:
                return await call(index)
            except Problem as exc:
                if index == 2 or exc.code not in (
                    "PROVIDER_TIMEOUT",
                    "PROVIDER_UNAVAILABLE",
                    "EXTRACTION_FAILED",
                ):
                    raise
                await asyncio.sleep(0.2 * 2**index)

    @app.post("/v1/tasks/extract", response_model=Result)
    async def extract(data: Request):
        if not data.transcript.strip():
            raise Problem(422, "TRANSCRIPT_EMPTY", "متن خالی است.")

        async def call(retry):
            raw = await ai.extract(data, retry > 0)
            try:
                return validate(raw, data)
            except (ValueError, TypeError):
                raise Problem(
                    422,
                    "EXTRACTION_FAILED",
                    "نتیجه پردازش معتبر نبود. دوباره پردازش کنید.",
                ) from None

        estimate = (
            (len(SYSTEM.encode()) + len(data.model_dump_json().encode()) + 512)
            * cost_in
            + 6000 * cost_out
        ) / 1_000_000
        return await attempt(call, estimate if cost_in and cost_out else 0)

    async def recognize(audio, rid, index, count, key):
        if not 0 <= index < count <= 12 or key != f"{rid}:{index}":
            raise Problem(422, "INVALID_INPUT", "شناسه یا ترتیب قطعه معتبر نیست.")
        if len(audio) > size:
            raise Problem(413, "SIZE_LIMIT", "حجم فایل بیش از حد مجاز است.")
        duration = audio_duration(audio)
        fingerprint = hashlib.sha256(audio).digest()
        async with locks[hash(key) % len(locks)]:
            now = time.monotonic()
            while cache and next(iter(cache.values()))[0] <= now:
                cache.popitem(last=False)
            if key in cache:
                _, digest, response = cache[key]
                if digest != fingerprint:
                    raise Problem(
                        409, "KEY_CONFLICT", "محتوای این درخواست تغییر کرده است."
                    )
                return response

            async def call(retry):
                return await ai.transcribe(audio)

            text = await attempt(call, math.ceil(duration / 60000) * cost_stt)
            if not isinstance(text, str) or not text.strip() or len(text) > 60000:
                raise Problem(422, "TRANSCRIPT_EMPTY", "صدای واضحی شنیده نشد.")
            result = dict(
                request_id=str(rid),
                segment_index=index,
                transcript=text.strip(),
                provider="openai_compatible",
                duration_ms=duration,
            )
            cache[key] = (time.monotonic() + 86400, fingerprint, result)

            # Also expire inactive entries when there is no subsequent request.
            def expire():
                if key in cache and cache[key][0] <= time.monotonic():
                    cache.pop(key, None)

            asyncio.get_running_loop().call_later(86401, expire)
            if len(cache) > 256:
                cache.popitem(last=False)
            return result

    @app.post("/v1/speech/transcribe")
    async def transcribe(
        audio: UploadFile = File(),
        request_id: UUID = Form(),
        segment_index: int = Form(),
        segment_count: int = Form(),
        language: str = Form("fa"),
        idempotency_key: str = Header(),
    ):
        if language != "fa":
            raise Problem(422, "INVALID_INPUT", "زبان معتبر نیست.")
        return await recognize(
            await audio.read(size + 1),
            request_id,
            segment_index,
            segment_count,
            idempotency_key,
        )

    @app.post("/v1/voice/process")
    async def process(
        audio: list[UploadFile] = File(),
        request_id: UUID = Form(),
        context: str = Form(),
        offline_transcript: str = Form(""),
    ):
        try:
            metadata = Context.model_validate_json(context)
        except ValidationError:
            raise Problem(422, "INVALID_INPUT", "اطلاعات زمینه معتبر نیست.") from None
        parts = []
        for i, part in enumerate(audio):
            response = await recognize(
                await part.read(size + 1),
                request_id,
                i,
                len(audio),
                f"{request_id}:{i}",
            )
            parts.append(response["transcript"])
        text = " ".join(parts)
        if len(text) > 60000:
            raise Problem(413, "SIZE_LIMIT", "متن طولانی است.")
        return {
            "transcript": text,
            "result": await extract(
                Request(
                    **metadata.model_dump(),
                    transcript=text,
                    offline_transcript=offline_transcript.strip() or None,
                )
            ),
        }

    @app.post("/v1/notes/enhance", response_model=NoteEnhanceResult)
    async def enhance_note(data: NoteEnhanceRequest):
        if not data.transcript.strip():
            raise Problem(422, "TRANSCRIPT_EMPTY", "متن خالی است.")

        async def call(retry):
            raw = await ai.enhance_note(data, retry > 0)
            try:
                return validate_note_result(raw, data)
            except (ValueError, TypeError):
                raise Problem(
                    422,
                    "EXTRACTION_FAILED",
                    "نتیجه پردازش یادداشت معتبر نبود. دوباره تلاش کنید.",
                ) from None

        estimate = (
            (len(NOTE_SYSTEM.encode()) + len(data.model_dump_json().encode()) + 512)
            * cost_in
            + 6000 * cost_out
        ) / 1_000_000
        return await attempt(call, estimate if cost_in and cost_out else 0)

    @app.post("/v1/notes/process")
    async def process_note(
        audio: list[UploadFile] = File(),
        request_id: UUID = Form(),
        context: str = Form(),
        offline_transcript: str = Form(""),
    ):
        try:
            metadata = NoteContext.model_validate_json(context)
        except ValidationError:
            raise Problem(422, "INVALID_INPUT", "اطلاعات زمینه یادداشت معتبر نیست.") from None
        parts = []
        for i, part in enumerate(audio):
            response = await recognize(
                await part.read(size + 1),
                request_id,
                i,
                len(audio),
                f"{request_id}:{i}",
            )
            parts.append(response["transcript"])
        text = " ".join(parts)
        if len(text) > 60000:
            raise Problem(413, "SIZE_LIMIT", "متن طولانی است.")
        enhanced = await enhance_note(
            NoteEnhanceRequest(
                **metadata.model_dump(),
                transcript=text,
                offline_transcript=offline_transcript.strip() or None,
            )
        )
        return {"transcript": text, "result": enhanced}

    return app


app = create_app()
