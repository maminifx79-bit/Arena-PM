package ir.projectmanager

/** Post-recognition only. Text normalization has no access to microphone buffers. */
object SpeechText {
    private val marker = Regex("(?i)[\\[(<](?:noise|music|silence|inaudible|laughter|نویز|صدای محیط|موسیقی|سکوت|نامفهوم|خنده|سرفه)[\\])>]")
    private val hesitation = Regex("(?<![\\p{L}\\p{N}])(?:اِ{2,}|ا{2,}م+|ام{2,}|آ+م{2,}|اوهوم|هوم{2,}|اِم+|اَه+|اممم+|م{3,}|اه{2,})(?![\\p{L}\\p{N}])")
    private val monthsAlternation = SolarDate.months.joinToString("|")
    private val date = "(?:پس[ ‌]?فردا|امروز|امشب|فردا|(?:یک|دو|سه|چهار|پنج)?[ ‌]?شنبه|جمعه|اول ماه بعد|بیست و ?پنجم ماه|(?:روز )?(?:${PersianOrdinals.dayOrLastPattern}) (?:این ماه|ماه(?: (?:بعد|[آا]ینده|دیگه|دیگر))?)|(?:${PersianOrdinals.namedMonthDayPattern}|${SpokenClock.num}) (?:$monthsAlternation)(?: [۰-۹٠-٩0-9]{4})?|(?:تا )?(?:پایان هفته|[آا]خر هفته|پایان ماه|[آا]خر ماه)|هفته (?:[آا]ینده|ی? ?بعد)|ماه (?:[آا]ینده|بعد|دیگه|دیگر)|[۰-۹٠-٩0-9]{4}/[۰-۹٠-٩0-9]{1,2}/[۰-۹٠-٩0-9]{1,2})"
    private val repeatExpr = "(?:هر (?:(?:دو|سه|چهار|پنج|شش|هفت|ده|[۰-۹0-9]{1,2}) )?(?:روز|هفته|ماه|سال|فصل)(?: (?:یک|یه) بار)?(?: (?:روز )?${PersianOrdinals.dayOrLastPattern})?|(?:روز )?${PersianOrdinals.dayOrLastPattern} هر (?:(?:دو|سه|چهار|شش|[2-6]) )?ماه|(?:یک|یه) (?:روز )?در ?میان|(?:ماهانه|ماهیانه|هفتگی|روزانه|سالانه|سالیانه|فصلی)(?: (?:روز )?${PersianOrdinals.dayOrLastPattern})?|هر (?:صبح|ظهر|عصر|شب|بامداد|غروب|اول وقت|صبح زود)|(?:(?:یک|دو|سه|چهار|پنج)?[ ‌]?شنبه|جمعه)[ ‌]?ها)"
    private val correction = Regex("(?<!\\p{L})$date[،, ]+نه(?:[،, ]+(?:ببخشید|منظورم))?[،, ]+(?=$date(?!\\p{L}))")
    // Consume whole repeated words without one backtracking frame per copy.
    // A prefix of the next word (e.g. «بار بار باران») is not a repeat.
    private val repeat = Regex("(?<![\\p{L}‌])([\\p{L}‌]{2,30})(?:[،, ]+\\1(?![\\p{L}‌]))++")
    private val fragments = Regex("(?<!\\p{L})([\\p{L}]{2,4})([- ]+)(?=\\1[\\p{L}]+)")
    private val standaloneShortWords = setOf(
        "با","به","از","تا","در","رو","که","تو","من","یک","هر","نه","بر","این","اون","برای","هم","یا",
        "ما","او","را","بی","جا","ته","ده","سه","دو","نو","پر","بد","کم","کل","سر","پا","تن","دل","گل",
        "کار","نام","روز","شب","راه","پول","ثبت","عدد","قرار","ماه","آب","سال","حق","وقت","هفت","پنج",
        "خط","تک","بار","چک","تست","بخش","طرح","دست","پیش","پس","زیر","پاک","نرم","سخت","جدا",
        "خوب","تازه","گرم","سرد","باز","شاد","غم","زود","دیر","دور","فایل","متن","عکس","فیلم","وام",
        "بیمه","شیر","میز","تیم","صبر","جان","نان","سود","خرج","قسط","چاپ","رنگ","نور","درب","برق","گاز","تلفن",
        "شد","بود","داشت","کرد","داد","زد","برد","رفت","گفت","دید","خرید","نوشت","خوان","خورد","ساخت","ماند",
        "همه","هیچ","چند","چرا","کجا","شاید","فقط","اگه","اگر","ولی","اما","شما","ایشان","حتی","کاش",
        "امروز","فردا","دیروز","حالا","الان","ساعت","دقیقه","هفته","فوری","مهم","لازم","کامل","همین","همان","همون",
        "دیگه","دیگر","خیلی","زیاد","بسیار","تمام","بقیه","سایر","مهر","خانه","خونه","شهر","برگ","برگه","مورد",
        "نکته","پاسخ","بحث","اصل","شرط","سمت","طرف","مال","اهل","بین","روی","توی","جای","مدل","نسخه"
    )
    private val clockExpr = "ساعت (?:[0-9۰-۹]{1,2}(?::[0-9۰-۹]{1,2})?|یک|دو|سه|چهار|پنج|شش|هفت|هشت|نه|ده|یازده|دوازده)(?: و (?:نیم|ربع|[0-9۰-۹]{1,2} دقیقه))?(?: (?:صبح|ظهر|عصر|شب|بعدازظهر|بعد از ظهر|بامداد))?"
    private val priorityCorrectionExpr = "(?:اولویت (?:خیلی فوری|فوری|خیلی مهم|مهم|بالا|پایین|معمولی|متوسط|عادی)|خیلی فوری|فوری|خیلی مهم|مهم|کم اهمیت)"
    private val clockCorrection = Regex("(?<!\\p{L})$clockExpr[،, ]+نه(?:[،, ]+(?:ببخشید|منظورم|اشتباه گفتم))?[،, ]+(?=$clockExpr(?!\\p{L}))")
    private val priorityCorrection = Regex("(?<!\\p{L})$priorityCorrectionExpr[،, ]+نه(?:[،, ]+(?:ببخشید|منظورم|اشتباه گفتم))?[،, ]+(?=$priorityCorrectionExpr(?!\\p{L}))")
    fun clean(raw: String, task: Boolean): String {
        var text = raw.replace(marker," ").replace(hesitation," ").replace(Regex("[ \\t]+")," ").trim()
        if (task) text = text.replace(fragments) { m ->
            val token = m.groupValues[1]
            val sep = m.groupValues[2]
            if ('-' !in sep && (token.length <= 2 || token in standaloneShortWords)) m.value else ""
        }.replace(repeat) { m ->
            if (m.groupValues[1] == "نه" && text.substring(0,m.range.first).trimEnd().endsWith("ساعت")) m.value else m.groupValues[1]
        }
            .replace(correction,"")
            .replace(clockCorrection,"")
            .replace(priorityCorrection,"")
            .replace(Regex("پروژه [^،,؛\\n]{1,35}?[،, ]+نه[،, ]+(?:ببخشید |منظورم |اشتباه گفتم )?(?=پروژه )"),"")
            .replace(Regex("(?:^| )((?:با|به|برای|ساعت|پروژه) [^ ،,]+) \\1(?= |$)")," $1")
        return text.trim(' ','،',',','؛').takeIf { it.any(Char::isLetterOrDigit) }.orEmpty()
    }
    /** Safe cleanup for dictated notes: drops noise/hesitation tags and live self-repairs without altering prose. */
    fun cleanForNote(raw: String): String {
        if (raw.isBlank()) return raw
        return raw.replace(marker, " ")
            .replace(hesitation, " ")
            .replace(Regex("[ \\t]+"), " ")
            .replace(correction, "")
            .replace(clockCorrection, "")
            .trim()
    }
    // The offline decoder sometimes emits a standalone «ما» at an endpoint.
    // Never delete the pronoun from real text, typed tasks or note dictation.
    private val ghost = Regex("(?:و )?ما(?: ما)*+")
    fun ghostTask(raw: String) = ghost.matches(Persian.normalize(raw).trim(' ','.',',','!',';','?'))
    fun taskSegment(raw: String): String = clean(raw,true).takeUnless(::ghostTask).orEmpty()

    private val approxClock = Regex("(?<!\\S)(?:حدود|حوالی|نزدیکای|رأس|راس) (?=ساعت )")
    private val joinedRepeat = Regex("(?<!\\S)هر(دو ?هفته|دو ?ماه|دو ?سال|دو ?روز|روز|هفته|ماه|سال|فصل|صبح|ظهر|عصر|شب|شنبه|یکشنبه|دوشنبه|سه ?شنبه|چهارشنبه|پنجشنبه|جمعه)(?!\\S)")
    private val spokenPlurals = mapOf(
        "فایلا" to "فایل‌ها", "کارا" to "کارها", "کارام" to "کارهام", "کاراش" to "کارهاش", "کارای" to "کارهای", "قبضا" to "قبض‌ها",
        "خریدا" to "خریدها", "ایمیلا" to "ایمیل‌ها", "مدارکا" to "مدارک",
        "عکسا" to "عکس‌ها", "فیلما" to "فیلم‌ها", "نامه‌ها" to "نامه‌ها",
        "فاکتورا" to "فاکتورها", "گزارشا" to "گزارش‌ها", "پیاما" to "پیام‌ها",
        "جلسه‌ها" to "جلسه‌ها", "جلسه ها" to "جلسه‌ها", "برنامه ها" to "برنامه‌ها",
        "برنامه‌ها" to "برنامه‌ها", "پروژه ها" to "پروژه‌ها", "پروژه‌ها" to "پروژه‌ها", "تسکا" to "تسک‌ها",
        "زیرکارا" to "زیرکارها", "برچسبا" to "برچسب‌ها", "سفارشا" to "سفارش‌ها",
        "شماره ها" to "شماره‌ها", "کلمه ها" to "کلمه‌ها",
        "تگا" to "تگ‌ها", "تگ ها" to "تگ‌ها", "برگه ها" to "برگه‌ها", "نکته ها" to "نکته‌ها",
        "فایل ها" to "فایل‌ها", "بخشا" to "بخش‌ها", "سکشنه" to "سکشن",
    )
    private val spokenPluralRegex = Regex("(?<!\\S)(${spokenPlurals.keys.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) }})(?= (?:رو|را|توی|تو|در|از|به|چیه|چیا|چیاست|چیا هستن|کدوم|کدوما|دارم|مونده)\\b|$)")
    private val colloquialStems = mapOf(
        "می خوام" to "می‌خوام", "میخوام" to "می‌خوام", "میخام" to "می‌خوام", "می خام" to "می‌خوام",
        "نمی خوام" to "نمی‌خوام", "نمیخوام" to "نمی‌خوام", "نمیخام" to "نمی‌خوام",
        "می خواهم" to "می‌خواهم", "نمی خواهم" to "نمی‌خواهم",
        "می خواد" to "می‌خواد", "میخواد" to "می‌خواد", "میخاد" to "می‌خواد",
        "می خوای" to "می‌خوای", "میخوای" to "می‌خوای", "میخای" to "می‌خوای",
        "می شه" to "می‌شه", "میشه" to "می‌شه", "نمی شه" to "نمی‌شه", "نمیشه" to "نمی‌شه",
        "می تونم" to "می‌تونم", "میتونم" to "می‌تونم", "نمی تونم" to "نمی‌تونم",
        "می تونه" to "می‌تونه", "میتونه" to "می‌تونه", "می تونی" to "می‌تونی", "میتونی" to "می‌تونی",
        "می دونم" to "می‌دونم", "میدونم" to "می‌دونم", "نمی دونم" to "نمی‌دونم",
        "می دونه" to "می‌دونه", "میدونه" to "می‌دونه",
        "می رم" to "می‌رم", "میرم" to "می‌رم", "می ریم" to "می‌ریم", "میریم" to "می‌ریم",
        "می گم" to "می‌گم", "میگم" to "می‌گم", "می دم" to "می‌دم", "میدم" to "می‌دم",
        "می ذارم" to "می‌ذارم", "میذارم" to "می‌ذارم", "می زارم" to "می‌ذارم", "میزارم" to "می‌ذارم",
        "می برم" to "می‌برم", "میبرم" to "می‌برم",
        "می خرم" to "می‌خرم", "میخرم" to "می‌خرم", "می فرستم" to "می‌فرستم", "میفرستم" to "می‌فرستم",
        "می نویسم" to "می‌نویسم", "مینویسم" to "می‌نویسم", "می بینم" to "می‌بینم", "میبینم" to "می‌بینم",
        "می گیرم" to "می‌گیرم", "میگیرم" to "می‌گیرم",
        "می گیره" to "می‌گیره", "میگیره" to "می‌گیره",
        "می ذاره" to "می‌ذاره", "میذاره" to "می‌ذاره", "می زاره" to "می‌ذاره", "میزاره" to "می‌ذاره",
        "می فرسته" to "می‌فرسته", "میفرسته" to "می‌فرسته", "می نویسه" to "می‌نویسه", "مینویسه" to "می‌نویسه",
        "می بره" to "می‌بره", "میبره" to "می‌بره", "می بینه" to "می‌بینه", "میبینه" to "می‌بینه",
        "می زنم" to "می‌زنم", "میزنم" to "می‌زنم",
        "می کنم" to "می‌کنم", "میکنم" to "می‌کنم", "می کنیم" to "می‌کنیم", "میکنیم" to "می‌کنیم",
        "می کنه" to "می‌کنه", "میکنه" to "می‌کنه",
        "میاد" to "می‌آد", "نمیاد" to "نمی‌آد",
        "بروزرسانی" to "به‌روزرسانی", "به روز رسانی" to "به‌روزرسانی", "برنامه ریزی" to "برنامه‌ریزی",
        "هم اهنگ" to "هماهنگ", "هما هنگ" to "هماهنگ",
        "تایم" to "ساعت", "تایمش" to "ساعتش", "تایمشو" to "ساعتش رو",
        "ریمایندر" to "یادآور", "ریمایندرش" to "یادآورش", "الارم" to "آلارم",
        "یاد آوری" to "یادآوری", "یاد اوری" to "یادآوری", "یاداوری" to "یادآوری",
        "یاد آوری کن" to "یادآوری کن", "یاداوری کن" to "یادآوری کن",
        "اینباکس" to "ورودی", "این باکس" to "ورودی", "اپدیت" to "آپدیت",
        "برنامم" to "برنامه‌ام", "برنامه‌م" to "برنامه‌ام",
        "تیکشو" to "تیکش رو", "تاریخشو" to "تاریخش رو", "موعدشو" to "موعدش رو", "مهلتشو" to "مهلتش رو",
        "ساعتشو" to "ساعتش رو", "زمانشو" to "زمانش رو", "اولویتشو" to "اولویتش رو",
        "اسمشو" to "اسمش رو", "نامشو" to "نامش رو", "عنوانشو" to "عنوانش رو",
        "وضعیتشو" to "وضعیتش رو", "تکرارشو" to "تکرارش رو",
        "یادآورشو" to "یادآورش رو", "یادآوریشو" to "یادآورش رو",
        "توضیحاتشو" to "توضیحاتش رو", "توضیحشو" to "توضیحش رو", "یادداشتشو" to "یادداشتش رو",
        "پروژشو" to "پروژه‌اش رو", "پروژه‌اشو" to "پروژه‌اش رو", "بخششو" to "بخشش رو", "سکشنشو" to "سکشنش رو",
        "کارو" to "کار رو", "تسکو" to "تسک رو", "گزارشو" to "گزارش رو", "فاکتورو" to "فاکتور رو",
        "قبضو" to "قبض رو", "ماشینو" to "ماشین رو", "فایلو" to "فایل رو", "ایمیلو" to "ایمیل رو",
        "قراردادو" to "قرارداد رو", "سفارشو" to "سفارش رو", "خریدو" to "خرید رو", "پیامو" to "پیام رو",
        "تگو" to "تگ رو", "برچسبو" to "برچسب رو", "زیرکارو" to "زیرکار رو",
    )
    private val colloquialVerbRegex = Regex("(?<![\\p{L}‌])(${colloquialStems.keys.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) }})(?![\\p{L}‌])")
    fun normalizeCompounds(raw: String): String {
        if (raw.isBlank()) return raw
        return raw.replace('ي', 'ی').replace('ك', 'ک')
            .replace(joinedRepeat) { m ->
                val tail = m.groupValues[1]
                    .replace("دوهفته", "دو هفته")
                    .replace("دوماه", "دو ماه")
                    .replace("دوسال", "دو سال")
                    .replace("دوروز", "دو روز")
                    .replace("سهشنبه", "سه‌شنبه")
                "هر $tail"
            }
            .replace(Regex("(?<!\\S)(?:بعدظهر|بعداظهر)(?!\\S)"), "بعدازظهر")
            .replace(Regex("(?<!\\S)پسفردا(?!\\S)"), "پس‌فردا")
            .replace(Regex("[ \\t]+"), " ")
            .trim()
    }
    fun normalizeColloquial(raw: String): String {
        if (raw.isBlank()) return raw
        return normalizeCompounds(raw)
            .replace(approxClock, "")
            .replace(colloquialVerbRegex) { colloquialStems[it.value] ?: it.value }
            .replace(spokenPluralRegex) { spokenPlurals[it.value] ?: it.value }
            .replace(Regex("[ \\t]+"), " ")
            .trim()
    }

    private val speechIntro = Regex("^(?:خب |لطفا )?(?:من )?(?:می[ ‌]?خوام |می[ ‌]?خواهم )?(?=(?:برای |توی |در )?پروژه )")
    private val listIntro = Regex("(?<!\\S)(?:و )?(?:(?:یه|یک) کار دیگه(?: هم)?|(?:دو|سه|چهار|پنج|چند|[۲-۹2-9]) تا کار) دارم(?=\\s|$)")
    private val ordinal = Regex("(?<!\\S)(?:و )?(اول|دوم|سوم|چهارم|پنجم|ششم|هفتم|هشتم|نهم|دهم) (?!ماه |هفته |سال |روز )")
    // End-of-speech boundaries are not list separators. Only stitch where
    // either side supplies an unfinished grammatical unit, not two commands.
    private val dangling = Regex("(?:^| )(?:ساعت|پروژه|تسک|برای|واسه|با|به|از|توی|تو|در|داخل|روی|بدون|راجع به|در مورد|درباره|بابت|پیش|قبل|تماس|زنگ|رو|را|تا|و|که|باید|نباید|لطفا|می خوام|می خواهم|لازمه|قرار شد|قراره|آخر|اخر|پایان|هر|هر ماه|هر روز|هر هفته|هر سال|ماهانه|هفتگی|روزانه|سالانه)$")
    private val continuation = Regex("^(?:و|رو|را|تا|که|هم|باید|نباید|می ?خوام|می ?خواهم|لازمه|لازم است|قرار شد|قراره|حتما|لطفا|به|از|با|توی|تو|در|روی|برای|واسه|درباره|در مورد|راجع به|بابت|پیش از|قبل از|بعد از|بفرستم|بگیرم|بزنم|بنویسم|بدم|بخرم|کنم|بذارم|دارم|بپردازم|بررسی کنم|ارسال کنم|انجام بدم|آماده کنم|تکمیل کنم|پرداخت کنم|هماهنگ کنم|پیگیری کنم|ثبت کنم|یادم بنداز|تماس بگیرم|زنگ بزنم|و نیم|و ربع|صبح|بامداد|عصر|شب|ظهر|بعدازظهر|بعد از ظهر|غروب|نه ببخشید|نه منظورم|فوری|مهم|ضروری|اولویت|اولویتش|تاریخش|ساعتش|موعدش|مهلتش|توضیحاتش|یادداشتش|همین پروژه|بدون پروژه|بدون سکشن)(?: |$)")
    private val metadataContinuation = Regex("^(?:(?:با )?اولویت|فوری|خیلی فوری|مهم|ضروری|نیم ساعت|ربع ساعت|یک ساعت|یک ربع|$repeatExpr|$date|ساعت )(?: |$)")
    private val separate = Regex("^(?:(?:و )?(?:بعدش|کار بعدی|تسک بعدی|مورد بعدی|یکی دیگه(?: هم)?|کار دیگه(?: هم)?|تسک دیگه(?: هم)?|همچنین|علاوه بر این|سپس|در ادامه|کار (?:اول|دوم|سوم|چهارم|پنجم|ششم|هفتم|هشتم|نهم|دهم)|تسک (?:اول|دوم|سوم|چهارم|پنجم))|(?:(?:برای|توی|تو|در|داخل|واسه|از) )?(?:پروژه|سکشن|section|بخش|قسمت)|#[^ ]|/)")
    private val completed = Regex("(?:کنم|کنیم|کنی|کنید|کنه|کنن|کن|بدم|بدهم|بدیم|بدهیم|بده|بدید|بدن|بزنم|بزنیم|بزن|بزنه|بگیرم|بگیریم|بگیر|بگیره|بخرم|بخریم|بخر|بخره|بفرستم|بفرستیم|بفرست|بفرسته|برم|بروم|بریم|برو|بره|دارم|داریم|داره|بنویسم|بنویسیم|بنویس|بنویسه|بپردازم|بپردازیم|بپرداز|بذارم|بگذارم|بذاریم|بذار|بذاره|ببرم|ببریم|بیارم|بیاریم|ببینم|ببینیم|بخونم|بخونیم|بپرسم|بگم|بگویم|بندازم|بشورم|بچینم|ببندم|بسازم|بشم|بشیم|بشه|شود|میشه|می شه|باشه|فوریه|مهمه|ضروریه|بدمش|بگیرمش|بفرستمش|ببرمش)$")
    private val pauseDate = Regex("(?:^| )$date$")
    private val dateSpan = Regex("(?<!\\S)$date(?!\\S)")
    private val repeatSpan = Regex("(?<!\\S)$repeatExpr(?!\\S)")
    private val hasScheduleExpr = Regex("(?:^| )(?:$date|ساعت \\S+)(?: |$)")
    private val standaloneTaskLine = Regex("^(?:(?:با|به) \\S+ (?:تماس|زنگ)|(?:خرید|پرداخت|ارسال|بررسی|طراحی|تماس|جلسه) \\S+)")
    private val nameStart = Regex("(?<!\\S)(?:برای |توی |تو |در |داخل |واسه )?پروژه(?: ی)? ")
    private val headerOnlyLine = Regex("^(?:(?:خب|حالا|بریم سراغ|بریم روی|برای|واسه|توی|تو|در|داخل|روی|بدون) )*(?:پروژه(?: ی)?|سکشن|section|بخش|قسمت|#[^ ]*|/[^ ]*) +(.+)$")
    private val headerActionNoun = Regex("^(?:خرید|پرداخت|ارسال|بررسی|تماس|جلسه|طراحی|گزارش|فاکتور|پوستر|لوگو|قرارداد|فایل|ایمیل|نامه|پیگیری|هماهنگی|تکمیل|تحویل|واریز|ثبت|مرور|کار|تسک|نان)$")
    private val leadModalOrSchedule = Regex("^(?:تا )?$date ?|^(?:ساعت )?(?:[0-9]{1,2}(?::[0-9]{1,2})?|(?:یک|دو|سه|چهار|پنج|شش|هفت|هشت|نه|ده|یازده|دوازده)(?: و (?:نیم|ربع))?)(?: (?:صبح|بامداد|ظهر|عصر|شب|بعدازظهر|بعد از ظهر))? ?|^(?:باید|نباید|حتما|لطفا|می ?خوام|می ?خواهم|لازمه|قرار شد|قراره) ?")
    private val reference = Regex("(?<!\\S)(?:برای |توی |در )?(?:همون|همان|همین|این) پروژه(?: هم)?(?!\\S)")

    private fun isMetadataOnly(line: String): Boolean {
        val stripped = line
            .replace(dateSpan, " ")
            .replace(repeatSpan, " ")
            .replace(SpokenClock.explicitSpan, " ")
            .replace(SpokenClock.beforeHour, " ")
            .replace(SpokenClock.shorthand, " ")
            .replace(Regex("(?<!\\S)(?:صبح|بامداد|ظهر|بعدازظهر|بعد از ظهر|عصر|غروب|شب|اول وقت|صبح زود|باید|نباید|حتما|لطفا|می ?خوام|می ?خواهم|لازمه|قرار شد|قراره|تا|از|برای|واسه|در|توی|تو|فوری|مهم|ضروری)(?!\\S)"), " ")
            .trim()
        return stripped.isBlank()
    }

    private fun isHeaderOnly(line: String, names: Set<String>, looseNames: Set<String>): Boolean {
        if (completed.containsMatchIn(line) || dateSpan.containsMatchIn(line)) return false
        val body = headerOnlyLine.matchEntire(line)?.groupValues?.get(1)?.trim() ?: return false
        val stripped = body.replace(Regex("^(?:جدید )?(?:به اسم|به نام) +"), "")
        val compact = stripped.replace(" ", "")
        if (compact in names || Persian.looseKey(compact) in looseNames) return true
        val words = stripped.split(' ').filter(String::isNotEmpty)
        return words.size in 1..3 && words.none { headerActionNoun.matches(it) }
    }

    private fun isPredicateTail(start: String): Boolean {
        if (!completed.containsMatchIn(start)) return false
        var rest = start
        repeat(4) {
            val next = leadModalOrSchedule.replace(rest, "").trim()
            if (next == rest) return@repeat
            rest = next
        }
        return rest.isNotEmpty() && rest.split(' ').size <= 2
    }

    // Look across *all* nearby endpoints. A two-line window cannot see a
    // four-word project name or «ساعت / هشت و / بیست / و پنج دقیقه».
    private fun stitched(lines: List<String>, names: Set<String>): String {
        val parts = lines.filter(String::isNotBlank)
        if (parts.size < 2) return parts.firstOrNull().orEmpty()
        val normalized = parts.map(Persian::normalize)
        val looseNames = names.map { Persian.looseKey(it) }.toSet()
        val flat = normalized.joinToString(" ")
        val inside = BooleanArray(flat.length)
        for (pattern in (listOf(SpokenClock.explicitSpan,SpokenClock.beforeHour,SpokenClock.shorthand,dateSpan,reference) + QuickParser.scheduleSpans)) for (m in pattern.findAll(flat)) {
            inside.fill(true,m.range.first,m.range.last+1)
        }
        if (names.isNotEmpty()) for (marker in nameStart.findAll(flat)) {
            var start = marker.range.last + 1
            var name = ""
            for (i in 1..10) {
                if (start >= flat.length) break
                val end = flat.indexOf(' ',start).let { if (it < 0) flat.length else it }
                name += flat.substring(start,end)
                if (name in names || Persian.looseKey(name) in looseNames) inside.fill(true,marker.range.first,end)
                start = end+1
            }
        }
        return buildString {
            append(parts.first())
            var offset = normalized.first().length
            for (i in 1 until parts.size) {
                val start = normalized[i]
                val end = normalized[i-1]
                val laterCompletes = (i until parts.size).any { j ->
                    if (j > i && separate.containsMatchIn(normalized[j])) return@any false
                    completed.containsMatchIn(normalized[j])
                }
                val hasIndependentAction = completed.containsMatchIn(start) && !isPredicateTail(start) &&
                    !SpokenAlert.remind.containsMatchIn(start) && !SpokenAlert.offset.containsMatchIn(start)
                val isMetaOrExt = (metadataContinuation.containsMatchIn(start) && !(completed.containsMatchIn(end) && hasIndependentAction)) ||
                    (continuation.containsMatchIn(start) && !(completed.containsMatchIn(end) && hasIndependentAction)) ||
                    isPredicateTail(start)
                val isProjectContinuation = isHeaderOnly(start, names, looseNames) &&
                    start.split(' ', limit = 2).firstOrNull() in setOf("برای", "واسه", "توی", "تو", "در", "داخل") &&
                    (i + 1 >= normalized.size || metadataContinuation.containsMatchIn(normalized[i + 1]) || normalized[i + 1].startsWith("و "))
                val join = inside[offset] || isProjectContinuation || !separate.containsMatchIn(start) && (
                    isMetaOrExt ||
                    isHeaderOnly(end, names, looseNames) ||
                    dangling.containsMatchIn(end) ||
                    (!completed.containsMatchIn(end) && (
                        pauseDate.containsMatchIn(end) ||
                        (isMetadataOnly(end) && laterCompletes) ||
                        (!hasScheduleExpr.containsMatchIn(end) && !standaloneTaskLine.containsMatchIn(end) &&
                            !standaloneTaskLine.containsMatchIn(start) && laterCompletes)
                    ))
                )
                append(if (join) ' ' else '\n')
                append(parts[i])
                offset += start.length+1
            }
        }
    }
    fun taskBatch(input: String, names: Set<String> = emptySet()): String {
        val lines = input.lineSequence().filterNot(::ghostTask).map { normalizeCompounds(it).replace(speechIntro,"") }.toList()
        val text = stitched(lines,names)
            .replace(listIntro,"؛ ")
        // Bare ordinals are list markers only with evidence of an ordered list.
        return if (ordinal.findAll(text).take(2).map { it.groupValues[1] }.toList() == listOf("اول","دوم"))
            text.replace(ordinal) { if (it.range.first >= 4 && text.regionMatches(it.range.first-4,"کار ",0,4)) it.value else "کار ${it.groupValues[1]} " }
        else text
    }

    data class Pick(val text: String,val uncertain: Boolean)
    // Rerank only explicit project mentions among near-tied system hypotheses, entirely locally.
    private fun destinations(text: String,names: Set<String>): List<String?> {
        val looseNames = names.groupBy { Persian.looseKey(it) }.filterValues { it.distinct().size == 1 }
        return Persian.normalize(Communication(text).protect(text)).replace("پروژهٔ ","پروژه ").replace("پروژه‌ی ","پروژه ")
            .split("پروژه ").drop(1).map { phrase ->
                val words = phrase.trim().split(' ').take(10)
                words.indices.reversed().map { words.take(it+1).joinToString("") }.firstNotNullOfOrNull { cand ->
                    if (cand in names) cand else looseNames[Persian.looseKey(cand)]?.firstOrNull()
                }
            }
    }

    fun pick(options: List<String>,scores: FloatArray?,task: Boolean,names: Set<String> = emptySet()): Pick {
        var index = options.indices.firstOrNull { clean(options[it],task).isNotEmpty() } ?: return Pick("",true)
        var conflict = false
        if (task && options.size > 1) {
            val first = scores?.getOrNull(index) ?: -1f
            val close = options.indices.filter { i ->
                val score = scores?.getOrNull(i) ?: -1f
                first < 0 || score < 0 || first - score <= 0.12f
            }
            val primaryText = clean(options[index],true)
            // Never swap speakers, numbers or instructions to get a better project match.
            // A richer alternative may repair a cut-off call only when the original is
            // an exact prefix, all the added words are its purpose and review is required.
            if (Communication.isContact(primaryText)) {
                val variants = close.associateWith { clean(options[it],true) }
                conflict = variants.values.any { Persian.key(it) != Persian.key(primaryText) }
                if (conflict && first in 0f..0.7f) {
                    val extensions = variants.filterValues { candidate ->
                        candidate.startsWith("$primaryText ") && Communication(candidate).isExtensionOf(candidate,primaryText)
                    }
                    if (extensions.values.distinct().size == 1) index = extensions.keys.first()
                }
            } else if (names.isNotEmpty() && close.any { options[it].contains("پروژه") }) {
                val choices = close.map { i -> i to destinations(options[i],names) }
                val primary = destinations(options[index],names)
                conflict = choices.any { it.second != primary }
                if (primary.size == 1 && primary.single() == null && first in 0f..0.7f) {
                    val known = choices.filter { it.second.singleOrNull() != null && !Communication.isContact(options[it.first]) }
                    if (known.map { it.second }.distinct().size == 1) index = known.first().first
                }
            }
        }
        val raw = options[index]
        val score = scores?.getOrNull(index) ?: -1f
        return Pick(if (task) clean(raw,true) else raw,conflict || index != 0 || score in 0f..0.55f || marker.containsMatchIn(raw) ||
            raw.contains("نه ببخشید") || raw.contains("نه منظورم"))
    }
}

object NoteText {
    const val LIMIT = 250000
    internal val commands: Map<String,String> = linkedMapOf(
        "نقطه برو سطر بعدی" to ".\n", "نقطه برو خط بعدی" to ".\n", "نقطه برو سطر بعد" to ".\n",
        "برو به خط بعدی" to "\n", "برو به سطر بعدی" to "\n", "برو به خط بعد" to "\n", "برو به سطر بعد" to "\n",
        "برو خط جدید" to "\n", "برو سطر جدید" to "\n", "خط بعد" to "\n", "سطر بعد" to "\n",
        "برو پاراگراف بعدی" to "\n\n", "برو پاراگراف جدید" to "\n\n", "پاراگراف بعد" to "\n\n",
        "ویر گول" to "،", "نقطه و ویرگول" to "؛", "علامت دو نقطه" to ":", "علامت سه نقطه" to "…",
        "علامت نقل قول باز" to "«", "علامت نقل قول بسته" to "»", "گیومه رو باز کن" to "«", "گیومه رو ببند" to "»",
        "کروشه باز" to "[", "کروشه بسته" to "]", "علامت خط تیره" to "—", "علامت ممیز" to "٫",
        "نقطه سر خط" to ".\n", "نقطه سرخط" to ".\n", "سر خط" to "\n", "سر خط جدید" to "\n",
        "نقطه خط بعد" to ".\n", "نقطه و خط بعد" to ".\n", "نقطه خط جدید" to ".\n", "نقطه برو خط بعد" to ".\n",
        "خط خالی" to "\n\n", "پاراگراف جدید" to "\n\n", "پاراگراف بعدی" to "\n\n", "بند جدید" to "\n\n", "بند بعدی" to "\n\n",
        "خط تیره" to "—", "خط فاصله" to "—", "آیتم بعدی" to "\n• ", "علامت درصد" to "٪",
        "خط بعدی" to "\n", "سطر بعدی" to "\n", "برو خط بعدی" to "\n", "برو سطر بعدی" to "\n",
        "خط جدید" to "\n", "برو خط بعد" to "\n", "برو سطر بعد" to "\n", "سطر جدید" to "\n",
        "علامت پرسش" to "؟", "علامت سئوال" to "؟", "علامت سوال بذار" to "؟",
        "علامت سوال" to "؟", "علامت سؤال" to "؟", "علامت تعجب" to "!",
        "علامت دونقطه" to ":", "نقطه بذار" to ".", "ویرگول بذار" to "،",
        "نقطه ویرگول" to "؛", "ویرگول" to "،", "کاما" to "،", "دو نقطه" to ":",
        "سه نقطه" to "…", "پایان جمله" to ".", "علامت نقطه" to ".", "نقطه سر سطر" to ".\n", "گیومه باز" to "«", "گیومه بسته" to "»",
        "نقل قول باز" to "«", "نقل قول بسته" to "»", "بولت پوینت" to "\n• ",
        "باز پرانتز" to "(", "بسته پرانتز" to ")", "پرانتز باز" to "(", "پرانتز بسته" to ")", "مورد بعدی" to "\n• ")
    private val longestFirst = commands.keys.sortedByDescending(String::length)
    private val pattern = Regex("(?<!\\S)(?:${longestFirst.joinToString("|")})(?!\\S)")
    private const val closing = "،؟!.؛:…»)]٫\n"
    // Join commands split at a recognition endpoint, but never change typed prose
    // or a previous session. Return the prefix to replace and the full raw phrase.
    fun bridge(previous: String, raw: String, dictatedFrom: Int): Pair<String,String> {
        if (dictatedFrom !in 0 until previous.length) return previous to raw
        for (command in longestFirst) for (cut in command.indices.reversed()) {
            if (command[cut] != ' ') continue
            val head = command.take(cut)
            val tail = command.drop(cut+1)
            val pos = previous.length-head.length
            if (pos >= dictatedFrom && (pos == 0 || previous[pos-1].isWhitespace()) && previous.endsWith(head) &&
                (raw == tail || raw.startsWith("$tail ") || tail.startsWith("$raw "))) {
                val keep = if (pos > dictatedFrom && previous[pos-1] == ' ') pos-1 else pos
                return previous.take(keep) to "$head $raw"
            }
        }
        return previous to raw
    }
    // Conservative typography, never applied to the existing note. Avoid
    // guessing stems of arbitrary words such as «می» in a quoted title.
    private val verb = Regex("(?<![\\p{L}‌])(ن?می) +((?:کن|شو|خواه|توان|رو|فرست|بین|گفت|کرد|شد|دان|نویس|رس|گیر|ساز|داشت|گوی|آی|ده|خوان|خون|دون|مون|خر|بر|شناس|بند|چین|گذار|ذار|ایست|مان|یاب|اندیش)(?:یم|ید|ند|م|ی|د)?)(?![\\p{L}‌])")
    private val plural = Regex("(?<![\\p{L}‌])([آ-ی]{2,40}) +(ها(?:یی|ی|یمان|یتان|یشان)?)(?![\\p{L}‌])")
    private fun typography(text: String) = text.replace(verb,"$1‌$2").replace(plural,"$1‌$2")

    // Only inspect the last token for a half-space across an audio boundary.
    // Never reformat a prior session, a manual edit, or an explicit newline.
    private fun spaced(base: String,raw: String,start: Int): Pair<String,String> {
        val last = base.takeLast(42).takeLastWhile { it.isLetter() }
        val pos = base.length-last.length
        val first = raw.takeWhile { it.isLetter() }
        val pair = "$last $first"
        if (last.isNotEmpty() && pos >= start && (pos == 0 || base[pos-1].isWhitespace()) &&
            (verb.matches(pair) || plural.matches(pair))) {
            return (base+"‌"+first) to typography(raw.drop(first.length))
        }
        return base to typography(raw)
    }

    fun render(base: String,words: String,sessionStart: Int,prefs: Map<String,String>): String {
        val enabled = prefs["note.commands"] != "false"
        val (prefix,phrase) = if (enabled) bridge(base,words,sessionStart) else base to words
        val breaks = prefs["note.paragraph"] == "true"
        val (prior,formatted) = if (!breaks && prefs["note.spacing"] == "true") spaced(prefix,phrase,sessionStart)
            else prefix to if (prefs["note.spacing"] == "true") typography(phrase) else phrase
        // Keep a possible command prefix attached until its continuation arrives.
        val partial = enabled && commands.keys.any { it.startsWith("$formatted ") }
        return append(prior,formatted,prefs["note.clean"] != "false",enabled,breaks && !partial)
    }

    // Replaying an early correction must not copy a 250k note once per phrase.
    // All cross-phrase rules inspect fewer than 64 characters of session text.
    internal fun replay(prefix: String,phrases: List<SpeechPhrase>,prefs: Map<String,String>): String = buildString {
        append(prefix)
        for (part in phrases) {
            val from = maxOf(0,length-96)
            val suffix = render(substring(from),part.text,maxOf(0,prefix.length-from),prefs)
            setLength(from)
            append(suffix)
        }
    }

    fun append(previous: String,raw: String,clean: Boolean,dictate: Boolean,paragraph: Boolean): String {
        val text = if (clean) SpeechText.clean(raw,false) else raw.trim()
        if (text.isBlank()) return previous
        val chunk = if (dictate) text.replace(pattern) { commands.getValue(it.value) }
            .replace(Regex(" +([،؟!.؛:…»)\\]٫])"),"$1").replace(Regex("([«(\\[٫]) +"),"$1")
            .replace(Regex(" *\\n *"),"\n").replace(Regex("• +"),"• ") else text
        val join = when {
            previous.isEmpty() || previous.last().isWhitespace() || chunk.first() in closing || previous.last() in "«([٫" -> ""
            paragraph -> "\n\n"
            else -> " "
        }
        return previous + join + chunk
    }
}
