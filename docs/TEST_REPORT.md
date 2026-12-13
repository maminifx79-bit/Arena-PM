# گزارش تست — ۲۰۲۶-۱۲-۱۳

| اجرا | محیط | نتیجه |
|---|---|---|
| `ruff check .` در backend | Python 3.11.2، Ruff 0.12.8 | موفق |
| `python -m pytest -q` در backend | Python 3.11.2 | ۱ تست سلامت موفق؛ یک هشدار منسوخ شدن BlockingPortal از Starlette |

تا این مرحله Python 3.12، Docker، Android، شبیه‌ساز، Monkey، AT-01 تا AT-30، مجموعهٔ طلایی، ارتباط زنده با ارائه‌دهنده، دقت گفتار واقعی و امضای APK بررسی نشده‌اند. تست سلامت فقط مسیر عمومی وضعیت را بررسی می‌کند.

[CI اول](https://github.com/maminifx79-bit/Arena-PM/actions/runs/49101998711): اسکن، کنترل ۳۵ فایل و کار backend شامل Python 3.12 و ساخت Docker موفق. نصب مجدد SDK در `setup-android` شکست خورد و Gradle در این اجرا شروع نشد. در اجرای بعدی از SDK نصب‌شده روی runner استفاده می‌شود.

اجرای تکمیلی محلی: ۶۴ تست موفق (۶۳ ورودی نرمال‌سازی فارسی و یک سلامت)، همان هشدار. Ruff موفق. اجرای Kotlin به CI واگذار شد؛ این موارد فقط تبدیل نویسه و کلید مقایسه را پوشش می‌دهند و سنجش تشخیص پروژه یا گفتار نیستند.

[CI اصلاح‌شدهٔ زیرساخت](https://github.com/maminifx79-bit/Arena-PM/actions/runs/49102069164): اسکن، کامل بودن مرحله، Python 3.12 و Docker، Gradle با lintDebug و assembleDebug موفق. در این commit هنوز تست JVM تعریف نشده بود.

[CI مقایسهٔ فارسی](https://github.com/maminifx79-bit/Arena-PM/actions/runs/49102120114) موفق، شامل تست JVM مشترک روی ۶۳ ردیف. تست‌های ابزارمند StoreTest و ProjectUiTest تا اینجا اجرا نشده‌اند.
