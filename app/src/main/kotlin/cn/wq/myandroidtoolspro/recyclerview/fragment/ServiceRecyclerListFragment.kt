package cn.wq.myandroidtoolspro.recyclerview.fragment

import android.content.Context
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import cn.wq.myandroidtoolspro.R
import cn.wq.myandroidtoolspro.helper.IfwUtil
import cn.wq.myandroidtoolspro.helper.Utils
import cn.wq.myandroidtoolspro.model.ServiceEntry
import cn.wq.myandroidtoolspro.recyclerview.adapter.AbstractComponentAdapter
import cn.wq.myandroidtoolspro.recyclerview.multi.MultiSelectableViewHolder
import cn.wq.myandroidtoolspro.recyclerview.multi.MultiSelectionUtils
import cn.wq.myandroidtoolspro.recyclerview.toolbar.MultiSectionWithToolbarRecyclerFragment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Objects

class ServiceRecyclerListFragment : MultiSectionWithToolbarRecyclerFragment<ServiceEntry>() {
    private var adapter: ServiceAdapter? = null
    private var packageName: String? = null
    private var mContext: Context? = null

    override fun onAttach(context: Context) {
        super.onAttach(context)
        mContext = context
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val data = arguments
        packageName = Objects.requireNonNull<Bundle?>(data).getString("packageName")
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setToolbarLogo(packageName)
    }

    override fun generateAdapter(): AbstractComponentAdapter<ServiceEntry?> {
        adapter = ServiceAdapter(mContext!!)
        return adapter!!
    }

    override fun reloadData(vararg checkedItemPositions: Int?) {
        // loadData() сервисов вызывает dumpsys activity services (shell-запрос),
        // запрещённый на главном потоке (ShellOnMainThreadException). Загрузку
        // выполняем на Dispatchers.IO, а setData (notifyDataSetChanged) — на
        // главном, чтобы чекбоксы корректно обновились.
        // viewLifecycleOwner.lifecycleScope отменяет корутину при уходе с экрана
        // (Back), не давая ей тронуть уничтоженный фрагмент (белый экран).
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val list = withContext(Dispatchers.IO) { loadData() }
                if (isAdded) {
                    adapter!!.setData(list)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(
                    TAG,
                    "Reload data after disable failed",
                    e
                )
            }
        }
    }

    override fun disableByIfw(vararg positions: Int?): Boolean {
        return IfwUtil.saveComponentIfw(
            mContext!!,
            packageName!!,
            mIfwEntry,
            adapter!!,
            IfwUtil.COMPONENT_FLAG_SERVICE,
            useParentIfw,
            *positions.filterNotNull().toIntArray()
        )
    }

    override val isSupportIfw: Boolean = true

    override fun loadData(): MutableList<ServiceEntry?> {
        val isIfw = Utils.isPmByIfw(mContext!!)
        if (isIfw) {
            loadDataForIfw(packageName!!)
        }

        val result: MutableList<ServiceEntry?> = ArrayList()
        val pm = mContext!!.getPackageManager()
        val models = Utils.getComponentModels(mContext!!, packageName!!, 0)
        val runningServiceInfos = Utils
            .getRunningServiceInfos(mContext!!, packageName)
        for (model in models) {
            if (model == null) {
                continue
            }
            val entry = ServiceEntry()
            entry.className = model.className
            entry.packageName = model.packageName
            entry.isRunning = Utils.isRunning(
                model.packageName, model.className,
                runningServiceInfos
            )
            if (isIfw) {
                entry.isIfwed = IfwUtil.isComponentInIfw(
                    packageName!!,
                    model.className,
                    IfwUtil.COMPONENT_FLAG_SERVICE,
                    mIfwEntry
                )
            } else {
                entry.enabled = Utils.isComponentEnabled(model, pm)
            }
            result.add(entry)
        }

        result.sortWith(comparator)

        return result
    }

    private inner class ServiceAdapter(context: Context) :
        AbstractComponentAdapter<ServiceEntry?>(context) {
        private val runningTextColor: Int = ContextCompat.getColor(context, R.color.actionbar_color)

        override fun onCreateViewHolder(
            parent: ViewGroup,
            viewType: Int
        ): RecyclerView.ViewHolder {
            return BaseComponentViewHolder(
                LayoutInflater.from(mContext)
                    .inflate(R.layout.item_component_list, parent, false)
            )
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val vHolder = holder as BaseComponentViewHolder
            val entry = getItem(position)

            if (entry == null) {
                vHolder.name.text = ""
                vHolder.checkBox.isChecked = false
                vHolder.wall.visibility = View.INVISIBLE
                vHolder.itemView.isSelected = false
                return
            }

            if (isFullName) {
                vHolder.name.text = entry.className ?: ""
            } else {
                val className = entry.className
                if (className != null) {
                    val dotIndex = className.lastIndexOf(".")
                    vHolder.name.text =
                        if (dotIndex >= 0) className.substring(dotIndex + 1) else className
                } else {
                    vHolder.name.text = ""
                }
            }

            vHolder.checkBox.isChecked = entry.enabled
            vHolder.itemView.isSelected = multiController?.isSelectedAtPosition(position) ?: false

            if (Utils.isPmByIfw(mContext!!)) {
                vHolder.checkBox.visibility = View.GONE
                vHolder.wall.visibility =
                    if (entry.isIfwed) View.VISIBLE else View.INVISIBLE
                vHolder.name.setTextColor(
                    if (entry.isRunning) runningTextColor else primaryTextColor
                )
            } else {
                vHolder.checkBox.visibility = View.VISIBLE
                vHolder.wall.visibility = View.GONE
                vHolder.name.setTextColor(
                    if (entry.isRunning) runningTextColor else if (entry.enabled
                    ) primaryTextColor else redTextColor
                )
            }
        }
    }

    private inner class BaseComponentViewHolder(itemView: View) :
        MultiSelectableViewHolder(itemView) {
        val name: TextView = itemView.findViewById(R.id.name)
        val checkBox: SwitchCompat = itemView.findViewById(R.id.checkbox)
        val wall: ImageView = itemView.findViewById(R.id.wall)

        override fun loadMultiController(): MultiSelectionUtils.Controller? {
            return multiController
        }
    }

    companion object {
        private const val TAG = "ServiceRecyclerLF"

        @JvmStatic
        fun newInstance(bundle: Bundle?): ServiceRecyclerListFragment {
            val f = ServiceRecyclerListFragment()
            f.setArguments(bundle)
            return f
        }
    }
}
