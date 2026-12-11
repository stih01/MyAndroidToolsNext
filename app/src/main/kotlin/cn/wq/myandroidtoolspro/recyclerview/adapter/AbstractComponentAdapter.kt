package cn.wq.myandroidtoolspro.recyclerview.adapter

import android.content.Context
import android.text.TextUtils
import android.widget.Filter
import android.widget.Filterable
import androidx.recyclerview.widget.RecyclerView
import cn.wq.myandroidtoolspro.R
import cn.wq.myandroidtoolspro.helper.Utils
import cn.wq.myandroidtoolspro.model.ComponentEntry
import cn.wq.myandroidtoolspro.model.ReceiverWithActionEntry
import java.util.Locale
import java.util.Objects

abstract class AbstractComponentAdapter<T : ComponentEntry?>
    (context: Context) : RecyclerView.Adapter<RecyclerView.ViewHolder?>(), Filterable {
    protected val mContext: Context?
    protected val primaryTextColor: Int
    protected val redTextColor: Int
    protected val runningTextColor: Int
    private val mLock = Any()
    private var list: MutableList<T?>
    var isFullName: Boolean = false
        private set
    private var mFilter: ComponentFilter? = null
    private var originalData: MutableList<T?>? = null

    init {
        this.list = ArrayList()
        mContext = context
        primaryTextColor = Utils.getColorFromAttr(context, R.attr.matTextPrimaryColor)
        redTextColor = Utils.getColorFromAttr(context, R.attr.matDisabledCountColor)
        runningTextColor = Utils.getColorFromAttr(context, R.attr.matAccentColor)
    }

    fun getItem(position: Int): T? {
        return list[position]
    }

    fun setData(list: MutableList<T?>?) {
        this.list.clear()
        if (list != null) {
            this.list.addAll(list)
        }

        if (originalData != null) {
            originalData!!.clear()
            originalData = null
        }

        notifyDataSetChanged()
    }

    override fun getItemCount(): Int {
        return list.size
    }

    fun toggleName(): Boolean {
        isFullName = !isFullName
        notifyDataSetChanged()
        return isFullName
    }

    override fun getFilter(): Filter {
        if (mFilter == null) {
            mFilter = ComponentFilter()
        }
        return mFilter!!
    }

    private inner class ComponentFilter : Filter() {
        override fun publishResults(
            constraint: CharSequence?,
            results: FilterResults
        ) {
            list = results.values as MutableList<T?>
            notifyDataSetChanged()
        }

        override fun performFiltering(constraint: CharSequence?): FilterResults {
            val results = FilterResults()
            if (originalData == null) {
                synchronized(mLock) {
                    originalData = ArrayList(list)
                }
            }

            val tempList: MutableList<T?>?
            if (TextUtils.isEmpty(constraint) || constraint.toString().trim { it <= ' ' }
                    .isEmpty()) {
                synchronized(mLock) {
                    tempList = ArrayList(originalData)
                }
                results.values = tempList
                results.count = tempList!!.size
            } else {
                synchronized(mLock) {
                    tempList = ArrayList(originalData)
                }

                // query и Locale вынесены из цикла: раньше trim+lowercase пересчитывались
                // на КАЖДУЮ запись (тысячи компонентов при каждом нажатом символе поиска).
                val query =
                    constraint.toString().trim { it <= ' ' }.lowercase(Locale.getDefault())
                val locale = Locale.getDefault()
                val newValues: MutableList<T?> = ArrayList()
                var type = -1
                for (entry in tempList!!) {
                    if (type < 0) {
                        type = 0
                        if (entry is ReceiverWithActionEntry) {
                            type = 1
                        }
                    }

                    val lowerName = Objects.requireNonNull<String?>(entry!!.className).lowercase(
                        locale
                    )
                    // indexOf(query, fromIndex) вместо substring(lastIndexOf(".")+1).contains(query):
                    // та же семантика (матч на позиции >= fromIndex лежит целиком внутри
                    // сабстринга), но без аллокации новой строки на каждую запись.
                    if ((isFullName && lowerName.contains(query)
                                || (!isFullName && lowerName.indexOf(query, lowerName.lastIndexOf(".") + 1) >= 0))
                    ) {
                        newValues.add(entry)
                    } else if (type > 0) {
                        val receiverEntry = entry as ReceiverWithActionEntry
                        if (Objects.requireNonNull<String?>(receiverEntry.appName)
                                .lowercase(locale).contains(query)
                        ) {
                            newValues.add(entry)
                        }
                    }
                }

                results.values = newValues
                results.count = newValues.size
            }

            return results
        }
    }
}
