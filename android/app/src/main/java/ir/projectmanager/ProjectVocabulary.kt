package ir.projectmanager

/** Only match categories already created by the user, never invent project IDs. */
object ProjectVocabulary {
    internal val domains = listOf(
        listOf("خانه","خونه","منزل","خانواده","امور منزل") to listOf("قبض برق","قبض آب","قبض گاز","قبض تلفن","قبض اینترنت","شارژ ساختمان","صاحبخانه","نظافت","اجاره خانه","اجاره خونه","ظرفشویی","تعمیر کولر","تعمیر پکیج","تعویض لامپ","شستن لباس","جاروبرقی","آبیاری گلدان","گلدان"),
        listOf("کار","کاری","شرکت","دفتر","اداری") to listOf("جلسه","ارسال گزارش","گزارش کاری","مشتری","قرارداد","همکار","فاکتور","مدیرعامل","پیش فاکتور","ایمیل کاری","ارسال رزومه","تایید قرارداد","تسویه حساب","جلسه آنلاین","کدنویسی","پروپوزال"),
        listOf("خرید","خریدها","لیست خرید") to listOf("بخرم","خریداری","سوپرمارکت","فروشگاه","بخر","نان","شیر","میوه","سبزی","گوشت","مرغ","برنج","روغن","تخم مرغ","خمیر دندان","شوینده","لوازم تحریر"),
        listOf("درس","دانشگاه","مدرسه","تحصیل") to listOf("امتحان","استاد","پایان نامه","تکلیف","جزوه","میان ترم","تحقیق","مقاله","سمینار"),
        listOf("سلامت","پزشکی","درمان") to listOf("دکتر","آزمایشگاه","داروخانه","دندانپزشکی","پزشک","نسخه پزشک","قرص","دارو","آزمایش خون","معاینه","چکاپ","بیمارستان","درمانگاه"),
        listOf("ورزش","باشگاه","تناسب اندام") to listOf("دویدن","پیاده روی","شنا","بدنسازی","تمرین","ورزش","باشگاه","کوهنوردی","یوگا","فوتبال"),
        listOf("شخصی","کارهای شخصی") to listOf("دکتر","داروخانه","پاسپورت","شناسنامه","کارت ملی","گواهینامه","تمدید بیمه","تعویض پلاک","حساب بانکی","آرایشگاه")
    )
    private val domainEntries by lazy {
        domains.map { (labels, terms) -> labels.map(Persian::key).toSet() to terms }
    }
    private val generic = setOf("برای","تمام","امروز","فردا","گزارش","شروع","پروژه","انجام","بفرستم","بگیرم","بررسی","تماس","طراحی","بخرم","کنم","داشته","بزنم","پیگیری","مهم","ساعت","خرید","کارهای")
    fun build(
        projects: List<Project>,
        aliases: List<Alias>,
        tasks: List<Task>,
        adaptiveKeywords: Map<String, List<String>> = emptyMap(),
    ): List<Vocabulary> {
        val byId = aliases.groupBy { it.project_id }
        val history = HashMap<String, MutableList<Task>>()
        for (t in tasks) {
            val pid = t.project_id ?: continue
            if (t.deleted_at != null) continue
            val bucket = history.getOrPut(pid) { ArrayList(16) }
            if (bucket.size < 150) bucket.add(t)
        }
        val active = projects.filterNot { it.is_archived }
        val spokenNames = mapOf("خانه" to listOf("خونه","منزل"), "کاری" to listOf("شرکت","کاریم"),
            "شخصی" to listOf("شخصیم"), "خرید" to listOf("خریدها"))
        val taken = HashSet<String>(active.size + aliases.size)
        for (p in active) taken.add(Persian.key(p.name))
        for (a in aliases) if (a.kind == "alias") taken.add(Persian.key(a.alias))
        return active.map { p ->
            val terms = byId[p.id].orEmpty()
            val names = buildList(terms.size + 1) {
                add(p.name)
                for (a in terms) if (a.kind == "alias") add(a.alias)
            }
            val stripped = p.name.trim().let { raw ->
                when {
                    raw.startsWith("پروژهٔ ") -> raw.removePrefix("پروژهٔ ").trim()
                    raw.startsWith("پروژه‌ی ") -> raw.removePrefix("پروژه‌ی ").trim()
                    raw.startsWith("پروژه ") -> raw.removePrefix("پروژه ").trim()
                    else -> ""
                }
            }
            val spoken = (spokenNames[Persian.key(p.name)].orEmpty() + p.displayName + stripped)
                .filter { it.isNotBlank() }.filterNot { Persian.key(it) in taken }
            val known = names.map(Persian::key)
            val category = domainEntries.filter { (labels,_) -> known.any { it in labels } }.flatMap { it.second }
            val projectTasks = history[p.id].orEmpty()
            val wordCounts = HashMap<String, Int>()
            val bigramCounts = HashMap<String, Int>()
            for (task in projectTasks) {
                val tokens = Persian.normalize(task.title).split(' ')
                val seenWords = HashSet<String>()
                val seenBigrams = HashSet<String>()
                var prevLetterToken: String? = null
                for (word in tokens) {
                    if (word.isEmpty()) continue
                    val allLetters = word.all(Char::isLetter)
                    if (word.length >= 4 && word !in generic && allLetters && seenWords.add(word)) {
                        wordCounts[word] = (wordCounts[word] ?: 0) + 1
                    }
                    if (word.length >= 2 && allLetters) {
                        val prev = prevLetterToken
                        if (prev != null && (prev !in generic || word !in generic)) {
                            val bg = "$prev $word"
                            if (seenBigrams.add(bg)) bigramCounts[bg] = (bigramCounts[bg] ?: 0) + 1
                        }
                        prevLetterToken = word
                    } else {
                        prevLetterToken = null
                    }
                }
            }
            val learned = buildList {
                for ((k, v) in bigramCounts) if (v >= 2) add(k)
                for ((k, v) in wordCounts) if (v >= 2) add(k)
            }
            val explicitKeywords = (terms.filter { it.kind == "keyword" }.map { it.alias } + adaptiveKeywords[p.id].orEmpty()).distinct()
            Vocabulary(p.id,names + spoken,explicitKeywords,(category + learned).distinct())
        }
    }
}
