package myandroidtools.next.feature.components

import android.content.Intent
import android.os.Bundle
import android.text.TextUtils
import android.view.View
import myandroidtools.next.R
import myandroidtools.next.core.model.ComponentEntry
import myandroidtools.next.core.privileges.IfwUtil
import myandroidtools.next.core.privileges.RootUtil

class ActivityRecyclerListFragment : PackageComponentListFragment<ComponentEntry>() {
    private var launchActivityName: String? = null

    override val itemLayoutRes: Int = R.layout.item_activity_list
    override val ifwFlag: Int = IfwUtil.COMPONENT_FLAG_ACTIVITY
    override val logTag: String = TAG

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        launchActivityName = getLaunchActivityName()
    }

    private fun getLaunchActivityName(): String? {
        val intent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
            setPackage(packageName)
        }
        return hostContext!!.packageManager.resolveActivity(intent, 0)?.activityInfo?.name
    }

    override suspend fun loadData(): MutableList<ComponentEntry?> {
        val ctx = hostContext!!
        val pkg = packageName!!
        val isIfw = RootUtil.isPmByIfw(ctx)
        if (isIfw) {
            loadDataForIfw(pkg)
        }

        val result: MutableList<ComponentEntry?> = ArrayList()
        val pm = ctx.packageManager
        val models = ComponentInspector.getComponentModels(ctx, pkg, 2)
        for (model in models) {
            if (model == null) continue
            val entry = ComponentEntry().apply {
                packageName = model.packageName
                className = model.className
                enabledInManifest = model.enabledInManifest
                if (isIfw) {
                    isIfwed = IfwUtil.isComponentInIfw(
                        pkg,
                        model.className,
                        IfwUtil.COMPONENT_FLAG_ACTIVITY,
                        mIfwEntry
                    )
                } else {
                    enabled = ComponentInspector.isComponentEnabled(model, pm)
                }
            }
            result.add(entry)
        }

        result.sortWith { lhs, rhs ->
            ComponentInspector.compareSimpleClassNames(lhs?.className ?: "", rhs?.className ?: "")
        }
        return result
    }

    override fun onBindNullEntry(holder: ComponentViewHolder) {
        super.onBindNullEntry(holder)
        holder.homeImg?.visibility = View.GONE
    }

    override fun onBindExtra(holder: ComponentViewHolder, entry: ComponentEntry, isIfwMode: Boolean) {
        holder.homeImg?.visibility =
            if (TextUtils.equals(launchActivityName, entry.className)) View.VISIBLE else View.GONE
    }

    companion object {
        private const val TAG = "ActivityRecyclerLF"

        @JvmStatic
        fun newInstance(bundle: Bundle?): ActivityRecyclerListFragment {
            return ActivityRecyclerListFragment().apply { arguments = bundle }
        }
    }
}
