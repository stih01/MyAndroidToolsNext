package myandroidtools.next.recyclerview.fragment

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.text.TextUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.recyclerview.widget.RecyclerView
import myandroidtools.next.R
import myandroidtools.next.helper.ApkIconLoader
import myandroidtools.next.helper.IfwUtil
import myandroidtools.next.helper.Utils
import myandroidtools.next.model.CnEntry
import myandroidtools.next.recyclerview.adapter.AbstractComponentAdapter
import myandroidtools.next.recyclerview.multi.MultiSelectableViewHolder
import myandroidtools.next.recyclerview.multi.MultiSelectionUtils
import myandroidtools.next.recyclerview.toolbar.MultiSectionWithToolbarRecyclerFragment
import java.io.File
import java.util.Objects
import java.util.UUID
import kotlin.concurrent.thread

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
        // Utils caches the external cache path so repeated fragment opens do not
        // trigger Context#getExternalCacheDir() disk checks on the main thread.
        ifwTempDir = File(Utils.getExternalCachePath(mContext!!), UUID.randomUUID().toString())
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
                    tempDir.delete()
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
        mAdpater?.setData(loadData())
    }

    override val isSupportIfw: Boolean get() = cType > 0

    override fun disableByIfw(vararg positions: Int?): Boolean {
        if (positions.isEmpty()) {
            return true
        }
        var pkg: String? = null
        val prePkgPos: MutableList<Int?> = ArrayList()
        for (pos in positions) {
            if (pos == null) continue
            val entry = mAdpater!!.getItem(pos)
            if (entry == null || entry.packageName == null) {
                continue
            }
            if (pkg == null) {
                pkg = entry.packageName
                prePkgPos.clear()
                prePkgPos.add(pos)
                continue
            }
            if (!TextUtils.equals(pkg, entry.packageName)) {
                val section = IfwUtil.saveComponentIfw(
                    mContext!!, pkg, mIfwEntry, mAdpater!!, cType,
                    useParentIfw, ifwTempDir, *prePkgPos.filterNotNull().toIntArray()
                )
                if (!section) {
                    return false
                }
                pkg = entry.packageName
                prePkgPos.clear()
            }
            prePkgPos.add(pos)
        }
        if (!prePkgPos.isEmpty()) {
            val section = IfwUtil.saveComponentIfw(
                mContext!!, Objects.requireNonNull<String?>(pkg), mIfwEntry, mAdpater!!, cType,
                useParentIfw, ifwTempDir, *prePkgPos.filterNotNull().toIntArray()
            )
            if (!section) {
                return false
            }
            prePkgPos.clear()
        }

        return true
    }

    override fun loadData(): MutableList<CnEntry?> {
        val isIfw = isSupportIfw && Utils.isPmByIfw(mContext!!)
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
            val models = Utils.getComponentModels(
                mContext!!,
                aInfo.packageName,
                type,
                aInfo.sourceDir,
                sort = false
            )
            if (models.isEmpty()) {
                continue
            }
            val appLabel = Utils.getAppLabel(pm, aInfo)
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
                    entry.enabled = Utils.isComponentEnabled(model, pm)
                }

                result.add(entry)
            }
        }
        result.sortWith(Comparator { lhs: CnEntry?, rhs: CnEntry? ->
            var result1 = lhs!!.packageName!!.compareTo(rhs!!.packageName!!)
            if (result1 == 0) {
                result1 = Utils.compareSimpleClassNames(lhs.className!!, rhs.className!!)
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

            if (isSupportIfw && Utils.isPmByIfw(mContext!!)) {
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
        /**
         * @see Utils.getComponentModels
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
