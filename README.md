# آوای کار — Arena-PM

مدیریت پروژه و کار با رابط فارسی و ورودی گفتار برای Android 9 به بالا. **نسخهٔ توسعه، نه انتشار ۱٫۰٫۰.** انتشار تا تکمیل دروازه‌های کیفیت و دسترسی به Secrets متوقف است.

[سند محصول](docs/PRD.md) · [وضعیت](docs/PROGRESS.md) · [گزارش تست](docs/TEST_REPORT.md) · [محدودیت‌ها](docs/KNOWN_LIMITATIONS.md) · [تصمیم‌ها](docs/DECISIONS.md)

## شروع

- مدیریت آفلاین: ابتدا از «پروژه‌ها» یک پروژه و نام جایگزین بسازید. «کار جدید» را برای ثبت دستی، برچسب، تاریخ و یادآوری به‌کار ببرید. تاریخ ورودی مانند `۱۴۰۵/۰۹/۲۲` و ساعت با قالب ۲۴ساعته است.
- پردازش گفتار: [سرور شخصی](docs/BACKEND_SETUP.md) را آماده و [تنظیمات](docs/API_SETUP.md) را تکمیل کنید. از میکروفون وسط نوار پایین وارد صف شوید. ضبط به تنهایی اجازهٔ ارسال نمی‌دهد. پس از پردازش، کارت‌ها را بازبینی و سپس تأیید کنید. کلید ارائه‌دهنده هیچ‌وقت نباید روی گوشی وارد شود.
- [حریم خصوصی](docs/PRIVACY.md) · [راهنمای پشتیبان](docs/BACKUP_RESTORE.md) · [چک‌لیست دستی](docs/MANUAL_TEST_CHECKLIST.md) · [روند انتشار](docs/RELEASE_PROCESS.md)

## توسعه

Android در `android/` با Gradle Wrapper، Kotlin، Compose، Hilt، Room، WorkManager و قلم وزیرمتن (OFL) قرار دارد. بیلد Android و آزمون‌های شبیه‌ساز در GitHub Actions هستند. FastAPI در `backend/` است. از ریشه:

```sh
git config core.hooksPath .githooks
scripts/verify_repo_complete.sh
python3.12 -m venv /tmp/ak-venv
. /tmp/ak-venv/bin/activate
PIP_CACHE_DIR=/tmp/pip-cache pip install -r backend/requirements-dev.txt
python scripts/gen_json_schema.py
cd backend
ruff check .
python -m pytest -q
docker build -t avaye-kar-api .
```

CI با ارائه‌دهندهٔ واقعی تماس نمی‌گیرد. دادهٔ مصنوعی تنها در تست است. گزارش موفقیت CI شاخه به معنای تأیید نسخهٔ انتشار نیست.
