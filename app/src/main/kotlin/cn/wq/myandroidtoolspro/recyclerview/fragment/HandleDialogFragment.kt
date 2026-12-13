package cn.wq.myandroidtoolspro.recyclerview.fragment

import android.app.Activity
import android.app.Dialog
import android.app.usage.StorageStatsManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.database.sqlite.SQLiteDatabase
import android.os.Bundle
import android.os.Process
import android.os.storage.StorageManager
import android.provider.Settings
import android.text.TextUtils
import android.text.format.Formatter
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.database.sqlite.transaction
import androidx.core.net.toUri
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentTransaction
import androidx.lifecycle.lifecycleScope
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import cn.wq.myandroidtoolspro.R
import cn.wq.myandroidtoolspro.helper.ApkIconLoader
import cn.wq.myandroidtoolspro.helper.DBHelper.Companion.getInstance
import cn.wq.myandroidtoolspro.helper.ShizukuUtil
import cn.wq.myandroidtoolspro.helper.Utils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class HandleDialogFragment : DialogFragment() {
    private val mIconLoader = ApkIconLoader.instance
    private var isDisabled = false
    private var packageNameString: String? = null
    private var labelString: String? = null
    private var mContext: Context? = null
    private var sourceDir: String? = null
    private var dataTv: TextView? = null
    private var cacheTv: TextView? = null
    private var apkPath: TextView? = null
    private var packageNameTitle: TextView? = null
    private var version: TextView? = null
    private var clearDataBtn: Button? = null
    private var clearCacheBtn: Button? = null
    private var storageParent: View? = null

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

        mIconLoader.load(mContext, packageNameString, icon)

        lifecycleScope.launch {
            try {
                val pkgInfo = withContext(Dispatchers.IO) {
                    val pm = mContext!!.packageManager
                    val info = PkgInfo()
                    val aInfo = pm.getApplicationInfo(packageNameString!!, 0)
                    info.sourceDir = aInfo.sourceDir
                    info.isSystem = (aInfo.flags and ApplicationInfo.FLAG_SYSTEM) > 0

                    val pInfo = pm.getPackageInfo(packageNameString!!, 0)
                    if (pInfo != null) {
                        val versionCode: Long = pInfo.longVersionCode
                        info.version = versionCode.toString() + " (" + pInfo.versionName + ")"
                    }
                    info
                }
                apkPath!!.text = pkgInfo.sourceDir
                sourceDir = pkgInfo.sourceDir
                if (pkgInfo.isSystem) {
                    packageNameTitle!!.setText(R.string.package_name_system)
                } else {
                    packageNameTitle!!.setText(R.string.package_name_third_party)
                }
                version!!.text = pkgInfo.version
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
            }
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

        val disableBtn = dialog_content.findViewById<Button>(R.id.disable)
        val all_infos = dialog_content.findViewById<Button>(R.id.all_infos)
        val uninstall = dialog_content.findViewById<Button>(R.id.uninstall)
        val openBtn = dialog_content.findViewById<Button>(R.id.open)

        disableBtn.setText(if (isDisabled) R.string.enable else R.string.disable)
        disableBtn.setOnClickListener { _: View? -> disable(false) }

        all_infos.setOnClickListener { _: View? ->
            val targetFragment = getTargetFragment()
            if (targetFragment is AppForManageRecyclerFragment) {
                targetFragment.clearSearchViewFocus()
            }

            dismissAllowingStateLoss()

            val args1 = Bundle()
            args1.putString("packageName", packageNameString)
            args1.putString("title", labelString)
            args1.putBoolean("part", true)

            val fragment = AppInfoForManageFragment2.newInstance(args1)

            val activity = activity as AppCompatActivity?
            if (activity != null) {
                val ft = activity.supportFragmentManager
                    .beginTransaction()
                ft.replace(R.id.content, fragment)
                ft.setTransition(FragmentTransaction.TRANSIT_NONE)
                ft.addToBackStack(null)
                ft.commit()
            }
        }

        uninstall.setOnClickListener(View.OnClickListener { _: View? ->
            Log.d(TAG, "Uninstall clicked, sourceDir=$sourceDir, package=$packageNameString")
            if (sourceDir != null && !sourceDir!!.startsWith("/data/app")) {
                // Системное приложение: APK лежит в /system и его физически
                // не удаляем (SELinux/dm-verity). Показываем подтверждение
                // удаления для пользователя 0 через pm uninstall --user 0.
                showUninstallModeDialog()
                return@OnClickListener
            }
            // Обычное приложение (из /data/app): удаляем полностью через
            // системный диалог удаления Android (ACTION_DELETE) — стирает
            // и APK, и данные. Список обновится по ACTION_PACKAGE_REMOVED
            // (см. AppManageParentFragment).
            val deleteIntent = Intent(
                Intent.ACTION_DELETE,
                ("package:$packageNameString").toUri()
            )
            try {
                Log.d(TAG, "Starting ACTION_DELETE for $packageNameString")
                // Закрываем наш диалог перед открытием системного окна удаления,
                // иначе системный диалог может отображаться за нашим и быть невидимым.
                dismiss()
                requireActivity().startActivity(deleteIntent)
            } catch (e: Exception) {
                Log.e(
                    TAG,
                    "Failed to start uninstall dialog for $packageNameString", e
                )
                Toast.makeText(
                    mContext, R.string.operation_failed, Toast.LENGTH_SHORT
                ).show()
            }
        })


        if (!isDisabled) {
            val startIntent =
                mContext!!.packageManager.getLaunchIntentForPackage(packageNameString!!)
            if (startIntent != null) {
                setActionButtonEnabled(openBtn, true)
                openBtn.setOnClickListener { _: View? ->
                    startActivity(
                        startIntent
                    )
                }
            } else {
                setActionButtonEnabled(openBtn, false)
            }
        } else {
            openBtn.setOnClickListener { _: View? -> disable(true) }
        }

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

    private fun loadUsageDataForO(scope: CoroutineScope) {
        scope.launch {
            try {
                val dataModel = withContext(Dispatchers.IO) {
                    val storageStatsManager = mContext!!.getSystemService(
                        Context.STORAGE_STATS_SERVICE
                    ) as StorageStatsManager?
                    val storageManager =
                        mContext!!.getSystemService(Context.STORAGE_SERVICE) as StorageManager?
                    if (storageStatsManager == null || storageManager == null) {
                        return@withContext null
                    }
                    val volumes = storageManager.getStorageVolumes()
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
                                packageNameString!!,
                                Process.myUserHandle()
                            )
                            cacheBytes += storageStats.cacheBytes
                            dataBytes += storageStats.dataBytes
                        } catch (e: Exception) {
                            e.printStackTrace()
                        }
                    }
                    DataModel(cacheBytes, dataBytes)
                }
                storageParent?.visibility = View.VISIBLE
                dataModel?.let { updateUsageViews(it.dataBytes, it.cacheBytes) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    private fun toAppDetailInSystemSettings(packageName: String?) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
        val uri = ("package:$packageName").toUri()
        intent.setData(uri)
        startActivity(intent)
    }

    private fun isSuccess(output: MutableList<String?>?): Boolean {
        if (output == null) return false
        for (line in output) {
            if (line == null) continue
            if (line.lowercase(Locale.getDefault()).contains("success")) return true
        }
        return false
    }

    // Показываем подтверждение удаления системного приложения
    // (pm uninstall --user 0). APK из системного раздела физически
    // не удаляется (SELinux/dm-verity) — он лишь скрывается для
    // пользователя 0.
    private fun showUninstallModeDialog() {
        val builder = AlertDialog.Builder(mContext!!)
        builder.setTitle(R.string.uninstall_system_title)
        builder.setMessage(
            getString(R.string.uninstall_system_message, labelString, packageNameString)
        )
        // Удаление для пользователя 0 (pm uninstall --user 0): APK остаётся
        // в системе, данные приложения удаляются системой, восстановление —
        // через pm install-existing на вкладке «Удалённые системные».
        builder.setPositiveButton(R.string.uninstall_mode_confirm) { _, _ ->
            uninstall()
        }
        builder.setNegativeButton(R.string.cancel, null)
        builder.show()
    }

    private fun uninstall() {
        lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    var success: Boolean

                    // Снимаем метаданные до удаления: после pm uninstall пакет может
                    // стать недоступен через getApplicationInfo.
                    var appName: String? = labelString
                    try {
                        val pm = mContext!!.packageManager
                        val aInfo = pm.getApplicationInfo(packageNameString!!, 0)
                        if (appName == null) {
                            appName = aInfo.loadLabel(pm).toString()
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to read app meta before uninstall", e)
                    }

                    // Удаление для пользователя 0 (pm uninstall --user 0): APK
                    // остаётся в системе, восстановление через pm install-existing.
                    // pm uninstall без --user 0 на многих прошивках
                    // (MIUI, multi-user) возвращает Failure для системных пакетов.
                    val out =
                        Utils.runRootCommandForResult("pm uninstall --user 0 $packageNameString")
                    success = isSuccess(out)
                    if (!success) {
                        // Вывод pm на прошивках неоднороден — проверяем факт:
                        // после uninstall --user 0 у пакета не должно остаться
                        // apk-пути. pathOut == null означает, что root недоступен
                        // и команда не выполнялась — успехом это считать нельзя.
                        val pathOut = Utils.runRootCommandForResult(
                            "pm path --user 0 $packageNameString"
                        )
                        success = pathOut != null &&
                                pathOut.none { it != null && it.startsWith("package:") }
                        if (!success) {
                            Log.e(
                                TAG,
                                "Uninstall for user failed, pm uninstall output: $out, pm path output: $pathOut"
                            )
                        }
                    }

                    if (success) {
                        val db = getInstance(mContext?.applicationContext).writableDatabase
                        db.transaction {
                            try {
                                delete("app_manage", "packageName=?", arrayOf(packageNameString))
                                // Записываем удалённое приложение в «корзину» вкладки
                                // «Удалённые системные». APK не удаляется (pm uninstall
                                // --user 0), поэтому иконку живьём отдаёт ApkIconLoader
                                // с MATCH_UNINSTALLED_PACKAGES.
                                val cv = ContentValues()
                                cv.put("packageName", packageNameString)
                                cv.put("appName", appName)
                                cv.put("sourcePath", sourceDir)
                                cv.put("time", System.currentTimeMillis())
                                insertWithOnConflict(
                                    "uninstalled", null, cv, SQLiteDatabase.CONFLICT_REPLACE
                                )
                                // Без setTransactionSuccessful() endTransaction() в finally
                                // откатывает удаление из app_manage и вставку в uninstalled,
                                // из‑за чего удалённое приложение остаётся во вкладке
                                // «Включённые» до полной пересборки кэша reloadCache().
                            } catch (e: Exception) {
                                Log.e(TAG, "Failed to record uninstalled app", e)
                            }
                        }
                    }
                    success
                }

                if (result) {
                    val target = targetFragment
                    target?.onActivityResult(0, Activity.RESULT_FIRST_USER, null)

                    // Синхронная рассылка — см. комментарий выше:
                    // отложенная отправка после dismissAllowingStateLoss()
                    // не проходила проверку isAdded() и терялась.
                    LocalBroadcastManager.getInstance(
                        requireContext().applicationContext
                    ).sendBroadcast(Intent(Utils.ACTION_APP_SORT))

                    Toast.makeText(mContext, R.string.operation_done, Toast.LENGTH_SHORT).show()
                    dismissAllowingStateLoss()
                } else {
                    Toast.makeText(mContext, R.string.operation_failed, Toast.LENGTH_SHORT).show()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
                Toast.makeText(mContext, R.string.operation_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun disable(open: Boolean) {
        if (Utils.isPmByShizuku(mContext!!)) {
            lifecycleScope.launch {
                try {
                    val authorized = ShizukuUtil.isAuthorised()
                    handleDisable(open, authorized)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "isAuthorised error", e)
                    handleDisable(open, false)
                }
            }
        } else {
            handleDisable(open, false)
        }
    }

    private fun isPackageDisabled(packageName: String): Boolean {
        try {
            val state = mContext!!.packageManager.getApplicationEnabledSetting(packageName)
            return state >= 2 // COMPONENT_ENABLED_STATE_DISABLED, DISABLED_USER, DISABLED_UNTIL_USED
        } catch (_: Exception) {
            return false
        }
    }

    private fun handleDisable(open: Boolean, isByShizuku: Boolean) {
        lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    var success = false
                    val action = if (isDisabled) "enable " else "disable-user --user 0 "
                    val cmd = "pm $action$packageNameString"

                    if (isByShizuku) {
                        try {
                            val process = ShizukuUtil.newShizukuProcess(cmd)
                            if (process.waitFor() == 0) {
                                success = true
                            }
                        } catch (e: Exception) {
                            Log.e(TAG, "disable app by shizuku error:", e)
                        }
                    }

                    if (!success) {
                        Utils.runRootCommand(cmd)
                        if (!isDisabled && !isPackageDisabled(packageNameString!!)) {
                            Utils.runRootCommand("pm disable $packageNameString")
                        }
                        success = isDisabled != isPackageDisabled(packageNameString!!)
                    }

                    if (success) {
                        val db = getInstance(mContext?.applicationContext).writableDatabase
                        db.transaction {
                            val cv1 = ContentValues()
                            cv1.put("enabled", if (isDisabled) 1 else 0)
                            update("app_manage", cv1, "packageName=?", arrayOf(packageNameString))

                            // app_history хранит обе метки на пакет (packageName PRIMARY KEY).
                            // INSERT ... REPLACE перезаписывал строку целиком и стирал
                            // противоположную метку (d_time при включении, e_time при
                            // отключении), из-за чего сортировка «Время вкл/выкл» падала
                            // на NULL. Поэтому сначала создаём строку, если её нет,
                            // а затем обновляем только нужную колонку.
                            val cvRow = ContentValues()
                            cvRow.put("packageName", packageNameString)
                            insertWithOnConflict(
                                "app_history", null, cvRow, SQLiteDatabase.CONFLICT_IGNORE
                            )
                            val cvMeta = ContentValues()
                            cvMeta.put(
                                if (isDisabled) "e_time" else "d_time",
                                System.currentTimeMillis()
                            )
                            update(
                                "app_history", cvMeta, "packageName=?", arrayOf(packageNameString)
                            )
                        }
                    }
                    success
                }

                if (result) {
                    val target = targetFragment
                    if (target != null) {
                        if (isDisabled && open) {
                            val data = Intent()
                            data.putExtra("isDisabled", isDisabled)
                            data.putExtra("packageName", packageNameString)
                            target.onActivityResult(0, Activity.RESULT_OK, data)
                        } else {
                            target.onActivityResult(0, Activity.RESULT_OK, null)
                        }
                    }

                    // Синхронная рассылка — см. комментарий в uninstall():
                    // отложенная отправка после dismissAllowingStateLoss()
                    // не проходила проверку isAdded() и терялась.
                    LocalBroadcastManager.getInstance(
                        requireContext().applicationContext
                    ).sendBroadcast(Intent(Utils.ACTION_APP_SORT))

                    dismissAllowingStateLoss()
                } else {
                    Toast.makeText(mContext, R.string.failed_to_gain_root, Toast.LENGTH_SHORT)
                        .show()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
                Toast.makeText(mContext, R.string.failed_to_gain_root, Toast.LENGTH_SHORT)
                    .show()
            }
        }
    }

    private fun clearData() {
        lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    if (Utils.isPmByShizuku(mContext!!) && Shizuku.pingBinder()) {
                        try {
                            val cmd = "pm clear $packageNameString"
                            val process = ShizukuUtil.newShizukuProcess(cmd)
                            if (process.waitFor() == 0) return@withContext true
                        } catch (e: Exception) {
                            e.printStackTrace()
                        }
                    }
                    Utils.runRootCommand("pm clear $packageNameString")
                }

                if (result) {
                    dataTv!!.text = "0.00B"
                    cacheTv!!.text = "0.00B"
                    setActionButtonEnabled(clearDataBtn, false)
                    setActionButtonEnabled(clearCacheBtn, false)
                } else {
                    Toast.makeText(mContext, R.string.failed_to_gain_root, Toast.LENGTH_SHORT)
                        .show()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
                Toast.makeText(mContext, R.string.failed_to_gain_root, Toast.LENGTH_SHORT)
                    .show()
            }
        }
    }

    private fun clearCache() {
        Log.d(TAG, "clearCache: начало операции для пакета $packageNameString")
        lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    var success = false
                    try {
                        val pm = mContext!!.packageManager
                        val ai = pm.getApplicationInfo(packageNameString!!, 0)
                        val dataDir = ai.dataDir
                        Log.d(TAG, "clearCache: dataDir = $dataDir")

                        val cacheDir = "$dataDir/cache"
                        val codeCacheDir = "$dataDir/code_cache"
                        val extCacheDir =
                            "/storage/emulated/0/Android/data/$packageNameString/cache"
                        val deviceProtectedCacheDir = "/data/user_de/0/$packageNameString/cache"
                        val deviceProtectedCodeCacheDir =
                            "/data/user_de/0/$packageNameString/code_cache"

                        val cmds: MutableList<String?> = ArrayList()
                        cmds.add("am force-stop $packageNameString")
                        cmds.add("rm -rf $cacheDir/*")
                        cmds.add("rm -rf $codeCacheDir/*")
                        cmds.add("rm -rf $extCacheDir/*")
                        cmds.add("rm -rf $deviceProtectedCacheDir/*")
                        cmds.add("rm -rf $deviceProtectedCodeCacheDir/*")

                        Log.d(
                            TAG,
                            "clearCache: сформированы команды (" + cmds.size + " шт.): " + TextUtils.join(
                                " | ",
                                cmds
                            )
                        )

                        if (Utils.isPmByShizuku(mContext!!) && Shizuku.pingBinder()) {
                            Log.d(TAG, "clearCache: попытка выполнения через Shizuku")
                            try {
                                val joinedCmd = TextUtils.join(" && ", cmds)
                                val process = ShizukuUtil.newShizukuProcess(joinedCmd)
                                process.waitFor()
                                Log.d(
                                    TAG,
                                    "clearCache: Shizuku завершил команды, exitCode = " + process.exitValue()
                                )
                                success = true
                            } catch (e: Exception) {
                                Log.e(TAG, "clearCache by shizuku error:", e)
                            }
                        } else {
                            Log.d(TAG, "clearCache: Shizuku недоступен, переход к root")
                        }

                        if (!success) {
                            // Проверяем, какой из путей реально существует в глобальном namespace
                            val existsCheck = Utils.runRootCommandForAllResultMountMaster(
                                "[ -d /data/user/0/" + packageNameString + "/cache ] && echo USER0_EXISTS; " +
                                        "[ -d /data/data/" + packageNameString + "/cache ] && echo DATA_EXISTS"
                            )
                            var user0Visible = false
                            var dataVisible = false
                            if (existsCheck != null) {
                                val joined = TextUtils.join("\n", existsCheck).lowercase()
                                user0Visible = joined.contains("user0_exists")
                                dataVisible = joined.contains("data_exists")
                            }

                            val actualPkgData: String? = if (user0Visible) {
                                "/data/user/0/$packageNameString"
                            } else if (dataVisible) {
                                "/data/data/$packageNameString"
                            } else {
                                dataDir
                            }
                            val actualCacheDir = "$actualPkgData/cache"
                            val actualCodeCacheDir = "$actualPkgData/code_cache"

                            val joinedCmd = "am force-stop " + packageNameString + "; " +
                                    "rm -rf " + actualCacheDir + "/* " + actualCodeCacheDir + "/* " + extCacheDir + "/* " + deviceProtectedCacheDir + "/* " + deviceProtectedCodeCacheDir + "/*; " +
                                    "echo EXIT_CODE:$?; " +
                                    "ls " + actualCacheDir + "/ " + actualCodeCacheDir + "/ " + extCacheDir + "/ " + deviceProtectedCacheDir + "/ " + deviceProtectedCodeCacheDir + "/ 2>&1; " +
                                    "echo CLEAN_DONE"
                            val output = Utils.runRootCommandForAllResultMountMaster(joinedCmd)
                            Log.d(TAG, "clearCache: вывод root-команд (mount-master): $output")
                            if (output != null) {
                                val joinedOutput = TextUtils.join("\n", output).lowercase()
                                success =
                                    joinedOutput.contains("clean_done") && !joinedOutput.contains("denied")
                                if (!success) {
                                    Log.e(TAG, "clearCache: команды не выполнены. Вывод: $output")
                                }
                            } else {
                                Log.e(
                                    TAG,
                                    "clearCache: runRootCommandForAllResultMountMaster вернул null (нет root-доступа)"
                                )
                            }
                        }

                        Log.d(TAG, "clearCache: итоговый результат = $success")
                    } catch (e: Exception) {
                        Log.e(TAG, "clearCache error:", e)
                    }
                    success
                }

                Log.d(TAG, "clearCache: результат = $result")
                if (result) {
                    Toast.makeText(mContext, R.string.operation_done, Toast.LENGTH_SHORT).show()
                    refreshCacheSize()
                } else {
                    Log.e(TAG, "clearCache: очистка не удалась")
                    Toast.makeText(mContext, R.string.failed_to_gain_root, Toast.LENGTH_SHORT)
                        .show()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "clearCache: ошибка при выполнении", e)
                Toast.makeText(mContext, R.string.failed_to_gain_root, Toast.LENGTH_SHORT).show()
            }
        }
    }

    /**
     * Перезапрашивает реальный размер кэша у системы после очистки.
     * Использует тот же механизм, что и экран "Настройки -> Кэш":
     * StorageStatsManager (Android 8+) или рефлексия getPackageSizeInfo (Android 7-).
     * updateUsageViews() обновит текст и состояние кнопок на основе фактических данных.
     */
    private fun refreshCacheSize() {
        loadUsageDataForO(lifecycleScope)
    }

    private fun copyToClipboard(text: CharSequence?) {
        val value = text?.toString()?.trim().orEmpty()
        if (value.isEmpty()) return
        val clipboard = mContext?.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText(null, value))
        Toast.makeText(mContext, R.string.copy_toast, Toast.LENGTH_SHORT).show()
    }

    private fun setActionButtonEnabled(button: Button?, enabled: Boolean) {
        if (button == null) return
        button.isEnabled = enabled
        button.alpha = if (enabled) 1f else 0.45f
    }

    private fun updateUsageViews(dataSize: Long, cacheSize: Long) {
        storageParent?.visibility = View.VISIBLE
        dataTv!!.text = Formatter.formatFileSize(mContext, dataSize)
        cacheTv!!.text = Formatter.formatFileSize(mContext, cacheSize)
        if (dataSize == 0L) {
            setActionButtonEnabled(clearDataBtn, false)
        } else {
            setActionButtonEnabled(clearDataBtn, true)
            clearDataBtn!!.setOnClickListener { _: View? -> clearData() }
        }
        if (cacheSize == 0L) {
            setActionButtonEnabled(clearCacheBtn, false)
        } else {
            setActionButtonEnabled(clearCacheBtn, true)
            clearCacheBtn!!.setOnClickListener { _: View? -> clearCache() }
        }
    }

    @JvmRecord
    internal data class DataModel(val cacheBytes: Long, val dataBytes: Long)

    internal class PkgInfo {
        var sourceDir: String? = null
        var version: String? = null
        var isSystem: Boolean = false
    }

    companion object {
        private const val TAG = "HandleDialogFragment"
    }
}
