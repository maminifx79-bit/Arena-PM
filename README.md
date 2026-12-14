# Project Manager — Arena-PM

**وضعیت انتشار:** در ساخت آزمایشی جدید، عدم پاسخ‌گویی در Android 11 و بسته‌شدن برنامه در Android 15 زیر فشار هنوز رفع نشده‌اند. [گزارش آمادگی انتشار و نتایج](docs/RELEASE_READINESS.md)

[دانلود Project Manager برای اندروید](https://github.com/maminifx79-bit/Arena-PM/releases/download/project-manager-1/Project-Manager.apk) · [همان فایل در ZIP](https://github.com/maminifx79-bit/Arena-PM/releases/download/project-manager-1/Project-Manager.zip) — نامزد انتشار، [راهنمای انتقال](docs/INSTALL.md)، نصب مستقل، بدون تنظیم سرور.

مدیریت پروژه و کار با رابط انگلیسی و فارسی و ورودی گفتار فارسی برای Android 9 به بالا. **نسخهٔ توسعه، نه انتشار ۱٫۰٫۰.** انتشار تا تکمیل دروازه‌های کیفیت و دسترسی به Secrets متوقف است.

[سند محصول](docs/PRD.md) · [وضعیت](docs/PROGRESS.md) · [گزارش تست](docs/TEST_REPORT.md) · [محدودیت‌ها](docs/KNOWN_LIMITATIONS.md) · [تصمیم‌ها](docs/DECISIONS.md)

## Project Manager · PM

[PM logo](docs/artwork/PM.svg) · Created by **Mohammad Amini (محمد امینی)**. English is the default on every device. Open **Projects → Settings (gear) → Language**, choose **فارسی** or **English**, then tap **Save / ذخیره**. The **About Project Manager** button in Settings opens app details, offline instructions, privacy, licensing and the user notice. Voice recognition and spoken commands use Persian in both modes. The calendar remains Solar Hijri. No account, internet or extra language download is required.

## شروع

- زبان اولیهٔ برنامه انگلیسی است. در **Projects ← Settings (چرخ‌دنده) ← Language** گزینهٔ فارسی را انتخاب کنید و **Save** را بزنید. برای بازگشت، در «پروژه‌ها ← تنظیمات ← زبان»، English و سپس «ذخیره» را بزنید. بخش «دربارهٔ Project Manager» در همان صفحه است.
- زبان رابط کاربری، اعلان‌های جدید و ارقام با این انتخاب تغییر می‌کنند. تقویم شمسی می‌ماند و گفتار، تحلیل جمله و فرمان صوتی فارسی است. نام‌ها و محتوایی که خودتان وارد کرده‌اید ترجمه یا بازنویسی نمی‌شوند.

[اعلان‌ها، کانال‌ها و چند یادآور در یک جمله](docs/REMINDERS.md)

[ثبت تماس، هدف مکالمه و اصلاح دو کارت](docs/COMMUNICATION.md)

[راهنمای یادداشت و دیکتهٔ بلند](docs/NOTES.md)

[راهنمای گفتار چندپروژه‌ای، سکشن، اعلان و انتقال از روزانه ۲](docs/DAILY3.md)

- صفحهٔ اول «امروز» است. برای گفتار فارسی دکمهٔ موج صدا و برای نوشتن + را بزنید. آدرس، حساب، سرور و کلید لازم نیست. [گفتار فارسی آفلاین](docs/OFFLINE.md) برای کارها و یادداشت‌ها داخل APK است؛ حتی بار اول دانلود جدا لازم نیست.
- مثال: «فردا ساعت نه صبح جلسه با مشتری دارم بعدش شنبه قبض برق رو پرداخت کنم». برای دقیق‌ترین مسیریابی نام پروژه را صریح بگویید؛ مثلاً «پروژه آسمان آبی، فردا گزارش بفرستم». اگر پروژه وجود نداشته باشد همراه کار ساخته می‌شود. برای بازگشت به مرور اجباری، ثبت خودکار را از تنظیمات خاموش کنید. پروژه‌های اولیه قابل تغییرند. نام و کلیدواژه‌های پروژه‌های خودتان هم برای پیشنهاد مقصد استفاده می‌شوند.
- [حریم خصوصی](docs/PRIVACY.md) · [راهنمای پشتیبان](docs/BACKUP_RESTORE.md) · [چک‌لیست دستی](docs/MANUAL_TEST_CHECKLIST.md) · [روند انتشار](docs/RELEASE_PROCESS.md)

## توسعه

Android در `android/` با Gradle Wrapper، Kotlin، Compose، Hilt، Room، JobScheduler، Vosk و قلم وزیرمتن (OFL) قرار دارد. بیلد Android و آزمون‌های شبیه‌ساز در GitHub Actions هستند. FastAPI در `backend/` است. از ریشه:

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
docker build -t project-manager-api .
```

CI با ارائه‌دهندهٔ واقعی تماس نمی‌گیرد. دادهٔ مصنوعی تنها در تست است. گزارش موفقیت CI شاخه به معنای تأیید نسخهٔ انتشار نیست.
