package cn.wq.myandroidtoolspro.recyclerview.fragment.about

import android.app.Activity
import android.content.Context
import android.content.DialogInterface
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.AssetManager
import android.os.Bundle
import android.text.TextUtils
import android.util.Log
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import cn.wq.myandroidtoolspro.MainActivity
import cn.wq.myandroidtoolspro.MainActivity.OnBackListener
import cn.wq.myandroidtoolspro.R
import cn.wq.myandroidtoolspro.helper.ApkIconLoader
import cn.wq.myandroidtoolspro.helper.IfwUtil
import cn.wq.myandroidtoolspro.helper.ToolbarStyleHelper
import cn.wq.myandroidtoolspro.helper.Utils
import cn.wq.myandroidtoolspro.helper.ZipUtil
import cn.wq.myandroidtoolspro.model.BackupEntry
import cn.wq.myandroidtoolspro.recyclerview.fragment.CustomProgressDialogFragment
import cn.wq.myandroidtoolspro.recyclerview.toolbar.RecyclerWithToolbarFragment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedReader
import java.io.File
import java.io.FileReader
import java.io.FileWriter
import java.io.IOException
import java.util.UUID


class BackupEditFragment : RecyclerWithToolbarFragment(), OnBackListener {
    private var mAdapter: BackupAdapter? = null
    private var path: String? = null
    private var toggleMenuItem: MenuItem? = null
    private var mContext: Context? = null
    private val mIconLoader = ApkIconLoader.instance
    private var isIfwFile = false
    private var isNewFormat = false //是否是包含组件类型的新格式
    private var hasChanged = false //上个页面的列表需要刷新（改名、删除）
    private var hasDelete = false

    override fun onAttach(context: Context) {
        super.onAttach(context)
        mContext = context
        if (context is MainActivity) {
            context.addOnBackListener(this)
        }
    }

    override fun onDetach() {
        super.onDetach()
        (mContext as MainActivity).removeOnBackListener()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        getParentFragmentManager().setFragmentResultListener(
            "rename",
            this
        ) { requestKey: String?, bundle: Bundle? ->
            val newPath = bundle!!.getString("path")
            if (newPath != null) {
                initActionbar(1, newPath)
                hasChanged = true
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        setHasOptionsMenu(true)
        path = requireArguments().getString("path")
        mAdapter = BackupAdapter(mContext)
        setAdapter(mAdapter)
        setEmptyText(getString(R.string.empty))
        initActionbar(1, path!!.substring(path!!.lastIndexOf("/") + 1))

        isIfwFile = path!!.endsWith(IfwUtil.BACKUP_LOCAL_FILE_EXT)
        loadData()
    }

    override fun onCreateOptionsMenu(menu: Menu, inflater: MenuInflater) {
        super.onCreateOptionsMenu(menu, inflater)
        inflater.inflate(R.menu.backup_edit, menu)

        toggleMenuItem = menu.findItem(R.id.toggle_name)

        if (!isIfwFile) {
            val ifw = menu.findItem(R.id.save_as_ifw)
            ifw.isVisible = true
        }
        ToolbarStyleHelper.tintMenu(menu, requireContext())
    }

    override fun onBack() {
        val result = Bundle()
        result.putInt(
            "resultCode",
            if (hasChanged) Activity.RESULT_OK else (if (hasDelete) Activity.RESULT_FIRST_USER else Activity.RESULT_CANCELED)
        )
        getParentFragmentManager().setFragmentResult("edit_result", result)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.toggle_name -> {
                val isFullMode = mAdapter!!.toggleName()
                toggleMenuItem!!.setIcon(if (isFullMode) R.drawable.ic_short_name else R.drawable.ic_full_name_white)
                ToolbarStyleHelper.tintMenuItem(toggleMenuItem, requireContext())
            }

            R.id.save -> save()
            R.id.rename -> {
                val renameDialog = RenameDialogFragment.newInstance(isIfwFile, path)
                renameDialog.show(
                    requireActivity().supportFragmentManager, "rename"
                )
            }

            R.id.save_as_ifw ->
                //从menifest中获取类型
                saveAsIfw()

            else -> {}
        }
        return super.onOptionsItemSelected(item)
    }

    private fun loadData() {
        if (isIfwFile) {
            loadDataIfw()
        } else {
            loadDataNotIfw()
        }
    }

    private fun saveAsIfw() {
        val count = mAdapter!!.itemCount
        if (count == 0) {
            Toast.makeText(mContext, R.string.backup_content_empty, Toast.LENGTH_SHORT).show()
            return
        }

        viewLifecycleOwner.lifecycleScope.launch {
            CustomProgressDialogFragment.showProgressDialog("saveToIfw", requireFragmentManager())
            try {
                withContext(Dispatchers.IO) {
                    if (!isNewFormat) {
                        val pkg2Coms: MutableMap<String?, MutableList<BackupEntry>> = HashMap()
                        val pm = mContext!!.getPackageManager()
                        var prePkgName: String? = null

                        fun addComs2Pkg(
                            pkg2Coms: MutableMap<String?, MutableList<BackupEntry>>,
                            entry: BackupEntry
                        ) {
                            val coms =
                                pkg2Coms.computeIfAbsent(entry.packageName) { _: String? -> ArrayList() }
                            coms.add(entry)
                        }

                        fun parseComType(pkg2Coms: MutableMap<String?, MutableList<BackupEntry>>) {
                            val name2Com: MutableMap<String?, BackupEntry?> = HashMap()
                            for (mapEntry in pkg2Coms.entries) {
                                val packageName: String = mapEntry.key!!
                                val coms: MutableList<BackupEntry> = mapEntry.value
                                name2Com.clear()
                                for (entry in coms) {
                                    if (entry.className?.startsWith(".") == true) {
                                        entry.className = entry.packageName + entry.className
                                    }
                                    name2Com[entry.className] = entry
                                }
                                try {
                                    val targetContent =
                                        requireContext().createPackageContext(packageName, 0)
                                    val assetManager = targetContent.assets
                                    val sourceDir = mContext!!.getPackageManager()
                                        .getApplicationInfo(packageName, 0).sourceDir
                                    val addAssetPath = AssetManager::class.java.getMethod(
                                        "addAssetPath",
                                        String::class.java
                                    )
                                    val cookie = addAssetPath.invoke(assetManager, sourceDir) as Int
                                    val parser = assetManager.openXmlResourceParser(
                                        cookie,
                                        "AndroidManifest.xml"
                                    )
                                    val resources = targetContent.resources
                                    val innerDepth = parser.depth
                                    var type: Int
                                    while ((parser.next()
                                            .also { type = it }) != XmlPullParser.END_DOCUMENT &&
                                        (type != XmlPullParser.END_TAG || parser.depth > innerDepth)
                                    ) {
                                        if (type == XmlPullParser.END_TAG || type == XmlPullParser.TEXT) continue
                                        val typeName = parser.name
                                        if ("receiver" == typeName || "service" == typeName ||
                                            "activity" == typeName || "activity-alias" == typeName
                                        ) {
                                            val className = Utils.getAttributeValueByName(
                                                parser,
                                                resources,
                                                "name"
                                            )
                                            val entry = name2Com[className] ?: continue
                                            when (typeName[0]) {
                                                'a' -> entry.cType = IfwUtil.COMPONENT_FLAG_ACTIVITY
                                                'r' -> entry.cType = IfwUtil.COMPONENT_FLAG_RECEIVER
                                                's' -> entry.cType = IfwUtil.COMPONENT_FLAG_SERVICE
                                            }
                                        }
                                    }
                                } catch (e: Exception) {
                                    e.printStackTrace()
                                    Log.e(TAG, "parseComType error", e)
                                }
                            }
                        }

                        for (i in 0..<count) {
                            val entry = mAdapter!!.getItem(i)
                            if (i > 1 && TextUtils.equals(prePkgName, entry.packageName)) {
                                val pre = mAdapter!!.getItem(i - 1)
                                entry.isSystem = pre.isSystem
                                addComs2Pkg(pkg2Coms, entry)
                            } else {
                                try {
                                    val aInfo = pm.getApplicationInfo(entry.packageName!!, 0)
                                    entry.isSystem =
                                        (aInfo.flags and ApplicationInfo.FLAG_SYSTEM) > 0
                                } catch (e: Exception) {
                                    continue
                                }
                                prePkgName = entry.packageName
                                addComs2Pkg(pkg2Coms, entry)
                            }
                        }
                        parseComType(pkg2Coms)
                        pkg2Coms.clear()
                    }
                    val newPath = path + IfwUtil.BACKUP_LOCAL_FILE_EXT
                    saveToIfwFormat(newPath)
                }
                Toast.makeText(
                    mContext,
                    getString(R.string.format_save_path, path + IfwUtil.BACKUP_LOCAL_FILE_EXT),
                    Toast.LENGTH_SHORT
                ).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
                Toast.makeText(mContext, R.string.operation_failed, Toast.LENGTH_SHORT).show()
            } finally {
                CustomProgressDialogFragment.hideProgressDialog(
                    "saveToIfw",
                    requireFragmentManager()
                )
            }
        }
    }


    /**
     * 非ifw模式
     */
    private fun loadDataNotIfw() {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                setListShown(shown = false, animate = true)
                val result = withContext(Dispatchers.IO) {
                    val entries: MutableList<BackupEntry?> = ArrayList()
                    val fileReader = FileReader(path)
                    val reader = BufferedReader(fileReader)
                    var s: String?
                    while ((reader.readLine().also { s = it }) != null) {
                        val strs: Array<String?> =
                            s!!.split(" ".toRegex()).dropLastWhile { it.isEmpty() }.toTypedArray()
                        if (strs.size > 1) {
                            s = strs[0]!!.trim { it <= ' ' }
                        }
                        val index = s.indexOf("/")
                        if (index < 0) {
                            continue
                        }
                        val entry = BackupEntry()

                        if (strs.size > 1) {
                            val types = strs[1]!!.trim { it <= ' ' }
                            if (types.length > 1) {
                                if (!isNewFormat) {
                                    isNewFormat = true
                                }
                                entry.isSystem = types[0] == 's'
                                when (types[1]) {
                                    'a' -> entry.cType = IfwUtil.COMPONENT_FLAG_ACTIVITY
                                    'r' -> entry.cType = IfwUtil.COMPONENT_FLAG_RECEIVER
                                    's' -> entry.cType = IfwUtil.COMPONENT_FLAG_SERVICE
                                }
                            }
                        }

                        entry.packageName = s.substring(0, index)
                        entry.className = s.substring(index + 1)
                        if (entry.className?.startsWith(".") == true) {
                            entry.className = entry.packageName + entry.className
                        }
                        val pm = mContext!!.getPackageManager()
                        try {
                            val aInfo = pm.getApplicationInfo(entry.packageName!!, 0)
                            val c = aInfo.loadLabel(pm)
                            if (TextUtils.isEmpty(c)) {
                                entry.appName = entry.packageName
                            } else {
                                entry.appName = c.toString()
                            }
                            entries.add(entry)
                        } catch (ignored: PackageManager.NameNotFoundException) {
                        }
                    }
                    fileReader.close()
                    entries
                }
                setListShown(shown = true, animate = true)
                mAdapter!!.addData(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
                Toast.makeText(
                    mContext,
                    R.string.failed_to_load_backup_file,
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun loadDataIfw() {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                setListShown(shown = false, animate = true)
                val result = withContext(Dispatchers.IO) {
                    fun parseComponent(
                        result: MutableList<BackupEntry?>,
                        componentMap: MutableMap<*, MutableSet<String?>>?,
                        appName: CharSequence?,
                        pkgName: String?,
                        cType: Int
                    ) {
                        if (componentMap == null) {
                            return
                        }
                        val componentSet = componentMap[pkgName] ?: return
                        if (cType != IfwUtil.COMPONENT_FLAG_ACTIVITY && cType != IfwUtil.COMPONENT_FLAG_RECEIVER && cType != IfwUtil.COMPONENT_FLAG_SERVICE) {
                            return
                        }
                        for (service in componentSet) {
                            val entry = BackupEntry()
                            entry.appName = appName?.toString() ?: ""
                            entry.className = service
                            entry.packageName = pkgName
                            entry.cType = cType
                            result.add(entry)
                        }
                    }

                    //临时目录
                    val dir = File(mContext!!.getExternalCacheDir(), UUID.randomUUID().toString())
                    if (!dir.exists()) {
                        dir.mkdirs()
                    }
                    ZipUtil.unzip(path, dir)

                    val files = dir.listFiles { _: File?, name: String? ->
                        name!!.endsWith(IfwUtil.BACKUP_SYSTEM_FILE_EXT_OF_MINE)
                    }

                    val entries: MutableList<BackupEntry?> = ArrayList()
                    val pm = mContext!!.getPackageManager()
                    for (f in requireNotNull(files)) {
                        val pkgName = f.getName().substring(0, f.getName().length - 5)
                        var aInfo: ApplicationInfo? = null
                        try {
                            aInfo = pm.getApplicationInfo(pkgName, 0)
                        } catch (ignored: PackageManager.NameNotFoundException) {
                        }
                        if (aInfo == null) {
                            f.delete()
                            continue
                        }
                        val appName = aInfo.loadLabel(pm)
                        val ifwEntry = IfwUtil.parseIfwFile(IfwUtil.COMPONENT_FLAG_ALL, pkgName, f)
                        parseComponent(
                            entries,
                            ifwEntry.serviceMap,
                            appName,
                            pkgName,
                            IfwUtil.COMPONENT_FLAG_SERVICE
                        )
                        parseComponent(
                            entries,
                            ifwEntry.receiverMap,
                            appName,
                            pkgName,
                            IfwUtil.COMPONENT_FLAG_RECEIVER
                        )
                        parseComponent(
                            entries,
                            ifwEntry.activityMap,
                            appName,
                            pkgName,
                            IfwUtil.COMPONENT_FLAG_ACTIVITY
                        )
                    }
                    //临时目录可以删除了
                    if (dir.exists()) {
                        dir.delete()
                    }
                    entries
                }
                setListShown(shown = true, animate = true)
                mAdapter!!.addData(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
                Toast.makeText(
                    mContext,
                    R.string.failed_to_load_backup_file,
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }


    private fun save() {
        viewLifecycleOwner.lifecycleScope.launch {
            CustomProgressDialogFragment.showProgressDialog("save", requireFragmentManager())
            try {
                withContext(Dispatchers.IO) {
                    if (isIfwFile) {
                        saveToIfwFormat()
                    } else {
                        saveNoIfw()
                    }
                }
                Toast.makeText(
                    mContext,
                    R.string.operation_done,
                    Toast.LENGTH_SHORT
                ).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
                Log.e(TAG, "save error", e)
                Toast.makeText(mContext, R.string.operation_failed, Toast.LENGTH_SHORT).show()
            } finally {
                CustomProgressDialogFragment.hideProgressDialog("save", requireFragmentManager())
            }
        }
    }

    @Throws(Exception::class)
    private fun saveToIfwFormat(destIfwPath: String? = path) {
        val list: MutableList<BackupEntry> = ArrayList()
        var prePkgName: String? = null
        //临时目录
        val dir = File(mContext!!.getExternalCacheDir(), UUID.randomUUID().toString())
        if (!dir.exists()) {
            dir.mkdirs()
        }

        val count = mAdapter!!.itemCount
        for (i in 0..<count) {
            val entry = mAdapter!!.getItem(i)
            if (entry.packageName == null) {
                continue
            }
            if (!TextUtils.equals(prePkgName, entry.packageName)) {
                if (prePkgName != null) {
                    if (!list.isEmpty()) {
                        //保存上一个app的ifw
                        IfwUtil.saveComponentIfwToLocal(prePkgName, list, dir.absolutePath)
                        list.clear()
                    }
                }
                prePkgName = entry.packageName
            }
            list.add(entry)
        }

        if (!list.isEmpty() && prePkgName != null) {
            //最后一个app的ifw
            IfwUtil.saveComponentIfwToLocal(prePkgName, list, dir.absolutePath)
            list.clear()
        }

        ZipUtil.zip(requireNotNull(dir.listFiles()), requireNotNull(destIfwPath))
        //临时目录可以删除了
        if (dir.exists()) {
            dir.delete()
        }
    }

    @Throws(IOException::class)
    private fun saveNoIfw() {
        val sb = StringBuilder()
        for (i in 0..<mAdapter!!.itemCount) {
            val entry = mAdapter!!.getItem(i)
            sb.append(entry.packageName)
                .append("/")
                .append(entry.className)
                .append("\n")
        }
        val writer = FileWriter(path)
        writer.write(sb.toString())
        writer.flush()
        writer.close()
    }

    private fun handleEmptyBackupFile() {
        AlertDialog.Builder(mContext!!)
            .setTitle(R.string.hint_first_time)
            .setMessage(R.string.hint_delete_empty_backup_file)
            .setPositiveButton(
                R.string.ok
            ) { dialog: DialogInterface?, which: Int ->
                val file = File(path)
                if (file.exists()) {
                    file.delete()
                }
                hasDelete = true
                //                        onBack();
                requireActivity().onBackPressedDispatcher.onBackPressed()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private inner class BackupAdapter(private val mContext: Context?) :
        RecyclerView.Adapter<BackupViewHolder>() {
        val data: MutableList<BackupEntry> = ArrayList()
        private var isFullName = false

        fun addData(list: MutableList<BackupEntry?>?) {
            data.clear()
            if (list != null) {
                data.addAll(list.filterNotNull())
            }
            notifyDataSetChanged()

            if (data.isEmpty()) {
                handleEmptyBackupFile()
            }
        }

        fun toggleName(): Boolean {
            isFullName = !isFullName
            notifyDataSetChanged()
            return isFullName
        }

        fun getItem(position: Int): BackupEntry {
            return data[position]
        }

        override fun onCreateViewHolder(
            parent: ViewGroup,
            viewType: Int
        ): BackupViewHolder {
            return BackupViewHolder(
                LayoutInflater.from(mContext)
                    .inflate(R.layout.item_backup_component_list, parent, false)
            )
        }

        override fun onBindViewHolder(holder: BackupViewHolder, position: Int) {
            val entry = data[position]

            if (isFullName) {
                holder.className.text = entry.className
            } else {
                val cn = entry.className
                holder.className.text = cn?.let { it.substring(it.lastIndexOf(".") + 1) }
            }

            holder.appName.text = entry.appName

            mIconLoader.load(mContext, entry.packageName, holder.icon)

            holder.close.setOnClickListener { v: View? ->
                data.removeAt(position)
                notifyItemRemoved(position)
                notifyItemRangeChanged(position, itemCount)
            }
        }

        override fun getItemCount(): Int {
            return data.size
        }

    }

    class BackupViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val appName: TextView = itemView.findViewById(R.id.app_name)
        val className: TextView = itemView.findViewById(R.id.class_name)
        val close: ImageButton = itemView.findViewById(R.id.close)
        val icon: ImageView? = itemView.findViewById(R.id.icon)
    }

    companion object {
        private const val TAG = "BackupEditFragment"
    }
}
