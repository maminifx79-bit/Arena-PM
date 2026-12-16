# Project Manager · PM — پیش‌نمایش ۱۷

**آزمایشی، نه پایدار.** تمرکز این نسخه روی **پوشش کامل فرمان‌های صوتی و متنی برای مدیریت کارها و پروژه‌ها**، **مکث و گفتار بی‌عجله بدون تکه‌تکه‌شدن یک کار**، و **یادگیری الگوهای عبارتی در حافظهٔ خودآموز به‌همراه بهبود روانی رابط ضبط صدا** است. حالت پیش‌فرض همچنان **۱۰۰٪ آفلاین** است.

## تغییرات کلیدی

۱. **فرمان‌های کامل کار و پروژه با صدا و متن (`LocalCommand`, `VoiceContract`, `HybridMerger`, `OnlineClient`, `QuickAdd`, `Records`)**:
   - پشتیبانی از **ویرایش یکپارچه و ترکیبی کار موجود** (`update_task`): تغییر نام کار، تغییر یا افزودن یادداشت، جابه‌جایی به پروژه یا بخش دیگر (یا «ورودی»)، تغییر یا حذف تاریخ و ساعت، تغییر اولویت و یادآور در یک فرمان (به‌صورت آفلاین و آنلاین+).
   - افزودن فرمان‌های **کپی کار** (`copy_task` به پروژه/بخش/ورودی دلخواه) و **باز کردن مجدد کار تکمیل‌شده** (`reopen_task`) در کنار تکمیل، انتقال به سطل بازیابی، تغییر اولویت و پرس‌وجوی برنامه.
   - افزودن **فرمان‌های مدیریت پروژه**: ساخت پروژهٔ جدید (`create_project`)، تغییر نام پروژه (`rename_project`)، بایگانی (`archive_project`)، بازیابی از بایگانی (`unarchive_project` با دسترسی به همهٔ پروژه‌ها در `MainActivity`) و حذف پروژه (`delete_project`) همراه با گزینهٔ حفظ و انتقال کارهای پروژه به «ورودی» (`Records.deleteProjectKeepingTasks`).
   - پشتیبانی تطبیق تقریبی نام کار و پروژه در `LocalCommand` هنگام بیان نام نزدیک یا جزئی.

۲. **گفتار بی‌عجله و حفظ یکپارچگی کار هنگام مکث (`Dictation`, `OnlineSpeechBridge`, `SpeechText`, `QuickParser`, `Communication`, `QuickAdd`, `SettingsPanel`)**:
   - افزایش سقف زمان گفتار پیوسته به **۳ دقیقه** (`maxSeconds = 180` در `Dictation` و `SettingsPanel`) و فرصت سکوت پیش از نخستین واژه و میان جمله‌ها (`220` / `150` فریم در `Dictation` و مقادیر `4200ms` / `2800ms` در `OnlineSpeechBridge`).
   - بهبود `SpeechText.stitched` (`isProjectContinuation`)، `QuickParser` (`routeForTail` و `hoistDest` با حفظ پیوستگی «و …» پس از مسیریابی `Discourse`) و `Communication` (`trailingSchedule` و `metadataTail`) تا مکث‌های طبیعی وسط یک کار، نام پروژه یا زمان/اولویت انتهایی کار تماسی را به دو کار نشکند و جداسازی تنها با نشانه‌های صریح (`بعدش`، `کار بعدی` و…) انجام شود.
   - نمایش راهنمای گفتار بی‌عجله در `QuickAdd` هنگام گوش دادن و ایزوله‌سازی نمایشگر موج صدا (`VoiceWaveform` روی `Canvas`) و شمارندهٔ زمان (`CaptureTitle`) تا به‌روزرسانی لحظه‌ای صدا باعث بازچیدمان و سنگینی رابط کاربری نشود.

۳. **حافظهٔ خودآموز عبارتی و به‌روزرسانی راهنمای گفتار (`AdaptiveMemory`, `SpeechGuide`, `SettingsPanel`)**:
   - افزودن یادگیری الگوهای عبارتی (`adaptive.patterns`) در `AdaptiveMemory` و اعمال خودکار آن‌ها در `Dictation`، نمایش تعداد الگوهای یادگرفته‌شده و بازنشانی آن‌ها در `SettingsPanel`، و افزودن مثال‌های فرمان‌های ترکیبی و پروژه در `SpeechGuide`.

## نتایج آزمایش و بنچمارک

- [آزمون‌های واحد، قوانین استخراج و بک‌اند (CI)](https://github.com/maminifx79-bit/Arena-PM/actions/runs/49771872284): همهٔ آزمون‌های واحد اندروید (شامل آزمون‌های جدید `LocalCommandTest` و آزمون‌های طلایی)، `ruff`، `pytest`، کنترل schema و ساخت تصویر داکر موفق شدند.
- [آزمون‌های داخل برنامه روی شبیه‌ساز اندروید](https://github.com/maminifx79-bit/Arena-PM/actions/runs/49771875655): ۸۲ از ۸۲ تست ابزارمند (شامل `CommandTest` و `AutoFileTest`) به‌همراه ۵٬۰۰۰ رویداد Monkey روی APIهای ۲۸، ۳۰ و ۳۴ موفق شدند.
- [مقایسهٔ گفتار مصنوعی فارسی (Piper + Vosk / Sherpa)](https://github.com/maminifx79-bit/Arena-PM/actions/runs/49771881724): در هر دو صدای `ganji` و `reza_ibrahim` در حالت تمیز و نویزی تأیید شد.
- [آزمایش کامل بستهٔ امضاشدهٔ اندروید](https://github.com/maminifx79-bit/Arena-PM/actions/runs/49771869791): ۲۵ از ۲۵ مرحله روی دقیقاً همین APK امضاشده (شامل `signed-access`، `locked-reminder`، `offline-check`، `signed-install`، `signed-audit` در حالت سنجاق‌شده و `instrumented` روی APIهای ۲۸ تا ۳۶) با موفقیت کامل به پایان رسیدند.

## نصب و کنترل صحت

`Project-Manager.apk` را از Assets بگیرید. ZIP شامل همان فایل و `SHA256SUMS.txt` است. شناسهٔ `ir.projectmanager.preview17` با کد `10016` کنار نسخه‌های قبلی نصب می‌شود. ابتدا در نسخهٔ قبلی پشتیبان کامل بگیرید و در ۱۷ بازیابی کنید.

- حجم: ۷۱٬۵۷۱٬۲۱۴ بایت؛ چهار معماری (`arm64-v8a`، `armeabi-v7a`، `x86`، `x86_64`) و ۱۶ آهنگ اعلان تأییدشده.
- SHA-256 فایل:

`047a13a9a837655124920e05a77dc54c3f03e8b7c59ddda4762cde26b609ed91`
