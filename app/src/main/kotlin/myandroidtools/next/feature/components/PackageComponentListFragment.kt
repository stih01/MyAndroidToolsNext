package myandroidtools.next.feature.components

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.LayoutRes
import androidx.appcompat.widget.SwitchCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import myandroidtools.next.R
import myandroidtools.next.core.data.ManualEnableStore
import myandroidtools.next.core.model.ComponentEntry
import myandroidtools.next.core.privileges.IfwUtil
import myandroidtools.next.core.privileges.IfwUtil.IfwEntry
import myandroidtools.next.core.privileges.RootUtil
import myandroidtools.next.core.ui.base.MultiSectionWithToolbarRecyclerFragment
import myandroidtools.next.core.ui.list.AbstractComponentAdapter
import myandroidtools.next.core.ui.list.MultiSelectableViewHolder
import myandroidtools.next.core.ui.list.MultiSelectionUtils
import myandroidtools.next.core.ui.theme.ThemeHelper
import myandroidtools.next.core.ui.theme.UiUtils
import java.util.Objects

/**
 * Общая база экранов компонентов одного пакета (Activity, Service, Receiver, Provider).
 * Объединяет чтение `packageName`, настройку логотипа тулбара, асинхронную перезагрузку,
 * IFW-сохранение и общий адаптер/ViewHolder.
 */
abstract class PackageComponentListFragment<T : ComponentEntry> :
    MultiSectionWithToolbarRecyclerFragment<T>() {

    protected var componentAdapter: AbstractComponentAdapter<T?>? = null
        private set
    protected var packageName: String? = null
        private set
    protected var hostContext: Context? = null
        private set

    @get:LayoutRes
    protected open val itemLayoutRes: Int = R.layout.item_component_list

    protected open val ifwFlag: Int? = null

    override val isSupportIfw: Boolean
        get() = ifwFlag != null

    protected open val logTag: String = "PackageComponentLF"

    override fun onAttach(context: Context) {
        super.onAttach(context)
        hostContext = context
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

    override fun generateAdapter(): AbstractComponentAdapter<T?> {
        val created = PackageComponentAdapter(hostContext!!)
        componentAdapter = created
        return created
    }

    override fun reloadData(vararg checkedItemPositions: Int?) {
        val ctx = hostContext ?: context
        val adapterRef = componentAdapter
        if (ctx != null && adapterRef != null && adapterRef.itemCount > 0) {
            val validPositions = checkedItemPositions.filterNotNull()
                .filter { it in 0 until adapterRef.itemCount }
            if (validPositions.isNotEmpty()) {
                val isIfw = isSupportIfw && RootUtil.isPmByIfw(ctx)
                if (isIfw && mIfwEntry != null && mIfwEntry !== IfwEntry.ROOT_ERROR) {
                    val pkg = packageName
                    val flag = ifwFlag!!
                    for (pos in validPositions) {
                        val entry = adapterRef.getItem(pos) ?: continue
                        val entryPkg = entry.packageName ?: pkg ?: continue
                        val cls = entry.className ?: continue
                        entry.isIfwed = IfwUtil.isComponentInIfw(entryPkg, cls, flag, mIfwEntry)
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
                                    val resolved = targets.map { (pos, entry, cn) ->
                                        val enabled = ComponentInspector.isComponentEnabled(
                                            entry.packageName ?: cn.packageName,
                                            entry.className ?: cn.className,
                                            entry.enabledInManifest,
                                            pm
                                        )
                                        Triple(pos, entry, enabled)
                                    }
                                    ManualEnableStore.reconcileStates(
                                        resolved.map { (_, entry, actualEnabled) ->
                                            ManualEnableStore.Update(
                                                entry.packageName.orEmpty(),
                                                entry.className.orEmpty(),
                                                actualEnabled,
                                                entry.enabledInManifest
                                            )
                                        }
                                    )
                                    onAfterToggleIo(appContext, resolved.map { it.second to it.third })
                                    resolved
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
                                Log.e(logTag, "In-place component reload failed, falling back to full reload", e)
                            }
                            if (isAdded) {
                                reloadFromIo()
                            }
                        }
                        return
                    }
                }
            }
        }
        reloadFromIo()
    }

    /** Хук для фоновой синхронизации состояния переключённых компонентов (например, кэш БД). */
    protected open fun onAfterToggleIo(
        appContext: Context,
        updates: List<Pair<T, Boolean>>
    ) = Unit

    protected fun reloadFromIo() {
        val adapterRef = componentAdapter
        val ctx = hostContext ?: context
        val isIfw = ctx != null && isSupportIfw && RootUtil.isPmByIfw(ctx)
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val list = withContext(Dispatchers.IO) {
                    loadData()?.also { loaded ->
                        if (!isIfw) {
                            ManualEnableStore.reconcileLoadedComponents(loaded)
                        }
                    }
                }
                if (isAdded) {
                    adapterRef?.setData(list)
                    reapplySearchFilterIfExpanded()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(logTag, "Reload component data failed", e)
            }
        }
    }

    override fun disableByIfw(vararg positions: Int?): Boolean {
        val flag = ifwFlag ?: return false
        val pkg = packageName ?: return false
        val targetIfw = getOrReloadIfwEntry(pkg) ?: return false
        val adapterRef = componentAdapter ?: return false
        return IfwUtil.saveComponentIfw(
            hostContext!!,
            pkg,
            targetIfw,
            adapterRef,
            flag,
            *positions.filterNotNull().toIntArray()
        )
    }

    protected open fun onBindNullEntry(holder: ComponentViewHolder) {
        holder.wall?.visibility = View.INVISIBLE
    }

    protected open fun onBindExtra(holder: ComponentViewHolder, entry: T, isIfwMode: Boolean) = Unit

    protected open fun resolveNameColor(
        entry: T,
        isIfwMode: Boolean,
        primaryTextColor: Int,
        disabledTextColor: Int,
        runningTextColor: Int
    ): Int {
        return if (isIfwMode) {
            primaryTextColor
        } else {
            if (entry.enabled) primaryTextColor else disabledTextColor
        }
    }

    protected inner class PackageComponentAdapter(context: Context) :
        AbstractComponentAdapter<T?>(context) {

        private val isDarkTheme: Boolean = UiUtils.isSystemNightMode(context)

        override fun onCreateViewHolder(
            parent: ViewGroup,
            viewType: Int
        ): RecyclerView.ViewHolder {
            return ComponentViewHolder(
                LayoutInflater.from(mContext).inflate(itemLayoutRes, parent, false)
            ) { multiController }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val vHolder = holder as ComponentViewHolder
            val entry = getItem(position)

            if (entry == null) {
                vHolder.name.text = ""
                vHolder.checkBox.isChecked = false
                vHolder.isSelected = false
                onBindNullEntry(vHolder)
                return
            }

            vHolder.name.text = formatClassName(entry.className)
            vHolder.checkBox.isChecked = entry.enabled
            vHolder.isSelected = multiController?.isSelected(entry.stableKey()) == true

            val supportIfw = this@PackageComponentListFragment.isSupportIfw && isIfwMode
            if (supportIfw) {
                vHolder.checkBox.visibility = View.GONE
                vHolder.wall?.visibility = if (entry.isIfwed) View.VISIBLE else View.INVISIBLE
            } else {
                vHolder.checkBox.visibility = View.VISIBLE
                vHolder.wall?.visibility = View.GONE
                val showManifestDisabled = !entry.enabledInManifest &&
                    (!entry.enabled || ManualEnableStore.isManuallyEnabled(entry.packageName, entry.className))
                if (vHolder.lastManifestDisabledMark != showManifestDisabled) {
                    vHolder.lastManifestDisabledMark = showManifestDisabled
                    ThemeHelper.applySwitchThumb(vHolder.checkBox, isDarkTheme, showManifestDisabled)
                }
            }

            vHolder.name.setTextColor(
                resolveNameColor(
                    entry,
                    supportIfw,
                    primaryTextColor,
                    redTextColor,
                    runningTextColor
                )
            )
            onBindExtra(vHolder, entry, supportIfw)
        }
    }

    protected class ComponentViewHolder(
        itemView: View,
        private val controllerProvider: () -> MultiSelectionUtils.Controller?
    ) : MultiSelectableViewHolder(itemView) {
        val name: TextView = itemView.findViewById(R.id.name)
        val checkBox: SwitchCompat = itemView.findViewById(R.id.checkbox)
        val wall: ImageView? = itemView.findViewById(R.id.wall)
        val homeImg: ImageView? = itemView.findViewById(R.id.home)
        val actions: TextView? = itemView.findViewById(R.id.actions)
        var lastManifestDisabledMark: Boolean? = null

        override fun loadMultiController(): MultiSelectionUtils.Controller? {
            return controllerProvider()
        }
    }
}
