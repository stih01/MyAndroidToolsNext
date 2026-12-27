package myandroidtools.next.core.ui.list

import android.widget.Filter
import android.widget.Filterable
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView

/**
 * Базовый [RecyclerView.Adapter] с потокобезопасной фильтрацией на базе [ListQueryFilter],
 * хранением исходного снимка и опциональной поддержкой [DiffUtil].
 */
abstract class FilterableListAdapter<T : Any, VH : RecyclerView.ViewHolder>(
    private val diffCallback: DiffUtil.ItemCallback<T>? = null
) : RecyclerView.Adapter<VH>(), Filterable {

    private val lock = Any()
    protected val items: MutableList<T> = ArrayList()
    private var originalData: MutableList<T>? = null
    private var cachedFilter: Filter? = null

    fun submitItems(newList: List<T?>?) {
        val oldList = if (diffCallback != null) ArrayList(items) else null
        items.clear()
        if (newList != null) {
            for (item in newList) {
                if (item != null) {
                    items.add(item)
                }
            }
        }
        synchronized(lock) {
            originalData = null
        }
        if (diffCallback != null && oldList != null) {
            val newRef = items
            DiffUtil.calculateDiff(object : DiffUtil.Callback() {
                override fun getOldListSize(): Int = oldList.size
                override fun getNewListSize(): Int = newRef.size
                override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                    diffCallback.areItemsTheSame(oldList[oldItemPosition], newRef[newItemPosition])

                override fun areContentsTheSame(
                    oldItemPosition: Int,
                    newItemPosition: Int
                ): Boolean =
                    diffCallback.areContentsTheSame(oldList[oldItemPosition], newRef[newItemPosition])
            }).dispatchUpdatesTo(this)
        } else {
            notifyDataSetChanged()
        }
    }

    fun getItem(position: Int): T = items[position]

    override fun getItemCount(): Int = items.size

    fun removeAt(position: Int) {
        if (position in items.indices) {
            val entry = items.removeAt(position)
            notifyItemRemoved(position)
            synchronized(lock) {
                originalData?.remove(entry)
            }
        }
    }

    fun removeFirstWhere(predicate: (T) -> Boolean) {
        val index = items.indexOfFirst(predicate)
        if (index >= 0) {
            val entry = items.removeAt(index)
            synchronized(lock) {
                originalData?.remove(entry)
            }
            notifyItemRemoved(index)
        } else {
            synchronized(lock) {
                originalData?.removeAll(predicate)
            }
        }
    }

    protected abstract fun matchesQuery(entry: T, lowercaseQuery: String): Boolean

    override fun getFilter(): Filter {
        if (cachedFilter == null) {
            cachedFilter = QueryFilter()
        }
        return cachedFilter!!
    }

    private inner class QueryFilter : Filter() {
        override fun performFiltering(constraint: CharSequence?): FilterResults {
            // Снимок под lock'ом: защищает от submitItems(), обнуляющего originalData
            // параллельно с фильтрацией (фильтрация — на фоновом потоке).
            val snapshot: MutableList<T>
            synchronized(lock) {
                if (originalData == null) {
                    originalData = ArrayList(items)
                }
                snapshot = ArrayList(originalData!!)
            }
            val filtered = ListQueryFilter.filter(snapshot, constraint, ::matchesQuery)
            return FilterResults().apply {
                values = filtered.toMutableList()
                count = filtered.size
            }
        }

        @Suppress("UNCHECKED_CAST")
        override fun publishResults(constraint: CharSequence?, results: FilterResults) {
            items.clear()
            val values = results.values as? List<T>
            if (values != null) {
                items.addAll(values)
            }
            notifyDataSetChanged()
        }
    }
}
