package ir.projectmanager

import java.time.LocalDate
import java.time.LocalTime
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class QuickParserTest {
    private val today = LocalDate.of(2026,12,13)
    private val projects = listOf(Vocabulary("sun",listOf("SUNFALL","سان‌فال"),listOf("کاراکتر")), Vocabulary("home",listOf("شخصی"),listOf("قبض برق")))
    private fun parse(text: String) = QuickParser.parse(text,today,projects)

    @Test fun splitsUnpunctuatedSpeech() {
        val tasks = parse("فردا قبض برق رو پرداخت کنم و شنبه خرید خونه رو انجام بدم و دوشنبه با علی تماس بگیرم")
        assertEquals(listOf(today.plusDays(1),today.plusDays(6),today.plusDays(1)),tasks.map { it.date })
        assertEquals("home",tasks.first().project)
        assertNull(tasks.last().project)
    }
    @Test fun projectsAndClock() {
        val rows = parse("برای پروژه سان فال فردا ساعت نه صبح طراحی رو شروع کنم و نیم ساعت قبل یادم بنداز بعدش برای شخصی شنبه خرید کنم فوری")
        assertEquals(2,rows.size)
        assertEquals(listOf("sun","home"), rows.map { it.project })
        assertEquals(LocalTime.of(9,0),rows.first().time)
        assertEquals(-30,rows.first().reminder)
        assertEquals("urgent",rows.last().priority)
        assertFalse(rows.first().title.contains("پروژه"))
    }
    @Test fun aliasesAndContext() {
        assertEquals("sun",parse("بررسی کاراکتر").single().project)
        assertEquals("sun",parse("جلسه #Sunfall p1").single().project)
        assertEquals("sun",parse("برای سانفال طراحی کنم").single().project)
        assertNull(parse("برای پروژه نامعلوم جلسه بذارم").single().project)
        assertNull(QuickParser.parse("بررسی کاراکتر",today,projects + Vocabulary("two",listOf("دوم"),listOf("کاراکتر"))).single().project)
        assertNull(QuickParser.parse("کارخانه",today,listOf(Vocabulary("x",listOf("کار")))).single().project)
    }
    @Test fun datesAndNumbers() {
        assertEquals(today.plusDays(9),parse("اول ماه بعد خرید").single().date)
        assertEquals(today.plusDays(9),parse("۱ دی خرید").single().date)
        assertEquals(today.plusDays(2),parse("پس‌فردا جلسه").single().date)
        assertEquals(LocalTime.of(21,30),parse("تماس ساعت نه و نیم شب").single().time)
        assertEquals(9,parse("جلسه ساعت نه").single().ambiguousHour)
        assertEquals("FREQ=WEEKLY;INTERVAL=2;BYDAY=TU",parse("هر دو هفته سه‌شنبه گزارش بفرستم").single().repeat)
        assertEquals(1,parse("نان و پنیر بخرم").size)
    }
    private val sections = listOf(Section("art","sun","طراحی"), Section("pay","home","مالی"), Section("bill","sun","مالی"))
    private fun talk(text: String) = QuickParser.parse(text,today,projects,sections = sections)

    @Test fun minuteAcrossProjectsAndSections() {
        val rows = talk("خب برای پروژه سان فال توی سکشن طراحی، من می خوام فردا ساعت نه صبح پوستر رو آماده کنم و با سارا تماس بگیرم بعدش لوگو رو بررسی کنم پروژه شخصی بخش مالی شنبه قبض برق رو پرداخت کنم و با مدیر تماس بگیرم بعدش پروژه سان فال سکشن مالی هزینه چاپ رو بررسی کنم و فاکتور رو بفرستم")
        assertEquals(listOf("sun","sun","sun","home","home","sun","sun"),rows.map { it.project })
        assertEquals(listOf("art","art","art","pay","pay","bill","bill"),rows.map { it.section })
        assertEquals("آماده‌سازی پوستر", rows.first().title)
        assertEquals("تماس با سارا",rows[1].title)
        assertTrue(rows[1].detail.contains("سارا"))
        assertEquals(LocalTime.of(9,0),rows.first().time)
        assertEquals(today.plusDays(6),rows[3].date)
        assertTrue(rows.none { it.needsReview })
    }
    @Test fun contextIsScopedAndUnknownSectionsRequireReview() {
        assertTrue(talk("سکشن مالی چک را بررسی کنم").single().needsReview)
        assertTrue(talk("پروژه شخصی سکشن طراحی خرید کنم").single().needsReview)
        assertNull(talk("پروژه سان فال سکشن طراحی پوستر بفرستم پروژه شخصی نان بخرم").last().section)
        assertEquals("art",talk("#sunfall /طراحی پوستر بفرستم").single().section)
        assertNull(talk("پروژه سان فال سکشن طراحی پوستر بفرستم، بدون سکشن حساب کنم").last().section)
        assertTrue(talk("پروژه ناشناس تماس بگیرم").single().needsReview)
        assertNull(talk("با سارا تماس بگیرم").single().project)
    }
    @Test fun longSeriesDoesNotLeakAcrossProjectChanges() {
        val rows = talk((1..20).joinToString(" ") { if (it%2==0) "پروژه شخصی سکشن مالی قبض $it رو بررسی کنم" else "پروژه سان فال سکشن طراحی پوستر $it بفرستم" })
        assertEquals(20,rows.size)
        rows.forEachIndexed { i,row -> assertEquals(if (i%2==0) "art" else "pay",row.section) }
    }
    @Test fun destinationAfterTitleAndPauseWithinHeader() {
        val suffix = talk("پوستر رو بذار توی پروژه سان فال سکشن طراحی").single()
        assertEquals("art",suffix.section)
        assertEquals("پوستر",suffix.title)
        val pause = talk("پروژه\nسان فال\nسکشن\nطراحی\nپوستر بفرستم").single()
        assertEquals("art",pause.section)
        assertEquals("ارسال پوستر",pause.title)
        assertEquals("art",talk("پروژه: سان فال، سکشن: طراحی، مرور طرح").single().section)
    }
    @Test fun repeatedTitlesAndDatesAcrossManyProjects() {
        val owners = (1..10).map { Vocabulary("p$it",listOf("تیم $it")) }
        val groups = owners.map { Section("s${it.id}",it.id,"تحویل") }
        for (separator in listOf("، "," بعدش ","\n"," و ")) {
            val input = owners.joinToString(separator) { "پروژه ${it.names.first()} سکشن تحویل فردا ساعت ۱۴:۳۰ گزارش بفرستم" }
            val rows = QuickParser.parse(input,today,owners,sections = groups)
            assertEquals(groups.map { it.id },rows.map { it.section })
            assertTrue(rows.all { it.date == today.plusDays(1) && it.time == LocalTime.of(14,30) })
        }
    }
    @Test fun newAndExistingMixed() {
        val rows = talk("پروژه آسمان آبی فردا گزارش بفرستم و با سارا تماس بگیرم بعدش پروژه سان فال پوستر رو بررسی کنم")
        assertEquals(listOf("آسمان آبی","آسمان آبی",null),rows.map { it.newProject })
        assertEquals("sun",rows.last().project)
        assertTrue(canAutoFile(rows,emptyList()))
        assertFalse(canAutoFile(rows, listOf(Task(project_id = "sun",title = rows.last().title))))
        assertFalse(canAutoFile(talk("پروژه سان فال ساعت نه با سارا تماس بگیرم"),emptyList()))
        assertFalse(canAutoFile(talk("نان بخرم"),emptyList()))
        assertEquals("باران",talk("گزارش بفرستم برای پروژه باران").single().newProject)
        assertEquals("کویر سبز",talk("پروژه کویر سبز، خرید میز").single().newProject)
        assertTrue(talk("پروژه کویر سبز").isEmpty())
        val latin = talk("برای پروژه Atlas یه تسک به اسم ارسال فاکتور").single()
        assertEquals("Atlas",latin.newProject)
        assertEquals("ارسال فاکتور",latin.title)
        assertTrue(canAutoFile(listOf(latin),emptyList()))
    }

    @Test fun unresolvedDatesNeverInheritTheSelectedDay() {
        for (date in listOf("سه شنبه یا چهارشنبه", "فردا سه شنبه", "فردا ۱۴۰۴/۱۲/۳۰", "سی اسفند ۱۴۰۴",
            "۲۵ دی و ۲۶ دی", "۲۵ دی ۱۵۰۰", "۱۵۰۰/۰۱/۰۱", "هفته آینده", "ماه آینده")) {
            val row = QuickParser.parse("پروژه شخصی $date ساعت هشت صبح گزارش بفرستم",today,projects,
                defaultDay = today,compact = false,voice = true).single()
            assertTrue(row.needsReview,date)
            assertNull(row.date,date)
            assertEquals(LocalTime.of(8,0),row.time,date)
            assertTrue(row.detail.isNotBlank() && row.note.isNotBlank(),date)
            assertFalse(canAutoFile(listOf(row),emptyList()),date)
        }
    }

    @Test fun matchingDatesAndCorrectionsKeepOneDeadline() {
        for ((date,iso) in mapOf("فردا دوشنبه" to "2026-12-14", "فردا نه پس فردا" to "2026-12-15",
            "فردا، نه، پس فردا" to "2026-12-15",
            "شنبه ۲۸ آذر" to "2026-12-19", "شنبه ۱۴۰۶/۰۲/۲۵" to "2027-05-15")) {
            val row = parse("$date جلسه دارم").single()
            assertEquals(iso,row.date.toString(),date)
            assertEquals("جلسه دارم",row.title,date)
            assertFalse(row.needsReview,date)
        }
    }

    @Test fun periodAndMidnightRespectTheDay() {
        val night = parse("امشب ساعت دوازده و نیم جلسه دارم").single()
        assertEquals(today.plusDays(1),night.date)
        assertEquals(LocalTime.of(0,30),night.time)
        assertTrue(parse("امشب ساعت نه صبح جلسه دارم").single().needsReview)
        val afternoon = parse("فردا ساعت سه بعد از ظهر جلسه دارم").single()
        assertEquals(LocalTime.of(15,0),afternoon.time)
        assertTrue(afternoon.note.isBlank())
        assertTrue(parse("فردا ساعت ۹:۵۹۹ جلسه دارم").single().needsReview)
        assertEquals(LocalTime.of(9,5),parse("فردا ساعت ۹:۵ جلسه دارم").single().time)
    }

    @Test fun relativeDatesStopAtCalendarBoundary() {
        val last = SolarDate(1499,12,1).nextMonth().minusDays(1)
        for (phrase in listOf("فردا","پس فردا","اول ماه بعد","ماه آینده","بیست و پنجم ماه","هفته آینده")) {
            val result = RelativeDates.resolve(phrase,last)
            assertNull(result.day,phrase)
            assertNotNull(result.question,phrase)
        }
        val row = QuickParser.parse("امشب ساعت دوازده جلسه دارم",last,projects).single()
        assertNull(row.date)
        assertTrue(row.needsReview)
    }

    @Test fun reviewedRepeatUsesTheChosenDay() {
        val chosen = LocalDate.of(2026,12,22)
        val monthly = parse("هر ماه هفته آینده گزارش بفرستم").single()
        assertTrue(monthly.needsReview)
        assertEquals("FREQ=MONTHLY;BYMONTHDAY=22",monthly.repeatFor(chosen))
        val fortnight = parse("هر دو هفته شنبه یا سه شنبه جلسه دارم").single()
        assertTrue(fortnight.needsReview)
        assertEquals("FREQ=WEEKLY;INTERVAL=2;BYDAY=TU",fortnight.repeatFor(chosen))
    }

    @Test fun singleNaturalTaskNeverSplitsIntoMeaninglessFragments() {
        val hr = listOf(Vocabulary("hr", listOf("منابع")))
        val friday = today.plusDays(5) // 2026-12-13 is Sunday; Friday is +5

        for (vocab in listOf(hr, emptyList())) {
            for (input in listOf(
                "پروژه منابع قرارداد پرسنل رو تا اخر هفته باید ارسال کنم",
                "پروژه منابع قرارداد پرسنل رو تا آخر هفته باید ارسال کنم",
                "پروژه منابع\nقرارداد پرسنل رو تا اخر هفته باید ارسال کنم",
                "پروژه منابع قرارداد پرسنل\nرو تا اخر هفته باید ارسال کنم",
                "پروژه منابع قرارداد پرسنل رو تا اخر هفته\nباید ارسال کنم",
                "پروژه منابع قرارداد پرسنل و تا اخر هفته باید ارسال کنم",
                "پروژه منابع قرارداد پرسنل و اخر هفته باید ارسال کنم",
                "قرارداد پرسنل رو برای پروژه منابع تا اخر هفته باید ارسال کنم",
                "تا اخر هفته برای پروژه منابع قرارداد پرسنل رو باید ارسال کنم"
            )) {
                val rows = QuickParser.parse(input, today, vocab, voice = true)
                assertEquals(1, rows.size, input)
                val row = rows.single()
                if (vocab.isNotEmpty()) assertEquals("hr", row.project, input)
                else assertEquals("منابع", row.newProject, input)
                assertEquals(friday, row.date, input)
                assertEquals("ارسال قرارداد پرسنل", row.title, input)
                assertFalse(row.needsReview, input)
            }
        }

        val splitContract = QuickParser.parse(
            "پروژه منابع قرار داد پرسنل رو تا اخر هفته باید ارسال کنم",
            today, emptyList(), voice = true
        ).single()
        assertEquals("منابع", splitContract.newProject)
        assertEquals(friday, splitContract.date)
        assertFalse(splitContract.needsReview)

        val withSectionWordInTitle = QuickParser.parse(
            "پروژه منابع قرارداد بخش پرسنل رو تا اخر هفته باید ارسال کنم",
            today, hr, voice = true
        ).single()
        assertEquals("hr", withSectionWordInTitle.project)
        assertEquals(friday, withSectionWordInTitle.date)
        assertTrue(withSectionWordInTitle.title.contains("بخش پرسنل"))
        assertFalse(withSectionWordInTitle.needsReview)

        val withNextWeekAndRecipient = QuickParser.parse(
            "پروژه منابع قرارداد پرسنل رو تا هفته بعد باید ارسال کنم به حسابداری",
            today, hr, voice = true
        ).single()
        assertEquals("hr", withNextWeekAndRecipient.project)
        assertTrue(withNextWeekAndRecipient.title.contains("قرارداد پرسنل"))

        val pairedNouns = QuickParser.parse(
            "پروژه منابع قرارداد پرسنل و لیست بیمه رو تا اخر هفته باید ارسال کنم",
            today, hr, voice = true
        ).single()
        assertEquals("hr", pairedNouns.project)
        assertEquals(friday, pairedNouns.date)
        assertTrue(pairedNouns.title.contains("لیست بیمه"))

        val twoRealTasks = QuickParser.parse(
            "پروژه منابع قرارداد پرسنل رو تا اخر هفته باید ارسال کنم بعدش برای شخصی قبض برق رو پرداخت کنم",
            today, hr + projects, voice = true
        )
        assertEquals(2, twoRealTasks.size)
        assertEquals(listOf("hr", "home"), twoRealTasks.map { it.project })
        assertEquals(friday, twoRealTasks.first().date)

        for (broken in listOf("باید ارسال کنم", "رو ارسال کنم", "پروژه منابع تا اخر هفته")) {
            val rows = QuickParser.parse(broken, today, hr, voice = true)
            assertTrue(rows.isEmpty() || rows.all { it.needsReview }, broken)
            assertFalse(canAutoFile(rows, emptyList()), broken)
        }

        val asrRemind = QuickParser.parse(
            "پروژه منابع قرارداد پرسنل رو تا اخر هفته بهم یادآوری کنم",
            today, hr, voice = true
        ).single()
        assertEquals("hr", asrRemind.project)
        assertEquals(friday, asrRemind.date)
        assertEquals(0, asrRemind.reminder)
        assertTrue(asrRemind.title.contains("قرارداد پرسنل"))

        val contextPick = SpeechContext.choose(
            "پروژه مناب قرارداد پرسنل رو تا اخر هفته باید ارسال کنم",
            listOf("پروژه منابع قرارداد پرسنل رو تا آخر هفته باید ارسال کنم"),
            setOf("منابع")
        )
        assertEquals("پروژه منابع قرارداد پرسنل رو تا آخر هفته باید ارسال کنم", contextPick)

        val sectionContext = SpeechContext.choose(
            "بخش مال فاکتور بفرستم",
            listOf("بخش مالی فاکتور بفرستم"),
            setOf("مالی")
        )
        assertEquals("بخش مالی فاکتور بفرستم", sectionContext)

        val untilClock = QuickParser.parse("تا ساعت پنج عصر گزارش بفرستم", today, emptyList(), voice = true).single()
        assertEquals("ارسال گزارش", untilClock.title)
        assertEquals(java.time.LocalTime.of(17, 0), untilClock.time)

        val nextMonday = QuickParser.parse("دوشنبه آینده جلسه داریم", today, emptyList(), voice = true).single()
        assertEquals(java.time.LocalDate.of(2026, 12, 21), nextMonday.date)

        val nextWeekSat = QuickParser.parse("شنبه هفته بعد فاکتور بفرستم", today, emptyList(), voice = true).single()
        assertEquals(java.time.LocalDate.of(2026, 12, 19), nextWeekSat.date)

        val alarmAlert = QuickParser.parse("فردا ساعت ده صبح بیمه رو تمدید کنم نیم ساعت قبلش آلارم بذار", today, emptyList(), voice = true).single()
        assertEquals("تمدید بیمه", alarmAlert.title)
        assertEquals(-30, alarmAlert.reminder)

        val fuzzyCommand = LocalCommand.parse("کار خرید نان رو انجام دادم", today)!!
        assertEquals("complete_task", fuzzyCommand.intent)
        val tasks = listOf(Task(id = "t1", title = "خرید شیر و نان"), Task(id = "t2", title = "ارسال گزارش"))
        assertEquals(listOf("t1"), fuzzyCommand.matches(tasks).map { it.id })

        val priorityHigh = LocalCommand.parse("اولویت گزارش رو بذار روی بالا", today)!!
        assertEquals("update_priority", priorityHigh.intent)
        assertEquals("high", priorityHigh.priority)

        val queryPlan = LocalCommand.parse("برنامه فردا", today)!!
        assertEquals("query_tasks", queryPlan.intent)
        assertEquals(today.plusDays(1), queryPlan.date)

        val learnedVocab = ProjectVocabulary.build(
            listOf(Project(id = "ins", name = "مالی")),
            emptyList(),
            listOf(Task(title = "تمدید بیمه خودرو", project_id = "ins"), Task(title = "تمدید بیمه درمان", project_id = "ins"))
        ).single()
        assertTrue("تمدید بیمه" in learnedVocab.inferred)

        val spokenApprox = QuickParser.parse("یادم نره فردا حوالی ساعت سه عصر به دکتر زنگ بزنم", today, projects, voice = true).single()
        assertEquals(today.plusDays(1), spokenApprox.date)
        assertEquals(LocalTime.of(15, 0), spokenApprox.time)
        assertFalse(spokenApprox.title.contains("یادم نره"))

        val oneWeekOut = QuickParser.parse("یه هفته دیگه قبض برق رو پرداخت کنم", today, projects, voice = true).single()
        assertEquals(today.plusWeeks(1), oneWeekOut.date)
        assertEquals("home", oneWeekOut.project)

        val shopVocab = ProjectVocabulary.build(listOf(Project(id = "shop", name = "خرید")), emptyList(), emptyList())
        val shopTask = QuickParser.parse("فردا شیر و تخم مرغ بخرم", today, shopVocab, voice = true).single()
        assertEquals("shop", shopTask.project)

        assertEquals("complete_task", LocalCommand.parse("تیک کار قبض برق رو بزن", today)?.intent)
        assertEquals("delete_task", LocalCommand.parse("کار قبض برق رو کنسل کن", today)?.intent)
        assertEquals("update_task", LocalCommand.parse("کار گزارش رو ببر به فردا", today)?.intent)
        assertNull(LocalCommand.parse("به وحید زنگ بزنم و سفارش دیروز رو لغو کنم", today))

        val nextWeekOther = QuickParser.parse("شنبه هفته دیگه گزارش بفرستم", today, emptyList(), voice = true).single()
        assertEquals(java.time.LocalDate.of(2026, 12, 19), nextWeekOther.date)
        assertEquals("ارسال گزارش", nextWeekOther.title)

        val thisWeekDay = QuickParser.parse("سه‌شنبه این هفته با سارا تماس بگیرم", today, emptyList(), voice = true).single()
        assertEquals(java.time.LocalDate.of(2026, 12, 15), thisWeekDay.date)

        val endOfThisWeek = QuickParser.parse("تا آخر این هفته قبض برق رو پرداخت کنم", today, emptyList(), voice = true).single()
        assertEquals(java.time.LocalDate.of(2026, 12, 18), endOfThisWeek.date)

        val queryList = LocalCommand.parse("فهرست کارهای فردا چیه", today)!!
        assertEquals("query_tasks", queryList.intent)
        assertEquals(today.plusDays(1), queryList.date)

        val querySingle = LocalCommand.parse("فردا چه کاری دارم", today)!!
        assertEquals("query_tasks", querySingle.intent)
        assertEquals(today.plusDays(1), querySingle.date)
    }

    @Test fun solarMonthlyRecurringTasksAndNaturalPersianPhrases() {
        val prefs = mapOf("automatic" to "0", "clock.morning" to "09:00", "clock.evening" to "18:00")
        val arazi = listOf(Vocabulary("arazi", listOf("اراضی")))
        val dey1 = LocalDate.of(2026, 12, 22)

        for (vocab in listOf(arazi, emptyList())) {
            val row = QuickParser.parse(
                "پروژه اراضی باید هرماه یکم صبح ساعت ۸ صورت وضعیت بزنم",
                today, vocab, voice = true, now = LocalTime.of(14, 0), schedulePrefs = prefs
            ).single()
            if (vocab.isNotEmpty()) assertEquals("arazi", row.project) else assertEquals("اراضی", row.newProject)
            assertEquals("صورت وضعیت بزنم", row.title)
            assertEquals("FREQ=MONTHLY;BYMONTHDAY=1;X-CAL=SOLAR", row.repeat)
            assertEquals(dey1, row.date)
            assertEquals(LocalTime.of(8, 0), row.time)
            assertNull(row.ambiguousHour)
            assertFalse(row.defaultedTime)
            assertEquals(0, row.reminder)
            assertFalse(row.needsReview)
            assertTrue(canAutoFile(listOf(row), emptyList()))
        }

        // Same utterance dictated across pauses keeps one recurring task
        val paused = QuickParser.parse(
            "پروژه اراضی\nباید هرماه یکم\nصبح ساعت ۸\nصورت وضعیت بزنم",
            today, arazi, voice = true, now = LocalTime.of(14, 0), schedulePrefs = prefs
        ).single()
        assertEquals("arazi", paused.project)
        assertEquals("FREQ=MONTHLY;BYMONTHDAY=1;X-CAL=SOLAR", paused.repeat)
        assertEquals(dey1, paused.date)
        assertEquals(LocalTime.of(8, 0), paused.time)
        assertEquals("صورت وضعیت بزنم", paused.title)

        // When spoken on 1 Dey 1405 after 08:00, next occurrence schedules on 1 Bahman 1405
        val pastToday = QuickParser.parse(
            "هر ماه یکم صبح ساعت ۸ صورت وضعیت بزنم",
            dey1, emptyList(), voice = true, now = LocalTime.of(10, 0), schedulePrefs = prefs
        ).single()
        assertEquals(LocalDate.of(2027, 1, 21), pastToday.date)
        assertEquals("FREQ=MONTHLY;BYMONTHDAY=1;X-CAL=SOLAR", pastToday.repeat)

        // Last day of Solar month, quarterly, every other day, plural weekdays, and Solar yearly
        val lastDay = QuickParser.parse(
            "آخر هر ماه ساعت ۱۸ گزارش بدم",
            today, emptyList(), voice = true, now = LocalTime.of(10, 0), schedulePrefs = prefs
        ).single()
        assertEquals("FREQ=MONTHLY;BYMONTHDAY=-1;X-CAL=SOLAR", lastDay.repeat)
        assertEquals(LocalDate.of(2026, 12, 21), lastDay.date)

        val quarterly = QuickParser.parse(
            "هر سه ماه یکم صورت حساب بفرستم",
            today, emptyList(), voice = true, schedulePrefs = prefs
        ).single()
        assertEquals("FREQ=MONTHLY;INTERVAL=3;BYMONTHDAY=1;X-CAL=SOLAR", quarterly.repeat)
        assertEquals(dey1, quarterly.date)

        val everyOtherDay = QuickParser.parse(
            "یک روز در میان ساعت ۷ صبح ورزش کنم",
            today, emptyList(), voice = true, schedulePrefs = prefs
        ).single()
        assertEquals("FREQ=DAILY;INTERVAL=2", everyOtherDay.repeat)
        assertEquals(LocalTime.of(7, 0), everyOtherDay.time)

        val pluralDays = QuickParser.parse(
            "شنبه‌ها و دوشنبه‌ها ساعت ۸ صبح کلاس دارم",
            today, emptyList(), voice = true, schedulePrefs = prefs
        )
        assertEquals(2, pluralDays.size)
        assertEquals(listOf("FREQ=WEEKLY;BYDAY=SA", "FREQ=WEEKLY;BYDAY=MO"), pluralDays.map { it.repeat })

        val yearlySolar = QuickParser.parse(
            "هر سال اول فروردین تبریک بگم",
            today, emptyList(), voice = true, schedulePrefs = prefs
        ).single()
        assertEquals("FREQ=YEARLY;BYMONTH=1;BYMONTHDAY=1;X-CAL=SOLAR", yearlySolar.repeat)
        assertEquals(LocalDate.of(2027, 3, 21), yearlySolar.date)

        val yearlyPlain = QuickParser.parse(
            "هر سال بیمه رو تمدید کنم",
            today, emptyList(), voice = true, schedulePrefs = prefs
        ).single()
        assertEquals("FREQ=YEARLY", yearlyPlain.repeat)
    }

    @Test fun extractsSubtasksTimeRangesAndFillerPrefixes() {
        val today = LocalDate.of(2026, 12, 13)
        val rangeTask = QuickParser.parse(
            "فردا از ساعت ۳ تا ۵ عصر جلسه تیم رو بذار",
            today, emptyList(), voice = true
        ).single()
        assertEquals(LocalDate.of(2026, 12, 14), rangeTask.date)
        assertEquals(LocalTime.of(15, 0), rangeTask.time)

        val subtasked = QuickParser.parse(
            "فردا خرید خانه با زیرکارهای خرید نان و شیر",
            today, emptyList(), voice = true
        ).single()
        assertEquals(listOf("خرید نان", "شیر"), subtasked.subtasks)
        assertEquals(LocalDate.of(2026, 12, 14), subtasked.date)

        val fillerLead = QuickParser.parse(
            "برام ثبت کن فردا قبض برق رو پرداخت کنم",
            today, emptyList(), voice = true
        ).single()
        assertFalse(fillerLead.title.contains("ثبت"), fillerLead.title)
        assertTrue(fillerLead.title.contains("قبض برق"), fillerLead.title)
    }

    @Test fun explicitClockPeriodWinsOverOtherDayPartWordsAndSupportsEvenOddDays() {
        val today = LocalDate.of(2026, 12, 13)
        val morningWithEveningWord = QuickParser.parse(
            "فردا ساعت ۹ صبح گزارش عصر رو بفرستم",
            today, emptyList(), voice = true
        ).single()
        assertEquals(LocalTime.of(9, 0), morningWithEveningWord.time)
        assertFalse(morningWithEveningWord.needsReview)

        val eveningWithMorningWord = QuickParser.parse(
            "فردا ساعت ۵ عصر خرید صبحانه رو انجام بدم",
            today, emptyList(), voice = true
        ).single()
        assertEquals(LocalTime.of(17, 0), eveningWithMorningWord.time)
        assertFalse(eveningWithMorningWord.needsReview)

        val evenDays = QuickParser.parse(
            "روزهای زوج ساعت ۸ صبح باشگاه برم",
            today, emptyList(), voice = true
        )
        assertEquals(3, evenDays.size)
        assertEquals(
            listOf("FREQ=WEEKLY;BYDAY=SA", "FREQ=WEEKLY;BYDAY=MO", "FREQ=WEEKLY;BYDAY=WE"),
            evenDays.map { it.repeat }
        )
        assertTrue(evenDays.all { it.time == LocalTime.of(8, 0) && it.title == "باشگاه برم" })

        val oddDays = QuickParser.parse(
            "روزای فرد ساعت ۶ عصر زبان بخونم",
            today, emptyList(), voice = true
        )
        assertEquals(3, oddDays.size)
        assertEquals(
            listOf("FREQ=WEEKLY;BYDAY=SU", "FREQ=WEEKLY;BYDAY=TU", "FREQ=WEEKLY;BYDAY=TH"),
            oddDays.map { it.repeat }
        )
        assertTrue(oddDays.all { it.time == LocalTime.of(18, 0) && it.title == "زبان بخونم" })
    }

    @Test fun colloquialTimersShorthandClocksFillersAndStepSubtasks() {
        val today = LocalDate.of(2026, 12, 13)
        val quarter = QuickParser.parse("یه ربع دیگه با علی تماس بگیرم", today, emptyList(), voice = true, now = LocalTime.of(10, 0)).single()
        assertEquals(today, quarter.date)
        assertEquals(LocalTime.of(10, 15), quarter.time)
        assertEquals("تماس با علی", quarter.title)

        val halfHourColloquial = QuickParser.parse("نیم ساعته دیگه برم بانک", today, emptyList(), voice = true, now = LocalTime.of(10, 0)).single()
        assertEquals(LocalTime.of(10, 30), halfHourColloquial.time)

        val shorthandEvening = QuickParser.parse("فردا هشت و بیست شب جلسه دارم", today, emptyList(), voice = true).single()
        assertEquals(today.plusDays(1), shorthandEvening.date)
        assertEquals(LocalTime.of(20, 20), shorthandEvening.time)

        val noonBeforeEleven = QuickParser.parse("فردا پنج دقیقه به یازده ظهر تماس بگیرم", today, emptyList(), voice = true).single()
        assertEquals(LocalTime.of(10, 55), noonBeforeEleven.time)

        val chainedFiller = QuickParser.parse(
            "حواسم باشه فردا قبض آب رو پرداخت کنم شامل مراحل بررسی قبض و واریز باشه",
            today, emptyList(), voice = true
        ).single()
        assertEquals("پرداخت قبض آب", chainedFiller.title)
        assertEquals(listOf("بررسی قبض", "واریز"), chainedFiller.subtasks)
    }

    @Test fun spokenChecklistVariantsAndSpokenTagsDoNotSwallowScheduleOrPriority() {
        val today = LocalDate.of(2026, 12, 13)
        val checklist = QuickParser.parse(
            "خرید تجهیزات با چک‌لیست بررسی قیمت و گرفتن فاکتور فردا فوری",
            today, emptyList(), voice = true
        ).single()
        assertEquals("خرید تجهیزات", checklist.title)
        assertEquals(listOf("بررسی قیمت", "گرفتن فاکتور"), checklist.subtasks)
        assertEquals(today.plusDays(1), checklist.date)
        assertEquals("urgent", checklist.priority)

        val tagged = QuickParser.parse(
            "ارسال گزارش فروش با تگ مالی و حسابرسی برای فردا ساعت ۱۰ صبح",
            today, emptyList(), voice = true
        ).single()
        assertEquals("ارسال گزارش فروش", tagged.title)
        assertEquals(listOf("مالی", "حسابرسی"), tagged.tags)
        assertEquals(today.plusDays(1), tagged.date)
        assertEquals(LocalTime.of(10, 0), tagged.time)

        val labelWithBoth = QuickParser.parse(
            "طراحی پوستر با برچسب کمپین با آیتم‌های ایده‌پردازی و خروجی نهایی",
            today, emptyList(), voice = true
        ).single()
        assertEquals("طراحی پوستر", labelWithBoth.title)
        assertEquals(listOf("کمپین"), labelWithBoth.tags)
        assertEquals(listOf("ایده پردازی", "خروجی نهایی"), labelWithBoth.subtasks)
    }

    @Test fun conversationalCreationWrappersAreStrippedCleanly() {
        val today = LocalDate.of(2026, 12, 13)
        val wrapped = QuickParser.parse(
            "سلام یه کار بذار برای فردا که با علی تماس بگیرم",
            today, emptyList(), voice = true
        ).single()
        assertEquals(today.plusDays(1), wrapped.date)
        assertEquals("تماس با علی", wrapped.title)

        val reminded = QuickParser.parse(
            "می‌خوام یادم بندازی ساعت ۵ عصر قبض برق رو پرداخت کنم",
            today, emptyList(), voice = true
        ).single()
        assertEquals(LocalTime.of(17, 0), reminded.time)
        assertEquals("پرداخت قبض برق", reminded.title)

        val threeQuarters = QuickParser.parse(
            "سه ربع دیگه با علی تماس بگیرم",
            today, emptyList(), voice = true, now = LocalTime.of(10, 0)
        ).single()
        assertEquals(LocalTime.of(10, 45), threeQuarters.time)
        assertEquals("تماس با علی", threeQuarters.title)

        val reminderWrapper = QuickParser.parse(
            "یه یادآوری برای فردا ساعت ۱۰ صبح بذار با علی تماس بگیرم",
            today, emptyList(), voice = true
        ).single()
        assertEquals(today.plusDays(1), reminderWrapper.date)
        assertEquals(LocalTime.of(10, 0), reminderWrapper.time)
        assertEquals(0, reminderWrapper.reminder)
        assertEquals("تماس با علی", reminderWrapper.title)

        val noteWrapper = QuickParser.parse(
            "یادداشت کن پس‌فردا قبض آب رو پرداخت کنم",
            today, emptyList(), voice = true
        ).single()
        assertEquals(today.plusDays(2), noteWrapper.date)
        assertEquals("پرداخت قبض آب", noteWrapper.title)
    }
}
