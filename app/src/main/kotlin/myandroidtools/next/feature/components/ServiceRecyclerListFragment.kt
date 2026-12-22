package myandroidtools.next.feature.components

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import myandroidtools.next.R
import myandroidtools.next.core.privileges.IfwUtil
import myandroidtools.next.core.privileges.IfwUtil.IfwEntry
import myandroidtools.next.core.model.ServiceEntry
import myandroidtools.next.core.ui.list.AbstractComponentAdapter
import myandroidtools.next.core.ui.list.MultiSelectableViewHolder
import myandroidtools.next.core.ui.list.MultiSelectionUtils
import myandroidtools.next.core.ui.base.MultiSectionWithToolbarRecyclerFragment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Objects
import myandroidtools.next.core.privileges.RootUtil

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
        val ctx = mContext ?: context
        val adapterRef = adapter
        if (ctx != null && adapterRef != null && adapterRef.itemCount > 0) {
            val validPositions = checkedItemPositions.filterNotNull()
                .filter { it in 0 until adapterRef.itemCount }
            if (validPositions.isNotEmpty()) {
                val isIfw = RootUtil.isPmByIfw(ctx)
                if (isIfw && mIfwEntry != null && mIfwEntry !== IfwEntry.ROOT_ERROR) {
                    val pkg = packageName
                    for (pos in validPositions) {
                        val entry = adapterRef.getItem(pos) ?: continue
                        val entryPkg = entry.packageName ?: pkg ?: continue
                        val cls = entry.className ?: continue
                        entry.isIfwed = IfwUtil.isComponentInIfw(
                            entryPkg,
                            cls,
                            IfwUtil.COMPONENT_FLAG_SERVICE,
                            mIfwEntry
                        )
                        adapterRef.notifyItemChanged(pos)
                    }
                    return
                }
                if (!isIfw) {
                    val targets = validPositions.mapNotNull { pos ->
                        val entry = adapterRef.getItem(pos) ?: return@mapNotNull null
                        val entryPkg = entry.packageName ?: packageName ?: return@mapNotNull null
                        val cls = entry.className ?: return@mapNotNull null
                        Triple(pos, entry, ComponentName(entryPkg, cls))
                    }
                    if (targets.isNotEmpty()) {
                        val appContext = ctx.applicationContext
                        viewLifecycleOwner.lifecycleScope.launch {
                            try {
                                val updates = withContext(Dispatchers.IO) {
                                    val pm = appContext.packageManager
                                    targets.map { (pos, entry, cn) ->
                                        val state = pm.getComponentEnabledSetting(cn)
                                        val enabled = if (state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT) {
                                            pm.getServiceInfo(
                                                cn,
                                                PackageManager.MATCH_DISABLED_COMPONENTS
                                            ).enabled
                                        } else {
                                            state <= PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                                        }
                                        Triple(pos, entry, enabled)
                                    }
                                }
                                if (!isAdded) return@launch
                                for ((pos, entry, enabled) in updates) {
                                    entry.enabled = enabled
                                    if (pos in 0 until adapterRef.itemCount && adapterRef.getItem(pos) === entry) {
                                        adapterRef.notifyItemChanged(pos)
                                    }
                                }
                                return@launch
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Log.e(TAG, "In-place service reload failed, falling back to full reload", e)
                            }
                            if (isAdded) {
                                fullReloadData(adapterRef)
                            }
                        }
                        return
                    }
                }
            }
        }
        fullReloadData(adapterRef)
    }

    private fun fullReloadData(adapterRef: ServiceAdapter?) {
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
                    adapterRef?.setData(list)
                    reapplySearchFilterIfExpanded()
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
        val pkg = packageName ?: return false
        val targetIfw = getOrReloadIfwEntry(pkg) ?: return false
        return IfwUtil.saveComponentIfw(
            mContext!!,
            pkg,
            targetIfw,
            adapter!!,
            IfwUtil.COMPONENT_FLAG_SERVICE,
            *positions.filterNotNull().toIntArray()
        )
    }

    override val isSupportIfw: Boolean = true

    override fun loadData(): MutableList<ServiceEntry?> {
        val isIfw = RootUtil.isPmByIfw(mContext!!)
        if (isIfw) {
            loadDataForIfw(packageName!!)
        }

        val result: MutableList<ServiceEntry?> = ArrayList()
        val pm = mContext!!.getPackageManager()
        val models = ComponentInspector.getComponentModels(mContext!!, packageName!!, 0)
        val runningServiceSet = ComponentInspector.buildRunningServiceSet(
            ComponentInspector.getRunningServiceInfos(mContext!!, packageName)
        )
        for (model in models) {
            if (model == null) {
                continue
            }
            val entry = ServiceEntry()
            entry.className = model.className
            entry.packageName = model.packageName
            val pkg = model.packageName
            val cls = model.className
            entry.isRunning = pkg != null && cls != null &&
                runningServiceSet.contains(ComponentName(pkg, cls))
            if (isIfw) {
                entry.isIfwed = IfwUtil.isComponentInIfw(
                    packageName!!,
                    model.className,
                    IfwUtil.COMPONENT_FLAG_SERVICE,
                    mIfwEntry
                )
            } else {
                entry.enabled = ComponentInspector.isComponentEnabled(model, pm)
            }
            result.add(entry)
        }

        result.sortWith(comparator)

        return result
    }

    private inner class ServiceAdapter(context: Context) :
        AbstractComponentAdapter<ServiceEntry?>(context) {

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
                vHolder.isSelected = false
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
            vHolder.isSelected = multiController?.isSelected(entry.stableKey()) == true

            if (isIfwMode) {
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
