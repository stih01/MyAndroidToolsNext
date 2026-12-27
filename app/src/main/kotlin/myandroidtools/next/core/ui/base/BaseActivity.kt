package myandroidtools.next.core.ui.base

import android.os.Bundle
import android.view.Menu
import androidx.appcompat.app.AppCompatActivity
import myandroidtools.next.core.ui.theme.LanguageUtils
import myandroidtools.next.core.ui.theme.ToolbarStyleHelper
import myandroidtools.next.MatApp

open class BaseActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Локаль берём только из in-memory кэша (заполняется в MatApp.onCreate).
        // Любой вызов getDefaultSharedPreferences здесь даёт DiskReadViolation.
        val locale = LanguageUtils.getCachedChoosedLocale()

        val resources = baseContext.resources
        val cfg = resources.configuration
        cfg.locale = locale
        resources.updateConfiguration(cfg, resources.displayMetrics)
        super.onCreate(savedInstanceState)
    }

    override fun onPrepareOptionsMenu(menu: Menu?): Boolean {
        val result = super.onPrepareOptionsMenu(menu)
        ToolbarStyleHelper.tintMenu(menu, this)
        return result
    }


    companion object {
        const val PREFERENCE_ENGLISH: String = "english"
        const val PREFERENCE_LANGUAGE: String = "language"
        const val PREFERENCE_PM_CHANNER: String = "pm_channel"

        const val PM_CHANNEL_ROOT_COMMAND: Int = 0
        const val PM_CHANNEL_SHIZUKU: Int = 1
        const val PM_CHANNEL_IFW: Int = 2
    }
}