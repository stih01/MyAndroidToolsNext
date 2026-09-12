package cn.wq.myandroidtoolspro

import android.os.Bundle
import cn.wq.myandroidtoolspro.helper.Utils
import cn.wq.myandroidtoolspro.recyclerview.fragment.AppInfoForManageFragment2

class AppInfoActivity : BaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        if (Utils.isSystemNightMode(this)) {
            setTheme(R.style.AppThemeDark_AppInfoTheme)
        } else {
            setTheme(R.style.AppTheme_AppInfoTheme)
        }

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
