package cn.wq.myandroidtoolspro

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
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.fragment.app.FragmentTransaction
import cn.wq.myandroidtoolspro.helper.ToolbarStyleHelper
import cn.wq.myandroidtoolspro.helper.Utils
import cn.wq.myandroidtoolspro.recyclerview.fragment.AppListForDataFragment
import cn.wq.myandroidtoolspro.recyclerview.fragment.AppManageParentFragment
import cn.wq.myandroidtoolspro.recyclerview.fragment.ComponentParentFragment
import cn.wq.myandroidtoolspro.recyclerview.fragment.LogFragment
import cn.wq.myandroidtoolspro.recyclerview.fragment.ProcessFragment
import cn.wq.myandroidtoolspro.recyclerview.fragment.ReceiverParentFragment
import cn.wq.myandroidtoolspro.recyclerview.fragment.UidFragment
import cn.wq.myandroidtoolspro.recyclerview.fragment.about.AboutFragment
import cn.wq.myandroidtoolspro.recyclerview.fragment.current.CurrentFragment
import cn.wq.navigationview.DrawerMenu
import cn.wq.navigationview.GridNavigationView
import java.io.File
import kotlin.concurrent.thread

open class MainActivity : BaseActivity(), GridNavigationView.OnNavigationItemSelectedListener {
    private var mDrawerLayout: DrawerLayout? = null
    private var mNavigationView: GridNavigationView? = null
    private var mSavedMenuItemId = 0
    private var needKillSelf = false
    private var onBackListener: OnBackListener? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        val dark = Utils.isSystemNightMode(this)
        if (dark) {
            setTheme(R.style.AppThemeDark)
        } else {
            setTheme(R.style.AppTheme)
        }

        super.onCreate(savedInstanceState)

        setContentView(R.layout.activity_main)

        mDrawerLayout = findViewById(R.id.drawer_layout)
        mDrawerLayout!!.setStatusBarBackgroundColor(
            Utils.getColorFromAttr(this, R.attr.matHeaderGradStartColor)
        )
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
            mSavedMenuItemId = R.id.about

            val intent = getIntent()
            if (intent == null || !intent.getBooleanExtra("restart", false)) {
                mDrawerLayout!!.openDrawer(mNavigationView!!)
            }

            needKillSelf = intent != null && intent.getBooleanExtra("needKillSelf", false)
            changeContainerFragment(R.id.about)
        } else {
            mSavedMenuItemId = savedInstanceState.getInt(NAV_ITEM_ID, R.id.about)
        }

        if (dark) {
            val description: TaskDescription?
            val color = ContextCompat.getColor(this, R.color.dark_black)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                description = TaskDescription.Builder()
                    .setPrimaryColor(color)
                    .setIcon(R.mipmap.ic_launcher_dark)
                    .build()
            } else {
                @Suppress("DEPRECATION")
                description = TaskDescription(null, R.mipmap.ic_launcher_dark, color)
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
        // DiskReadViolation (пути уже прогреты в кэш Utils в MatApp.onCreate).
        thread(start = true) {
            try {
                val tempDB = File(Utils.getTempDBPath(this))
                val tempDBwal = File(Utils.getTempDBWalPath(this))
                val tempSPrefs = File(Utils.getTempSPfrefsPath(this))
                if (tempDB.exists() && !tempDB.delete()) {
                    Log.w(TAG, "Failed to delete temp DB: $tempDB")
                }
                if (tempDBwal.exists() && !tempDBwal.delete()) {
                    Log.w(TAG, "Failed to delete temp DB WAL: $tempDBwal")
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

    fun addOnBackListener(l: OnBackListener?) {
        onBackListener = l
    }

    fun removeOnBackListener() {
        onBackListener = null
    }

    interface OnBackListener {
        fun onBack()
    }

    companion object {
        private const val TAG = "MainActivity"
        private const val NAV_ITEM_ID = "navItemId"
    }
}
