package myandroidtools.next

import android.os.Bundle
import myandroidtools.next.helper.ThemeHelper
import myandroidtools.next.helper.Utils
import myandroidtools.next.recyclerview.fragment.AppInfoForManageFragment2

class AppInfoActivity : BaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeHelper.getAppInfoThemeRes(Utils.isSystemNightMode(this)))

        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_app_info)

        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction().add(
                R.id.content,
                AppInfoForManageFragment2.newInstance(intent.extras)
            )
                .commit()
        }
    }
}
