package ir.projectmanager

/** Only match a reminder instruction, not a narrative such as «یک روز قبل از سفر». */
internal object SpokenAlert {
    private val amount = "(?:نیم|ربع|${SpokenClock.num})"
    private const val command = "(?:(?:(?:بهم|به من) )?(?:یادم (?:بندازی|بندازه|بنداز)|یادآوری (?:ب)?کن|یاد ?اوری (?:ب)?کن|یاداوری (?:ب)?کن|یادآور (?:بذار|بگذار)|خبرم (?:کن|بده)|(?:آلارم|هشدار) بذار)|(?:بهم|به من) (?:خبر بده|یادم بندازم|یادآوری کنم|یاد آوری کنم|یاد اوری کنم|یاداوری کنم))"
    private val lead = "(?:از )?($amount) ?(ساعت|دقیقه|روز)(?: و (نیم|ربع))? (?:قبل|زودتر|پیش)ش?(?: هم)?"
    private val instruction = "(?:(?:سر موعد|سر ساعت|همون موقع|همان موقع) )?$command"
    val atDue = Regex("(?<!\\S)(?:سر موعد|سر ساعت|همون موقع|همان موقع) $command(?!\\S)")
    val remind = Regex("(?<!\\S)$instruction(?: که)?(?!\\S)")
    val offset = Regex("(?<!\\S)$lead(?: (?:از (?:تماس|جلسه|قرار|موعد) )?(?:$command|(?:بهم |به من )?خبر بده)(?: که)?)?(?!\\S| از )")
    val topic = Regex("(?:$lead )?$instruction که (?=(?:درباره|در مورد|راجع به|بابت|ازش بپرس|بهش بگم))")
    fun minutes(m: MatchResult): Int {
        val (count,unit,fraction) = m.destructured
        val scale = when (unit) { "ساعت" -> 60; "روز" -> 1440; else -> 1 }
        fun part(value: String) = when (value) {
            "نیم" -> scale / 2
            "ربع" -> scale / 4
            else -> (SpokenClock.number(value) ?: 0) * scale
        }
        return -(part(count) + part(fraction))
    }
}
