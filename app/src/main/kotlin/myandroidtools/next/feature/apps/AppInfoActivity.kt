package myandroidtools.next.feature.apps

import android.os.Bundle
import android.view.View
import myandroidtools.next.core.ui.theme.ThemeHelper
import myandroidtools.next.core.ui.base.BaseActivity
import myandroidtools.next.R
import myandroidtools.next.core.ui.theme.UiUtils

class AppInfoActivity : BaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        val isDark = UiUtils.isSystemNightMode(this)
        setTheme(ThemeHelper.getAppInfoThemeRes(isDark))

        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_app_info)

        val rootView = findViewById<View>(R.id.app_info_root)
        val statusBarSpacer = findViewById<View>(R.id.status_bar_inset)
        val content = findViewById<View>(R.id.content)
        UiUtils.applySystemBarInsets(
            activity = this,
            isDark = isDark,
            rootView = rootView,
            statusBarSpacer = statusBarSpacer,
            headerContainer = null,
            contentContainer = content,
            applyHorizontalPaddingToContent = false
        )

        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction().add(
                R.id.content,
                AppInfoForManageFragment.newInstance(intent.extras)
            )
                .commit()
        }
    }
}
