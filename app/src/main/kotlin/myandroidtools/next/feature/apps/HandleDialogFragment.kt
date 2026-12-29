package myandroidtools.next.feature.apps

import android.app.Activity
import android.app.Dialog
import android.app.usage.StorageStatsManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.storage.StorageManager
import android.provider.Settings
import android.text.format.Formatter
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.database.sqlite.transaction
import androidx.core.net.toUri
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentTransaction
import androidx.lifecycle.lifecycleScope
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.topjohnwu.superuser.Shell
import myandroidtools.next.R
import myandroidtools.next.core.system.ApkIconLoader
import myandroidtools.next.core.data.DBHelper.Companion.getInstance
import myandroidtools.next.core.privileges.ShizukuUtil
import myandroidtools.next.core.ui.theme.UiUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.io.File
import java.lang.ref.WeakReference
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import myandroidtools.next.core.privileges.RootUtil

class HandleDialogFragment : DialogFragment() {
    private val mIconLoader = ApkIconLoader.instance
    private var isDisabled = false
    private var packageNameString: String? = null
    private var labelString: String? = null
    private var mContext: Context? = null
    private var sourceDir: String? = null
    private var isSystemApp: Boolean? = null
    private var cachedLaunchIntent: Intent? = null
    private var dataTv: TextView? = null
    private var cacheTv: TextView? = null
    private var apkPath: TextView? = null
    private var packageNameTitle: TextView? = null
    private var version: TextView? = null
    private var disableBtn: Button? = null
    private var openBtn: Button? = null
    private var uninstallBtn: Button? = null
    private var clearDataBtn: Button? = null
    private var clearCacheBtn: Button? = null
    private var storageParent: View? = null
    private var isClearingData = false
    private var isClearingCache = false
    private var isDisabling = false
    private var isUninstalling = false

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        mContext = requireContext()

        val args = requireArguments()
        packageNameString = args.getString("packageName")
        isDisabled = args.getBoolean("isDisabled")
        labelString = args.getString("label")

        val inflater = getLayoutInflater()
        val dialog_title = inflater.inflate(R.layout.dialog_app_manage_handle_title, null)
        val dialog_content = inflater.inflate(R.layout.dialog_app_manage_handle, null)

        val icon = dialog_title.findViewById<ImageView?>(R.id.icon)
        val label = dialog_title.findViewById<TextView>(R.id.label)
        version = dialog_title.findViewById(R.id.version)
        val info = dialog_title.findViewById<ImageView>(R.id.info)
        val last_update_time = dialog_content.findViewById<TextView>(R.id.last_update_time)
        val packageName = dialog_content.findViewById<TextView>(R.id.package_name)
        apkPath = dialog_content.findViewById(R.id.apk_path)
        packageNameTitle = dialog_content.findViewById(R.id.package_name_title)
        dialog_content.findViewById<View>(R.id.package_container).setOnClickListener {
            copyToClipboard(packageName.text)
        }
        dialog_content.findViewById<View>(R.id.apk_path_container).setOnClickListener {
            copyToClipboard(apkPath?.text)
        }

        val appContext = mContext!!.applicationContext
        mIconLoader.load(appContext, packageNameString, icon)

        val pkg = packageNameString
        if (!pkg.isNullOrBlank()) {
            launchLoadPkgInfo(WeakReference(this), lifecycleScope, appContext, pkg, isDisabled)
        }

        label.text = labelString
        packageName.text = packageNameString
        last_update_time.text = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(
            Date(args.getLong("time"))
        )

        info.setOnClickListener { _: View? ->
            toAppDetailInSystemSettings(
                packageNameString
            )
        }

        configureInitialActionButtons(dialog_content)

        dataTv = dialog_content.findViewById(R.id.data_size)
        cacheTv = dialog_content.findViewById(R.id.cache_size)
        storageParent = dialog_content.findViewById(R.id.storage_parent)
        clearDataBtn = dialog_content.findViewById(R.id.clear_data)
        clearCacheBtn = dialog_content.findViewById(R.id.clear_cache)

        loadUsageDataForO(lifecycleScope)



        return AlertDialog.Builder(mContext!!)
            .setCustomTitle(dialog_title)
            .setView(dialog_content)
            .create()
    }

    override fun onDestroyView() {
        dataTv = null
        cacheTv = null
        apkPath = null
        packageNameTitle = null
        version = null
        disableBtn = null
        openBtn = null
        uninstallBtn = null
        clearDataBtn = null
        clearCacheBtn = null
        storageParent = null
        super.onDestroyView()
    }

    override fun onDetach() {
        mContext = null
        super.onDetach()
    }

    private fun applyPkgInfo(pkgInfo: PkgInfo) {
        apkPath?.text = pkgInfo.sourceDir
        sourceDir = pkgInfo.sourceDir
        isSystemApp = pkgInfo.isSystem
        cachedLaunchIntent = pkgInfo.launchIntent
        if (pkgInfo.isSystem) {
            packageNameTitle?.setText(R.string.package_name_system)
        } else {
            packageNameTitle?.setText(R.string.package_name_third_party)
        }
        version?.text = pkgInfo.version
        updateOpenButton(pkgInfo.canLaunch)
    }

    private fun loadUsageDataForO(scope: CoroutineScope) {
        val appContext = mContext?.applicationContext ?: return
        val pkg = packageNameString ?: return
        launchLoadUsageStats(WeakReference(this), scope, appContext, pkg)
    }

    private fun configureInitialActionButtons(dialogContent: View) {
        val disableButton = dialogContent.findViewById<Button>(R.id.disable)
        val allInfos = dialogContent.findViewById<Button>(R.id.all_infos)
        val uninstallButton = dialogContent.findViewById<Button>(R.id.uninstall)
        val openButton = dialogContent.findViewById<Button>(R.id.open)

        disableBtn = disableButton
        uninstallBtn = uninstallButton
        openBtn = openButton

        disableButton.setText(if (isDisabled) R.string.enable else R.string.disable)
        disableButton.setOnClickListener { _: View? -> confirmAndDisable(open = false) }
        allInfos.setOnClickListener { _: View? -> openAllInfo() }
        uninstallButton.setOnClickListener { _: View? -> handleUninstallClick() }
        openButton.setOnClickListener { _: View? ->
            if (isDisabled) {
                confirmAndDisable(open = true)
            } else {
                launchPackage()
            }
        }
    }

    private fun updateOpenButton(canLaunch: Boolean) {
        setActionButtonEnabled(openBtn, canLaunch && !isDisabling)
        if (!canLaunch) {
            openBtn?.setOnClickListener(null)
        }
    }

    private fun launchPackage() {
        val pkg = packageNameString?.takeIf { it.isNotBlank() } ?: return
        val hostActivity = activity ?: return
        val appContext = hostActivity.applicationContext
        try {
            val startIntent = cachedLaunchIntent
                ?: appContext.packageManager.getLaunchIntentForPackage(pkg)
            if (startIntent == null) {
                setActionButtonEnabled(openBtn, false)
                UiUtils.showToast(appContext, R.string.operation_failed)
                return
            }
            hostActivity.startActivity(startIntent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start package $pkg", e)
            UiUtils.showToast(appContext, R.string.operation_failed)
        }
    }

    private fun openAllInfo() {
        val appActivity = activity as? AppCompatActivity ?: return
        val fm = appActivity.supportFragmentManager
        if (appActivity.isFinishing || appActivity.isDestroyed || fm.isStateSaved) {
            return
        }

        val target = targetFragment
        if (target is AppForManageRecyclerFragment) {
            target.clearSearchViewFocus()
        }

        dismissAllowingStateLoss()

        val args1 = Bundle().apply {
            putString("packageName", packageNameString)
            putString("title", labelString)
            putBoolean("part", true)
        }

        val fragment = AppInfoForManageFragment.newInstance(args1)
        fm.beginTransaction()
            .replace(R.id.content, fragment)
            .setTransition(FragmentTransaction.TRANSIT_NONE)
            .addToBackStack(null)
            .commit()
    }

    private fun handleUninstallClick() {
        if (isUninstalling || isDisabling) return
        val pkg = packageNameString?.takeIf { it.isNotBlank() } ?: return
        val appContext = mContext?.applicationContext ?: return

        val knownSystem = isSystemApp
        if (knownSystem != null) {
            dispatchUninstall(pkg, knownSystem, appContext)
            return
        }

        // Если метаданные пакета ещё не успели догрузиться, определяем тип
        // на фоне, чтобы системный пакет не ушёл по ошибке в ACTION_DELETE.
        launchLoadPkgInfoForUninstall(
            WeakReference(this),
            lifecycleScope,
            appContext,
            pkg,
            isDisabled
        )
    }

    private fun onPkgInfoLoadedForUninstall(pkgInfo: PkgInfo, pkg: String, appContext: Context) {
        sourceDir = pkgInfo.sourceDir
        isSystemApp = pkgInfo.isSystem
        cachedLaunchIntent = pkgInfo.launchIntent
        dispatchUninstall(pkg, pkgInfo.isSystem, appContext)
    }

    private fun dispatchUninstall(pkg: String, isSystem: Boolean, appContext: Context) {
        val dir = sourceDir
        val treatAsSystem = isSystem || (dir != null && !dir.startsWith("/data/app"))
        Log.d(TAG, "Uninstall clicked: package=$pkg, isSystem=$isSystem, sourceDir=$dir")
        if (treatAsSystem) {
            // Системное (в т.ч. обновлённое в /data/app) приложение: через ACTION_DELETE
            // удалятся только обновления, поэтому предлагаем удаление для пользователя.
            showUninstallModeDialog()
            return
        }

        // Обычное приложение (из /data/app): удаляем полностью через
        // системный диалог удаления Android (ACTION_DELETE).
        val hostActivity = activity ?: return
        val deleteIntent = Intent(Intent.ACTION_DELETE, "package:$pkg".toUri())
        if (deleteIntent.resolveActivity(appContext.packageManager) == null) {
            UiUtils.showToast(appContext, R.string.operation_failed)
            return
        }
        try {
            Log.d(TAG, "Starting ACTION_DELETE for $pkg")
            // Закрываем наш диалог перед открытием системного окна удаления,
            // иначе системный диалог может отображаться за нашим и быть невидимым.
            dismissAllowingStateLoss()
            hostActivity.startActivity(deleteIntent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start uninstall dialog for $pkg", e)
            UiUtils.showToast(appContext, R.string.operation_failed)
        }
    }

    private fun toAppDetailInSystemSettings(packageName: String?) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
        val uri = ("package:$packageName").toUri()
        intent.setData(uri)
        startActivity(intent)
    }

    // Показываем подтверждение удаления системного приложения
    // (pm uninstall --user $userId). APK из системного раздела физически
    // не удаляется (SELinux/dm-verity) — он лишь скрывается для пользователя.
    private fun showUninstallModeDialog() {
        val ctx = mContext ?: return
        val pkg = packageNameString?.takeIf { it.isNotBlank() } ?: return
        val label = labelString?.takeIf { it.isNotBlank() } ?: pkg
        AlertDialog.Builder(ctx)
            .setTitle(R.string.uninstall_system_title)
            .setMessage(getString(R.string.uninstall_system_message, label, pkg))
            .setPositiveButton(R.string.uninstall_mode_confirm) { _, _ -> uninstall() }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun uninstall() {
        if (isUninstalling || isDisabling) return
        val pkg = packageNameString?.takeIf { it.isNotBlank() } ?: return
        val appContext = mContext?.applicationContext ?: return

        isUninstalling = true
        setActionButtonEnabled(uninstallBtn, false)
        val useShizuku = RootUtil.isPmByShizuku(appContext)
        val userId = Process.myUid() / 100_000
        Log.d(TAG, "uninstall: старт для $pkg (user=$userId, shizuku=$useShizuku)")

        launchUninstall(
            WeakReference(this),
            lifecycleScope,
            appContext,
            pkg,
            labelString,
            sourceDir,
            useShizuku,
            userId
        )
    }

    private fun onUninstallFinished(success: Boolean) {
        if (success) {
            if (isAdded) {
                targetFragment?.onActivityResult(0, Activity.RESULT_FIRST_USER, null)
                dismissAllowingStateLoss()
            }
        } else if (isAdded) {
            setActionButtonEnabled(uninstallBtn, true)
        }
    }

    private fun confirmAndDisable(open: Boolean) {
        if (isDisabling || isUninstalling) return
        val ctx = mContext ?: return
        val pkg = packageNameString?.takeIf { it.isNotBlank() } ?: return
        if (!isDisabled && pkg == ctx.applicationContext.packageName) {
            val label = labelString?.takeIf { it.isNotBlank() } ?: pkg
            AlertDialog.Builder(ctx)
                .setTitle(R.string.disable_self_confirm_title)
                .setMessage(getString(R.string.disable_self_confirm_message, label, pkg))
                .setPositiveButton(R.string.disable) { _, _ -> handleDisable(open) }
                .setNegativeButton(R.string.cancel, null)
                .show()
            return
        }
        handleDisable(open)
    }

    private fun handleDisable(open: Boolean) {
        if (isDisabling || isUninstalling) return
        val pkg = packageNameString?.takeIf { it.isNotBlank() } ?: return
        val appContext = mContext?.applicationContext ?: return

        isDisabling = true
        setActionButtonEnabled(disableBtn, false)
        if (open) {
            setActionButtonEnabled(openBtn, false)
        }
        val useShizuku = RootUtil.isPmByShizuku(appContext)
        val userId = Process.myUid() / 100_000
        Log.d(
            TAG,
            "handleDisable: pkg=$pkg, isDisabled=$isDisabled, open=$open, user=$userId, shizuku=$useShizuku"
        )

        launchDisable(
            WeakReference(this),
            lifecycleScope,
            appContext,
            pkg,
            isDisabled,
            open,
            useShizuku,
            userId
        )
    }

    private fun onDisableFinished(
        appContext: Context,
        pkg: String,
        wasDisabled: Boolean,
        open: Boolean,
        success: Boolean
    ) {
        if (!isAdded) {
            if (success && wasDisabled && open) {
                startLaunchActivitySafely(appContext, pkg)
            }
            return
        }
        if (success) {
            val target = targetFragment
            if (target != null) {
                val data = if (wasDisabled && open) {
                    Intent().apply {
                        putExtra("isDisabled", true)
                        putExtra("packageName", pkg)
                    }
                } else {
                    null
                }
                target.onActivityResult(0, Activity.RESULT_OK, data)
            } else if (wasDisabled && open) {
                startLaunchActivitySafely(appContext, pkg)
            }
            dismissAllowingStateLoss()
        } else {
            setActionButtonEnabled(disableBtn, true)
            if (open) {
                setActionButtonEnabled(openBtn, true)
            }
        }
    }

    private fun showClearDataConfirmDialog() {
        val ctx = mContext ?: return
        val pkg = packageNameString?.takeIf { it.isNotBlank() } ?: return
        if (isClearingData) return

        val label = labelString?.takeIf { it.isNotBlank() } ?: pkg
        val messageRes = if (pkg == ctx.applicationContext.packageName) {
            R.string.clear_data_self_confirm_message
        } else {
            R.string.clear_data_confirm_message
        }
        AlertDialog.Builder(ctx)
            .setTitle(R.string.clear_data_confirm_title)
            .setMessage(getString(messageRes, label, pkg))
            .setPositiveButton(R.string.clear_data) { _, _ -> clearData() }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun clearData() {
        val pkg = packageNameString?.takeIf { it.isNotBlank() } ?: return
        val appContext = mContext?.applicationContext ?: return
        if (isClearingData) return

        isClearingData = true
        setActionButtonEnabled(clearDataBtn, false)
        val useShizuku = RootUtil.isPmByShizuku(appContext)
        val userId = Process.myUid() / 100_000
        Log.d(TAG, "clearData: начало операции для пакета $pkg (user=$userId, shizuku=$useShizuku)")

        launchClearData(WeakReference(this), lifecycleScope, appContext, pkg, useShizuku, userId)
    }

    private fun clearCache() {
        val pkg = packageNameString?.takeIf { it.isNotBlank() } ?: return
        val appContext = mContext?.applicationContext ?: return
        if (isClearingCache) return

        isClearingCache = true
        setActionButtonEnabled(clearCacheBtn, false)
        val useShizuku = RootUtil.isPmByShizuku(appContext)
        Log.d(TAG, "clearCache: начало операции для пакета $pkg (shizuku=$useShizuku)")

        launchClearCache(WeakReference(this), lifecycleScope, appContext, pkg, useShizuku)
    }

    /**
     * Перезапрашивает реальный размер данных и кэша у системы после очистки через [StorageStatsManager].
     * [updateUsageViews] обновит текст и состояние кнопок на основе фактических данных.
     */
    private fun refreshUsageData() {
        loadUsageDataForO(lifecycleScope)
    }

    private fun copyToClipboard(text: CharSequence?) {
        val value = text?.toString()?.trim().orEmpty()
        if (value.isEmpty()) return
        val ctx = mContext ?: return
        UiUtils.copyToClipboard(ctx, value)
    }

    private fun setActionButtonEnabled(button: Button?, enabled: Boolean) {
        if (button == null) return
        button.isEnabled = enabled
        button.alpha = if (enabled) 1f else 0.45f
    }

    private fun updateUsageViews(dataSize: Long, cacheSize: Long) {
        val ctx = mContext ?: return
        storageParent?.visibility = View.VISIBLE
        dataTv?.text = Formatter.formatFileSize(ctx, dataSize)
        cacheTv?.text = Formatter.formatFileSize(ctx, cacheSize)
        if (dataSize == 0L) {
            setActionButtonEnabled(clearDataBtn, false)
            clearDataBtn?.setOnClickListener(null)
        } else {
            setActionButtonEnabled(clearDataBtn, true)
            clearDataBtn?.setOnClickListener { _: View? -> showClearDataConfirmDialog() }
        }
        if (cacheSize == 0L) {
            setActionButtonEnabled(clearCacheBtn, false)
            clearCacheBtn?.setOnClickListener(null)
        } else {
            setActionButtonEnabled(clearCacheBtn, true)
            clearCacheBtn?.setOnClickListener { _: View? -> clearCache() }
        }
    }

    @JvmRecord
    internal data class DataModel(val cacheBytes: Long, val dataBytes: Long)

    private data class PmCommandOutput(
        val exitCode: Int?,
        val out: List<String?>,
        val err: List<String?>
    )

    internal class PkgInfo {
        var sourceDir: String? = null
        var version: String? = null
        var isSystem: Boolean = false
        var canLaunch: Boolean = false
        var launchIntent: Intent? = null
    }

    companion object {
        private const val TAG = "HandleDialogFragment"

        private fun launchLoadPkgInfo(
            fragmentRef: WeakReference<HandleDialogFragment>,
            scope: CoroutineScope,
            appContext: Context,
            pkg: String,
            isDisabled: Boolean
        ) {
            scope.launch {
                try {
                    val pkgInfo = withContext(Dispatchers.IO) {
                        loadPkgInfo(appContext.packageManager, pkg, isDisabled)
                    }
                    fragmentRef.get()?.takeIf { it.isAdded }?.applyPkgInfo(pkgInfo)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to load package info for $pkg", e)
                }
            }
        }

        private fun launchLoadUsageStats(
            fragmentRef: WeakReference<HandleDialogFragment>,
            scope: CoroutineScope,
            appContext: Context,
            pkg: String
        ) {
            scope.launch {
                try {
                    val dataModel = withContext(Dispatchers.IO) {
                        queryUsageStats(appContext, pkg)
                    }
                    val fragment = fragmentRef.get() ?: return@launch
                    if (!fragment.isAdded || dataModel == null) return@launch
                    fragment.updateUsageViews(dataModel.dataBytes, dataModel.cacheBytes)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "loadUsageDataForO error", e)
                }
            }
        }

        private fun launchLoadPkgInfoForUninstall(
            fragmentRef: WeakReference<HandleDialogFragment>,
            scope: CoroutineScope,
            appContext: Context,
            pkg: String,
            isDisabled: Boolean
        ) {
            scope.launch {
                try {
                    val pkgInfo = withContext(Dispatchers.IO) {
                        loadPkgInfo(appContext.packageManager, pkg, isDisabled)
                    }
                    fragmentRef.get()?.takeIf { it.isAdded }
                        ?.onPkgInfoLoadedForUninstall(pkgInfo, pkg, appContext)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to inspect package before uninstall: $pkg", e)
                    if (fragmentRef.get()?.isAdded == true) {
                        UiUtils.showToast(appContext, R.string.operation_failed)
                    }
                }
            }
        }

        private fun launchUninstall(
            fragmentRef: WeakReference<HandleDialogFragment>,
            scope: CoroutineScope,
            appContext: Context,
            pkg: String,
            labelString: String?,
            sourceDir: String?,
            useShizuku: Boolean,
            userId: Int
        ) {
            scope.launch {
                try {
                    val (success, rootGranted) = withContext(Dispatchers.IO) {
                        val pm = appContext.packageManager
                        var appName: String? = labelString
                        try {
                            val aInfo = pm.getApplicationInfo(pkg, 0)
                            if (appName.isNullOrBlank()) {
                                appName = aInfo.loadLabel(pm).toString()
                            }
                        } catch (e: Exception) {
                            Log.e(TAG, "Failed to read app meta before uninstall", e)
                        }

                        val qPkg = RootUtil.quoteSh(pkg)
                        // Удаление для текущего пользователя (pm uninstall --user $userId):
                        // APK остаётся в системе, восстановление через pm install-existing.
                        val uninstallCmd = "pm uninstall --user $userId $qPkg"
                        val pathCmd = "pm path --user $userId $qPkg"

                        var uninstalled = false
                        var hasRoot = false
                        val shizukuAuthorized = useShizuku && ShizukuUtil.isAuthorised()

                        if (shizukuAuthorized) {
                            uninstalled = executeAndVerifyUninstall(uninstallCmd, pathCmd, "Shizuku") { cmd ->
                                ShizukuUtil.runShizukuCommandForFullResult(cmd)?.let {
                                    PmCommandOutput(it.exitCode, it.out, it.err)
                                }
                            }
                        }

                        if (!uninstalled && shouldTryRootFallback(shizukuAuthorized)) {
                            hasRoot = RootUtil.isRootGrantedOrInit()
                            if (hasRoot) {
                                uninstalled = executeAndVerifyUninstall(uninstallCmd, pathCmd, "Root") { cmd ->
                                    Shell.cmd(cmd).exec().let {
                                        PmCommandOutput(it.code, it.out, it.err)
                                    }
                                }
                            }
                        }

                        if (uninstalled) {
                            recordUninstalledInDb(appContext, pkg, appName, sourceDir)
                        }
                        uninstalled to hasRoot
                    }

                    if (success) {
                        LocalBroadcastManager.getInstance(appContext)
                            .sendBroadcast(Intent(AppForManageRecyclerFragment.ACTION_APP_SORT))
                        UiUtils.showToast(appContext, R.string.operation_done)
                    } else {
                        val errorRes = if (!useShizuku && !rootGranted) {
                            R.string.failed_to_gain_root
                        } else {
                            R.string.operation_failed
                        }
                        UiUtils.showToast(appContext, errorRes)
                    }
                    fragmentRef.get()?.onUninstallFinished(success)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "uninstall error", e)
                    fragmentRef.get()?.onUninstallFinished(false)
                    UiUtils.showToast(appContext, R.string.operation_failed)
                } finally {
                    fragmentRef.get()?.isUninstalling = false
                }
            }
        }

        private fun launchDisable(
            fragmentRef: WeakReference<HandleDialogFragment>,
            scope: CoroutineScope,
            appContext: Context,
            pkg: String,
            wasDisabled: Boolean,
            open: Boolean,
            useShizuku: Boolean,
            userId: Int
        ) {
            scope.launch {
                try {
                    val (result, rootGranted) = withContext(Dispatchers.IO) {
                        val qPkg = RootUtil.quoteSh(pkg)
                        val cmd = if (wasDisabled) {
                            "pm enable --user $userId $qPkg"
                        } else {
                            "pm disable-user --user $userId $qPkg"
                        }

                        var success = false
                        var hasRoot = false
                        val shizukuAuthorized = useShizuku && ShizukuUtil.isAuthorised()

                        if (shizukuAuthorized) {
                            val res = ShizukuUtil.runShizukuCommandForFullResult(cmd)
                            Log.d(
                                TAG,
                                "disable via Shizuku: exit=${res?.exitCode}, out=${res?.out}, err=${res?.err}"
                            )
                            success = res != null && res.exitCode == 0 &&
                                (wasDisabled != isPackageDisabled(appContext, pkg))
                        }

                        if (!success && shouldTryRootFallback(shizukuAuthorized)) {
                            hasRoot = RootUtil.isRootGrantedOrInit()
                            if (hasRoot) {
                                val rootRes = Shell.cmd(cmd).exec()
                                Log.d(
                                    TAG,
                                    "disable via Root: isSuccess=${rootRes.isSuccess}, code=${rootRes.code}, out=${rootRes.out}, err=${rootRes.err}"
                                )
                                if (!wasDisabled && wasDisabled == isPackageDisabled(appContext, pkg)) {
                                    Shell.cmd("pm disable $qPkg").exec()
                                }
                                success = wasDisabled != isPackageDisabled(appContext, pkg)
                            }
                        }

                        if (success) {
                            recordDisableStateInDb(appContext, pkg, wasDisabled)
                        }
                        success to hasRoot
                    }

                    if (result) {
                        LocalBroadcastManager.getInstance(appContext)
                            .sendBroadcast(Intent(AppForManageRecyclerFragment.ACTION_APP_SORT))
                    } else {
                        val errorRes = if (!useShizuku && !rootGranted) {
                            R.string.failed_to_gain_root
                        } else {
                            R.string.operation_failed
                        }
                        UiUtils.showToast(appContext, errorRes)
                    }
                    val fragment = fragmentRef.get()
                    if (fragment != null) {
                        fragment.onDisableFinished(appContext, pkg, wasDisabled, open, result)
                    } else if (result && wasDisabled && open) {
                        startLaunchActivitySafely(appContext, pkg)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "disable error", e)
                    fragmentRef.get()?.onDisableFinished(
                        appContext,
                        pkg,
                        wasDisabled,
                        open,
                        success = false
                    )
                    UiUtils.showToast(appContext, R.string.operation_failed)
                } finally {
                    fragmentRef.get()?.isDisabling = false
                }
            }
        }

        private fun launchClearData(
            fragmentRef: WeakReference<HandleDialogFragment>,
            scope: CoroutineScope,
            appContext: Context,
            pkg: String,
            useShizuku: Boolean,
            userId: Int
        ) {
            scope.launch {
                try {
                    val result = withContext(Dispatchers.IO) {
                        val cmd = "pm clear --user $userId ${RootUtil.quoteSh(pkg)}"
                        var success = false

                        if (useShizuku && ShizukuUtil.isAuthorised()) {
                            val res = ShizukuUtil.runShizukuCommandForFullResult(cmd)
                            Log.d(
                                TAG,
                                "clearData via Shizuku: exit=${res?.exitCode}, out=${res?.out}, err=${res?.err}"
                            )
                            success = isPmCommandSuccess(res?.exitCode, res?.out, res?.err)
                        }

                        if (!success && RootUtil.isRootGrantedOrInit()) {
                            val rootResult = Shell.cmd(cmd).exec()
                            Log.d(
                                TAG,
                                "clearData via Root: isSuccess=${rootResult.isSuccess}, code=${rootResult.code}, out=${rootResult.out}, err=${rootResult.err}"
                            )
                            success = isPmCommandSuccess(rootResult.code, rootResult.out, rootResult.err)
                        }

                        Log.d(TAG, "clearData: итоговый результат для $pkg = $success")
                        success
                    }

                    val fragment = fragmentRef.get()
                    if (fragment == null || !fragment.isAdded) return@launch
                    if (result) {
                        UiUtils.showToast(appContext, R.string.operation_done)
                        fragment.refreshUsageData()
                    } else {
                        Log.e(TAG, "clearData: сброс не удался для $pkg")
                        fragment.setActionButtonEnabled(fragment.clearDataBtn, true)
                        val errorRes =
                            if (useShizuku) R.string.operation_failed else R.string.failed_to_gain_root
                        UiUtils.showToast(appContext, errorRes)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "clearData: ошибка при выполнении", e)
                    val fragment = fragmentRef.get()
                    if (fragment != null && fragment.isAdded) {
                        fragment.setActionButtonEnabled(fragment.clearDataBtn, true)
                        val errorRes =
                            if (useShizuku) R.string.operation_failed else R.string.failed_to_gain_root
                        UiUtils.showToast(appContext, errorRes)
                    }
                } finally {
                    fragmentRef.get()?.isClearingData = false
                }
            }
        }

        private fun launchClearCache(
            fragmentRef: WeakReference<HandleDialogFragment>,
            scope: CoroutineScope,
            appContext: Context,
            pkg: String,
            useShizuku: Boolean
        ) {
            scope.launch {
                try {
                    val (result, hasRoot) = withContext(Dispatchers.IO) {
                        if (pkg == appContext.packageName) {
                            return@withContext clearSelfCache(appContext) to true
                        }

                        val userId = Process.myUid() / 100_000
                        val ai = appContext.packageManager.getApplicationInfo(pkg, 0)
                        val cacheDirs = collectCacheDirectories(appContext, pkg, userId, ai)

                        var success = false
                        var rootGranted = false
                        if (useShizuku) {
                            if (ShizukuUtil.isAuthorised()) {
                                success = tryClearCacheByShizuku(pkg, userId, cacheDirs)
                            }
                        } else {
                            val outcome = tryClearCacheByRoot(pkg, userId, cacheDirs)
                            success = outcome.first
                            rootGranted = outcome.second
                        }
                        Log.d(TAG, "clearCache: итоговый результат для $pkg = $success (hasRoot=$rootGranted)")
                        success to rootGranted
                    }

                    val fragment = fragmentRef.get()
                    if (fragment == null || !fragment.isAdded) return@launch
                    if (result) {
                        UiUtils.showToast(appContext, R.string.operation_done)
                        fragment.refreshUsageData()
                    } else {
                        Log.e(TAG, "clearCache: очистка не удалась для $pkg")
                        fragment.setActionButtonEnabled(fragment.clearCacheBtn, true)
                        val errorRes = when {
                            useShizuku && !ShizukuUtil.isAuthorisedSync() -> R.string.restore_shizuku_unavailable
                            useShizuku -> R.string.cache_clear_requires_root
                            !hasRoot -> R.string.failed_to_gain_root
                            else -> R.string.operation_failed
                        }
                        UiUtils.showToast(appContext, errorRes)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "clearCache: ошибка при выполнении", e)
                    val fragment = fragmentRef.get()
                    if (fragment != null && fragment.isAdded) {
                        fragment.setActionButtonEnabled(fragment.clearCacheBtn, true)
                        val errorRes = when {
                            useShizuku && !ShizukuUtil.isAuthorisedSync() -> R.string.restore_shizuku_unavailable
                            useShizuku -> R.string.cache_clear_requires_root
                            !RootUtil.isRootGrantedCached() -> R.string.failed_to_gain_root
                            else -> R.string.operation_failed
                        }
                        UiUtils.showToast(appContext, errorRes)
                    }
                } finally {
                    fragmentRef.get()?.isClearingCache = false
                }
            }
        }

        private fun executeAndVerifyUninstall(
            uninstallCmd: String,
            pathCmd: String,
            channel: String,
            runner: (String) -> PmCommandOutput?
        ): Boolean {
            val uninstallRes = runner(uninstallCmd) ?: return false
            if (isPmCommandSuccess(
                    uninstallRes.exitCode,
                    uninstallRes.out,
                    uninstallRes.err,
                    requireSuccessKeyword = true
                )
            ) {
                return true
            }
            // Вывод pm uninstall на прошивках неоднороден — проверяем факт через pm path,
            // но только если pm path отработал чисто (код 0..1, пустой stderr, нет ошибок в stdout).
            val pathRes = runner(pathCmd) ?: return false
            val pathVerifiedUninstalled = pathRes.exitCode != null &&
                pathRes.exitCode in 0..1 &&
                pathRes.err.isEmpty() &&
                !hasPmFailure(pathRes.out) &&
                pathRes.out.none { it?.startsWith("package:") == true }
            if (!pathVerifiedUninstalled) {
                Log.e(
                    TAG,
                    "Uninstall ($channel) failed: uninstall=[code=${uninstallRes.exitCode}, out=${uninstallRes.out}, err=${uninstallRes.err}], " +
                        "path=[code=${pathRes.exitCode}, out=${pathRes.out}, err=${pathRes.err}]"
                )
            }
            return pathVerifiedUninstalled
        }

        private fun recordUninstalledInDb(
            appContext: Context,
            pkg: String,
            appName: String?,
            apkSourceDir: String?
        ) {
            val db = getInstance(appContext).writableDatabase
            db.transaction {
                try {
                    delete("app_manage", "packageName=?", arrayOf(pkg))
                    // Записываем удалённое приложение в «корзину» вкладки
                    // «Удалённые системные». APK не удаляется (pm uninstall --user),
                    // поэтому иконку живьём отдаёт ApkIconLoader с MATCH_UNINSTALLED_PACKAGES.
                    val cv = ContentValues()
                    cv.put("packageName", pkg)
                    cv.put("appName", appName)
                    cv.put("sourcePath", apkSourceDir)
                    cv.put("time", System.currentTimeMillis())
                    insertWithOnConflict(
                        "uninstalled", null, cv, SQLiteDatabase.CONFLICT_REPLACE
                    )
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to record uninstalled app", e)
                }
            }
        }

        private fun shouldTryRootFallback(shizukuAuthorized: Boolean): Boolean {
            return !shizukuAuthorized || RootUtil.isRootGrantedCached()
        }

        private fun isPackageDisabled(appContext: Context, packageName: String): Boolean {
            return try {
                val state = appContext.packageManager.getApplicationEnabledSetting(packageName)
                state >= PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            } catch (_: Exception) {
                false
            }
        }

        private fun recordDisableStateInDb(appContext: Context, pkg: String, wasDisabled: Boolean) {
            val db = getInstance(appContext).writableDatabase
            db.transaction {
                val cv1 = ContentValues()
                cv1.put("enabled", if (wasDisabled) 1 else 0)
                update("app_manage", cv1, "packageName=?", arrayOf(pkg))

                // app_history хранит обе метки на пакет (packageName PRIMARY KEY):
                // создаём строку, если её нет, и обновляем только нужную колонку.
                val cvRow = ContentValues()
                cvRow.put("packageName", pkg)
                insertWithOnConflict(
                    "app_history", null, cvRow, SQLiteDatabase.CONFLICT_IGNORE
                )
                val cvMeta = ContentValues()
                cvMeta.put(
                    if (wasDisabled) "e_time" else "d_time",
                    System.currentTimeMillis()
                )
                update(
                    "app_history", cvMeta, "packageName=?", arrayOf(pkg)
                )
            }
        }

        private fun startLaunchActivitySafely(appContext: Context, pkg: String) {
            val startIntent = appContext.packageManager.getLaunchIntentForPackage(pkg) ?: return
            try {
                startIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                appContext.startActivity(startIntent)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start package $pkg after enable", e)
            }
        }

        private fun isPmCommandSuccess(
            exitCode: Int?,
            out: List<String?>?,
            err: List<String?>?,
            requireSuccessKeyword: Boolean = false
        ): Boolean {
            if (exitCode != 0) return false
            if (hasPmFailure(out) || hasPmFailure(err)) return false
            val hasSuccess = out.orEmpty().any { it?.contains("success", ignoreCase = true) == true }
            return if (requireSuccessKeyword) hasSuccess else (hasSuccess || err.isNullOrEmpty())
        }

        private fun hasPmFailure(lines: List<String?>?): Boolean {
            return lines.orEmpty().any { line ->
                if (line == null) return@any false
                line.contains("failed", ignoreCase = true) ||
                    line.contains("failure", ignoreCase = true) ||
                    line.contains("exception", ignoreCase = true)
            }
        }

        private fun clearSelfCache(appContext: Context): Boolean {
            var allDeleted = true
            val dirs = LinkedHashSet<File>()
            appContext.cacheDir?.let { dirs.add(it) }
            appContext.codeCacheDir?.let { dirs.add(it) }
            appContext.externalCacheDirs?.forEach { if (it != null) dirs.add(it) }
            val deContext = appContext.createDeviceProtectedStorageContext()
            deContext.cacheDir?.let { dirs.add(it) }
            deContext.codeCacheDir?.let { dirs.add(it) }
            for (dir in dirs) {
                if (dir.exists() && !deleteDirectoryContents(dir)) {
                    allDeleted = false
                }
            }
            return allDeleted
        }

        private fun deleteDirectoryContents(dir: File): Boolean {
            val children = dir.listFiles() ?: return true
            var allDeleted = true
            for (child in children) {
                if (!child.deleteRecursively()) {
                    allDeleted = false
                }
            }
            return allDeleted
        }

        private fun collectCacheDirectories(
            appContext: Context,
            pkg: String,
            userId: Int,
            ai: ApplicationInfo
        ): List<String> {
            val dirs = LinkedHashSet<String>()
            ai.dataDir?.takeIf { it.isNotBlank() }?.let { dataDir ->
                dirs.add("$dataDir/cache")
                dirs.add("$dataDir/code_cache")
            }
            ai.deviceProtectedDataDir?.takeIf { it.isNotBlank() }?.let { deDir ->
                dirs.add("$deDir/cache")
                dirs.add("$deDir/code_cache")
            }
            dirs.add("/data/user/$userId/$pkg/cache")
            dirs.add("/data/user/$userId/$pkg/code_cache")
            if (userId == 0) {
                dirs.add("/data/data/$pkg/cache")
                dirs.add("/data/data/$pkg/code_cache")
            }
            dirs.add("/data/user_de/$userId/$pkg/cache")
            dirs.add("/data/user_de/$userId/$pkg/code_cache")

            val storageManager =
                appContext.getSystemService(Context.STORAGE_SERVICE) as StorageManager?
            if (storageManager != null) {
                for (vol in storageManager.storageVolumes) {
                    val volPath = vol.directory?.absolutePath
                    if (!volPath.isNullOrBlank()) {
                        dirs.add("$volPath/Android/data/$pkg/cache")
                    }
                }
            }
            // В глобальном mount namespace (su -mm) /storage/emulated может быть недоступен или пуст
            // из-за FUSE, поэтому всегда добавляем прямой путь /data/media и стандартный /storage/emulated.
            dirs.add("/storage/emulated/$userId/Android/data/$pkg/cache")
            dirs.add("/data/media/$userId/Android/data/$pkg/cache")
            return dirs.toList()
        }

        private fun buildClearCacheCommand(pkg: String, userId: Int, dirs: List<String>): String {
            val qPkg = RootUtil.quoteSh(pkg)
            val sb = StringBuilder()
            // Останавливаем приложение перед удалением файлов кэша, чтобы оно не перезаписало их на лету;
            // ошибка force-stop (например, у защищённого системного процесса) не должна срывать очистку.
            sb.append("am force-stop --user ").append(userId).append(' ').append(qPkg)
                .append(" >/dev/null 2>&1; ")
            sb.append("rc=0; ")
            for (dir in dirs) {
                val qDir = RootUtil.quoteSh(dir)
                // Удаляем всё содержимое через find (включая dot-файлы и без ограничения ARG_MAX),
                // сохраняя сам каталог с его владельцем и SELinux-контекстом.
                // В глобальном mount namespace (su -mm) FUSE-точка /storage/emulated может быть
                // недоступна при наличии /data/media, поэтому не срываем общий код возврата из-за неё.
                if (dir.startsWith("/storage/emulated/")) {
                    sb.append("[ -d ").append(qDir).append(" ] && find ").append(qDir)
                        .append(" -mindepth 1 -maxdepth 1 -exec rm -rf -- {} + >/dev/null 2>&1 || true; ")
                } else {
                    sb.append("[ -d ").append(qDir).append(" ] && { find ").append(qDir)
                        .append(" -mindepth 1 -maxdepth 1 -exec rm -rf -- {} + || rc=1; }; ")
                }
            }
            // Не вызываем `exit`: при прямом выполнении в libsu (без `su -mm -c`)
            // `exit` завершает основной persistent shell до чтения кода возврата.
            sb.append("[ \"\$rc\" -eq 0 ]")
            return sb.toString()
        }

        private fun tryClearCacheByShizuku(
            pkg: String,
            userId: Int,
            cacheDirs: List<String>
        ): Boolean {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val cmd = "pm clear --cache-only --user $userId ${RootUtil.quoteSh(pkg)}"
                val res = ShizukuUtil.runShizukuCommandForFullResult(cmd)
                Log.d(
                    TAG,
                    "clearCache via Shizuku (pm --cache-only): exit=${res?.exitCode}, out=${res?.out}, err=${res?.err}"
                )
                if (isPmCommandSuccess(res?.exitCode, res?.out, res?.err)) {
                    return true
                }
            }

            // На Android 11-13 (или если pm clear --cache-only не сработал) прямая очистка /data
            // через Shizuku возможна только если сервер Shizuku запущен от root (UID 0).
            val isShizukuRoot = try {
                Shizuku.getUid() == 0
            } catch (e: Exception) {
                Log.w(TAG, "Shizuku.getUid() failed", e)
                false
            }
            if (!isShizukuRoot) {
                Log.d(TAG, "clearCache: Shizuku работает не от root, очистка /data невозможна")
                return false
            }

            val cmd = buildClearCacheCommand(pkg, userId, cacheDirs)
            val res = ShizukuUtil.runShizukuCommandForFullResult(cmd)
            Log.d(
                TAG,
                "clearCache via Shizuku(root): exit=${res?.exitCode}, out=${res?.out}, err=${res?.err}"
            )
            return res != null && res.exitCode == 0
        }

        private fun tryClearCacheByRoot(
            pkg: String,
            userId: Int,
            cacheDirs: List<String>
        ): Pair<Boolean, Boolean> {
            if (!RootUtil.isRootGrantedOrInit()) {
                Log.e(TAG, "clearCache: root-доступ не получен")
                return false to false
            }
            var pmCleared = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pmCmd = "pm clear --cache-only --user $userId ${RootUtil.quoteSh(pkg)}"
                val pmResult = Shell.cmd(pmCmd).exec()
                pmCleared = isPmCommandSuccess(pmResult.code, pmResult.out, pmResult.err)
                Log.d(
                    TAG,
                    "clearCache via Root (pm --cache-only): isSuccess=${pmResult.isSuccess}, code=${pmResult.code}, out=${pmResult.out}, err=${pmResult.err}"
                )
            }
            val rawCmd = buildClearCacheCommand(pkg, userId, cacheDirs)
            val wrappedCmd = RootUtil.wrapRootFsCommand(rawCmd)
            val result = Shell.cmd(wrappedCmd).exec()
            Log.d(
                TAG,
                "clearCache via Root: isSuccess=${result.isSuccess}, code=${result.code}, out=${result.out}, err=${result.err}"
            )
            return (pmCleared || result.isSuccess) to true
        }

        private fun loadPkgInfo(pm: PackageManager, pkg: String, isDisabled: Boolean): PkgInfo {
            val info = PkgInfo()
            val aInfo = pm.getApplicationInfo(pkg, 0)
            info.sourceDir = aInfo.sourceDir
            info.isSystem = (aInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0

            val pInfo = pm.getPackageInfo(pkg, 0)
            if (pInfo != null) {
                info.version = "${pInfo.longVersionCode} (${pInfo.versionName})"
            }

            if (!isDisabled) {
                val intent = pm.getLaunchIntentForPackage(pkg)
                info.launchIntent = intent
                info.canLaunch = intent != null
            } else {
                info.canLaunch = hasDisabledLaunchActivity(pm, pkg)
            }
            return info
        }

        private fun hasDisabledLaunchActivity(pm: PackageManager, pkg: String): Boolean {
            val flags = PackageManager.MATCH_DISABLED_COMPONENTS
            val launcherIntent = Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setPackage(pkg)
            if (pm.queryIntentActivities(launcherIntent, flags).isNotEmpty()) {
                return true
            }
            val infoIntent = Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_INFO)
                .setPackage(pkg)
            return pm.queryIntentActivities(infoIntent, flags).isNotEmpty()
        }

        private fun queryUsageStats(appContext: Context, pkg: String): DataModel? {
            val storageStatsManager = appContext.getSystemService(
                Context.STORAGE_STATS_SERVICE
            ) as StorageStatsManager?
            val storageManager =
                appContext.getSystemService(Context.STORAGE_SERVICE) as StorageManager?
            if (storageStatsManager == null || storageManager == null) {
                return null
            }
            val volumes = storageManager.storageVolumes
            var cacheBytes: Long = 0
            var dataBytes: Long = 0
            for (vol in volumes) {
                try {
                    val uuid =
                        if (vol.uuid == null) StorageManager.UUID_DEFAULT else UUID.fromString(
                            vol.uuid
                        )
                    val storageStats = storageStatsManager.queryStatsForPackage(
                        uuid,
                        pkg,
                        Process.myUserHandle()
                    )
                    cacheBytes += storageStats.cacheBytes
                    dataBytes += storageStats.dataBytes
                } catch (e: Exception) {
                    Log.w(TAG, "queryStatsForPackage failed for volume ${vol.uuid}", e)
                }
            }
            return DataModel(cacheBytes, dataBytes)
        }
    }
}
