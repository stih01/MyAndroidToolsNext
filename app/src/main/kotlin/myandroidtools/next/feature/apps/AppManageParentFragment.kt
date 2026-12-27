package myandroidtools.next.feature.apps

import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.database.sqlite.transaction
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentPagerAdapter
import androidx.lifecycle.lifecycleScope
import androidx.viewpager.widget.ViewPager
import androidx.viewpager.widget.ViewPager.OnPageChangeListener
import myandroidtools.next.R
import myandroidtools.next.core.data.DBHelper.Companion.getInstance
import myandroidtools.next.core.ui.theme.SoftTabBar
import myandroidtools.next.core.ui.theme.TabStyleHelper
import myandroidtools.next.feature.apps.AppForManageRecyclerFragment.Companion.newInstance
import myandroidtools.next.core.ui.base.BaseFragment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import myandroidtools.next.core.privileges.RootUtil
import myandroidtools.next.core.privileges.ShizukuUtil
import myandroidtools.next.feature.components.ComponentInspector

class AppManageParentFragment : BaseFragment() {
    private val TAG = "AppManageParentFragment"
    private var mContext: Context? = null
    private var mDataLoaded = false
    private var mReloading = false
    private var mPendingReload = false
    private var mReceiverRegistered = false
    private var mViewPager: ViewPager? = null
    private val mPackageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            requestReloadCache()
        }
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        mContext = context
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        initActionbar(0, getString(R.string.title_apps))

        registerPackageReceiver()
        reloadCache()
    }

    private fun registerPackageReceiver() {
        if (mReceiverRegistered || mContext == null) {
            return
        }
        val filter = IntentFilter()
        // ACTION_PACKAGE_CHANGED приходит при изменении состояния пакета извне:
        // pm disable-user/enable через adb, «Отключить» в системных настройках.
        // SUSPENDED/UNSUSPENDED — заморозка через pm suspend (API 29+).
        // ACTION_PACKAGE_REMOVED — полное удаление обычных приложений через
        // системный диалог (мы запускаем его через ACTION_DELETE). По нему
        // обновляем списки сразу после удаления.
        filter.addAction(Intent.ACTION_PACKAGE_ADDED)
        filter.addAction(Intent.ACTION_PACKAGE_CHANGED)
        filter.addAction(Intent.ACTION_PACKAGES_SUSPENDED)
        filter.addAction(Intent.ACTION_PACKAGES_UNSUSPENDED)
        filter.addAction(Intent.ACTION_PACKAGE_REMOVED)
        filter.addDataScheme("package")
        ContextCompat.registerReceiver(
            mContext!!, mPackageReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED
        )
        mReceiverRegistered = true
    }

    private fun unregisterPackageReceiver() {
        if (!mReceiverRegistered) {
            return
        }
        mReceiverRegistered = false
        try {
            mContext?.unregisterReceiver(mPackageReceiver)
        } catch (_: Exception) {
        }
    }

    internal fun requestReloadCache() {
        if (mReloading) {
            mPendingReload = true
        } else {
            reloadCache()
        }
    }

    // Пересобирает кэш app_manage из PackageManager. Вызывается при создании
    // экрана и при системных событиях включения/отключения/установки пакетов,
    // чтобы списки «Включённые»/«Отключённые» не требовали повторного входа.
    private fun reloadCache() {
        if (mReloading || mContext == null) {
            return
        }
        mReloading = true
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val appContext = mContext?.applicationContext ?: return@withContext
                    val pm = appContext.packageManager
                    val aInfos = pm.getInstalledApplications(0)

                    // Множество установленных пакетов: pm list packages -u выводит
                    // и установленные тоже, поэтому импорт удалённых для пользователя
                    // делается вычитанием этого множества из вывода -u.
                    val installedNames = HashSet<String>()
                    for (aInfo in aInfos) {
                        installedNames.add(aInfo.packageName)
                    }

                    val db = getInstance(appContext).writableDatabase
                    db.transaction {
                        delete("app_manage", null, null)
                        for (aInfo in aInfos) {
                            ensureActive()   // проверка отмены корутины (аналог observer.isDisposed)
                            val file = File(aInfo.sourceDir)
                            if (!file.exists()) {
                                continue
                            }
                            val cv = ContentValues()
                            cv.put("packageName", aInfo.packageName)
                            cv.put("appName", ComponentInspector.getAppLabel(pm, aInfo))
                            cv.put("sourcePath", aInfo.sourceDir)
                            cv.put("time", file.lastModified())
                            cv.put(
                                "enabled",
                                pm.getApplicationEnabledSetting(aInfo.packageName) <= PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                            )
                            insert("app_manage", null, cv)
                        }
                        // Синхронизируем «корзину» удалённых с фактическим
                        // состоянием PackageManager (см. importSoftUninstalledPackages).
                        importSoftUninstalledPackages(appContext, this, pm, installedNames)
                    }
                }
                // onComplete: выполняется на главном потоке после успешного withContext
                mReloading = false
                mDataLoaded = true
                val pager = mViewPager ?: return@launch
                selectChildFragment(pager.currentItem)
                if (mPendingReload) {
                    mPendingReload = false
                    reloadCache()
                }
            } catch (e: CancellationException) {
                mReloading = false
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "load apps error", e)
                mReloading = false
                if (mPendingReload) {
                    mPendingReload = false
                    reloadCache()
                }
            }
        }
    }

    // Синхронизирует таблицу uninstalled с PackageManager: убирает записи о
    // вернувшихся в систему пакетах и добавляет пакеты,
    // удалённые для пользователя 0 через pm uninstall --user 0, но физически
    // оставшиеся в системе — они восстанавливаются через pm install-existing.
    // Вызывается внутри транзакции пересборки app_manage.
    private fun importSoftUninstalledPackages(
        appContext: Context,
        db: SQLiteDatabase,
        pm: PackageManager,
        installedNames: Set<String>
    ) {
        // Пакет снова установлен — запись в «корзине» больше не нужна:
        // мягко удалённые (pm uninstall --user 0) пакеты восстанавливаются
        // через pm install-existing и исчезают из списка автоматически.
        db.delete(
            "uninstalled",
            "packageName IN (SELECT packageName FROM app_manage)",
            null
        )

        val out: List<String?> = if (RootUtil.isPmByShizuku(appContext)) {
            if (ShizukuUtil.isAuthorisedSync()) {
                ShizukuUtil.runShizukuCommandForFullResult("pm list packages -u")
                    ?.takeIf { it.exitCode == 0 }
                    ?.out
                    ?: return
            } else {
                return
            }
        } else {
            RootUtil.runRootCommandForResult("pm list packages -u") ?: return
        }
        for (line in out) {
            if (line == null || !line.startsWith("package:")) {
                continue
            }
            val pkg = line.substring("package:".length).trim()
            // -u выводит и установленные пакеты — берём только те,
            // которых нет в списке установленных (удалённые для юзера,
            // но физически оставшиеся в системе).
            if (pkg.isEmpty() || installedNames.contains(pkg)) {
                continue
            }
            val cv = ContentValues()
            cv.put("packageName", pkg)
            try {
                val aInfo = pm.getApplicationInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES)
                cv.put("appName", aInfo.loadLabel(pm).toString())
            } catch (_: PackageManager.NameNotFoundException) {
                cv.put("appName", pkg)
            }
            db.insertWithOnConflict("uninstalled", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
        }
    }

    override fun onDestroyView() {
        // Разрываем связь fragment -> mViewPager -> уничтоженное View,
        // иначе откреплённый ViewPager (через mParent -> root LinearLayout)
        // продолжал бы удерживаться полем фрагмента после onDestroyView.
        unregisterPackageReceiver()
        mViewPager = null
        mReloading = false
        mPendingReload = false
        super.onDestroyView()
    }

    override fun onDetach() {
        mContext = null
        super.onDetach()
    }

    private fun initViews(rootView: View) {
        mViewPager = rootView.findViewById(R.id.view_pager)
        mViewPager!!.setAdapter(MyPagerAdapter(this@AppManageParentFragment))
        mViewPager!!.setOffscreenPageLimit(2)
        mViewPager!!.addOnPageChangeListener(object : OnPageChangeListener {
            override fun onPageScrolled(
                position: Int,
                positionOffset: Float,
                positionOffsetPixels: Int
            ) {
            }

            override fun onPageSelected(position: Int) {
                selectChildFragment(position)
            }

            override fun onPageScrollStateChanged(state: Int) {
            }
        })

        val tabLayout = rootView.findViewById<SoftTabBar>(R.id.tab_layout)
        tabLayout.setupWithViewPager(mViewPager)
        TabStyleHelper.applySoftTint(tabLayout, this, forceScrollable = true)
    }

    private fun selectChildFragment(position: Int) {
        if (!mDataLoaded) {
            return
        }
        val pager = mViewPager ?: return
        val f =
            getChildFragmentManager().findFragmentByTag("android:switcher:" + pager.id + ":" + position)
        if (f is FragmentSelectListener) {
            (f as FragmentSelectListener).onSelected()
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val rootView = inflater.inflate(R.layout.fragment_component_parent, container, false)
        initViews(rootView)
        return rootView
    }

    interface FragmentSelectListener {
        fun onSelected()
    }

    private class MyPagerAdapter(fragment: Fragment) : FragmentPagerAdapter(
        fragment.getChildFragmentManager(),
        BEHAVIOR_RESUME_ONLY_CURRENT_FRAGMENT
    ) {
        private val titles: Array<String?> = fragment.resources.getStringArray(
            R.array.app_manage_title
        )

        override fun getItem(position: Int): Fragment {
            return when (position) {
                0 -> newInstance(false)
                1 -> newInstance(true)
                else -> UninstalledRecyclerListFragment()
            }
        }

        override fun getCount(): Int {
            return titles.size
        }

        override fun getPageTitle(position: Int): CharSequence? {
            return titles[position]
        }
    }
}
