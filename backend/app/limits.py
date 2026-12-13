from contextlib import closing
from datetime import datetime, timezone
import math
from pathlib import Path
import sqlite3
import time

from app.providers import Problem


class Meter:
    """One app token per deployment. Reserve the upper estimate before each paid call."""

    def __init__(self, folder, limit, budget):
        Path(folder).mkdir(parents=True, exist_ok=True)
        self.path = Path(folder) / "usage.sqlite3"
        self.limit, self.budget = limit, budget
        with closing(sqlite3.connect(self.path)) as db:
            db.executescript("""CREATE TABLE IF NOT EXISTS usage(month TEXT PRIMARY KEY, micros INTEGER NOT NULL);
            CREATE TABLE IF NOT EXISTS hits(stamp REAL);""")

    def rate(self):
        with closing(sqlite3.connect(self.path)) as db, db:
            now = time.time()
            db.execute("DELETE FROM hits WHERE stamp<=?", (now - 60,))
            if db.execute("SELECT COUNT(*) FROM hits").fetchone()[0] >= self.limit:
                raise Problem(429, "RATE_LIMIT", "یک دقیقه دیگر دوباره تلاش کنید.")
            db.execute("INSERT INTO hits VALUES (?)", (now,))

    def usage(self, cost=0):
        month = datetime.now(timezone.utc).strftime("%Y-%m")
        with closing(sqlite3.connect(self.path)) as db, db:
            db.execute("BEGIN IMMEDIATE")
            row = db.execute(
                "SELECT micros FROM usage WHERE month=?", (month,)
            ).fetchone()
            amount = (row[0] if row else 0) + math.ceil(cost * 1_000_000)
            if cost and amount > self.budget * 1_000_000:
                raise Problem(
                    402,
                    "BUDGET_EXCEEDED",
                    "سقف هزینه این ماه پر شده است. مدیریت دستی همچنان فعال است.",
                )
            if cost:
                db.execute("INSERT OR REPLACE INTO usage VALUES (?,?)", (month, amount))
        used = amount / 1_000_000
        return dict(
            month=month,
            estimated_cost_usd=used,
            budget_usd=self.budget,
            status="exceeded"
            if used >= self.budget
            else "near_limit"
            if used >= self.budget * 0.8
            else "ok",
        )
