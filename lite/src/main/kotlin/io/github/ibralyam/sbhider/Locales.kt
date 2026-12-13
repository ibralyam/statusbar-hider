package io.github.ibralyam.sbhider

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/** One language the screen can be shown in. [tag] is empty for "follow the system". */
internal class Lang(val tag: String, val nativeName: String)

/**
 * In-app language. The screen wraps its base context with the saved locale, which works on every
 * Android version without extra permissions. The names are written in their own language, so a
 * person can always find theirs.
 */
internal object Locales {

    val all: List<Lang> = listOf(
        Lang("", ""),
        Lang("en", "English"),
        Lang("in", "Bahasa Indonesia"),
        Lang("zh", "中文"),
        Lang("es", "Español"),
        Lang("ru", "Русский"),
        Lang("pt", "Português"),
        Lang("ar", "العربية"),
        Lang("hi", "हिन्दी"),
        Lang("ja", "日本語"),
    )

    fun wrap(base: Context): Context {
        val tag = try {
            base.getSharedPreferences("ui", Context.MODE_PRIVATE).getString("lang", "") ?: ""
        } catch (_: Throwable) {
            ""
        }
        if (tag.isEmpty()) return base
        return try {
            val locale = Locale(tag)
            Locale.setDefault(locale)
            val config = Configuration(base.resources.configuration)
            config.setLocale(locale)
            base.createConfigurationContext(config)
        } catch (_: Throwable) {
            base
        }
    }
}
