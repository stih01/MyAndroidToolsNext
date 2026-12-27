package myandroidtools.next.core.ui.theme

import android.content.SharedPreferences
import android.content.res.Resources
import android.os.Build
import androidx.core.content.edit
import myandroidtools.next.core.ui.base.BaseActivity
import java.util.Locale

object LanguageUtils {
    // Кэш выбранной локали заполняется в MatApp.onCreate (синхронно, до включения
    // StrictMode), чтобы BaseActivity.onCreate не вызывал getDefaultSharedPreferences
    // на главном потоке — сам этот вызов даёт DiskReadViolation из-за внутреннего
    // ensurePrivateDirExists() -> File.exists().
    private var cachedLocale: Locale? = null

    fun cacheChoosedLocale(sharedPreferences: SharedPreferences) {
        cachedLocale = getChoosedLocale(sharedPreferences)
    }

    fun getCachedChoosedLocale(): Locale {
        return cachedLocale ?: Locale.getDefault()
    }

    fun getChoosedLanguage(sharedPreferences: SharedPreferences): Int {
        var language = sharedPreferences.getInt(BaseActivity.PREFERENCE_LANGUAGE, -1)


        if (language == 2) {
            language = 1
            sharedPreferences.edit { putInt(BaseActivity.PREFERENCE_LANGUAGE, 1) }
        }

        if (language < 0) {
            val usingEnglish = sharedPreferences.getBoolean(BaseActivity.PREFERENCE_ENGLISH, false)
            if (usingEnglish) {
                language = 0
                sharedPreferences.edit { remove(BaseActivity.PREFERENCE_ENGLISH) }
            } else {
                val locale: String = systemLocale?.language ?: ""
                language = if ("ru" == locale) {
                    1
                } else {
                    0
                }
            }
        }
        return language
    }

    fun getChoosedLocale(sharedPreferences: SharedPreferences): Locale {
        val language = getChoosedLanguage(sharedPreferences)
        return if (language == 1) {
            Locale("ru", "RU")
        } else {
            Locale.ENGLISH
        }
    }

    private val systemLocale: Locale?
        get() = Resources.getSystem().configuration.getLocales().get(0)
}