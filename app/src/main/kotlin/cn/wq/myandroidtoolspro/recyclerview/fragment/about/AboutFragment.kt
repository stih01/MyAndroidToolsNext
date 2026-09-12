package cn.wq.myandroidtoolspro.recyclerview.fragment.about

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.AssetManager
import android.content.res.XmlResourceParser
import android.os.Bundle
import android.os.Environment
import android.text.TextUtils
import android.util.Log
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ImageView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.ArrayRes
import androidx.annotation.IdRes
import androidx.annotation.StringRes
import androidx.core.content.edit
import androidx.core.view.MenuProvider
import androidx.core.view.size
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import cn.wq.myandroidtoolspro.BaseActivity
import cn.wq.myandroidtoolspro.MainActivity
import cn.wq.myandroidtoolspro.MatApp
import cn.wq.myandroidtoolspro.R
import cn.wq.myandroidtoolspro.helper.IfwUtil
import cn.wq.myandroidtoolspro.helper.IfwUtil.IfwEntry
import cn.wq.myandroidtoolspro.helper.launchStoragePermissionRequest
import cn.wq.myandroidtoolspro.helper.registerStoragePermissionLauncher
import cn.wq.myandroidtoolspro.helper.IfwUtil.copySysIfwToTempDir
import cn.wq.myandroidtoolspro.helper.IfwUtil.copyToIfwDir
import cn.wq.myandroidtoolspro.helper.IfwUtil.parseIfwFile
import cn.wq.myandroidtoolspro.helper.LanguageUtils
import cn.wq.myandroidtoolspro.helper.ShizukuUtil
import cn.wq.myandroidtoolspro.helper.Utils
import cn.wq.myandroidtoolspro.helper.ZipUtil
import cn.wq.myandroidtoolspro.helper.ZipUtil.unzip
import cn.wq.myandroidtoolspro.recyclerview.fragment.CustomProgressDialogFragment
import cn.wq.myandroidtoolspro.recyclerview.fragment.CustomProgressDialogFragment.Companion.hideProgressDialog
import cn.wq.myandroidtoolspro.recyclerview.fragment.CustomProgressDialogFragment.Companion.showProgressDialog
import cn.wq.myandroidtoolspro.recyclerview.fragment.LicenseDialogFragment
import cn.wq.myandroidtoolspro.recyclerview.fragment.UpdateDialogFragment.Companion.create
import cn.wq.myandroidtoolspro.recyclerview.toolbar.BaseFragment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.File
import java.io.FileReader
import java.io.FileWriter
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Semaphore
import java.util.regex.Matcher
import kotlin.math.max

class AboutFragment : BaseFragment(), View.OnClickListener {
    private var pm: PackageManager? = null
    private var dialog: CustomProgressDialogFragment? = null
    private var checkedItems: BooleanArray? = null
    private var backupFilePath: String? = null
    private var isOnly3rd = false
    private var mContext: Context? = null
    private var restoreBtn: Button? = null
    private var pmChannelSpinner: Spinner? = null
    private var shizukuPermissionListener: Shizuku.OnRequestPermissionResultListener? = null
    private var shizukuBinderDeadListener: Shizuku.OnBinderDeadListener? = null
    private var shizukuBinderReceivedListener: Shizuku.OnBinderReceivedListener? = null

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
            if (Utils.isPmByIfw(mContext!!)) restoreForProByIfw(data)
            else startRxRestore(data)
        }

    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        requireActivity().addMenuProvider(object : MenuProvider {
            override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
                menuInflater.inflate(R.menu.about, menu)
            }

            override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
                val itemId = menuItem.itemId
                when (itemId) {
                    R.id.share -> {
                        val intent = Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, getString(R.string.share_information))
                        startActivity(intent)
                        return true
                    }

                    R.id.lincense -> {
                        LicenseDialogFragment().show(getChildFragmentManager(), "license")
                        return true
                    }

                    R.id.updateCheck -> {
                        checkUpdate()
                        return true
                    }

                    else -> return false
                }
            }
        }, getViewLifecycleOwner())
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
            version.text = versionName
        } catch (_: PackageManager.NameNotFoundException) {
        }

        val backupBtn = rootView.findViewById<Button>(R.id.backup)
        restoreBtn = rootView.findViewById(R.id.restore)



        backupBtn.setOnClickListener(this)
        restoreBtn!!.setOnClickListener(this)

        // Общий in-memory экземпляр префов из MatApp: прямой вызов
        // getDefaultSharedPreferences() здесь даёт StrictMode DiskReadViolation.
        val sharedPreferences = MatApp.defaultPrefs

        // Иконка в шапке: статичная (см. fragment_about.xml), но вариант зависит
        // от системного ночного режима — ночью тёмная, днём светлая. Иконку
        // лаунчера мы намеренно держим единой (без -night вариантов), поэтому
        // внутри приложения переключаем её кодом.
        val iconView = rootView.findViewById<ImageView>(R.id.icon)
        if (iconView != null) {
            iconView.setImageResource(
                if (Utils.isSystemNightMode(mContext!!)) R.mipmap.ic_launcher_dark
                else R.mipmap.ic_launcher
            )
        }

        initSpinnerLine(
            rootView,
            R.id.english,
            R.string.choose_language,
            R.array.language_options,
            LanguageUtils.getChoosedLanguage(sharedPreferences)
        ) { defaultPos: Int, newPos: Int ->
            if (defaultPos == newPos) return@initSpinnerLine
            sharedPreferences.edit { putInt(BaseActivity.PREFERENCE_LANGUAGE, newPos) }
            // Обновляем in-memory кэш локали (заполнен в MatApp.onCreate), иначе
            // после restartActivity новый BaseActivity.onCreate возьмёт старую
            // локаль и язык не переключится.
            LanguageUtils.cacheChoosedLocale(sharedPreferences)
            restartActivity()
        }

        val pmChannel = sharedPreferences.getInt(
            BaseActivity.PREFERENCE_PM_CHANNER,
            BaseActivity.PM_CHANNEL_ROOT_COMMAND
        )
        pmChannelSpinner = initSpinnerLine(
            rootView,
            R.id.pm_channel,
            R.string.pm_channel,
            R.array.pm_channel_options,
            pmChannel
        ) { _: Int, newPos: Int ->
            if (newPos == BaseActivity.PM_CHANNEL_IFW) {
                mergeAllIfwData()
            }
            if (sharedPreferences.getInt(
                    BaseActivity.PREFERENCE_PM_CHANNER,
                    BaseActivity.PM_CHANNEL_ROOT_COMMAND
                ) == newPos
            ) return@initSpinnerLine
            when (newPos) {
                BaseActivity.PM_CHANNEL_ROOT_COMMAND -> {
                    sharedPreferences.edit {
                        putInt(BaseActivity.PREFERENCE_PM_CHANNER, newPos)
                    }
                }

                BaseActivity.PM_CHANNEL_SHIZUKU -> {
                    if (!Shizuku.pingBinder()) {
                        pmChannelSpinner!!.setSelection(0)
                        // Различаем «Shizuku не установлен» и «установлен, но сервис
                        // не запущен» — в первом ведём пользователя к установке,
                        // во втором к запуску приложения Shizuku.
                        viewLifecycleOwner.lifecycleScope.launch {
                            try {
                                val installed = ShizukuUtil.isShizukuInstalled(pm!!)
                                Toast.makeText(
                                    mContext,
                                    if (installed) R.string.shizuku_not_running
                                    else R.string.shizuku_not_installed,
                                    Toast.LENGTH_SHORT
                                ).show()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Log.e(TAG, "Shizuku installed check error", e)
                                Toast.makeText(
                                    mContext,
                                    R.string.shizuku_not_installed,
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                        return@initSpinnerLine
                    }
                    viewLifecycleOwner.lifecycleScope.launch {
                        try {
                            val authorized = ShizukuUtil.isAuthorised()
                            if (authorized) {
                                sharedPreferences.edit {
                                    putInt(BaseActivity.PREFERENCE_PM_CHANNER, newPos)
                                }
                            } else {
                                requestShizukuAuthorize()
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.e(TAG, "isAuthorised error", e)
                            requestShizukuAuthorize()
                        }
                    }
                }

                BaseActivity.PM_CHANNEL_IFW -> {
                    sharedPreferences.edit {
                        putInt(BaseActivity.PREFERENCE_PM_CHANNER, newPos)
                    }
                }
            }
        }

        if (pmChannel == BaseActivity.PM_CHANNEL_SHIZUKU) {
            viewLifecycleOwner.lifecycleScope.launch {
                ensureShizukuAuthorised()
            }
        }

        // --- Слушатели Shizuku (жизненный цикл binder'а и результат запроса прав) ---
        // Результат requestPermission: только после подтверждения доступа можем
        // записать канал Shizuku в настройки (иначе после перезапуска снова
        // упадём на «не авторизован»).
        shizukuPermissionListener = object : Shizuku.OnRequestPermissionResultListener {
            override fun onRequestPermissionResult(requestCode: Int, grantResult: Int) {
                if (requestCode != REQUEST_CODE_SHIZUKU) return
                if (grantResult != PackageManager.PERMISSION_GRANTED) {
                    Toast.makeText(mContext, R.string.shizuku_auth_failed, Toast.LENGTH_SHORT)
                        .show()
                    return
                }
                sharedPreferences.edit {
                    putInt(BaseActivity.PREFERENCE_PM_CHANNER, BaseActivity.PM_CHANNEL_SHIZUKU)
                }
                Toast.makeText(mContext, R.string.shizuku_auth_success, Toast.LENGTH_SHORT)
                    .show()
            }
        }
        Shizuku.addRequestPermissionResultListener(shizukuPermissionListener!!)

        // Shizuku остановлен/перезапущен: команды через него больше не пойдут,
        // откатываем канал на root, чтобы не наткнуться на слепые ошибки.
        shizukuBinderDeadListener = object : Shizuku.OnBinderDeadListener {
            override fun onBinderDead() {
                if (sharedPreferences.getInt(
                        BaseActivity.PREFERENCE_PM_CHANNER,
                        BaseActivity.PM_CHANNEL_ROOT_COMMAND
                    ) != BaseActivity.PM_CHANNEL_SHIZUKU
                ) return
                pmChannelSpinner?.setSelection(0)
                sharedPreferences.edit {
                    putInt(BaseActivity.PREFERENCE_PM_CHANNER, BaseActivity.PM_CHANNEL_ROOT_COMMAND)
                }
                Toast.makeText(mContext, R.string.shizuku_not_running, Toast.LENGTH_SHORT).show()
            }
        }
        Shizuku.addBinderDeadListener(shizukuBinderDeadListener!!)

        // Binder получен уже после открытия фрагмента (Shizuku запущен позже)
        // или получен заново после рестарта сервера: если канал выбран Shizuku,
        // проверяем/запрашиваем доступ.
        shizukuBinderReceivedListener = object : Shizuku.OnBinderReceivedListener {
            override fun onBinderReceived() {
                if (sharedPreferences.getInt(
                        BaseActivity.PREFERENCE_PM_CHANNER,
                        BaseActivity.PM_CHANNEL_ROOT_COMMAND
                    ) != BaseActivity.PM_CHANNEL_SHIZUKU
                ) return
                viewLifecycleOwner.lifecycleScope.launch {
                    ensureShizukuAuthorised()
                }
            }
        }
        Shizuku.addBinderReceivedListenerSticky(shizukuBinderReceivedListener!!)

        return rootView
    }

    private fun restartActivity() {
        val activity = getActivity()
        activity?.finish()
        val intent = Intent()
        intent.putExtra("restart", true)
        intent.setClass(mContext!!, MainActivity::class.java)
        startActivity(intent)
        activity?.let {
            Utils.overrideActivityTransition(
                it,
                android.R.anim.fade_in,
                android.R.anim.fade_out
            )
        }
    }

    /**
     * Проверяет авторизацию Shizuku и при необходимости запрашивает права.
     * Общая точка для двух мест вызова: первичная проверка при выборе канала
     * Shizuku (onViewCreated) и повторная — при получении binder'а
     * (onBinderReceived, Shizuku запущен позже / перезапущен).
     * isAuthorised() — suspend: вызывать только из lifecycleScope.
     */
    private suspend fun ensureShizukuAuthorised() {
        try {
            if (!ShizukuUtil.isAuthorised()) {
                requestShizukuAuthorize()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "isAuthorised error", e)
            requestShizukuAuthorize()
        }
    }

    private fun requestShizukuAuthorize() {
        // Без живого binder'а API Shizuku (checkSelfPermission/requestPermission)
        // бросает IllegalStateException: binder haven't been received.
        // Такая ситуация возможна, если Shizuku остановлен между выбором канала
        // и запросом. В этом случае просто выходим — канал всё равно откатится
        // на root через OnBinderDeadListener.
        if (!Shizuku.pingBinder()) return
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            Shizuku.requestPermission(REQUEST_CODE_SHIZUKU)
        }
    }

    private fun initSpinnerLine(
        rootView: View,
        @IdRes id: Int,
        @StringRes labelStrRes: Int,
        @ArrayRes optionArrayRes: Int,
        defaultValPos: Int,
        listener: OnSpinnerItemSelectListener?
    ): Spinner? {
        val root = rootView.findViewById<View?>(id)
        if (root !is ViewGroup) {
            if (root != null) root.visibility = View.GONE
            return null
        }
        root.visibility = View.VISIBLE
        val label = root.findViewById<TextView>(R.id.label)
        label.setText(labelStrRes)
        var spinner: Spinner? = null
        var i = 0
        val count = root.size
        while (i < count) {
            val child = root.getChildAt(i)
            if (child is Spinner) {
                spinner = child
                break
            }
            i++
        }
        if (spinner == null) return null
        val options = resources.getStringArray(optionArrayRes)
        val arrayAdapter = ArrayAdapter(mContext!!, R.layout.spinner_list_item, options)
        arrayAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spinner.setAdapter(arrayAdapter)
        spinner.setSelection(defaultValPos)
        val finalSpinner: Spinner = spinner
        root.setOnClickListener { _: View? -> finalSpinner.performClick() }
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: AdapterView<*>?,
                view: View?,
                position: Int,
                id: Long
            ) {
                listener?.onItemSelected(defaultValPos, position)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {
            }
        }
        return spinner
    }

    override fun onClick(view: View) {
        val id = view.id
        if (id == R.id.backup) {
            if (!Utils.checkSDcard(mContext)) {
                launchStoragePermissionRequest(storagePermissionLauncher)
                return
            }
            if (Utils.isPmByIfw(mContext!!)) backupIfw()
            else showChooseDialog(true)
        } else if (id == R.id.restore) {
            if (!Utils.checkSDcard(mContext)) {
                launchStoragePermissionRequest(storagePermissionLauncher)
                return
            }
            showChooseDialog(false)
        }
    }

    private fun backupIfw() {
        viewLifecycleOwner.lifecycleScope.launch {
            showProgressDialog()
            try {
                val success = withContext(Dispatchers.IO) {
                    val destDir = File(mContext!!.externalCacheDir, UUID.randomUUID().toString())
                    if (!destDir.exists() && !destDir.mkdirs()) {
                        Log.e(TAG, "Не удалось создать директорию: " + destDir.absolutePath)
                        return@withContext false
                    }
                    try {
                        if (copySysIfwToTempDir(destDir)) return@withContext false
                        val files = destDir.listFiles { _: File?, name: String? ->
                            name!!.endsWith(IfwUtil.BACKUP_SYSTEM_FILE_EXT_OF_MINE)
                        }
                        if (files == null) return@withContext false
                        backupFilePath = generateBackupDir(true)
                        ZipUtil.zip(files, backupFilePath!!)
                        return@withContext true
                    } finally {
                        Utils.deleteFile(destDir)
                    }
                }
                if (success) {
                    hideProgressDialog(true)
                    backupFilePath?.let { path ->
                        Toast.makeText(
                            mContext,
                            getString(R.string.backup_done, path),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                } else {
                    hideProgressDialog(false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "backupIfw error", e)
                hideProgressDialog(false)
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

    private fun checkUpdate() {
        viewLifecycleOwner.lifecycleScope.launch {
            showProgressDialog(
                "check",
                getParentFragmentManager(),
                getString(R.string.checking_new_version)
            )
            try {
                val response = withContext(Dispatchers.IO) {
                    val url = getString(R.string.offical_website) + "/version"
                    val conn = URL(url).openConnection() as HttpURLConnection
                    conn.setConnectTimeout(30000)
                    conn.setReadTimeout(30000)
                    try {
                        BufferedReader(InputStreamReader(conn.getInputStream())).use { reader ->
                            val sb = StringBuilder()
                            var line: String?
                            while ((reader.readLine().also { line = it }) != null) sb.append(line)
                            sb.toString()
                        }
                    } finally {
                        conn.disconnect()
                    }
                }
                val json = JSONObject(response)
                val version = json.getString("version")
                if (version > pm!!.getPackageInfo(
                        mContext!!.packageName,
                        0
                    ).versionName!!
                ) {
                    val dialog = create(version, json.getString("info"), json.getString("url"))
                    dialog.show(getParentFragmentManager(), "update")
                } else {
                    Toast.makeText(mContext, R.string.no_new_version, Toast.LENGTH_SHORT).show()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "checkUpdate error", e)
                Toast.makeText(mContext, R.string.check_version_failed, Toast.LENGTH_SHORT)
                    .show()
            } finally {
                hideProgressDialog("check", getParentFragmentManager())
            }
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
        viewLifecycleOwner.lifecycleScope.launch {
            showProgressDialog()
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
                hideProgressDialog(isSuccess = true)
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
                hideProgressDialog(isSuccess = false)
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
                            Utils.getAttributeValueByName(parser, resources, "name") ?: continue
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

        viewLifecycleOwner.lifecycleScope.launch {
            showProgressDialog()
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
                hideProgressDialog(true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Restore failed", e)
                hideProgressDialog(isSuccess = false)
            }
        }
    }

    private fun mergeAllIfwData() {
        viewLifecycleOwner.lifecycleScope.launch {
            showProgressDialog("ifw_load", getParentFragmentManager())
            try {
                val result = withContext(Dispatchers.IO) {
                    val destDir = File(mContext!!.externalCacheDir, UUID.randomUUID().toString())
                    if (!destDir.exists() && !destDir.mkdirs()) {
                        Log.e(TAG, "Не удалось создать директорию: " + destDir.absolutePath)
                        return@withContext false
                    }
                    try {
                        if (copySysIfwToTempDir(destDir)) return@withContext false
                        val ifwEntry = IfwEntry()
                        val files = destDir.listFiles()
                        if (files != null) {
                            for (file in files) {
                                if (file.getName()
                                        .endsWith(IfwUtil.BACKUP_SYSTEM_FILE_EXT_OF_STANDARD)
                                ) {
                                    parseIfwFile(ifwEntry, IfwUtil.COMPONENT_FLAG_ALL, null, file)
                                }
                            }
                        }
                        val result = IfwUtil.saveIfwEntryToMySystemFile(mContext!!, ifwEntry)
                        ifwEntry.clear()
                        result
                    } finally {
                        Utils.deleteFile(destDir)
                    }
                }
                Toast.makeText(
                    mContext,
                    if (result) R.string.operation_done else R.string.operation_failed,
                    Toast.LENGTH_SHORT
                ).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "mergeAllIfwData error", e)
                Toast.makeText(mContext, R.string.operation_failed, Toast.LENGTH_SHORT).show()
            } finally {
                hideProgressDialog("ifw_load", getParentFragmentManager())
            }
        }
    }

    private fun restoreForProByIfw(data: Intent) {
        viewLifecycleOwner.lifecycleScope.launch {
            showProgressDialog()
            try {
                val result = withContext(Dispatchers.IO) {
                    val dir = File(mContext!!.externalCacheDir, UUID.randomUUID().toString())
                    if (!dir.exists() && !dir.mkdirs()) {
                        Log.e(TAG, "Не удалось создать директорию: " + dir.absolutePath)
                        return@withContext false
                    }
                    try {
                        unzip(data.getStringExtra("path"), dir)
                        copyToIfwDir(dir)
                    } finally {
                        Utils.deleteFile(dir)
                    }
                }
                hideProgressDialog(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "restoreForProByIfw error", e)
                hideProgressDialog(false)
            }
        }
    }

    private fun showProgressDialog() {
        if (dialog == null) {
            dialog = CustomProgressDialogFragment()
            dialog!!.setStyle(DialogFragment.STYLE_NO_TITLE, 0)
            dialog!!.setCancelable(false)
        }
        if (activity != null && !dialog!!.isAdded) {
            dialog!!.show(requireActivity().supportFragmentManager, "dialog")
        }
    }

    private fun hideProgressDialog(isSuccess: Boolean) {
        if (dialog != null) {
            dialog!!.dismissAllowingStateLoss()
            dialog = null
            val toast = Toast.makeText(
                mContext,
                if (isSuccess) R.string.operation_done else R.string.operation_failed,
                Toast.LENGTH_SHORT
            )
            toast.show()

        }
    }

    private fun restoreMultiComponents(cmd: String?): Boolean {
        if (TextUtils.isEmpty(cmd?.trim { it <= ' ' } ?: "")) return true
        if (Utils.isRootGrantedOrInit()) {
            val r = Utils.runMultiPmDisableCommand(
                Matcher.quoteReplacement(cmd!!)
            )
            return r > 0 || r == -2
        }
        // Канал Shizuku: чанк выполняется одним удалённым шеллом ("sh -c",
        // команды внутри разделены \n и выполняются последовательно).
        // Критерии успеха те же, что и для root: чистый код возврата или
        // ошибка "component does not exist" (-2), которая допускается.
        if (Utils.isPmByShizuku(mContext!!) && Shizuku.pingBinder()) {
            val result = ShizukuUtil.runShizukuCommandForFullResult(cmd!!) ?: return false
            val code = Utils.analyzePmDisableResult(result.err)
            return code == -2 || result.exitCode == 0
        }
        return false
    }

    override fun onDestroy() {
        super.onDestroy()
        shizukuPermissionListener?.let { Shizuku.removeRequestPermissionResultListener(it) }
        shizukuBinderDeadListener?.let { Shizuku.removeBinderDeadListener(it) }
        shizukuBinderReceivedListener?.let { Shizuku.removeBinderReceivedListener(it) }
        shizukuPermissionListener = null
        shizukuBinderDeadListener = null
        shizukuBinderReceivedListener = null
        dialog = null
    }

    private fun interface OnSpinnerItemSelectListener {
        fun onItemSelected(defaultPos: Int, newPos: Int)
    }

    companion object {
        private const val TAG = "AboutFragment"
        private const val REQUEST_CODE_SHIZUKU = 250
    }
}
