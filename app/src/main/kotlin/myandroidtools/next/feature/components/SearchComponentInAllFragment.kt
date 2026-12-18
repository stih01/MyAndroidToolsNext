package myandroidtools.next.feature.components

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.text.TextUtils
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import myandroidtools.next.R
import myandroidtools.next.core.system.ApkIconLoader
import myandroidtools.next.core.privileges.IfwUtil
import myandroidtools.next.core.privileges.IfwUtil.IfwEntry
import myandroidtools.next.core.model.CnEntry
import myandroidtools.next.core.ui.list.AbstractComponentAdapter
import myandroidtools.next.core.ui.list.MultiSelectableViewHolder
import myandroidtools.next.core.ui.list.MultiSelectionUtils
import myandroidtools.next.core.ui.base.MultiSectionWithToolbarRecyclerFragment
import java.io.File
import java.util.Objects
import java.util.UUID
import kotlin.concurrent.thread
import myandroidtools.next.core.data.DataFileHelper
import myandroidtools.next.core.privileges.RootUtil

class SearchComponentInAllFragment : MultiSectionWithToolbarRecyclerFragment<CnEntry>() {
    private var type = 0
    private var cType = 0
    private var mAdpater: CnAdpater? = null
    private var mContext: Context? = null
    private var ifwTempDir: File? = null
    private val mIconLoader = ApkIconLoader.instance

    override fun onAttach(context: Context) {
        super.onAttach(context)
        mContext = context
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val data = arguments
        type = Objects.requireNonNull<Bundle?>(data).getInt("type")
        // DataFileHelper caches the external cache path so repeated fragment opens do not
        // trigger Context#getExternalCacheDir() disk checks on the main thread.
        val cacheBase = DataFileHelper.getExternalCachePath(mContext!!) ?: mContext!!.cacheDir.absolutePath
        ifwTempDir = File(cacheBase, UUID.randomUUID().toString())
    }

    override fun onDestroy() {
        super.onDestroy()
        // Удаление временной папки выносим на фоновый поток: обращение к
        // файловой системе (File.delete) на главном потоке даёт StrictMode
        // DiskReadViolation в onDestroy.
        val tempDir = ifwTempDir
        if (tempDir != null) {
            thread(start = true) {
                try {
                    DataFileHelper.deleteFile(tempDir)
                } catch (_: Throwable) {
                    // игнорируем — файл уже может отсутствовать
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val title: String?
        when (type) {
            1 -> {
                title = getString(R.string.search_in_all_receiver)
                cType = IfwUtil.COMPONENT_FLAG_RECEIVER
            }

            2 -> {
                title = getString(R.string.search_in_all_activity)
                cType = IfwUtil.COMPONENT_FLAG_ACTIVITY
            }

            3 -> {
                title = getString(R.string.search_in_all_provider)
            }

            else -> {
                title = getString(R.string.search_in_all_services)
                cType = IfwUtil.COMPONENT_FLAG_SERVICE
            }
        }
        initActionbar(title)
    }

    override fun generateAdapter(): AbstractComponentAdapter<CnEntry?> {
        return CnAdpater(mContext).also { mAdpater = it }
    }

    override fun reloadData(vararg checkedItemPositions: Int?) {
        val ctx = mContext ?: context
        val adapter = mAdpater
        if (ctx != null && adapter != null && isSupportIfw && RootUtil.isPmByIfw(ctx)
            && mIfwEntry != null && mIfwEntry !== IfwEntry.ROOT_ERROR
            && adapter.itemCount > 0
        ) {
            val validPositions = checkedItemPositions.filterNotNull()
                .filter { it in 0 until adapter.itemCount }
            val positionsToUpdate = validPositions.ifEmpty { (0 until adapter.itemCount).toList() }
            for (pos in positionsToUpdate) {
                val entry = adapter.getItem(pos) ?: continue
                val pkg = entry.packageName ?: continue
                val cls = entry.className ?: continue
                entry.isIfwed = IfwUtil.isComponentInIfw(pkg, cls, cType, mIfwEntry)
            }
            if (validPositions.isNotEmpty()) {
                for (pos in validPositions) {
                    adapter.notifyItemChanged(pos)
                }
            } else {
                adapter.notifyDataSetChanged()
            }
            return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val list = withContext(Dispatchers.IO) { loadData() }
                if (isAdded) {
                    mAdpater?.setData(list)
                    reapplySearchFilterIfExpanded()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Reload search components failed", e)
            }
        }
    }

    override val isSupportIfw: Boolean get() = cType > 0

    override fun disableByIfw(vararg positions: Int?): Boolean {
        if (positions.isEmpty()) {
            return true
        }
        val tempDir = ifwTempDir ?: return false
        if (mIfwEntry == null || mIfwEntry === IfwEntry.ROOT_ERROR) {
            loadAllMyIfw(tempDir)
        }
        val targetIfw = mIfwEntry
        if (targetIfw == null || targetIfw === IfwEntry.ROOT_ERROR) {
            return false
        }
        val grouped = LinkedHashMap<String, MutableList<Int>>()
        val itemCount = mAdpater?.itemCount ?: 0
        for (pos in positions) {
            if (pos == null || pos < 0 || pos >= itemCount) continue
            val entry = mAdpater!!.getItem(pos) ?: continue
            val pkg = entry.packageName ?: continue
            grouped.getOrPut(pkg) { ArrayList() }.add(pos)
        }
        for ((pkg, pkgPositions) in grouped) {
            val saved = IfwUtil.saveComponentIfw(
                mContext!!,
                pkg,
                targetIfw,
                mAdpater!!,
                cType,
                tempDir,
                *pkgPositions.toIntArray()
            )
            if (!saved) {
                return false
            }
        }
        return true
    }

    override fun loadData(): MutableList<CnEntry?> {
        val isIfw = isSupportIfw && RootUtil.isPmByIfw(mContext!!)
        if (isIfw) {
            loadAllMyIfw(ifwTempDir!!)
        }

        val result: MutableList<CnEntry?> = ArrayList()
        val pm = mContext!!.getPackageManager()
        val aInfos = pm.getInstalledApplications(0)
        for (aInfo in aInfos) {
            if (aInfo == null) {
                continue
            }
            val isSystem = (aInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            if (isIfw && isSystem) {
                continue
            }
            val models = ComponentInspector.getComponentModels(
                mContext!!,
                aInfo.packageName,
                type,
                aInfo.sourceDir,
                sort = false
            )
            if (models.isEmpty()) {
                continue
            }
            val appLabel = ComponentInspector.getAppLabel(pm, aInfo)
            for (model in models) {
                if (model == null) {
                    continue
                }
                val entry = CnEntry()
                entry.isSystem = isSystem
                entry.packageName = aInfo.packageName
                entry.className = model.className
                entry.label = appLabel
                if (isIfw) {
                    entry.isIfwed = IfwUtil.isComponentInIfw(
                        entry.packageName!!,
                        model.className,
                        cType,
                        mIfwEntry
                    )
                } else {
                    entry.enabled = ComponentInspector.isComponentEnabled(model, pm)
                }

                result.add(entry)
            }
        }
        result.sortWith(Comparator { lhs: CnEntry?, rhs: CnEntry? ->
            var result1 = lhs!!.packageName!!.compareTo(rhs!!.packageName!!)
            if (result1 == 0) {
                result1 = ComponentInspector.compareSimpleClassNames(lhs.className!!, rhs.className!!)
            }
            result1
        })
        return result
    }

    private inner class CnAdpater(context: Context?) :
        AbstractComponentAdapter<CnEntry?>(context!!) {
        override fun onCreateViewHolder(
            parent: ViewGroup,
            viewType: Int
        ): RecyclerView.ViewHolder {
            return this@SearchComponentInAllFragment.VHolder(
                LayoutInflater.from(mContext).inflate(
                    R.layout.item_component_in_search_all, parent, false
                )
            )
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val vHolder = holder as VHolder
            val entry = getItem(position)

            if (isFullName) {
                vHolder.className.text = entry?.className
            } else {
                vHolder.className.text = entry?.className
                    ?.substring(entry.className!!.lastIndexOf(".") + 1)
            }

            vHolder.label.text = entry?.label
            vHolder.checkBox.setChecked(entry?.enabled ?: false)
            mIconLoader.load(mContext, entry?.packageName, vHolder.icon)

            if (isSupportIfw && RootUtil.isPmByIfw(mContext!!)) {
                vHolder.checkBox.visibility = View.GONE
                vHolder.wall.setVisibility(if (entry?.isIfwed == true) View.VISIBLE else View.INVISIBLE)
                vHolder.className.setTextColor(primaryTextColor)
            } else {
                vHolder.checkBox.visibility = View.VISIBLE
                vHolder.wall.setVisibility(View.GONE)
                vHolder.className.setTextColor(if (entry?.enabled == true) primaryTextColor else redTextColor)
            }

            vHolder.itemView.isSelected = multiController?.isSelectedAtPosition(position) ?: false
        }
    }

    private inner class VHolder(itemView: View) : MultiSelectableViewHolder(itemView) {
        val checkBox: SwitchCompat = itemView
            .findViewById(R.id.checkbox)
        val className: TextView = itemView.findViewById(R.id.className)
        val label: TextView = itemView.findViewById(R.id.label)
        val icon: ImageView? = itemView.findViewById(R.id.icon)
        val wall: ImageView = itemView.findViewById(R.id.wall)

        override fun loadMultiController(): MultiSelectionUtils.Controller? {
            return multiController
        }
    }

    companion object {
        private const val TAG = "SearchCompInAllFrag"

        /**
         * @see ComponentInspector.getComponentModels
         */
        fun newInstance(type: Int): SearchComponentInAllFragment {
            val args = Bundle()
            args.putInt("type", type)
            val f = SearchComponentInAllFragment()
            f.setArguments(args)
            return f
        }
    }
}
