# آوای کار | Arena-PM

مدیریت وظایف و پروژه‌ها به فارسی برای Android 9 به بالا. این شاخه در مرحلهٔ زیرساخت است و هنوز اپ قابل استفاده یا APK انتشار ندارد.

- [سند محصول](docs/PRD.md) · [پیشرفت](docs/PROGRESS.md) · [تصمیم‌ها](docs/DECISIONS.md) · [نتایج تست](docs/TEST_REPORT.md)
- `android/`: اسکلت Compose و Material 3 با قلم وزیرمتن (مجوز OFL کنار قلم). بیلد در GitHub Actions.
- `backend/`: سرویس FastAPI؛ فعلاً فقط `GET /v1/health`.

```sh
git config core.hooksPath .githooks
cd backend
python3.12 -m venv /tmp/ak-venv
. /tmp/ak-venv/bin/activate
PIP_CACHE_DIR=/tmp/pip-cache pip install -r requirements-dev.txt
ruff check .
python -m pytest -q
docker build -t avaye-kar-api .
docker run --rm -p 8000:8000 avaye-kar-api
```

کلید سرویس هوش مصنوعی نباید وارد اپ، فایل‌های ردیابی‌شده یا خروجی تست شود.
