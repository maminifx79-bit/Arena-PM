package ir.projectmanager

/** Note-only proposals. Never run on the pre-existing body or on task commands. */
internal object NoteLanguage {
    private val verbs = Regex("(?<![\\p{L}‌])(?:ن?(?:بود|داشت|آمد|رفت|گفت|داد|فرستاد|رسید|گرفت|کرد|شد|دید|گذاشت|خرید|نوشت|خواند|پرسید|شنید|ماند|برگشت|خواست|توانست|پرداخت|ساخت|آورد|خورد|فهمید|نشست|خوابید|دوید|برد|گذراند|گذشت)(?:م|ی|یم|ید|ند)?|(?:می|نمی)‌(?:کن|شو|فرست|بین|رس|گیر|رو|دان|نویس|گفت|کرد|شد|خواه|توان|خر|آی|خوان|گوی|ده|پرداز|پرس|آور|مان|ساز|شناس|ایست|یاب|اندیش|گذر|گذار|ذار|چین|بند|بر|خور|گم|رم|ریم|ره|شه|شن|کنه|کنن|خوام|خوایم)(?:م|ی|د|یم|ید|ند)?|هست|هستم|هستیم|هستید|هستند|نیست|نیستم|نیستیم|نیستید|نیستند|نشد|داره|نداره|ندارم|نداریم|ندارد|ندارند|باشه|باشد|باشیم|باشید|باشند|بودند|برویم|بروم|نرویم|نروم|بفرستید|بدهیم|بدهید|بخریم|بنویسم|بگویم|بگویید)$")
    private val endings = Regex("^(?:امروز|فردا|دیروز|پس فردا|امشب|سپس|بعدش|بعد از آن|بعد از اون|قرار شد|در نهایت|در ضمن|ضمنا|ضمناً|علاوه بر این|نکته دیگر|گام بعدی|قدم بعدی|از طرف دیگر|از طرفی|در نتیجه|بر این اساس|در کل|خلاصه|به هر حال|همچنین|موضوع بعدی|نکته بعدی|آیا|چرا(?! که(?: |$))|چطور|چه زمانی|کجا|چگونه|چقدر|لطفا|لطفاً|حالا|به همین دلیل|بنابراین|از این به بعد|در ادامه|صبح روز بعد|با این حال|از فردا|هفته بعد|ماه آینده|سال آینده)(?: |$)")
    private val contrast = Regex("^(?:اما|ولی|چون|زیرا|چرا که|با اینکه|اگرچه|البته|هرچند|با وجود این|در حالی که)(?: |$)")
    private val stops = Regex("(?<=[.!؟]) +")
    private val timePrefix = Regex("(?<!\\S)(?:ساعت|روز|تاریخ|مبلغ|قیمت|شماره|کد|نسخه) +$")
    private val prefixes = Regex("(?<![\\p{L}‌])(ن?می) +((?:خر|خوان|گوی|ده|پرداز|پرس|آور|مان|خور|آی|گفت|بر|بین|گیر|فهم|شنو|شناس|توانست|گرفت|رسید|رفت|داد|داشت|گذرد|افت|یاب|گذران|ساز|نویس|ایست|فرست|چین|بند|گذار|ذار|بخش|کش|زن|فروش|اندیش)(?:م|ی|د|یم|ید|ند)|شو|شوم|شوی|شود|شویم|شوید|شوند|خوام|خوای|خوایم|خواد|تونم|تونی|تونیم|تونه|کنم|کنی|کنه|کنیم|کنید|کنن|شه|شن|رم|ریم|ره|گم|گی|گه|دونم|دونی|دونه|خونم|خونی|خونه|مونم|مونی|مونه)(?![\\p{L}‌])")
    private val adjectival = Regex("(?<![\\p{L}‌])(مهم|بزرگ|کوچک|سریع|زیاد|قوی|دقیق|آسان|سخت|روشن|کوتاه|طولانی|گران|ارزان|کامل|هوشمند|جدید|مناسب|ساده|سنگین|نزدیک|دور|به|بد|کم|بیش|بالا|پایین) (تر|ترین)(?![\\p{L}‌])")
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
        "هیچ وقت" to "هیچ‌وقت", "هیچ کس" to "هیچ‌کس", "همین طور" to "همین‌طور",
        "این طور" to "این‌طور", "آن طور" to "آن‌طور", "چه طور" to "چه‌طور"
    )
    private val compounds = Regex("(?<![\\p{L}‌])(?:${stable.keys.joinToString("|")})(?!\\p{L})")
    fun spacing(text: String) = text.replace(prefixes,"$1‌$2").replace(adjectival,"$1‌$2").replace(compounds) { stable.getValue(it.value) }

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
