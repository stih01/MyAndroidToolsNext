package myandroidtools.next

import android.app.ActivityManager.TaskDescription
import android.os.Build
import android.os.Bundle
import android.os.StrictMode
import android.os.StrictMode.ThreadPolicy
import android.os.StrictMode.VmPolicy
import android.util.Log
import android.view.KeyEvent
import android.view.MenuItem
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.fragment.app.FragmentTransaction
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import myandroidtools.next.core.system.CrashReportHelper
import myandroidtools.next.core.ui.theme.ThemeHelper
import myandroidtools.next.core.ui.helper.ToolbarStyleHelper
import myandroidtools.next.core.ui.helper.UpdateStatusIndicator
import myandroidtools.next.core.system.UpdateCheckerHelper
import myandroidtools.next.feature.data.AppListForDataFragment
import myandroidtools.next.feature.apps.AppManageParentFragment
import myandroidtools.next.feature.components.ComponentParentFragment
import myandroidtools.next.feature.runtime.LogFragment
import myandroidtools.next.feature.runtime.ProcessFragment
import myandroidtools.next.feature.components.ReceiverParentFragment
import myandroidtools.next.core.ui.dialog.ReportDialogFragment
import myandroidtools.next.feature.runtime.UidFragment
import myandroidtools.next.core.ui.dialog.UpdateDialogFragment
import myandroidtools.next.feature.about.AboutFragment
import myandroidtools.next.feature.runtime.current.CurrentFragment
import myandroidtools.next.core.ui.navigation.DrawerMenu
import myandroidtools.next.core.ui.navigation.GridNavigationView
import java.io.File
import kotlin.concurrent.thread
import myandroidtools.next.core.ui.base.BaseActivity
import myandroidtools.next.core.data.DataFileHelper
import myandroidtools.next.core.privileges.RootUtil
import myandroidtools.next.core.ui.util.UiUtils

open class MainActivity : BaseActivity(), GridNavigationView.OnNavigationItemSelectedListener {
    private var mDrawerLayout: DrawerLayout? = null
    private var mNavigationView: GridNavigationView? = null
    private var mSavedMenuItemId = 0
    private var needKillSelf = false
    private var onBackListener: OnBackListener? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        val dark = UiUtils.isSystemNightMode(this)
        setTheme(ThemeHelper.getMainThemeRes(dark))

        super.onCreate(savedInstanceState)

        setContentView(R.layout.activity_main)
        val contentContainer = findViewById<View>(R.id.content_container)
        val statusBarSpacer = findViewById<View>(R.id.status_bar_inset)
        val content = findViewById<View>(R.id.content)
        UiUtils.applySystemBarInsets(
            activity = this,
            isDark = dark,
            rootView = contentContainer,
            statusBarSpacer = statusBarSpacer,
            headerContainer = null,
            contentContainer = content,
            handleIme = true,
            applyHorizontalPaddingToContent = false
        )

        mDrawerLayout = findViewById(R.id.drawer_layout)
        mNavigationView = findViewById(R.id.navigationView)
        mNavigationView!!.setNavigationItemSelectedListener(this)
        setupDrawerHeader()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (mDrawerLayout!!.isDrawerOpen(GravityCompat.START)) {
                    mDrawerLayout!!.closeDrawer(GravityCompat.START)
                    return
                }
                if (onBackListener != null) {
                    onBackListener!!.onBack()
                }
                // Temporarily disable this callback to allow the dispatcher's
                // default behavior (activity finish) to execute, then re-enable.
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
                isEnabled = true
            }
        })

        if (savedInstanceState == null) {
            val savedKey = MatApp.defaultPrefs.getString(PREF_LAST_NAV_SECTION, null)
            val startId = sectionIdFromKey(savedKey) ?: R.id.about
            mSavedMenuItemId = startId

            val intent = getIntent()
            val isRestart = intent != null && intent.getBooleanExtra("restart", false)
            if (savedKey == null && !isRestart) {
                mDrawerLayout!!.openDrawer(mNavigationView!!)
            }

            needKillSelf = intent != null && intent.getBooleanExtra("needKillSelf", false)
            mNavigationView!!.setCheckedItem(startId)
            changeContainerFragment(startId)
        } else {
            mSavedMenuItemId = savedInstanceState.getInt(NAV_ITEM_ID, R.id.about)
            mNavigationView!!.setCheckedItem(mSavedMenuItemId)
        }

        if (dark) {
            val description: TaskDescription?
            val color = ContextCompat.getColor(this, R.color.dark_black)
            val iconRes = ThemeHelper.getAppLogoRes(true)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                description = TaskDescription.Builder()
                    .setPrimaryColor(color)
                    .setIcon(iconRes)
                    .build()
            } else {
                @Suppress("DEPRECATION")
                description = TaskDescription(null, iconRes, color)
            }
            setTaskDescription(description)
        }

        if (BuildConfig.DEBUG) {
            StrictMode.setThreadPolicy(
                ThreadPolicy.Builder()
                    .detectAll().penaltyLog().build()
            )
            StrictMode.setVmPolicy(
                VmPolicy.Builder().detectAll
                    ().penaltyLog().build()
            )
        }

        if (savedInstanceState == null) {
            checkPendingCrashReport()
            checkForAppUpdateSilently()
        }
    }

    override fun onStop() {
        super.onStop()
        if (needKillSelf) {
            finish()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String?>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
    }

    override fun onNavigationItemSelected(item: DrawerMenu.MenuItem): Boolean {
        mDrawerLayout!!.closeDrawer(mNavigationView!!)
        val id = item.itemId
        item.isChecked = true
        sectionKeyFromId(id)?.let { key ->
            MatApp.defaultPrefs.edit().putString(PREF_LAST_NAV_SECTION, key).apply()
        }
        changeContainerFragment(id)
        mSavedMenuItemId = id
        return true
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (mSavedMenuItemId == R.id.logcat && keyCode == KeyEvent.KEYCODE_MENU) {
            if (mDrawerLayout!!.isDrawerOpen(mNavigationView!!)) {
                mDrawerLayout!!.closeDrawer(mNavigationView!!)
            } else {
                mDrawerLayout!!.openDrawer(mNavigationView!!)
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    public override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(NAV_ITEM_ID, mSavedMenuItemId)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            if (supportFragmentManager.backStackEntryCount == 0) {
                if (mDrawerLayout!!.isDrawerOpen(mNavigationView!!)) {
                    mDrawerLayout!!.closeDrawer(mNavigationView!!)
                } else mDrawerLayout!!.openDrawer(mNavigationView!!)
            } else {
                onBackPressedDispatcher.onBackPressed()
            }
        }
        return super.onOptionsItemSelected(item)
    }

    public override fun onDestroy() {
        super.onDestroy()
        // Удаление временных файлов выносим на фоновый поток: проверка exists() и
        // delete() обращаются к диску и на главном потоке дают StrictMode
        // DiskReadViolation (пути уже прогреты в кэш DataFileHelper в MatApp.onCreate).
        thread(start = true) {
            try {
                val tempDB = File(DataFileHelper.getTempDBPath(this))
                val tempDBwal = File(DataFileHelper.getTempDBWalPath(this))
                val tempDBshm = File("${DataFileHelper.getTempDBPath(this)}-shm")
                val tempSPrefs = File(DataFileHelper.getTempSPfrefsPath(this))
                if (tempDB.exists() && !tempDB.delete()) {
                    Log.w(TAG, "Failed to delete temp DB: $tempDB")
                }
                if (tempDBwal.exists() && !tempDBwal.delete()) {
                    Log.w(TAG, "Failed to delete temp DB WAL: $tempDBwal")
                }
                if (tempDBshm.exists() && !tempDBshm.delete()) {
                    Log.w(TAG, "Failed to delete temp DB SHM: $tempDBshm")
                }
                if (tempSPrefs.exists() && !tempSPrefs.delete()) {
                    Log.w(TAG, "Failed to delete temp shared prefs: $tempSPrefs")
                }
            } catch (_: Throwable) {
                // игнорируем — чистка временных файлов некритична
            }
        }
    }

    private fun setupDrawerHeader() {
        val header = mNavigationView?.getHeaderView() ?: return
        header.findViewById<TextView?>(R.id.drawer_version)?.text =
            getString(R.string.drawer_version_format, BuildConfig.VERSION_NAME)
        val drawerUpdateStatus = header.findViewById<ImageView?>(R.id.drawer_update_status)
        UpdateStatusIndicator.bind(
            view = drawerUpdateStatus,
            state = UpdateCheckerHelper.indicatorState.value,
            onHeader = true
        )
        val channelRow = header.findViewById<View?>(R.id.drawer_channel_row)
        val drawerBadge = header.findViewById<TextView?>(R.id.drawer_channel_badge)
        ToolbarStyleHelper.bindChannelTrigger(
            clickTarget = channelRow,
            badge = drawerBadge,
            trailingIconRes = R.drawable.ic_swap_vert_small
        )
        mDrawerLayout?.addDrawerListener(object : DrawerLayout.SimpleDrawerListener() {
            override fun onDrawerOpened(drawerView: View) {
                ToolbarStyleHelper.updateChannelBadge(drawerBadge, R.drawable.ic_swap_vert_small)
            }
        })
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    RootUtil.rootStateFlow.collect {
                        ToolbarStyleHelper.updateChannelBadge(drawerBadge, R.drawable.ic_swap_vert_small)
                    }
                }
                launch {
                    RootUtil.channelFlow.collect {
                        ToolbarStyleHelper.updateChannelBadge(drawerBadge, R.drawable.ic_swap_vert_small)
                    }
                }
                launch {
                    UpdateCheckerHelper.indicatorState.collect { state ->
                        UpdateStatusIndicator.bind(drawerUpdateStatus, state, onHeader = true)
                    }
                }
            }
        }
    }

    private fun changeContainerFragment(itemId: Int) {
        val f: Fragment?
        when (itemId) {
            R.id.service -> {
                f = ComponentParentFragment.newInstance(0)
            }

            R.id.receiver -> {
                f = ReceiverParentFragment()
            }

            R.id.activity -> {
                f = ComponentParentFragment.newInstance(2)
            }

            R.id.provider -> {
                f = ComponentParentFragment.newInstance(3)
            }

            R.id.preferece -> {
                f = AppListForDataFragment.newInstance(0)
            }

            R.id.database -> {
                f = AppListForDataFragment.newInstance(1)
            }

            R.id.process -> {
                f = ProcessFragment()
            }

            R.id.logcat -> {
                f = LogFragment()
            }

            R.id.uid -> {
                f = UidFragment()
            }

            R.id.current -> {
                f = CurrentFragment()
            }

            R.id.apps -> {
                f = AppManageParentFragment()
            }

            else -> {
                f = AboutFragment()
            }
        }
        supportFragmentManager.popBackStack(null, FragmentManager.POP_BACK_STACK_INCLUSIVE)
        val ft = supportFragmentManager.beginTransaction()
        ft.replace(R.id.content, f)
        ft.setTransition(FragmentTransaction.TRANSIT_NONE)
        ft.commit()
    }

    private fun checkPendingCrashReport() {
        lifecycleScope.launch {
            val reportText = CrashReportHelper.readPendingCrash(applicationContext) ?: return@launch
            if (!isFinishing && !isDestroyed && !supportFragmentManager.isStateSaved) {
                if (supportFragmentManager.findFragmentByTag(TAG_CRASH_DIALOG) == null) {
                    ReportDialogFragment.newCrashInstance(reportText)
                        .show(supportFragmentManager, TAG_CRASH_DIALOG)
                }
            }
        }
    }

    private fun checkForAppUpdateSilently() {
        if (!UpdateCheckerHelper.isConfigured()) return
        lifecycleScope.launch {
            try {
                val result = UpdateCheckerHelper.checkForUpdate(applicationContext, manual = false)
                if (result is UpdateCheckerHelper.UpdateCheckResult.UpdateAvailable &&
                    !isFinishing && !isDestroyed && !supportFragmentManager.isStateSaved
                ) {
                    val crashShown = supportFragmentManager.findFragmentByTag(TAG_CRASH_DIALOG) != null
                    val updateShown = supportFragmentManager.findFragmentByTag(TAG_UPDATE_DIALOG) != null
                    if (!crashShown && !updateShown) {
                        val changelog = result.info.localizedChangelog(this@MainActivity)
                        UpdateDialogFragment.newInstance(result.info, changelog)
                            .show(supportFragmentManager, TAG_UPDATE_DIALOG)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Silent update check failed", e)
            }
        }
    }

    fun addOnBackListener(l: OnBackListener?) {
        onBackListener = l
    }

    fun removeOnBackListener() {
        onBackListener = null
    }

    interface OnBackListener {
        fun onBack()
    }

    private fun sectionKeyFromId(itemId: Int): String? =
        NAV_SECTIONS.entries.firstOrNull { it.value == itemId }?.key

    private fun sectionIdFromKey(key: String?): Int? =
        if (key == null) null else NAV_SECTIONS[key]

    companion object {
        private const val TAG = "MainActivity"
        private const val NAV_ITEM_ID = "navItemId"
        private const val PREF_LAST_NAV_SECTION = "last_nav_section"
        private const val TAG_CRASH_DIALOG = "crash_report_dialog"
        private const val TAG_UPDATE_DIALOG = "update_available_dialog"

        private val NAV_SECTIONS = mapOf(
            "service" to R.id.service,
            "receiver" to R.id.receiver,
            "activity" to R.id.activity,
            "provider" to R.id.provider,
            "preference" to R.id.preferece,
            "database" to R.id.database,
            "process" to R.id.process,
            "logcat" to R.id.logcat,
            "uid" to R.id.uid,
            "current" to R.id.current,
            "apps" to R.id.apps,
            "about" to R.id.about
        )
    }
}
