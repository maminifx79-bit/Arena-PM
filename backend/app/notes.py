from datetime import date
import re
from typing import Literal
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from pydantic import AwareDatetime, BaseModel, Field, field_validator

from app.extraction.schema import Priority, Project
from app.extraction.validator import RULE

NoteMode = Literal["dictation", "smart_format", "summarize", "extract_tasks"]


class NoteContext(BaseModel):
    now_local: AwareDatetime
    timezone: str = "Asia/Tehran"
    title: str = Field(default="", max_length=200)
    notebook: str = Field(default="", max_length=120)
    preceding_context: str = Field(default="", max_length=4000)
    mode: NoteMode = "smart_format"
    dictionary: dict[str, str] = Field(default_factory=dict, max_length=100)
    projects: list[Project] = Field(default_factory=list, max_length=200)
    sections_by_project: dict[str, list[str]] = Field(default_factory=dict)
    today_solar: str | None = None
    today_weekday: str | None = None

    @field_validator("timezone")
    @classmethod
    def valid_zone(cls, value):
        try:
            ZoneInfo(value)
        except ZoneInfoNotFoundError:
            raise ValueError("timezone") from None
        return value


class NoteEnhanceRequest(NoteContext):
    transcript: str = Field(min_length=1, max_length=60000)
    offline_transcript: str | None = Field(default=None, max_length=60000)


class NoteExtractedTask(BaseModel):
    title: str = Field(min_length=1, max_length=300)
    due_date: str | None = None
    due_time: str | None = None
    priority: Priority = "none"
    project_id: str | None = None
    section_name: str | None = None
    recurrence_rule: str | None = None
    tags: list[str] = Field(default_factory=list, max_length=10)
    subtasks: list[str] = Field(default_factory=list, max_length=20)


class NoteEnhanceResult(BaseModel):
    schema_version: Literal["1.0"] = "1.0"
    corrected_transcript: str = Field(min_length=1)
    suggested_title: str | None = None
    formatted_body: str = Field(min_length=1)
    summary: str | None = None
    extracted_tasks: list[NoteExtractedTask] = Field(default_factory=list, max_length=30)


def _valid_date(value: str) -> bool:
    try:
        return date.fromisoformat(value).isoformat() == value
    except ValueError:
        return False


def validate_note_result(raw: str, req: NoteEnhanceRequest) -> NoteEnhanceResult:
    result = NoteEnhanceResult.model_validate_json(raw)
    if not result.corrected_transcript.strip() or not result.formatted_body.strip():
        raise ValueError("empty note output")
    project_ids = {p.id for p in req.projects}
    kept: list[NoteExtractedTask] = []
    for item in result.extracted_tasks:
        title = item.title.strip()
        if not title:
            continue
        due_date = item.due_date if item.due_date and _valid_date(item.due_date) else None
        due_time = (
            item.due_time
            if due_date and item.due_time and re.fullmatch(r"(?:[01][0-9]|2[0-3]):[0-5][0-9]", item.due_time)
            else None
        )
        project_id = item.project_id if item.project_id in project_ids else None
        recurrence_rule = (
            item.recurrence_rule
            if due_date and item.recurrence_rule and RULE.fullmatch(item.recurrence_rule)
            else None
        )
        tags = [t.strip().lstrip("@") for t in item.tags if t.strip().lstrip("@")]
        subtasks = [s.strip() for s in item.subtasks if s.strip()]
        kept.append(
            NoteExtractedTask(
                title=title,
                due_date=due_date,
                due_time=due_time,
                priority=item.priority,
                project_id=project_id,
                section_name=item.section_name.strip() if item.section_name else None,
                recurrence_rule=recurrence_rule,
                tags=tags,
                subtasks=subtasks,
            )
        )
    suggested_title = result.suggested_title.strip() if result.suggested_title else None
    summary = result.summary.strip() if result.summary else None
    return NoteEnhanceResult(
        schema_version="1.0",
        corrected_transcript=result.corrected_transcript.strip(),
        suggested_title=suggested_title or None,
        formatted_body=result.formatted_body.strip(),
        summary=summary or None,
        extracted_tasks=kept,
    )
