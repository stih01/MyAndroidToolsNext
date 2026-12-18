package myandroidtools.next.feature.about

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.AssetManager
import android.content.res.ColorStateList
import android.content.res.XmlResourceParser
import android.graphics.Typeface
import android.os.Bundle
import android.os.Environment
import android.text.TextUtils
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.lifecycle.lifecycleScope
import myandroidtools.next.R
import myandroidtools.next.core.privileges.IfwUtil
import myandroidtools.next.core.ui.theme.ThemeHelper
import myandroidtools.next.core.system.launchStoragePermissionRequest
import myandroidtools.next.core.system.registerStoragePermissionLauncher
import myandroidtools.next.core.privileges.IfwUtil.copySysIfwToTempDir
import myandroidtools.next.core.privileges.IfwUtil.copyToIfwDir
import myandroidtools.next.core.privileges.ShizukuUtil
import myandroidtools.next.core.system.UpdateCheckerHelper
import myandroidtools.next.core.system.UpdateCheckerHelper.UpdateCheckResult
import myandroidtools.next.core.system.UpdateCheckerHelper.UpdateInfo
import myandroidtools.next.core.system.ZipUtil
import myandroidtools.next.core.system.ZipUtil.unzip
import myandroidtools.next.core.ui.dialog.CustomProgressDialogFragment
import myandroidtools.next.core.ui.dialog.ReportDialogFragment
import myandroidtools.next.core.ui.dialog.UpdateDialogFragment
import myandroidtools.next.core.ui.base.BaseFragment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.File
import java.io.FileReader
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Semaphore
import java.util.regex.Matcher
import kotlin.math.max
import myandroidtools.next.core.data.DataFileHelper
import myandroidtools.next.core.privileges.RootUtil
import myandroidtools.next.core.system.checkSDcard
import myandroidtools.next.core.ui.theme.UiUtils
import myandroidtools.next.feature.components.ComponentInspector

class AboutFragment : BaseFragment(), View.OnClickListener {
    private var pm: PackageManager? = null
    private var checkedItems: BooleanArray? = null
    private var backupFilePath: String? = null
    private var isOnly3rd = false
    private var mContext: Context? = null
    private var restoreBtn: Button? = null
    private var checkUpdatesBtn: Button? = null
    private var isCheckingUpdates = false

    private val storagePermissionLauncher = registerStoragePermissionLauncher()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        getParentFragmentManager().setFragmentResultListener(
            "backup",
            this
        ) { _: String?, bundle: Bundle? ->
            checkedItems = bundle!!.getBooleanArray("checkedItems")
            isOnly3rd = bundle.getBoolean("isOnly3rd", false)
            // generateBackupDir обращается к файловой системе (exists/mkdirs/
            // delete), поэтому выполняем его на фоне, чтобы не ловить StrictMode.
            // setFragmentResultListener срабатывает не ранее STARTED, когда
            // viewLifecycleOwner уже доступен.
            viewLifecycleOwner.lifecycleScope.launch {
                val dirPath = withContext(Dispatchers.IO) {
                    generateBackupDir(false)
                }
                backupFilePath = dirPath
                startRxBackup()
            }
        }
        getParentFragmentManager().setFragmentResultListener(
            "restore",
            this
        ) { _: String?, bundle: Bundle? ->
            val data = Intent()
            data.putExtra("checkedItem", bundle!!.getInt("checkedItem", 0))
            data.putExtra("path", bundle.getString("path"))
            if (RootUtil.isPmByIfw(mContext!!)) restoreForProByIfw(data)
            else startRxRestore(data)
        }

    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        initActionbar(0, getString(R.string.about))
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        mContext = context
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val rootView = inflater.inflate(R.layout.fragment_about, container, false)

        pm = mContext!!.packageManager
        val version = rootView.findViewById<TextView>(R.id.version)
        try {
            val versionName = pm!!.getPackageInfo(mContext!!.packageName, 0).versionName
            if (!versionName.isNullOrEmpty()) {
                version.text = getString(R.string.drawer_version_format, versionName)
            }
        } catch (_: PackageManager.NameNotFoundException) {
        }

        val backupBtn = rootView.findViewById<Button>(R.id.backup)
        restoreBtn = rootView.findViewById(R.id.restore)
        checkUpdatesBtn = rootView.findViewById(R.id.check_updates)

        backupBtn.setOnClickListener(this)
        restoreBtn!!.setOnClickListener(this)
        checkUpdatesBtn?.setOnClickListener(this)
        rootView.findViewById<Button>(R.id.report_issue)?.setOnClickListener(this)

        // Иконка в шапке: зависит и от системного ночного режима, и от выбранного
        // цветового акцента (Мятный / Синий / Графит). Иконку лаунчера держим единой,
        // поэтому внутри приложения логотип переключаем кодом.
        val isDark = UiUtils.isSystemNightMode(mContext!!)
        val iconView = rootView.findViewById<ImageView>(R.id.icon)
        iconView?.setImageResource(ThemeHelper.getAppLogoRes(isDark))

        bindAccentSelector(rootView, isDark)

        return rootView
    }

    private fun bindAccentSelector(rootView: View, isDark: Boolean) {
        val ctx = mContext ?: return
        val currentAccent = ThemeHelper.getAccent()
        val activeColor = UiUtils.getColorFromAttr(ctx, R.attr.matTintTextColor)
        val idleColor = UiUtils.getColorFromAttr(ctx, R.attr.matTextSecondaryColor)

        data class AccentOption(
            val accent: ThemeHelper.Accent,
            val pillId: Int,
            val dotId: Int,
            val labelId: Int,
            val darkColorRes: Int,
            val lightColorRes: Int
        )

        val options = listOf(
            AccentOption(
                ThemeHelper.Accent.MINT,
                R.id.accent_mint,
                R.id.accent_mint_dot,
                R.id.accent_mint_label,
                R.color.obsidian_dark_accent,
                R.color.obsidian_light_accent
            ),
            AccentOption(
                ThemeHelper.Accent.BLUE,
                R.id.accent_blue,
                R.id.accent_blue_dot,
                R.id.accent_blue_label,
                R.color.obsidian_blue_dark_accent,
                R.color.obsidian_blue_light_accent
            ),
            AccentOption(
                ThemeHelper.Accent.GRAPHITE,
                R.id.accent_graphite,
                R.id.accent_graphite_dot,
                R.id.accent_graphite_label,
                R.color.obsidian_graphite_dark_accent,
                R.color.obsidian_graphite_light_accent
            )
        )

        for (opt in options) {
            val pill = rootView.findViewById<View>(opt.pillId) ?: continue
            val dot = rootView.findViewById<View>(opt.dotId)
            val label = rootView.findViewById<TextView>(opt.labelId)
            val dotColor = ContextCompat.getColor(
                ctx,
                if (isDark) opt.darkColorRes else opt.lightColorRes
            )
            dot?.let { ViewCompat.setBackgroundTintList(it, ColorStateList.valueOf(dotColor)) }

            val selected = currentAccent == opt.accent
            pill.isSelected = selected
            label?.setTextColor(if (selected) activeColor else idleColor)
            label?.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)

            pill.setOnClickListener {
                if (ThemeHelper.getAccent() != opt.accent) {
                    ThemeHelper.setAccent(opt.accent)
                    activity?.recreate()
                }
            }
        }
    }

    override fun onClick(view: View) {
        val id = view.id
        if (id == R.id.backup) {
            if (!checkSDcard(mContext)) {
                launchStoragePermissionRequest(storagePermissionLauncher)
                return
            }
            if (RootUtil.isPmByIfw(mContext!!)) backupIfw()
            else showChooseDialog(true)
        } else if (id == R.id.restore) {
            if (!checkSDcard(mContext)) {
                launchStoragePermissionRequest(storagePermissionLauncher)
                return
            }
            showChooseDialog(false)
        } else if (id == R.id.report_issue) {
            showReportDialog()
        } else if (id == R.id.check_updates) {
            checkForUpdatesManually()
        }
    }

    private fun checkForUpdatesManually() {
        val ctx = mContext ?: return
        if (isCheckingUpdates) return
        if (!UpdateCheckerHelper.isConfigured()) {
            Toast.makeText(ctx, R.string.update_not_configured, Toast.LENGTH_SHORT).show()
            return
        }

        isCheckingUpdates = true
        checkUpdatesBtn?.isEnabled = false
        checkUpdatesBtn?.setText(R.string.update_checking)

        val appCtx = ctx.applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val result = UpdateCheckerHelper.checkForUpdate(appCtx, manual = true)
                if (!isAdded) return@launch
                when (result) {
                    is UpdateCheckResult.UpdateAvailable -> showUpdateDialog(result.info)
                    UpdateCheckResult.UpToDate -> Toast.makeText(
                        requireContext(),
                        R.string.update_up_to_date,
                        Toast.LENGTH_SHORT
                    ).show()
                    is UpdateCheckResult.Error -> Toast.makeText(
                        requireContext(),
                        R.string.update_check_failed,
                        Toast.LENGTH_SHORT
                    ).show()
                    UpdateCheckResult.Disabled -> Toast.makeText(
                        requireContext(),
                        R.string.update_not_configured,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Manual update check failed", e)
                if (isAdded) {
                    Toast.makeText(requireContext(), R.string.update_check_failed, Toast.LENGTH_SHORT).show()
                }
            } finally {
                isCheckingUpdates = false
                checkUpdatesBtn?.isEnabled = true
                checkUpdatesBtn?.setText(R.string.update_check_button)
            }
        }
    }

    private fun showUpdateDialog(info: UpdateInfo) {
        val ctx = context ?: return
        val fm = parentFragmentManager
        if (!isAdded || fm.isStateSaved) return
        if (fm.findFragmentByTag(TAG_UPDATE_DIALOG) == null) {
            val changelog = info.localizedChangelog(ctx)
            UpdateDialogFragment.newInstance(info, changelog).show(fm, TAG_UPDATE_DIALOG)
        }
    }

    private fun showReportDialog() {
        val fm = parentFragmentManager
        if (!isAdded || fm.isStateSaved) return
        if (fm.findFragmentByTag(TAG_REPORT_DIALOG) == null) {
            ReportDialogFragment.newFeedbackInstance().show(fm, TAG_REPORT_DIALOG)
        }
    }

    private fun backupIfw() {
        val fm = activity?.takeIf { !it.isFinishing }?.supportFragmentManager
        viewLifecycleOwner.lifecycleScope.launch {
            CustomProgressDialogFragment.showProgressDialog("dialog", fm)
            var isSuccess = false
            try {
                isSuccess = withContext(Dispatchers.IO) {
                    val cacheBase = mContext!!.externalCacheDir ?: mContext!!.cacheDir
                    val destDir = File(cacheBase, UUID.randomUUID().toString())
                    if (!destDir.exists() && !destDir.mkdirs()) {
                        Log.e(TAG, "Не удалось создать директорию: " + destDir.absolutePath)
                        return@withContext false
                    }
                    try {
                        if (!copySysIfwToTempDir(destDir)) return@withContext false
                        val files = destDir.listFiles { _: File?, name: String? ->
                            name!!.endsWith(IfwUtil.BACKUP_SYSTEM_FILE_EXT_OF_MINE)
                        }
                        if (files == null) return@withContext false
                        backupFilePath = generateBackupDir(true)
                        ZipUtil.zip(files, backupFilePath!!)
                        return@withContext true
                    } finally {
                        DataFileHelper.deleteFile(destDir)
                    }
                }
                showOperationToast(isSuccess)
                if (isSuccess) {
                    backupFilePath?.let { path ->
                        Toast.makeText(
                            mContext,
                            getString(R.string.backup_done, path),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "backupIfw error", e)
                showOperationToast(false)
            } finally {
                CustomProgressDialogFragment.hideProgressDialog("dialog", fm)
            }
        }
    }

    private fun showChooseDialog(isBackup: Boolean) {
        val tag = if (isBackup) "choose_backup" else "choose_restore"
        if (getChildFragmentManager().findFragmentByTag(tag) == null) {
            val dialog = AboutChooseDialogFragment()
            val data = Bundle()
            data.putInt("type", if (isBackup) 0 else 1)
            dialog.setArguments(data)
            dialog.show(getParentFragmentManager(), tag)
        }
    }

    private fun generateBackupDir(isIfw: Boolean): String {
        var dirString = Environment.getExternalStorageDirectory().toString() + "/MyAndroidTools/"
        val dir = File(dirString)
        if (!dir.exists() && !dir.mkdirs()) {
            Log.e(TAG, "Не удалось создать директорию: " + dir.absolutePath)
        }
        dirString += "backup_" + SimpleDateFormat(
            "ddMM_HHmmss",
            Locale.getDefault()
        ).format(
            Date()
        )
        if (isIfw) dirString += IfwUtil.BACKUP_LOCAL_FILE_EXT
        val file = File(dirString)
        if (file.exists() && !file.delete()) {
            Log.e(TAG, "Не удалось удалить файл: " + file.absolutePath)
        }
        return file.absolutePath
    }

    private fun startRxBackup() {
        val aInfos = pm!!.getInstalledApplications(0)
        val maxConcurrency = Runtime.getRuntime().availableProcessors() + 1
        val fm = activity?.takeIf { !it.isFinishing }?.supportFragmentManager
        viewLifecycleOwner.lifecycleScope.launch {
            CustomProgressDialogFragment.showProgressDialog("dialog", fm)
            try {
                withContext(Dispatchers.IO) {
                    coroutineScope {
                        val semaphore = Semaphore(maxConcurrency)
                        aInfos.map { aInfo ->
                            async(Dispatchers.IO) {
                                try {
                                    semaphore.acquire()
                                    try {
                                        performAppBackup(aInfo!!)
                                    } finally {
                                        semaphore.release()
                                    }
                                } catch (e: InterruptedException) {
                                    throw e
                                }
                            }
                        }.awaitAll()
                    }
                }
                showOperationToast(isSuccess = true)
                backupFilePath?.let { path ->
                    Toast.makeText(
                        mContext,
                        getString(R.string.backup_done, path),
                        Toast.LENGTH_LONG
                    ).show()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Backup failed", e)
                showOperationToast(isSuccess = false)
            } finally {
                CustomProgressDialogFragment.hideProgressDialog("dialog", fm)
            }
        }
    }

    @Throws(Exception::class)
    private fun performAppBackup(aInfo: ApplicationInfo): String {
        if ((isOnly3rd && (aInfo.flags and ApplicationInfo.FLAG_SYSTEM) > 0)) return ""
        val sb = StringBuilder()
        try {
            val targetContext = mContext!!.createPackageContext(aInfo.packageName, 0)
            val assetManager = targetContext.assets
            val addAssetPath =
                AssetManager::class.java.getMethod("addAssetPath", String::class.java)
            val cookie = addAssetPath.invoke(assetManager, aInfo.sourceDir) as Int
            val parser = assetManager.openXmlResourceParser(cookie, "AndroidManifest.xml")
            val resources = targetContext.resources

            var type: Int
            while ((parser.next().also { type = it }) != XmlResourceParser.END_DOCUMENT) {
                if (type == XmlResourceParser.START_TAG) {
                    val tag = parser.name
                    val shouldBackup =
                        (tag == "service" && checkedItems!![0]) || (tag == "receiver" && checkedItems!![1])
                                || ((tag == "activity" || tag == "activity-alias") && checkedItems!![2]) || (tag == "provider" && checkedItems!![3])
                    if (shouldBackup) {
                        var name =
                            ComponentInspector.getAttributeValueByName(parser, resources, "name") ?: continue
                        if (!name.contains(".")) name = aInfo.packageName + "." + name
                        else if (name.startsWith(".")) name = aInfo.packageName + name
                        if (pm!!.getComponentEnabledSetting(
                                ComponentName(
                                    aInfo.packageName,
                                    name
                                )
                            ) > PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                        ) {
                            val backupType =
                                (if ((aInfo.flags and ApplicationInfo.FLAG_SYSTEM) > 0) "s" else "3") + tag[0]
                            sb.append(aInfo.packageName).append("/").append(name).append(" ")
                                .append(backupType).append("\n")
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }

        if (sb.isNotEmpty()) {
            synchronized(this@AboutFragment) {
                FileWriter(backupFilePath, true).use { writer ->
                    writer.write(sb.toString())
                }
            }
        }
        return sb.toString()
    }

    private fun startRxRestore(data: Intent) {
        val checkedItem = data.getIntExtra("checkedItem", 0)
        val filePath = data.getStringExtra("path") ?: return
        val fm = activity?.takeIf { !it.isFinishing }?.supportFragmentManager

        viewLifecycleOwner.lifecycleScope.launch {
            CustomProgressDialogFragment.showProgressDialog("dialog", fm)
            try {
                val fullCmd = withContext(Dispatchers.IO) {
                    val fullCmd = StringBuilder()
                    BufferedReader(FileReader(filePath)).use { bReader ->
                        var s: String?
                        while ((bReader.readLine().also { s = it }) != null) {
                            var cleanLine = s!!.trim { it <= ' ' }
                            if (cleanLine.contains(" ")) cleanLine =
                                cleanLine.split(" ".toRegex()).dropLastWhile { it.isEmpty() }
                                    .toTypedArray()[0].trim { it <= ' ' }
                            val componentName = ComponentName.unflattenFromString(cleanLine)
                            if (componentName != null) {
                                try {
                                    val enable = pm!!.getComponentEnabledSetting(componentName)
                                    if (checkedItem == 0 && enable == PackageManager.COMPONENT_ENABLED_STATE_DISABLED) continue
                                    if (checkedItem != 0 && enable == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) continue
                                    fullCmd.append("pm ")
                                        .append(if (checkedItem == 0) "disable " else "enable ")
                                        .append(cleanLine).append("\n")
                                } catch (_: Exception) {
                                }
                            }
                        }
                    }
                    fullCmd.toString()
                }
                val lines: Array<String?> =
                    fullCmd.split("\n".toRegex()).dropLastWhile { it.isEmpty() }
                        .toTypedArray()
                val concurrency = Runtime.getRuntime().availableProcessors() + 1
                val chunkSize = max(1, lines.size / concurrency)
                val chunks: MutableList<String?> = ArrayList()
                var currentChunk = StringBuilder()
                for (i in lines.indices) {
                    currentChunk.append(lines[i]).append("\n")
                    if ((i + 1) % chunkSize == 0 || i == lines.size - 1) {
                        chunks.add(currentChunk.toString())
                        currentChunk = StringBuilder()
                    }
                }
                withContext(Dispatchers.IO) {
                    coroutineScope {
                        val semaphore = Semaphore(concurrency)
                        chunks.map { chunk ->
                            async(Dispatchers.IO) {
                                try {
                                    semaphore.acquire()
                                    try {
                                        restoreMultiComponents(chunk)
                                    } finally {
                                        semaphore.release()
                                    }
                                } catch (e: InterruptedException) {
                                    throw e
                                }
                            }
                        }.awaitAll()
                    }
                }
                showOperationToast(true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Restore failed", e)
                showOperationToast(isSuccess = false)
            } finally {
                CustomProgressDialogFragment.hideProgressDialog("dialog", fm)
            }
        }
    }

    private fun restoreForProByIfw(data: Intent) {
        val fm = activity?.takeIf { !it.isFinishing }?.supportFragmentManager
        viewLifecycleOwner.lifecycleScope.launch {
            CustomProgressDialogFragment.showProgressDialog("dialog", fm)
            try {
                val result = withContext(Dispatchers.IO) {
                    val cacheBase = mContext!!.externalCacheDir ?: mContext!!.cacheDir
                    val dir = File(cacheBase, UUID.randomUUID().toString())
                    if (!dir.exists() && !dir.mkdirs()) {
                        Log.e(TAG, "Не удалось создать директорию: " + dir.absolutePath)
                        return@withContext false
                    }
                    try {
                        unzip(data.getStringExtra("path"), dir)
                        copyToIfwDir(dir)
                    } finally {
                        DataFileHelper.deleteFile(dir)
                    }
                }
                showOperationToast(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "restoreForProByIfw error", e)
                showOperationToast(false)
            } finally {
                CustomProgressDialogFragment.hideProgressDialog("dialog", fm)
            }
        }
    }

    private fun showOperationToast(isSuccess: Boolean) {
        val ctx = mContext ?: return
        Toast.makeText(
            ctx,
            if (isSuccess) R.string.operation_done else R.string.operation_failed,
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun restoreMultiComponents(cmd: String?): Boolean {
        if (TextUtils.isEmpty(cmd?.trim { it <= ' ' } ?: "")) return true
        if (RootUtil.isRootGrantedOrInit()) {
            val r = RootUtil.runMultiPmDisableCommand(
                Matcher.quoteReplacement(cmd!!)
            )
            return r > 0 || r == -2
        }
        // Канал Shizuku: чанк выполняется одним удалённым шеллом ("sh -c",
        // команды внутри разделены \n и выполняются последовательно).
        // Критерии успеха те же, что и для root: чистый код возврата или
        // ошибка "component does not exist" (-2), которая допускается.
        if (RootUtil.isPmByShizuku(mContext!!) && Shizuku.pingBinder()) {
            val result = ShizukuUtil.runShizukuCommandForFullResult(cmd!!) ?: return false
            val code = RootUtil.analyzePmDisableResult(result.err)
            return code == -2 || result.exitCode == 0
        }
        return false
    }

    override fun onDestroyView() {
        checkUpdatesBtn = null
        restoreBtn = null
        super.onDestroyView()
    }

    companion object {
        private const val TAG = "AboutFragment"
        private const val TAG_REPORT_DIALOG = "feedback_report_dialog"
        private const val TAG_UPDATE_DIALOG = "update_available_dialog"
    }
}
