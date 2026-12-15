package ir.projectmanager

import android.content.Context
import android.content.res.Configuration
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/** Read before creating channels, including cold starts from a broadcast. */
internal object UiLanguage {
    @Volatile var code = "en"
        private set
    val persian get() = code == "fa"
    private fun preferences(ctx: Context) = ctx.getSharedPreferences("interface", Context.MODE_PRIVATE)

    fun initialize(ctx: Context) {
        code = if (preferences(ctx).getString("language", "en") == "fa") "fa" else "en"
    }

    fun localized(base: Context): Context {
        // Override only language. Copying the entire current configuration would
        // also pin orientation, density and window bounds after a resize.
        val configuration = Configuration()
        configuration.setLocale(Locale.forLanguageTag(code))
        return base.createConfigurationContext(configuration)
    }

    fun apply(context: Context, language: String) {
        require(language == "en" || language == "fa")
        preferences(context).edit().putString("language",language).apply()
        code = language
        context.createAlertChannels()
        // A Room completion can resume off the UI thread. Never recreate from it.
        val activity = context as? MainActivity ?: return
        activity.runOnUiThread {
            if (!activity.isFinishing && !activity.isDestroyed) activity.recreate()
        }
    }
}

internal fun tr(en: String, fa: String) = if (UiLanguage.persian) fa else en

internal fun weekday(day: LocalDate) = tr(day.dayOfWeek.getDisplayName(TextStyle.FULL,Locale.ENGLISH),
    RelativeDates.days[day.dayOfWeek.value - 1])

// Only seed rows carry this marker. User names, including identical words, are data.
internal val Project.displayName: String get() = if (icon != "starter" || UiLanguage.persian) name else when (name) {
    "خانه" -> "Home"
    "شخصی" -> "Personal"
    "خرید" -> "Shopping"
    "کاری" -> "Work"
    else -> name
}

// The Persian parser emits language-independent results for both interface modes.
internal fun localizedWarnings(text: String) = if (UiLanguage.persian) text else text.split(" • ").joinToString(" • ") {
    when (it) {
        "پیشنهاد خودکار" -> "Suggested project"
        "زمان یا مخاطب را بررسی کنید" -> "Check the time or contact"
        "پروژه را انتخاب کنید" -> "Choose a project"
        "سکشن را انتخاب کنید" -> "Choose a section"
        "تاریخ را بررسی کنید" -> "Check the date"
        "تاریخ‌ها با هم سازگار نیستند؛ موعد را انتخاب کنید" -> "Conflicting dates. Choose a due date."
        "بیش از یک ساعت شنیده شد؛ موعد را بررسی کنید" -> "Multiple times detected. Check the due time."
        "ساعت را بررسی کنید" -> "Check the time"
        "برای یادآوری ساعت تعیین کنید" -> "Set a time for this reminder"
        "منظور امروز است؟" -> "Did you mean today?"
        "ساعت معتبر چیست؟" -> "Enter a valid time"
        "صبح یا شب؟" -> "AM or PM?"
        "کدام روز؟" -> "Which day?"
        "این تاریخ درست است؟" -> "Is this date correct?"
        "عنوان کار را بررسی کنید" -> "Check the task title"
        else -> it
    }
}
