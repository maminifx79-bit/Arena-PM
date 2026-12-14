# Room v1

مدل‌ها در `android/app/src/main/java/ir/projectmanager/Storage.kt`، عملیات چندجدولی در `Records.kt` و عملیات صف در `VoiceDao.kt` هستند. تغییر ساختار پس از تثبیت نسخهٔ اول نیازمند Migration و MigrationTestHelper است. پاک‌سازی خودکار در عدم تطابق نسخه مجاز نیست. تاریخ‌های تقویمی میلادی ISO و لحظهٔ آلارم epoch میلی‌ثانیه‌اند. کلید dedupe و زوج سری و تاریخ رخداد یکتا هستند. دادهٔ حساس در DataStore رمز شده و در جدول تنظیمات قرار نمی‌گیرد.
