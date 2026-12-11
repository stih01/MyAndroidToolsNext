package cn.wq.myandroidtoolspro.recyclerview.fragment

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.TextUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.recyclerview.widget.RecyclerView
import cn.wq.myandroidtoolspro.R
import cn.wq.myandroidtoolspro.helper.IfwUtil
import cn.wq.myandroidtoolspro.helper.Utils
import cn.wq.myandroidtoolspro.model.ComponentEntry
import cn.wq.myandroidtoolspro.recyclerview.adapter.AbstractComponentAdapter
import cn.wq.myandroidtoolspro.recyclerview.multi.MultiSelectableViewHolder
import cn.wq.myandroidtoolspro.recyclerview.multi.MultiSelectionUtils
import cn.wq.myandroidtoolspro.recyclerview.toolbar.MultiSectionWithToolbarRecyclerFragment
import java.util.Objects

class ActivityRecyclerListFragment : MultiSectionWithToolbarRecyclerFragment<ComponentEntry>() {
    private var mAdapter: ActivityAdapter? = null
    private var packageName: String? = null
    private var launchActivityName: String? = null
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

        launchActivityName = getLaunchActivityName()
    }

    private fun getLaunchActivityName(): String? {
        val intent = Intent(Intent.ACTION_MAIN)
        intent.addCategory(Intent.CATEGORY_LAUNCHER)
        intent.setPackage(packageName)
        val rInfo = mContext!!.getPackageManager().resolveActivity(intent, 0)
        if (rInfo != null) {
            return rInfo.activityInfo.name
        }
        return null
    }

    override fun generateAdapter(): AbstractComponentAdapter<ComponentEntry?> {
        mAdapter = ActivityAdapter(mContext)
        return mAdapter!!
    }

    override fun reloadData(vararg checkedItemPositions: Int?) {
        mAdapter!!.setData(loadData())
    }

    override val isSupportIfw: Boolean = true

    override fun disableByIfw(vararg positions: Int?): Boolean {
        return IfwUtil.saveComponentIfw(
            mContext!!,
            packageName!!,
            mIfwEntry,
            mAdapter!!,
            IfwUtil.COMPONENT_FLAG_ACTIVITY,
            useParentIfw,
            *positions.filterNotNull().toIntArray()
        )
    }

    override fun loadData(): MutableList<ComponentEntry?> {
        val isIfw = Utils.isPmByIfw(mContext!!)
        if (isIfw) {
            loadDataForIfw(packageName!!)
        }

        val result: MutableList<ComponentEntry?> = ArrayList()

        val pm = mContext!!.getPackageManager()
        val models = Utils.getComponentModels(mContext!!, packageName!!, 2)
        for (model in models) {
            if (model == null) {
                continue
            }
            val entry = ComponentEntry()
            entry.packageName = model.packageName
            entry.className = model.className
            if (isIfw) {
                entry.isIfwed = IfwUtil.isComponentInIfw(
                    packageName!!,
                    model.className,
                    IfwUtil.COMPONENT_FLAG_ACTIVITY,
                    mIfwEntry
                )
            } else {
                entry.enabled = Utils.isComponentEnabled(model, pm)
            }
            result.add(entry)
        }

        result.sortWith(Comparator { lhs, rhs ->
            val lName = lhs?.className?.substringAfterLast('.') ?: ""
            val rName = rhs?.className?.substringAfterLast('.') ?: ""
            lName.compareTo(rName)
        })
        return result
    }

    private inner class ActivityAdapter(context: Context?) :
        AbstractComponentAdapter<ComponentEntry?>(context!!) {
        override fun onCreateViewHolder(
            parent: ViewGroup,
            viewType: Int
        ): RecyclerView.ViewHolder {
            return BaseComponentViewHolder(
                LayoutInflater.from(mContext!!)
                    .inflate(R.layout.item_activity_list, parent, false)
            )
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val vHolder = holder as BaseComponentViewHolder
            val entry = getItem(position)

            if (entry == null) {
                vHolder.name.text = ""
                vHolder.checkBox.isChecked = false
                vHolder.homeImg.visibility = View.GONE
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

            if (TextUtils.equals(launchActivityName, entry.className)) {
                vHolder.homeImg.visibility = View.VISIBLE
            } else {
                vHolder.homeImg.visibility = View.GONE
            }
            vHolder.itemView.isSelected = multiController?.isSelectedAtPosition(position) ?: false

            if (Utils.isPmByIfw(mContext!!)) {
                vHolder.checkBox.visibility = View.GONE
                vHolder.wall.visibility =
                    if (entry.isIfwed) View.VISIBLE else View.INVISIBLE
                vHolder.name.setTextColor(primaryTextColor)
            } else {
                vHolder.checkBox.visibility = View.VISIBLE
                vHolder.wall.visibility = View.GONE
                vHolder.name.setTextColor(
                    if (entry.enabled) primaryTextColor else redTextColor
                )
            }
        }
    }

    private inner class BaseComponentViewHolder(itemView: View) :
        MultiSelectableViewHolder(itemView) {
        val name: TextView = itemView.findViewById(R.id.name)
        val checkBox: SwitchCompat = itemView.findViewById(R.id.checkbox)
        val homeImg: ImageView = itemView.findViewById(R.id.home)
        val wall: ImageView = itemView.findViewById(R.id.wall)

        override fun loadMultiController(): MultiSelectionUtils.Controller? {
            return multiController
        }
    }


    companion object {
        @JvmStatic
        fun newInstance(bundle: Bundle?): ActivityRecyclerListFragment {
            val f = ActivityRecyclerListFragment()
            f.setArguments(bundle)
            return f
        }
    }
}
