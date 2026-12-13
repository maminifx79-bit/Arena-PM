package ir.avayekar

/** One instance per review. An explicit destination outlives pauses but never the next project header. */
internal class Discourse(private val projects: List<Vocabulary>, sections: List<Section>,
                         private val current: String?, initial: String?) {
    private val available = sections.filter { s -> !s.archived && projects.any { it.id == s.project_id } }
    private val projectNames = projects.flatMap { p -> p.names.map { Persian.key(it) to p.id } }.groupBy({it.first},{it.second})
    private var owner = current
    private var section = available.find { it.id == initial && it.project_id == current }?.id
    private var locked = section != null
    private var problem = ""
    private val header = Regex("^(?:(?:حالا|خب|بریم سراغ|بریم روی|بعدی|و|برای|واسه|داخل|در|تو|توی|روی) )*(پروژه(?: ی)? +|# *|سکشن +|section +|بخش +|/ *|قسمت +)")
    private val filler = Regex("^(?:(?:خب|خوب|لطفا|حالا|اولا|اول از همه|در واقع|من|باید|می خوام|میخوام|می خواهم|میخواهم|یادم باشه|یادم نره|حتما|اینکه|که|یه کاری که باید انجام بدم اینه که|بعدش هم|کار اول|کار دوم|کار سوم|هم) )+")
    private val ending = Regex(" (?:رو هم)?(?:برام )?(?:ثبت کن|اضافه کن|توی لیست بذار)$")
    data class Route(val text: String,val project: String?,val section: String?,val pinned: Boolean,val warning: String)

    private fun prefix(text: String, keys: Set<String>): String? {
        val words = text.split(' ').take(12)
        return words.indices.reversed().map { words.take(it+1).joinToString(" ") }.firstOrNull { Persian.key(it) in keys }
    }

    // Handle destinations spoken after the task when the clause ends with a known name.
    fun prepare(input: String): String {
        val normalized = input.replace(Regex("(پروژه|سکشن|بخش|section)[:：] *"),"$1 ")
            .replace(Regex("(?<![0-9۰-۹])[:：](?![0-9۰-۹])")," ")
            .replace(Regex("(پروژه|سکشن|بخش|برای|توی|ساعت|به|با) *\\n+"),"$1 ")
            .replace(Regex("(?i)(?:سکشن های|سکشنِ|سِکشن|سکشن ی|سکشن‌ِ|سکشنه) "),"سکشن ")
        val suffix = Regex("^(.+?) (?:رو |را )?(?:بذار |بگذار )?((?:(?:برای|توی|تو|در|داخل|واسه) )?(?:پروژه |سکشن |بخش |#|/).+?)(?: بذار| بگذار| ثبت کن| اضافه کن)?$")
        return normalized.split(Regex("[؛;،,\\n.!؟]+")).joinToString("؛") { chunk ->
            val text = chunk.trim()
            val m = suffix.matchEntire(text) ?: return@joinToString text
            val body = m.groupValues[1]
            val marker = m.groupValues[2]
            val last = marker.substringAfterLast("سکشن ").substringAfterLast("بخش ").substringAfterLast("پروژه ").substringAfterLast('/').substringAfterLast('#')
            val known = Persian.key(last) in projectNames || available.any { Persian.key(last) == Persian.key(it.name) }
            if (!known || header.containsMatchIn(text) || body.endsWith(" و") || body in listOf("خب","حالا","من","لطفا","بعدش","بریم سراغ")) text
            else "$marker $body"
        }
    }

    fun route(input: String): Route {
        var text = input.trim().replace(filler,"")
        while (text.isNotBlank()) {
            val h = header.find(text)
            val plain = Regex("^(?:برای|واسه|توی|تو|در) ").find(text)
            val kind = h?.groupValues?.get(1)?.trim().orEmpty()
            val rest = text.drop(h?.value?.length ?: plain?.value?.length ?: 0).trim()
            val project = kind.startsWith("پروژه") || kind == "#" || h == null
            if (project) {
                val match = prefix(rest,projectNames.keys)
                if (h == null && (match == null || (plain == null && match != rest &&
                        (match in listOf("خرید","کار","خانه","شخصی","کاری") || text != input.trim())))) break
                val id = match?.let { projectNames[Persian.key(it)]?.distinct()?.singleOrNull() }
                owner = id
                locked = true
                section = null
                problem = if (id == null) "پروژه را انتخاب کنید" else ""
                if (id == null) break
                text = rest.removePrefix(match!!)
            } else {
                val candidates = available.filter { owner == null || it.project_id == owner }
                val name = prefix(rest,candidates.map { Persian.key(it.name) }.toSet())
                val found = candidates.singleOrNull { name != null && Persian.key(it.name) == Persian.key(name) }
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
            owner = null; section = null; locked = true; problem = ""; text = text.removePrefix("بدون پروژه").trim()
        }
        return Route(text,owner,section,locked,problem)
    }

    fun summarize(value: String): String {
        val clean = value.replace(filler,"").replace(ending,"").trim()
        val short = when {
            clean.matches(Regex("با .+ تماس (بگیرم|بگیر|بگیریم)")) -> "تماس با " + clean.removePrefix("با ").substringBeforeLast(" تماس ")
            clean.matches(Regex("به .+ زنگ (بزنم|بزن)")) -> "تماس با " + clean.removePrefix("به ").substringBeforeLast(" زنگ ")
            clean.endsWith(" بخرم") -> "خرید " + clean.removeSuffix(" بخرم").removeSuffix(" رو")
            clean.endsWith(" بفرستم") -> "ارسال " + clean.removeSuffix(" بفرستم").removeSuffix(" رو")
            else -> clean.replace(Regex("^(.+?) (?:رو |را )?(بررسی|پیگیری|پرداخت|آماده|ارسال|تکمیل|طراحی|هماهنگ|مرتب) (?:کنم|کنیم|کن)$"),"$2 $1")
        }
        return short.replace(Regex("^آماده "),"آماده‌سازی ").ifBlank { value }
    }
}
