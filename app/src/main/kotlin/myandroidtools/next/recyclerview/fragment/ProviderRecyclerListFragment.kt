package myandroidtools.next.recyclerview.fragment

import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.recyclerview.widget.RecyclerView
import myandroidtools.next.R
import myandroidtools.next.helper.Utils
import myandroidtools.next.model.ComponentEntry
import myandroidtools.next.recyclerview.adapter.AbstractComponentAdapter
import myandroidtools.next.recyclerview.multi.MultiSelectableViewHolder
import myandroidtools.next.recyclerview.multi.MultiSelectionUtils
import myandroidtools.next.recyclerview.toolbar.MultiSectionWithToolbarRecyclerFragment
import java.util.Objects

class ProviderRecyclerListFragment : MultiSectionWithToolbarRecyclerFragment<ComponentEntry>() {
    private var mAdapter: ProviderAdapter? = null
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

    override fun generateAdapter(): AbstractComponentAdapter<ComponentEntry?> {
        mAdapter = ProviderAdapter(mContext)
        @Suppress("UNCHECKED_CAST")
        return mAdapter as AbstractComponentAdapter<ComponentEntry?>
    }

    override fun reloadData(vararg checkedItemPositions: Int?) {
        mAdapter!!.setData(loadData())
        reapplySearchFilterIfExpanded()
    }

    override fun disableByIfw(vararg positions: Int?): Boolean {
        return false
    }

    override fun loadData(): MutableList<ComponentEntry?> {
        val result: MutableList<ComponentEntry?> = ArrayList()

        val pm = mContext!!.getPackageManager()
        val models = Utils.getComponentModels(mContext!!, packageName!!, 3)
        for (model in models) {
            if (model == null) {
                continue
            }
            val entry = ComponentEntry()
            entry.packageName = model.packageName
            entry.className = model.className
            entry.enabled = Utils.isComponentEnabled(model, pm)
            result.add(entry)
        }

        result.sortWith(Comparator { lhs: ComponentEntry?, rhs: ComponentEntry? ->
            val l = lhs!!.className!!.substring(
                lhs.className!!.lastIndexOf(".") + 1
            )
            val r =
                rhs!!.className!!.substring(
                    rhs.className!!.lastIndexOf(".") + 1
                )
            l.compareTo(r)
        })
        return result
    }

    private inner class ProviderAdapter(context: Context?) :
        AbstractComponentAdapter<ComponentEntry>(context!!) {
        override fun onCreateViewHolder(
            parent: ViewGroup,
            viewType: Int
        ): RecyclerView.ViewHolder {
            return BaseComponentViewHolder(
                LayoutInflater.from(mContext)
                    .inflate(R.layout.item_component_list, parent, false),
                this@ProviderRecyclerListFragment
            )
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val vHolder = holder as BaseComponentViewHolder
            val entry = getItem(position)

            if (entry == null) {
                vHolder.name.text = ""
                vHolder.checkBox.isChecked = false
                vHolder.itemView.isSelected = false
                return
            }

            if (isFullName) {
                vHolder.name.text = entry.className
            } else {
                vHolder.name.text = entry.className!!.substring(
                    entry.className!!
                        .lastIndexOf(".") + 1
                )
            }

            vHolder.checkBox.setChecked(entry.enabled)
            vHolder.name.setTextColor(if (entry.enabled) primaryTextColor else redTextColor)
            vHolder.itemView.isSelected = multiController!!.isSelectedAtPosition(position)
        }
    }

    private class BaseComponentViewHolder(
        itemView: View,
        private val fragment: ProviderRecyclerListFragment
    ) : MultiSelectableViewHolder(itemView) {
        val name: TextView = itemView.findViewById(R.id.name)
        val checkBox: SwitchCompat = itemView.findViewById(R.id.checkbox)

        override fun loadMultiController(): MultiSelectionUtils.Controller? {
            return fragment.multiController
        }
    }

    companion object {
        @JvmStatic
        fun newInstance(bundle: Bundle?): ProviderRecyclerListFragment {
            val f = ProviderRecyclerListFragment()
            f.setArguments(bundle)
            return f
        }
    }
}
