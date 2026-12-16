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
    private val generic = setOf("برای","تمام","امروز","فردا","گزارش","شروع","پروژه","انجام","بفرستم","بگیرم","بررسی","تماس","طراحی","بخرم","کنم","داشته","بزنم","پیگیری","مهم","ساعت","خرید","کارهای")
    fun build(
        projects: List<Project>,
        aliases: List<Alias>,
        tasks: List<Task>,
        adaptiveKeywords: Map<String, List<String>> = emptyMap(),
    ): List<Vocabulary> {
        val byId = aliases.groupBy { it.project_id }
        val history = tasks.filter { it.project_id != null && it.deleted_at == null }.groupBy { it.project_id }
        val active = projects.filterNot { it.is_archived }
        val spokenNames = mapOf("خانه" to listOf("خونه","منزل"), "کاری" to listOf("شرکت","کاریم"),
            "شخصی" to listOf("شخصیم"), "خرید" to listOf("خریدها"))
        val taken = (active.map { it.name } + aliases.filter { it.kind == "alias" }.map { it.alias }).map(Persian::key).toSet()
        return active.map { p ->
            val terms = byId[p.id].orEmpty()
            val names = listOf(p.name) + terms.filter { it.kind == "alias" }.map { it.alias }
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
            val category = domains.filter { (labels,_) -> labels.any { Persian.key(it) in known } }.flatMap { it.second }
            val projectTasks = history[p.id].orEmpty().take(150)
            val learnedWords = projectTasks.flatMap { task ->
                Persian.normalize(task.title).split(' ').distinct().filter { word -> word.length >= 4 && word !in generic && word.all(Char::isLetter) }
            }.groupingBy { it }.eachCount().filterValues { it >= 2 }.keys
            val learnedBigrams = projectTasks.flatMap { task ->
                val tokens = Persian.normalize(task.title).split(' ').filter { it.length >= 2 && it.all(Char::isLetter) }
                tokens.zipWithNext { a, b -> if (a !in generic || b !in generic) "$a $b" else null }.filterNotNull().distinct()
            }.groupingBy { it }.eachCount().filterValues { it >= 2 }.keys
            val learned = learnedBigrams + learnedWords
            val explicitKeywords = (terms.filter { it.kind == "keyword" }.map { it.alias } + adaptiveKeywords[p.id].orEmpty()).distinct()
            Vocabulary(p.id,names + spoken,explicitKeywords,(category + learned).distinct())
        }
    }
}
