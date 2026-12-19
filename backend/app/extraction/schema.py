from datetime import date
from typing import Literal
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from pydantic import AwareDatetime, BaseModel, Field, field_validator

Priority = Literal["none", "low", "normal", "high", "urgent"]
TaskStatus = Literal[
    "INBOX", "NEXT", "IN_PROGRESS", "WAITING", "COMPLETED", "ARCHIVED"
]


class Project(BaseModel):
    id: str
    name: str
    aliases: list[str] = []
    keywords: list[str] = []


class SubtaskSummary(BaseModel):
    title: str
    completed: bool = False


class OpenTask(BaseModel):
    id: str
    title: str
    project_id: str | None = None
    due_date: date | None = None
    due_time: str | None = None
    priority: Priority | None = None
    status: TaskStatus | None = None
    section_name: str | None = None
    recurrence_rule: str | None = None
    subtasks: list[SubtaskSummary] = Field(default_factory=list, max_length=15)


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
    offline_transcript: str | None = Field(default=None, max_length=60000)
    offline_alternatives: list[str] = Field(default_factory=list, max_length=10)
    sections_by_project: dict[str, list[str]] = Field(default_factory=dict)
    today_solar: str | None = None
    today_weekday: str | None = None
    current_project_id: str | None = None
    current_section_id: str | None = None
    default_due_date: date | None = None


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
    due_time: str | None = None
    description: str | None = None
    append_description: str | None = None
    clear_description: bool = False
    project_id: str | None = None
    section_name: str | None = None
    clear_date: bool = False
    clear_time: bool = False
    clear_project: bool = False
    clear_section: bool = False
    status: TaskStatus | None = None
    recurrence_rule: str | None = None
    clear_repeat: bool = False
    reminder_offsets_minutes: list[int] | None = None
    clear_reminders: bool = False
    snooze_minutes: int | None = None
    add_tags: list[str] = []
    remove_tags: list[str] = []
    clear_tags: bool = False
    add_subtasks: list[str] = []
    complete_subtask: str | None = None
    reopen_subtask: str | None = None
    remove_subtask: str | None = None
    rename_subtask_from: str | None = None
    rename_subtask_to: str | None = None
    shift_days: int | None = None
    shift_minutes: int | None = None


class Command(BaseModel):
    action: Literal["update", "complete", "reopen", "delete", "copy", "query"]
    target_task_id: str | None = None
    changes: Changes = Changes()
    period: Literal["today", "tomorrow", "week", "overdue"] | None = None
    filter: Literal[
        "today",
        "tomorrow",
        "week",
        "overdue",
        "undated",
        "in_progress",
        "waiting",
        "urgent",
        "high",
        "completed",
        "archived",
        "project",
        "all",
    ] | None = None
    project_id: str | None = None
    tag: str | None = None


class Result(BaseModel):
    schema_version: Literal["2.0"]
    intent: Literal[
        "create_tasks",
        "update_task",
        "copy_task",
        "complete_task",
        "reopen_task",
        "delete_task",
        "query_tasks",
        "unsupported",
        "needs_clarification",
    ]
    tasks: list[Task]
    command: Command | None = None
    clarification_questions: list[Question] = []
