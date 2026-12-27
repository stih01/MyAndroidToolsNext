package myandroidtools.next.feature.components

import android.os.Bundle
import myandroidtools.next.core.model.ComponentEntry

class ProviderRecyclerListFragment : PackageComponentListFragment<ComponentEntry>() {

    override val logTag: String = "ProviderRecyclerLF"

    override suspend fun loadData(): MutableList<ComponentEntry?> {
        val ctx = hostContext!!
        val pkg = packageName!!
        val result: MutableList<ComponentEntry?> = ArrayList()
        val pm = ctx.packageManager
        val models = ComponentInspector.getComponentModels(ctx, pkg, 3)
        for (model in models) {
            if (model == null) continue
            val entry = ComponentEntry().apply {
                packageName = model.packageName
                className = model.className
                enabledInManifest = model.enabledInManifest
                enabled = ComponentInspector.isComponentEnabled(model, pm)
            }
            result.add(entry)
        }

        result.sortWith { lhs, rhs ->
            ComponentInspector.compareSimpleClassNames(lhs!!.className!!, rhs!!.className!!)
        }
        return result
    }

    companion object {
        @JvmStatic
        fun newInstance(bundle: Bundle?): ProviderRecyclerListFragment {
            return ProviderRecyclerListFragment().apply { arguments = bundle }
        }
    }
}
