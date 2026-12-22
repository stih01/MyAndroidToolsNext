package myandroidtools.next.feature.components

import android.content.ComponentName
import android.os.Bundle
import myandroidtools.next.core.model.ServiceEntry
import myandroidtools.next.core.privileges.IfwUtil
import myandroidtools.next.core.privileges.RootUtil

class ServiceRecyclerListFragment : PackageComponentListFragment<ServiceEntry>() {

    override val ifwFlag: Int = IfwUtil.COMPONENT_FLAG_SERVICE
    override val logTag: String = TAG

    override suspend fun loadData(): MutableList<ServiceEntry?> {
        val ctx = hostContext!!
        val pkg = packageName!!
        val isIfw = RootUtil.isPmByIfw(ctx)
        if (isIfw) {
            loadDataForIfw(pkg)
        }

        val result: MutableList<ServiceEntry?> = ArrayList()
        val pm = ctx.packageManager
        val models = ComponentInspector.getComponentModels(ctx, pkg, 0)
        val runningServiceSet = ComponentInspector.buildRunningServiceSet(
            ComponentInspector.getRunningServiceInfos(ctx, pkg)
        )
        for (model in models) {
            if (model == null) continue
            val entry = ServiceEntry()
            entry.className = model.className
            entry.packageName = model.packageName
            entry.enabledInManifest = model.enabledInManifest
            val modelPkg = model.packageName
            val modelCls = model.className
            entry.isRunning = modelPkg != null && modelCls != null &&
                runningServiceSet.contains(ComponentName(modelPkg, modelCls))
            if (isIfw) {
                entry.isIfwed = IfwUtil.isComponentInIfw(
                    pkg,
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

    override fun resolveNameColor(
        entry: ServiceEntry,
        isIfwMode: Boolean,
        primaryTextColor: Int,
        disabledTextColor: Int,
        runningTextColor: Int
    ): Int {
        if (entry.isRunning) return runningTextColor
        return if (isIfwMode) {
            primaryTextColor
        } else if (entry.enabled) {
            primaryTextColor
        } else {
            disabledTextColor
        }
    }

    companion object {
        private const val TAG = "ServiceRecyclerLF"

        @JvmStatic
        fun newInstance(bundle: Bundle?): ServiceRecyclerListFragment {
            return ServiceRecyclerListFragment().apply { arguments = bundle }
        }
    }
}
