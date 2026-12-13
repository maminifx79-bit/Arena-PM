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

[CI تاریخ](https://github.com/maminifx79-bit/Arena-PM/actions/runs/49102201138): موفق؛ آزمون تبدیل دوطرفه ۱۹۷ ردیف و نمونه‌های واحد مرتبط با AT-15 تا AT-19. آزمون کامل کاربر از صدا تا رابط اجرا نشده است.

Backend محلی Python 3.11.2: ۷۴ تست pytest موفق در ۱٫۷۲ ثانیه، یک هشدار Starlette، Ruff موفق. شامل اعتبارسنجی، خطای ساختاری و سه تلاش، شناسهٔ غیرمجاز، بودجه، فایل خراب، مهلت، محدودیت حجم و نرخ و تکرار درخواست با Provider تزریقی. مؤلفهٔ Backend موارد AT-21، AT-22، AT-23 و AT-24 آزموده شده؛ نه پذیرش سرتاسری. مدل واقعی، STT فارسی و مجموعهٔ طلایی اجرا نشده‌اند.

[CI مدل داده](https://github.com/maminifx79-bit/Arena-PM/actions/runs/49102433039) و [CI رابط مدیریت دستی](https://github.com/maminifx79-bit/Arena-PM/actions/runs/49102594961) سبز بودند. ساخت تست ابزارمند به معنای اجرای آن نیست. ارزیابی شبیه‌ساز روی API 34 مجزاست.

[CI Backend](https://github.com/maminifx79-bit/Arena-PM/actions/runs/49102852966) و [CI ضبط و صف](https://github.com/maminifx79-bit/Arena-PM/actions/runs/49103014181) سبز. اجرای محلی بعد از اضافه شدن مجموعهٔ مرجع: ۷۵ تست موفق، یک هشدار Starlette، Ruff موفق. آزمون جدید فقط ساختار و یکتایی ۱۲۴ ورودی فارسی را بررسی کرده، نه خروجی مدل. هدف‌های درصدی هنوز اندازه‌گیری نشده‌اند.

اجرای محلی تکمیلی (Python 3.11.2، CI=true): ۸۹ موفق، ۱ تست پولی اجرا نشد و ۱ هشدار منسوخ‌شدن از Starlette، Ruff موفق. ۱۴ مورد جدید قواعد تاریخ در منبع تأییدشده را مستقل از مدل می‌سنجند. این ۱۴ مورد برآورد دقت مدل نیستند.

[ساخت یکپارچه](https://github.com/maminifx79-bit/Arena-PM/actions/runs/49103258858) و [ساخت تقویم و بکاپ](https://github.com/maminifx79-bit/Arena-PM/actions/runs/49103462163) موفق. [نخستین اجرای شبیه‌ساز](https://github.com/maminifx79-bit/Arena-PM/actions/runs/49103308436) از سه آزمون ابزارمند یک شکست گزارش کرد؛ اجرای Monkey در این نوبت انجام نشد.

تشخیص شکست نخستین شبیه‌ساز: دو آزمون DAO موفق و `latinNameInPersianUi` در پیدا کردن دکمهٔ ساخت پروژه ناموفق بود؛ [گزارش خطا](https://github.com/maminifx79-bit/Arena-PM/actions/runs/49103952051/job/151048172484). انتخاب دکمه با testTag اصلاح و آزمون دوباره زمان‌بندی شد.
