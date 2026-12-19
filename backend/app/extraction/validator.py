import re
from datetime import date

from app.normalization import key, normalize
from .calendar import apply_dates
from .schema import Ambiguity, Match, Option, Question, Request, Result

DAY = r"(?:MO|TU|WE|TH|FR|SA|SU)"
RULE = re.compile(
    rf"FREQ=(?:"
    rf"DAILY(?:;INTERVAL=[1-9][0-9]*)?"
    rf"|WEEKLY(?:;INTERVAL=[1-9][0-9]*)?;BYDAY={DAY}(?:,{DAY})*"
    rf"|MONTHLY(?:;INTERVAL=[1-9][0-9]*)?;BYMONTHDAY=(?:-1|[1-9]|[12]\d|3[01])"
    rf"|YEARLY(?:;INTERVAL=[1-9][0-9]*)?(?:;BYMONTH=(?:[1-9]|1[0-2]))?(?:;BYMONTHDAY=(?:-1|[1-9]|[12]\d|3[01]))?"
    rf")"
    r"(?:;COUNT=[1-9][0-9]*|;UNTIL=[0-9]{8})?(?:;X-CAL=SOLAR)?"
)


def valid_date(value):
    try:
        return date.fromisoformat(value).isoformat() == value
    except ValueError:
        return False


def tokens(text):
    return set(re.findall(r"\w+", normalize(text))) - {
        "رو",
        "را",
        "و",
        "با",
        "به",
        "برای",
        "از",
        "در",
    }


def overlap(text, source):
    words = tokens(text)
    return len(words & source) / max(1, len(words))


def validate(raw: str, data: Request) -> Result:
    result = Result.model_validate_json(raw)
    ids = {p.id for p in data.projects}
    actions = {
        "update_task": "update",
        "copy_task": "copy",
        "complete_task": "complete",
        "reopen_task": "reopen",
        "delete_task": "delete",
        "query_tasks": "query",
    }
    command = result.command
    if result.intent in actions:
        if command is None or command.action != actions[result.intent]:
            raise ValueError("command mismatch")
        if command.action != "query" and command.target_task_id not in {
            t.id for t in data.open_tasks_for_commands
        }:
            result.intent = "needs_clarification"
            result.command = None
            result.clarification_questions.append(
                Question(
                    field="target_task_id",
                    question="کدام وظیفه؟",
                    options=[
                        Option(id=t.id, label=t.title)
                        for t in data.open_tasks_for_commands
                    ],
                )
            )
        elif command.action == "query":
            if command.project_id is not None and command.project_id not in ids:
                command.project_id = None
        elif command.changes is not None:
            if command.changes.project_id is not None and command.changes.project_id not in ids:
                command.changes.project_id = None
            if command.changes.due_time is not None and not re.fullmatch(
                r"(?:[01][0-9]|2[0-3]):[0-5][0-9]", command.changes.due_time
            ):
                command.changes.due_time = None
            if command.changes.recurrence_rule is not None and not RULE.fullmatch(
                command.changes.recurrence_rule
            ):
                command.changes.recurrence_rule = None
    else:
        result.command = None
    if result.intent != "create_tasks":
        result.tasks = []
        return result
    if command or not result.tasks:
        raise ValueError("invalid creation")
    if len(result.tasks) > 30:
        result.clarification_questions.append(
            Question(
                field="tasks",
                question="بیش از ۳۰ کار پیدا شد؛ گفتار را به بخش‌های کوتاه‌تر تقسیم کنید.",
            )
        )
    text = normalize(data.transcript)
    words = tokens(text)
    kept = []
    seen = set()
    for task in result.tasks:
        if not task.title.strip():
            result.clarification_questions.append(
                Question(
                    field="title", question="مورد بدون عنوان حذف شد. عنوان چه بود؟"
                )
            )
            continue
        if task.client_temp_id in seen:
            raise ValueError("duplicate client_temp_id")
        seen.add(task.client_temp_id)
        task.subtasks = [s.strip() for s in task.subtasks if s.strip()]
        kept.append(task)

        def flag(field, reason):
            task.ambiguities.append(Ambiguity(field=field, reason=reason))

        match = task.project
        match.candidate_project_ids = [
            x for x in match.candidate_project_ids if x in ids
        ]
        span = normalize(task.source_span)
        sourced = span and (span in text or overlap(span, words) >= 0.8)
        if match.project_id is not None and match.project_id not in ids:
            task.project = Match()
            flag("project", "پروژه ناشناخته است")
        elif sourced:
            explicit = [
                p.id
                for p in data.projects
                if any(key(n) and key(n) in key(span) for n in [p.name, *p.aliases])
            ]
            context = [
                p.id
                for p in data.projects
                if any(key(n) and key(n) in key(span) for n in p.keywords)
            ]
            choices = explicit or context or match.candidate_project_ids
            if len(choices) > 1:
                task.project = Match(candidate_project_ids=choices)
                flag("project", "کدام پروژه؟")
            elif explicit or context:
                task.project = Match(
                    project_id=choices[0],
                    matched_by="explicit" if explicit else "context",
                )
                if not explicit:
                    flag("project", "پیشنهاد بر اساس زمینه است")
            elif match.project_id:
                task.project = Match()
                flag("project", "پروژه در متن مشخص نیست")
        for field in ["start_date", "due_date"]:
            value = getattr(task, field)
            if value is not None and not valid_date(value):
                setattr(task, field, None)
                flag(field, "تاریخ نامعتبر است")
        if task.due_time is not None and not re.fullmatch(
            r"(?:[01][0-9]|2[0-3]):[0-5][0-9]", task.due_time
        ):
            task.due_time = None
            flag("due_time", "ساعت نامعتبر است")
        if sourced:
            apply_dates(task, data, span, flag)
        if not 0 <= task.confidence <= 1:
            task.confidence = 0.5
            flag("confidence", "اطمینان نامعتبر است")
        if not sourced:
            task.confidence *= 0.5
            flag("source_span", "منبع نامشخص")
        if overlap(task.title, words) < 0.5:
            flag("title", "عنوان را بررسی کنید")
        rule = task.recurrence_rule
        if rule is not None and not RULE.fullmatch(rule):
            task.recurrence_rule = None
            flag("recurrence_rule", "تکرار نامعتبر است")
    result.tasks = kept
    return result
