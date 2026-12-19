package ir.projectmanager

/** Note-only proposals. Never run on the pre-existing body or on task commands. */
internal object NoteLanguage {
    private val verbs = Regex("(?<![\\p{L}‌])(?:ن?(?:بود|داشت|آمد|اومد|رفت|گفت|داد|فرستاد|رسید|گرفت|کرد|شد|دید|گذاشت|خرید|نوشت|خواند|خوند|پرسید|شنید|ماند|موند|برگشت|خواست|توانست|تونست|دونست|پرداخت|ساخت|آورد|خورد|فهمید|نشست|خوابید|دوید|برد|گذراند|گذشت|پذیرفت|شمرد|سپارد|فرمود)(?:م|ی|یم|ید|ند|ن)?|(?:می|نمی)‌(?:کن|شو|فرست|بین|رس|گیر|رو|دان|دون|نویس|گفت|کرد|شد|خواه|خوا|توان|تون|خر|آی|خوان|خون|گوی|گ|ده|د|پرداز|پرس|آور|آر|مان|مون|ساز|شناس|ایست|یاب|اندیش|گذر|گذار|ذار|چین|بند|بر|خور|پذیر|شمار|شمر|سپار|فرمای|گم|رم|ریم|ره|شه|شن|خوام|خوایم|خواد|تونم|تونی|تونیم|تونه|دم|دی|ده|دیم|دید|دن|برم|بری|بره|بریم)(?:م|ی|د|یم|ید|ند|ن)?|هست|هستم|هستیم|هستید|هستند|نیست|نیستم|نیستیم|نیستید|نیستند|نشد|داره|نداره|ندارم|نداریم|ندارد|ندارند|دارن|ندارن|باشه|باشد|باشیم|باشید|باشند|باشن|بودند|بودن|برویم|بروم|نرویم|نروم|بفرستید|بفرستیم|بدهیم|بدهید|بدیم|بدید|بخریم|بنویسم|بنویسیم|بگویم|بگویید|بگیم|بکنیم|بکنم)$")
    private val endings = Regex("^(?:امروز|فردا|دیروز|پس ?فردا|امشب|سپس|بعدش|بعد از آن|بعد از اون|قرار شد|در نهایت|در ضمن|ضمنا|ضمناً|علاوه بر این|نکته دیگر|نکتهٔ دیگر|گام بعدی|قدم بعدی|از طرف دیگر|از طرفی|در نتیجه|بر این اساس|در کل|خلاصه|به هر حال|همچنین|هم‌چنین|موضوع بعدی|نکته بعدی|بحث بعدی|در ادامه|آیا|چرا(?! که(?: |$))|چطور|چه زمانی|کجا|چگونه|چقدر|لطفا|لطفاً|حالا|به همین دلیل|بنابراین|از این به بعد|صبح روز بعد|با این حال|از فردا|هفته بعد|ماه آینده|سال آینده)(?: |$)")
    private val contrast = Regex("^(?:اما|ولی|چون|زیرا|چرا که|با اینکه|اگرچه|البته|هرچند|با وجود این|در حالی که)(?: |$)")
    private val stops = Regex("(?<=[.!؟]) +")
    private val timePrefix = Regex("(?<!\\S)(?:ساعت|روز|تاریخ|مبلغ|قیمت|شماره|کد|نسخه) +$")
    private val prefixes = Regex("(?<![\\p{L}‌])(ن?می) +((?:خر|خرید|خوان|خون|خوند|گوی|ده|پرداز|پرس|پرسید|آور|آورد|آر|مان|مون|خور|آی|گفت|بر|بین|دید|گیر|فهم|شنو|شناس|خواست|توانست|تونست|دونست|گرفت|رسید|رفت|داد|داشت|گذرد|افت|یاب|گذران|ساز|ساخت|نویس|نوشت|ایست|فرست|فرستاد|چین|بند|گذار|گذاشت|ذار|ذاشت|بخش|کش|زن|زد|فروش|اندیش|پذیر|شمار|شمر|سپار|فرمای|نمای|چرخ|سوز|دوز|کوب|خند|ترس|نشین|خیز|اومد|آمد)(?:م|ی|د|یم|ید|ند|ن)?|شو|شوم|شوی|شود|شویم|شوید|شوند|شون|خوام|خوای|خوایم|خواد|خواید|خوان|تونم|تونی|تونیم|تونه|تونید|تونن|کنم|کنی|کنه|کنیم|کنید|کنن|شه|شن|رم|ریم|ره|رن|گم|گی|گه|گیم|گید|گن|دم|دی|ده|دیم|دید|دن|دونم|دونی|دونه|دونیم|دونید|دونن|خونم|خونی|خونه|خونیم|خونید|خونن|مونم|مونی|مونه|مونیم|مونید|مونن|ذارم|ذاری|ذاره|ذاریم|ذارید|ذارن|گیرم|گیری|گیره|گیریم|گیرید|گیرن|فرستم|فرستی|فرسته|فرستیم|فرستید|فرستن|نویسم|نویسی|نویسه|نویسیم|نویسید|نویسن|بینم|بینی|بینه|بینیم|بینید|بینن|برم|بری|بره|بریم|برید|برن)(?![\\p{L}‌])")
    private val adjectival = Regex("(?<![\\p{L}‌])(مهم|بزرگ|کوچک|سریع|زیاد|قوی|دقیق|آسان|سخت|روشن|کوتاه|طولانی|گران|ارزان|کامل|هوشمند|جدید|مناسب|ساده|سنگین|نزدیک|دور|به|بد|کم|بیش|بالا|پایین) (تر|ترین)(?![\\p{L}‌])")
    private val pluralSuffix = Regex("(?<![\\p{L}‌])([\\p{L}]{2,24}) (ها|های|هایی|هام|هات|هاش|هایم|هایت|هایش|هایمان|هایتان|هایشان)(?![\\p{L}‌])")
    private val hehVerbEndings = Regex("(?<![\\p{L}‌])([\\p{L}]{2,20}ه) (ام|ای|ایم|اید|اند)(?![\\p{L}‌])")
    private val stable = mapOf(
        "برنامه ریزی" to "برنامه‌ریزی", "نتیجه گیری" to "نتیجه‌گیری", "پیش نویس" to "پیش‌نویس",
        "تصمیم گیری" to "تصمیم‌گیری", "راه اندازی" to "راه‌اندازی", "اطلاع رسانی" to "اطلاع‌رسانی",
        "بهره وری" to "بهره‌وری", "سرمایه گذاری" to "سرمایه‌گذاری", "نرم افزار" to "نرم‌افزار",
        "سخت افزار" to "سخت‌افزار", "به روز رسانی" to "به‌روزرسانی", "صورت جلسه" to "صورت‌جلسه",
        "گفت و گو" to "گفت‌وگو", "جمع بندی" to "جمع‌بندی", "زمان بندی" to "زمان‌بندی",
        "اولویت بندی" to "اولویت‌بندی", "دسته بندی" to "دسته‌بندی", "بخش بندی" to "بخش‌بندی",
        "فهرست بندی" to "فهرست‌بندی", "هماهنگ سازی" to "هماهنگ‌سازی", "بهینه سازی" to "بهینه‌سازی",
        "پیاده سازی" to "پیاده‌سازی", "پشتیبان گیری" to "پشتیبان‌گیری", "هم اندیشی" to "هم‌اندیشی",
        "هم فکری" to "هم‌فکری", "ثبت نام" to "ثبت‌نام", "هم زمان" to "هم‌زمان",
        "یادداشت برداری" to "یادداشت‌برداری", "مسئولیت پذیری" to "مسئولیت‌پذیری",
        "پاسخ گویی" to "پاسخ‌گویی", "گزارش دهی" to "گزارش‌دهی", "نشانه گذاری" to "نشانه‌گذاری",
        "پیام رسانی" to "پیام‌رسانی", "بهره برداری" to "بهره‌برداری", "کار بردی" to "کاربردی", "کار آمد" to "کارآمد",
        "هیچ وقت" to "هیچ‌وقت", "هیچ کس" to "هیچ‌کس", "هیچ کدام" to "هیچ‌کدام", "هیچ گونه" to "هیچ‌گونه",
        "همین طور" to "همین‌طور", "این طور" to "این‌طور", "آن طور" to "آن‌طور", "چه طور" to "چه‌طور",
        "چه قدر" to "چه‌قدر", "دست کم" to "دست‌کم", "هم اکنون" to "هم‌اکنون",
        "پیش فاکتور" to "پیش‌فاکتور", "صورت حساب" to "صورت‌حساب", "چک لیست" to "چک‌لیست",
        "وب سایت" to "وب‌سایت", "انجام شده" to "انجام‌شده", "تکمیل شده" to "تکمیل‌شده",
        "عقب افتاده" to "عقب‌افتاده", "بایگانی شده" to "بایگانی‌شده", "ارسال شده" to "ارسال‌شده",
        "به موقع" to "به‌موقع", "به تازگی" to "به‌تازگی", "به ویژه" to "به‌ویژه", "به طور" to "به‌طور",
        "به علاوه" to "به‌علاوه", "به عنوان" to "به‌عنوان", "به صورت" to "به‌صورت", "به جای" to "به‌جای",
        "به سرعت" to "به‌سرعت", "به راحتی" to "به‌راحتی", "به درستی" to "به‌درستی", "به خوبی" to "به‌خوبی",
        "به خصوص" to "به‌خصوص", "هم چنین" to "هم‌چنین", "هیچ چیز" to "هیچ‌چیز", "همه چیز" to "همه‌چیز",
        "یک بار" to "یک‌بار", "این گونه" to "این‌گونه", "آن گونه" to "آن‌گونه", "به یاد" to "به‌یاد",
        "بروزرسانی" to "به‌روزرسانی", "جا به جا" to "جابه‌جا", "جابه جا" to "جابه‌جا",
        "نیاز سنجی" to "نیازسنجی", "زمان سنجی" to "زمان‌سنجی", "باز نشر" to "بازنشر",
        "باز بینی" to "بازبینی", "باز نگری" to "بازنگری", "پیش بینی" to "پیش‌بینی",
        "برون سپاری" to "برون‌سپاری", "میان مدت" to "میان‌مدت", "بلند مدت" to "بلندمدت",
        "کوتاه مدت" to "کوتاه‌مدت", "چشم انداز" to "چشم‌انداز", "دستور کار" to "دستورکار",
        "چند گانه" to "چندگانه", "دو جانبه" to "دوجانبه", "یک جانبه" to "یک‌جانبه",
        "هم گرایی" to "هم‌گرایی", "هم کاری" to "همکاری", "نکته برداری" to "نکته‌برداری",
        "گزارش نویسی" to "گزارش‌نویسی", "عیب یابی" to "عیب‌یابی", "باز خورد" to "بازخورد",
        "عمل کرد" to "عملکرد", "راه کار" to "راهکار",
    )
    private val compounds = Regex("(?<![\\p{L}‌])(?:${stable.keys.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) }})(?!\\p{L})")
    fun spacing(text: String) = text
        .replace(prefixes, "$1‌$2")
        .replace(adjectival, "$1‌$2")
        .replace(pluralSuffix) { m -> if (m.groupValues[1] in setOf("آن", "این", "ما", "شما", "چه", "که")) m.value else "${m.groupValues[1]}‌${m.groupValues[2]}" }
        .replace(hehVerbEndings) { m -> if (m.groupValues[1] in setOf("به", "که", "نه", "سه", "چه", "همه")) m.value else "${m.groupValues[1]}‌${m.groupValues[2]}" }
        .replace(compounds) { stable.getValue(it.value) }

    private val natural = Regex("(?<!\\S)([آ-ی‌]+) +(?=\\S)")
    // Always bound look-ahead. Do not split reported questions after «گفت/پرسید».
    fun sentences(line: String, finish: Regex, mark: (String) -> String): String {
        val result = StringBuilder(line.length)
        var from = 0
        fun emit(to: Int) {
            val part = line.substring(from,to)
            val boundary = stops.findAll(part).lastOrNull()?.range?.last?.plus(1) ?: 0
            result.append(part,0,boundary).append(mark(part.drop(boundary)))
        }
        for (m in natural.findAll(line)) {
            val word = m.groupValues[1]
            if (!finish.matches(word) && !verbs.matches(word)) continue
            val pos = m.range.last+1
            val next = line.substring(pos,minOf(line.length,pos+40))
            val before = line.substring(maxOf(from,m.range.first-25),m.range.first)
            if (timePrefix.containsMatchIn(before) || word in listOf("گفت","پرسید","گفتیم","پرسیدم","گفتم","گفتند","پرسیدند","می‌دانم","نمی‌دانم","نمی‌دونم")) continue
            if (contrast.containsMatchIn(next)) {
                result.append(line,from,m.range.first+word.length).append("، ")
                from = pos
            } else if (endings.containsMatchIn(next) && !(word == "شد" && before.endsWith("قرار "))) {
                emit(m.range.first+word.length)
                result.append(' ')
                from = pos
            }
        }
        emit(line.length)
        return result.toString()
    }
    fun finite(body: String) = verbs.containsMatchIn(body)

    // Require an explicit unit. Never reinterpret a phone number, account code or date.
    private val fraction = Regex("(?<!\\S)(${SpokenClock.num}) (?:و نیم (هزار|میلیون|میلیارد)|(هزار|میلیون|میلیارد) و نیم) (تومان|تومن|ریال)(?= |$|[،؛.!؟])")
    private val percent = Regex("(?<!\\S)(هفتاد|هشتاد|نود) و (یک|دو|سه|چهار|پنج|شش|هفت|هشت|نه) درصد(?= |$|[،؛.!؟])")
    private val decimal = Regex("(?<!\\S)(${SpokenClock.num}) (?:ممیز (${SpokenClock.num})|و (نیم)) (درصد|کیلوگرم|کیلومتر|متر|سانتی متر|لیتر|گرم|درجه)(?= |$|[،؛.!؟])")
    private fun fa(n: Long) = n.toString().map { '۰'+it.digitToInt() }.joinToString("")
    private fun continuation(m: MatchResult,text: String) = text.substring(maxOf(0,m.range.first-4),m.range.first).endsWith(" و ")
    fun quantities(text: String): String {
        val amounts = fraction.replace(text) { m ->
            val (count,left,right,unit) = m.destructured
            val n = SpokenClock.number(count) ?: return@replace m.value
            if (n < 1 || continuation(m,text)) return@replace m.value
            val scale = when (left+right) { "هزار" -> 1000L; "میلیون" -> 1000000L; else -> 1000000000L }
            fa(n*scale + scale/2).reversed().chunked(3).joinToString("٬").reversed()+" "+unit
        }
        val percents = percent.replace(amounts) { m ->
            if (continuation(m,amounts)) return@replace m.value
            val tens = when (m.groupValues[1]) { "هفتاد" -> 70L; "هشتاد" -> 80L; else -> 90L }
            fa(tens+requireNotNull(SpokenClock.number(m.groupValues[2])))+"٪"
        }
        return decimal.replace(percents) { m ->
            val (whole,part,half,unit) = m.destructured
            if (continuation(m,percents) || part.startsWith("0")) return@replace m.value
            val a = SpokenClock.number(whole) ?: return@replace m.value
            val b = if (half.isNotEmpty()) 5 else SpokenClock.number(part) ?: return@replace m.value
            fa(a.toLong())+"٫"+fa(b.toLong())+if (unit=="درصد") "٪" else " $unit"
        }
    }
}
