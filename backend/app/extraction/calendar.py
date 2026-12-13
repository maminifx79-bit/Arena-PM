"""Resolve only explicit temporal anchors in a task's own verified source span."""

from datetime import timedelta
import re
from zoneinfo import ZoneInfo

from persiantools.jdatetime import JalaliDate

from app.normalization import key
from .schema import Request, Task

DAYS = ["دوشنبه", "سهشنبه", "چهارشنبه", "پنجشنبه", "جمعه", "شنبه", "یکشنبه"]
PERIODS = {
    "صبح": "morning",
    "بعد از ظهر": "afternoon",
    "عصر": "afternoon",
    "امشب": "night",
    "شب": "night",
    "غروب": "evening",
    "ظهر": "noon",
}
ANCHOR = re.compile(
    r"(?<!\w)(?:پس ?فردا|فردا|امروز|امشب|(?:یک|دو|سه|چهار|پنج) ?شنبه|شنبه|جمعه|اول ماه بعد|بیست و ?پنجم ماه|تا پایان هفته|آخر هفته|هفته آینده|ماه آینده|1[34]\d\d/\d{1,2}/\d{1,2})(?!\w)"
)
HOUR = re.compile(
    r"(?<!\w)ساعت\s+(\d{1,2}|نه)(?::([0-5]\d))?(?:\s+(صبح|شب|عصر|بعد از ظهر))?(?![\w:])"
)


def apply_dates(task: Task, data: Request, span: str, flag):
    now = data.now_local.astimezone(ZoneInfo(data.timezone))
    today = now.date()
    anchors = [key(m.group()) for m in ANCHOR.finditer(span)]
    if len(anchors) == 1 and not re.search(
        r"شنبه (?:آینده|بعد)|جمعه (?:آینده|بعد)", span
    ):
        word = anchors[0]
        day = None
        if word in ("امشب", "امروز", "فردا", "پسفردا"):
            day = today + timedelta(
                days={"امشب": 0, "امروز": 0, "فردا": 1, "پسفردا": 2}[word]
            )
        elif word in DAYS:
            day = today + timedelta(days=(DAYS.index(word) - today.weekday()) % 7)
            if day == today:
                flag("due_date", "منظور امروز است؟")
        elif word in ("آخرهفته", "تاپایانهفته"):
            codes = ["MO", "TU", "WE", "TH", "FR", "SA", "SU"]
            indices = (
                [codes.index(d) for d in data.weekend_days if d in codes]
                if word == "آخرهفته"
                else [4]
            )
            day = today + timedelta(
                days=min((i - today.weekday()) % 7 for i in indices or [4])
            )
            if word == "آخرهفته":
                flag("due_date", "آخر هفته را تأیید کنید.")
        elif word in ("اولماهبعد", "بیستوپنجمماه", "ماهآینده"):
            solar = JalaliDate(today)
            first = JalaliDate(
                solar.year + int(solar.month == 12), solar.month % 12 + 1, 1
            )
            if word == "اولماهبعد":
                day = first.to_gregorian()
            elif word == "ماهآینده":
                flag("due_date", "کدام روز ماه آینده؟")
            else:
                month = first if solar.day > 25 else solar
                day = JalaliDate(month.year, month.month, 25).to_gregorian()
        elif word == "هفتهآینده":
            start = today + timedelta(days=(5 - today.weekday()) % 7 or 7)
            flag(
                "due_date",
                f"کدام روز از {JalaliDate(start)} تا {JalaliDate(start + timedelta(days=6))}؟",
            )
        elif "/" in word:
            try:
                day = JalaliDate(*map(int, word.split("/"))).to_gregorian()
            except ValueError:
                flag("due_date", "تاریخ شمسی نامعتبر است.")
        task.due_date = day.isoformat() if day else None
    elif (
        not anchors
        and task.due_date
        and not re.search(
            r"\d|روز|هفته|ماه|سال|فروردین|اردیبهشت|خرداد|تیر|مرداد|شهریور|مهر|آبان|آذر|دی|بهمن|اسفند",
            span,
        )
    ):
        task.due_date = None
        flag("due_date", "تاریخ در این بخش گفته نشده است.")
    hints = [v for k, v in PERIODS.items() if re.search(rf"(?<!\w){k}(?!\w)", span)]
    if hints:
        task.time_hint = hints[0]
    hours = list(HOUR.finditer(span))
    if len(hours) == 1 and not re.search("و (نیم|ربع|[0-9])|ربع به", span):
        h, m, part = hours[0].groups()
        h = 9 if h == "نه" else int(h)
        if h > 23 or (part and h > 12):
            task.due_time = None
            flag("due_time", "ساعت نامعتبر است.")
        elif 1 <= h <= 12 and not part and not hints:
            task.due_time = None
            flag("due_time", "صبح یا شب؟")
        else:
            period = PERIODS.get(part, task.time_hint if hints else None)
            if period in ("night", "afternoon", "evening") and h < 12:
                h += 12
            elif (period == "morning" or period == "night") and h == 12:
                h = 0
            task.due_time = f"{h:02d}:{m or '00'}"
    elif hints and not re.search(
        r"ساعت|\d+:\d+|(?:یک|دو|سه|چهار|پنج|شش|هفت|هشت|نه|ده|\d+) (?:صبح|شب|عصر)", span
    ):
        task.due_time = None
    if task.due_date == today.isoformat() and (
        (task.due_time and task.due_time < now.strftime("%H:%M"))
        or (task.time_hint == "morning" and now.hour >= 12)
    ):
        flag("due_time", "زمان گذشته است؛ پیش از ذخیره بررسی کنید.")
