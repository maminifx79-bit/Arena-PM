package ir.projectmanager

internal class VocabularyIndex(val projects: List<Vocabulary>, sections: List<Section>) {
    val projectIds: Set<String> = HashSet<String>(projects.size.coerceAtLeast(4)).apply {
        for (p in projects) add(p.id)
    }
    val availableSections: List<Section> = sections.filter { !it.archived && it.project_id in projectIds }
    val sectionsByProject: Map<String, List<Section>> = availableSections.groupBy { it.project_id }
    val sectionKeys: Set<String>
    val looseSectionKeys: Set<String>
    val sectionKeysByProject: Map<String, Set<String>>
    val looseSectionKeysByProject: Map<String, Set<String>>

    val projectNames: Map<String, List<String>>
    val looseProjectNames: Map<String, List<String>>
    val exactNameIdsByKey: Map<String, List<String>>
    val looseNameIdsByKey: Map<String, List<String>>
    val keywordIdsByKey: Map<String, List<String>>
    val inferredIdsByKey: Map<String, List<String>>

    init {
        val secExactAll = HashSet<String>(availableSections.size.coerceAtLeast(4))
        val secLooseAll = HashSet<String>(availableSections.size.coerceAtLeast(4))
        val secExactProj = HashMap<String, MutableSet<String>>()
        val secLooseProj = HashMap<String, MutableSet<String>>()
        for (s in availableSections) {
            val k = Persian.key(s.name)
            val lk = Persian.looseKey(s.name)
            secExactAll.add(k)
            secLooseAll.add(lk)
            secExactProj.getOrPut(s.project_id) { HashSet() }.add(k)
            secLooseProj.getOrPut(s.project_id) { HashSet() }.add(lk)
        }
        sectionKeys = secExactAll
        looseSectionKeys = secLooseAll
        sectionKeysByProject = secExactProj
        looseSectionKeysByProject = secLooseProj

        val pNames = HashMap<String, MutableList<String>>(projects.size * 2)
        val lpNames = HashMap<String, MutableList<String>>(projects.size * 2)
        val kw = HashMap<String, MutableList<String>>(projects.size * 2)
        val inf = HashMap<String, MutableList<String>>(projects.size * 4)
        for (p in projects) {
            val pid = p.id
            for (n in p.names) {
                pNames.getOrPut(Persian.key(n)) { ArrayList(2) }.add(pid)
                lpNames.getOrPut(Persian.looseKey(n)) { ArrayList(2) }.add(pid)
            }
            for (k in p.keywords) {
                kw.getOrPut(Persian.key(k)) { ArrayList(2) }.add(pid)
            }
            for (i in p.inferred) {
                inf.getOrPut(Persian.key(i)) { ArrayList(2) }.add(pid)
            }
        }
        projectNames = pNames
        looseProjectNames = lpNames
        exactNameIdsByKey = pNames
        looseNameIdsByKey = lpNames
        keywordIdsByKey = kw
        inferredIdsByKey = inf
    }
}

/** One instance per review. An explicit destination outlives pauses but never the next project header. */
internal class Discourse private constructor(
    private val index: VocabularyIndex,
    private val current: String?,
    initial: String?,
) {
    constructor(projects: List<Vocabulary>, sections: List<Section>, current: String?, initial: String?) :
        this(VocabularyIndex(projects, sections), current, initial)

    companion object {
        internal fun withIndex(index: VocabularyIndex, current: String?, initial: String?) = Discourse(index, current, initial)
    }

    private val available get() = index.availableSections
    private val projectNames get() = index.projectNames
    private val looseProjectNames get() = index.looseProjectNames
    val destinationKeys get() = projectNames.keys
    val sectionKeys get() = index.sectionKeys
    private var proposed: String? = null
    private var uncertain = false
    private val spelling = mutableMapOf<String,String>()
    private var owner = current
    private var section = (current?.let { index.sectionsByProject[it] } ?: available).find { it.id == initial && it.project_id == current }?.id
    private var locked = section != null
    private var problem = ""
    private val header = Regex("^(?:(?:حالا|خب|بریم سراغ|بریم روی|بعدی|و|برای|واسه|داخل|در|تو|توی|روی) )*+(پروژه(?: ی)? +|# *|سکشن +|section +|بخش +|/ *|قسمت +)")
    private val filler = Regex("^(?:(?:خب|خوب|لطفا|لطفاً|حالا|اولا|اول از همه|در واقع|من|باید|می ?خوام|می ?خواهم|می ?خواستم|قرار بود|قرار شد|قراره|لازمه|حواسم باشه|یادت باشه|یادت نره|یادم باشه|یادم نره|فراموش نکنم|فراموش نکن|یادم بیار|بهم خبر بده|برام ثبت کن|برام یادداشت کن|برام بنویس|ثبت کن|اضافه کن|بهم یادآوری کن|یادم بنداز|یه یادآوری بذار|توی لیست بذار|حتما|حتماً|اینکه|که|یه کاری که باید انجام بدم اینه که|بعدش هم|کار اول|کار دوم|کار سوم|هم) )++")
    private val ending = Regex(" (?:رو هم)?(?:برام )?(?:ثبت کن|اضافه کن|توی لیست بذار|یادآوری کن|یادم بنداز)$")
    data class Route(val text: String,val project: String?,val section: String?,val pinned: Boolean,val warning: String,val proposed: String?,val explicit: Boolean)

    private fun prefix(text: String, keys: Set<String>, loose: Boolean = false): String? {
        val words = text.split(' ').take(12)
        return words.indices.reversed().map { words.take(it+1).joinToString(" ") }
            .firstOrNull { (if (loose) Persian.looseKey(it) else Persian.key(it)) in keys }
    }

    private fun loosePrefix(text: String): String? {
        val words = text.split(' ').take(12)
        return words.indices.reversed().map { words.take(it+1).joinToString(" ") }
            .firstOrNull { looseProjectNames[Persian.looseKey(it)]?.distinct()?.singleOrNull() != null }
    }

    // Explicit project markers only. Keep a multiword name up to a spoken task boundary.
    private val taskStart = Regex("^(?:فردا|امروز|امشب|پسفردا|پس|صبح|عصر|بعدازظهر|ظهر|شب|غروب|شنبه|یکشنبه|دوشنبه|سه‌شنبه|چهارشنبه|پنجشنبه|جمعه|هر|هرماه|هرروز|هرهفته|هرسال|ماهانه|ماهیانه|هفتگی|روزانه|سالانه|فصلی|یکم|دوم|سوم|چهارم|پنجم|ششم|هفتم|هشتم|نهم|دهم|یازدهم|دوازدهم|سیزدهم|چهاردهم|پانزدهم|شانزدهم|هفدهم|هجدهم|نوزدهم|بیستم|سی‌ام|سیام|ساعت|برای|واسه|باید|نباید|حتما|لطفا|لازمه|با|به|از|تا|یادم|اول|کار|تسک|جلسه|تماس|پیگیری|بررسی|ارسال|آماده|خرید|پرداخت|هماهنگی|جارو|ظرف|لباس|گزارش|فاکتور|پوستر|لوگو|قرارداد|طراحی|ساخت|تهیه|ثبت|نوشتن|زنگ|رزرو|تکمیل|تست|نصب|آزمایش|لوگوی|متن|ایمیل|نامه|عکس|فایل|فیلم|ویدیو|بودجه|کد|نان|بلیط|فرم|لیست|فهرست|مدرک|مدارک|پرونده|حقوق|بیمه|مالیات|مرخصی|درخواست|پیشنهاد|سفارش|چک|بسته|سند|مستندات|تغییرات|مشکل|باگ|خطا|امضا|تایید|تمدید|تحویل|واریز|دریافت|چاپ|اصلاح|به‌روزرسانی|بروزرسانی|آپدیت|شروع|ادامه|حذف|ویرایش|ترجمه|مرتب|کنترل|مذاکره|مشاوره|آخر|اخر|پایان|هفته|ماه|میخوام|میخواهم|من|بهم|بهش|ازش|باهاش|براش|[0-9]+:[0-9]+)$")
    private val reserved = setOf("ناشناس","نامعلوم","چی","فلان","جدید","رو","را","یک","یه","بعدی","ما","اون","این")
    private fun candidate(rest: String): String? {
        val words = rest.split(' ')
        val boundary = (1 until words.size).firstOrNull { i ->
            taskStart.matches(words[i]) ||
                (words[i] == "قرار" && words.getOrNull(i + 1) == "داد") ||
                (words[i] == "یک" && words.getOrNull(i + 1) == "روز" && words.getOrNull(i + 2) == "در") ||
                (words[i] in setOf("بیست", "سی") && (words.getOrNull(i + 1) == "و" || words.getOrNull(i + 1) == "ام")) ||
                (words[i] in setOf("سه", "چهار", "پنج") && words.getOrNull(i + 1) == "شنبه")
        }
        val roIdx = (1 until words.size).firstOrNull { words[it] == "رو" || words[it] == "را" }
        val end = when {
            boundary != null -> boundary
            roIdx == 2 -> 1
            words.size == 1 -> 1
            words.size <= 5 && !Regex("(?:کنم|کن|بخرم|بدم|بزنم|بگیرم|برم|بفرستم|دارم|بذارم|بده|کنیم|بشه|میشه|باشه)$").containsMatchIn(rest) -> words.size
            else -> { uncertain = true; 1 }
        }
        val name = words.take(end).joinToString(" ")
        return name.takeIf { it.length in 1..80 && end <= 6 && it.any(Char::isLetterOrDigit) && it !in reserved }
    }

    // Handle destinations spoken after the task when the clause ends with a known name.
    fun prepare(input: String): String {
        Regex("[A-Za-z][A-Za-z0-9]*").findAll(input).forEach { spelling.putIfAbsent(Persian.key(it.value),it.value) }
        // Treat list/folder as a destination only if a known name follows it.
        val routed = input.replace(Regex("(?<!\\S)(?:داخل|توی|تو|در|برای) (?:لیست|فهرست|پوشه) +")) { m ->
            val tail = input.substring(m.range.last+1,minOf(input.length,m.range.last+151)).substringBefore('،').substringBefore('\n')
            if (prefix(Persian.normalize(tail),projectNames.keys) != null) "پروژه " else m.value
        }
        val normalized = routed.replace(Regex("پروژه (?:جدید |جدیدی )?(?:به اسم|به نام) +"),"پروژه ")
            .replace(Regex("(?:یه |یک )?(?:تسک|کار) (?:به اسم|به نام|با عنوان) +"),"تسک ")
            .replace(Regex("(?:یه |یک )تسک +"),"تسک ")
            .replace(Regex("(پروژه(?:ٔ|‌ی)? +|#)«([^»]+)» *"),"$1$2؛")
            .replace(Regex("(پروژه +[^،؛:\\n]{1,60}):(?=\\s)"),"$1؛")
            .replace(Regex("(پروژه|سکشن|بخش|section)[:：] *"),"$1 ")
            .replace(Regex("(?<![0-9۰-۹])[:：](?![0-9۰-۹])")," ")
            .replace(Regex("(پروژه|سکشن|بخش|برای|توی|ساعت|به|با) *\\n+"),"$1 ")
            .replace(Regex("(?i)(?:سکشن های|سکشنِ|سِکشن|سکشن ی|سکشن‌ِ|سکشنه) "),"سکشن ")
            .replace(Regex("(?<!\\S)(?:یه |یک )?پروژه (?:جدید )?([^،؛,.!؟\\n]{1,55}?) (?:بساز|ایجاد کن)(?: و)?(?: (?:توی|برای|در) (?:اون|همون|این)(?: پروژه)?)?(?=\\s|[،؛,.!؟]|$)")) { m ->
                // «پروژه آسمان لوگو بساز» describes a task, not a project named آسمان لوگو.
                val words = m.groupValues[1].split(' ')
                if (words.size > 5 || words.drop(1).any { taskStart.matches(it) || it == "و" }) m.value
                else "پروژه ${m.groupValues[1]}؛"
            }
            .replace(Regex("(?<!\\S)(?:و )?(?:(?:برای|توی|تو|در|داخل|واسه) )?(?:همون|همان|همین|این) پروژه(?: هم)?(?= |$)"),"؛همین‌پروژه ")
        val suffix = Regex("^(.+?) (?:رو |را )?(?:بذار |بگذار )?((?:(?:برای|توی|تو|در|داخل|واسه) )?(?:پروژه |سکشن |بخش |#|/).+?)(?: بذار| بگذار| ثبت کن| اضافه کن)?$")
        return normalized.split(Regex("[؛;،,\\n.!؟]+")).joinToString(" ؛ ") { chunk ->
            val text = chunk.trim()
            val m = suffix.matchEntire(text) ?: return@joinToString text
            val body = m.groupValues[1]
            val marker = m.groupValues[2]
            val last = marker.substringAfterLast("سکشن ").substringAfterLast("بخش ").substringAfterLast("پروژه ").substringAfterLast('/').substringAfterLast('#')
            val known = Persian.key(last) in projectNames || available.any { Persian.key(last) == Persian.key(it.name) }
            val newSuffix = marker.contains("پروژه ") && last.split(' ').size <= 4 &&
                !Regex("(?:کنم|بدم|بگیرم|بخرم|بفرستم|بذارم|دارم)$").containsMatchIn(last) &&
                !last.split(' ').drop(1).any { taskStart.matches(it) }
            if ((!known && !newSuffix) || header.containsMatchIn(text) || body.endsWith(" و") || body in listOf("خب","حالا","من","لطفا","بعدش","بریم سراغ")) text
            else "$marker؛$body"
        }
    }

    fun route(input: String): Route {
        var text = input.trim().replace(filler,"")
        if (text == "همین پروژه" || text.startsWith("همین پروژه ")) {
            // A reference can never create a destination called «همین».
            locked = true
            if (owner == null && proposed == null) problem = "پروژه را انتخاب کنید"
            text = text.removePrefix("همین پروژه").trimStart().replace(filler,"")
        }
        while (text.isNotBlank()) {
            val h = header.find(text)
            val plain = Regex("^(?:برای|واسه|توی|تو|در) ").find(text)
            val kind = h?.groupValues?.get(1)?.trim().orEmpty()
            val rest = text.drop(h?.value?.length ?: plain?.value?.length ?: 0).trim()
            val project = kind.startsWith("پروژه") || kind == "#" || h == null
            if (project) {
                val exactMatch = prefix(rest,projectNames.keys)
                val match = exactMatch ?: if (h != null || plain != null) loosePrefix(rest) else null
                if (h == null && (match == null || (plain == null && match != rest &&
                        (match in listOf("خرید","کار","خانه","خونه","منزل","شرکت","شخصی","کاری") || text != input.trim())))) break
                val id = match?.let {
                    if (exactMatch != null) projectNames[Persian.key(it)]?.distinct()?.singleOrNull()
                    else looseProjectNames[Persian.looseKey(it)]?.distinct()?.singleOrNull()
                }
                uncertain = false
                proposed = if (match == null && h != null) candidate(rest) else null
                owner = id
                locked = true
                section = null
                problem = if ((id == null && proposed == null) || uncertain) "پروژه را انتخاب کنید" else ""
                val destination = match ?: proposed ?: break
                text = rest.removePrefix(destination).trimStart().removePrefix("تسک ").removePrefix("کار ")
            } else {
                val candidates = owner?.let { index.sectionsByProject[it].orEmpty() } ?: available
                val exactSet = owner?.let { index.sectionKeysByProject[it].orEmpty() } ?: index.sectionKeys
                val looseSet = owner?.let { index.looseSectionKeysByProject[it].orEmpty() } ?: index.looseSectionKeys
                val name = prefix(rest, exactSet)
                    ?: prefix(rest, looseSet, loose = true)
                val found = if (name == null) null else {
                    val nk = Persian.key(name)
                    val nlk = Persian.looseKey(name)
                    candidates.singleOrNull { Persian.key(it.name) == nk || Persian.looseKey(it.name) == nlk }
                }
                section = null
                if (found == null || (locked && owner == null)) {
                    problem = "سکشن را انتخاب کنید"
                    break
                }
                owner = found.project_id
                section = found.id
                locked = true
                problem = ""
                text = rest.removePrefix(name!!)
            }
            text = text.trimStart(' ',':','：').removePrefix("و ").replace(filler,"")
        }
        if (text.startsWith("بدون سکشن")) {
            section = null; problem = ""; text = text.removePrefix("بدون سکشن").trim()
        }
        if (text.startsWith("بدون پروژه")) {
            proposed = null; owner = null; section = null; locked = true; problem = ""; text = text.removePrefix("بدون پروژه").trim()
        }
        val display = proposed?.split(' ')?.joinToString(" ") { spelling[it] ?: it }
        return Route(text,owner,section,locked,problem,display,locked && (owner != null || proposed != null))
    }

    fun summarize(value: String): String {
        val clean = value.replace(filler,"").replace(ending,"").trim()
        val modals = "(?:(?:باید|حتما|حتماً|لطفا|لطفاً|می[ ‌]?خوام|می[ ‌]?خواهم|لازمه) )*"
        val short = when {
            clean.matches(Regex("با .+ تماس (بگیرم|بگیر|بگیریم|بگیره|بگیرد)")) -> "تماس با " + clean.removePrefix("با ").substringBeforeLast(" تماس ")
            clean.matches(Regex("به .+ زنگ (بزنم|بزن|بزنیم|بزنه|بزند)")) -> "تماس با " + clean.removePrefix("به ").substringBeforeLast(" زنگ ")
            clean.matches(Regex("^(?!رو |را |تا )(.+?) (?:رو |را |و )?${modals}(?:بخرم|بخریم|بخره|بخرد)$")) ->
                "خرید " + clean.replace(Regex(" (?:رو |را |و )?${modals}(?:بخرم|بخریم|بخره|بخرد)$"), "")
            clean.matches(Regex("^(?!رو |را |تا )(.+?) (?:رو |را |و )?${modals}(?:بفرستم|بفرستیم|بفرسته|بفرستد)$")) ->
                "ارسال " + clean.replace(Regex(" (?:رو |را |و )?${modals}(?:بفرستم|بفرستیم|بفرسته|بفرستد)$"), "")
            clean.matches(Regex("^(?!رو |را |تا )(.+?) (?:رو |را |و )?${modals}(?:بپردازم|بپردازیم|بپردازه|بپردازد)$")) ->
                "پرداخت " + clean.replace(Regex(" (?:رو |را |و )?${modals}(?:بپردازم|بپردازیم|بپردازه|بپردازد)$"), "")
            else -> clean.replace(Regex("^(?!رو |را |تا )(.+?) (?:رو |را |و )?${modals}(بررسی|پیگیری|پرداخت|آماده|ارسال|تکمیل|طراحی|هماهنگ|مرتب|تهیه|ثبت|تنظیم|تمدید|ویرایش|اصلاح|تایید|تأیید|چک|واریز|تحویل|دریافت|شروع|ادامه|تغییر|چاپ|رزرو|لغو|کنسل|امضا|آپلود|دانلود|شارژ|سفارش|مرور|نصب|پاک|به‌روزرسانی|بروزرسانی|آپدیت|انجام) (?:کنم|کنیم|کن|کند|بدم|بدهم|بدیم|بده|بدهد|بشه|شود|گردد|کنه|بگیرم|بگیریم)$"),"$2 $1")
        }
        return short.replace(Regex("^آماده "),"آماده‌سازی ").replace(Regex("^تایید "),"تأیید ").ifBlank { value }
    }
}
