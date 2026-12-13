from datetime import date
from typing import Literal
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from pydantic import AwareDatetime, BaseModel, Field, field_validator

Priority = Literal["none", "low", "normal", "high", "urgent"]


class Project(BaseModel):
    id: str
    name: str
    aliases: list[str] = []
    keywords: list[str] = []


class OpenTask(BaseModel):
    id: str
    title: str
    project_id: str | None = None
    due_date: date | None = None


class Context(BaseModel):
    now_local: AwareDatetime
    timezone: str = "Asia/Tehran"
    locale_calendar: Literal["persian"] = "persian"
    weekend_days: list[str] = ["FR"]
    projects: list[Project] = Field(default_factory=list, max_length=200)
    open_tasks_for_commands: list[OpenTask] = Field(
        default_factory=list, max_length=100
    )
    settings: dict = {}

    @field_validator("timezone")
    @classmethod
    def zone(cls, value):
        try:
            ZoneInfo(value)
        except ZoneInfoNotFoundError:
            raise ValueError("timezone") from None
        return value

    @field_validator("projects")
    @classmethod
    def project_size(cls, projects):
        if sum(len(p.model_dump_json().encode()) + 1 for p in projects) + 1 > 20480:
            raise ValueError("projects")
        return projects


class Request(Context):
    transcript: str = Field(min_length=1, max_length=60000)


class Match(BaseModel):
    project_id: str | None = None
    matched_by: Literal["explicit", "context", "none"] = "none"
    candidate_project_ids: list[str] = []


class Ambiguity(BaseModel):
    field: str
    reason: str


class Task(BaseModel):
    client_temp_id: str = Field(min_length=1)
    title: str
    description: str | None = None
    project: Match = Match()
    start_date: str | None = None
    due_date: str | None = None
    due_time: str | None = None
    time_hint: Literal["morning", "noon", "afternoon", "evening", "night"] | None = None
    priority: Priority = "none"
    recurrence_rule: str | None = None
    reminder_offsets_minutes: list[int] = []
    subtasks: list[str] = []
    tags: list[str] = []
    confidence: float = Field(allow_inf_nan=False)
    source_span: str
    ambiguities: list[Ambiguity] = []


class Option(BaseModel):
    id: str
    label: str


class Question(BaseModel):
    field: str
    question: str
    options: list[Option] = []


class Changes(BaseModel):
    title: str | None = None
    priority: Priority | None = None
    due_date: date | None = None


class Command(BaseModel):
    action: Literal["update", "complete", "delete", "query"]
    target_task_id: str | None = None
    changes: Changes = Changes()
    period: Literal["today", "tomorrow", "week", "overdue"] | None = None


class Result(BaseModel):
    schema_version: Literal["2.0"]
    intent: Literal[
        "create_tasks",
        "update_task",
        "complete_task",
        "delete_task",
        "query_tasks",
        "unsupported",
        "needs_clarification",
    ]
    tasks: list[Task]
    command: Command | None = None
    clarification_questions: list[Question] = []
