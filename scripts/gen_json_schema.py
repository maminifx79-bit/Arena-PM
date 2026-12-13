from pathlib import Path
import json
import sys

root = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(root / "backend"))
from app.extraction.schema import Result  # noqa: E402

(root / "backend/schema.json").write_text(
    json.dumps(Result.model_json_schema(), ensure_ascii=False, indent=2) + "\n",
    encoding="utf-8",
)
