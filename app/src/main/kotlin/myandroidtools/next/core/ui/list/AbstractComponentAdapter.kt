package myandroidtools.next.core.ui.list

import android.content.Context
import android.text.TextUtils
import androidx.recyclerview.widget.AsyncListDiffer
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import myandroidtools.next.R
import myandroidtools.next.core.model.ComponentEntry
import myandroidtools.next.core.model.ReceiverWithActionEntry
import myandroidtools.next.core.privileges.RootUtil
import myandroidtools.next.core.ui.theme.UiUtils
import java.util.Locale

abstract class AbstractComponentAdapter<T : ComponentEntry?>(context: Context) :
    RecyclerView.Adapter<RecyclerView.ViewHolder?>() {

    protected val mContext: Context? = context
    protected val primaryTextColor: Int =
        UiUtils.getColorFromAttr(context, R.attr.matTextPrimaryColor)
    protected val redTextColor: Int =
        UiUtils.getColorFromAttr(context, R.attr.matDisabledCountColor)
    protected val runningTextColor: Int =
        UiUtils.getColorFromAttr(context, R.attr.matAccentColor)
    protected var isIfwMode: Boolean = RootUtil.isPmByIfw(context)
        private set

    var isFullName: Boolean = false
        private set

    private var allItems: List<ComponentEntry> = emptyList()
    var activeQuery: String = ""
        private set

    private val differ = AsyncListDiffer(this, ComponentDiffCallback)

    @Suppress("UNCHECKED_CAST")
    fun getItem(position: Int): T? {
        val current = differ.currentList
        if (position < 0 || position >= current.size) return null
        return current[position] as T?
    }

    /** Стабильный ключ элемента на текущей позиции (для выделения и DiffUtil). */
    fun getItemKey(position: Int): String? {
        return differ.currentList.getOrNull(position)?.stableKey()
    }

    /** Неизменяемый снимок полного списка до фильтрации (для фоновой фильтрации через Flow). */
    fun getAllItemsSnapshot(): List<ComponentEntry> = allItems

    /** Возвращает все элементы из полного списка, чьи ключи входят в [keys]. */
    fun getItemsByKeys(keys: Set<String>): List<ComponentEntry> {
        if (keys.isEmpty()) return emptyList()
        val result = ArrayList<ComponentEntry>(keys.size)
        for (item in allItems) {
            if (keys.contains(item.stableKey())) {
                result.add(item)
            }
        }
        return result
    }

    fun setData(list: MutableList<T?>?, onCommitted: ((Int) -> Unit)? = null) {
        mContext?.let { isIfwMode = RootUtil.isPmByIfw(it) }
        val immutable: List<ComponentEntry> = if (list.isNullOrEmpty()) {
            emptyList()
        } else {
            val copy = ArrayList<ComponentEntry>(list.size)
            for (item in list) {
                if (item != null) copy.add(item)
            }
            copy
        }
        allItems = immutable
        val displayList = if (activeQuery.isBlank()) {
            immutable
        } else {
            filterItems(immutable, activeQuery, isFullName)
        }
        differ.submitList(displayList) {
            onCommitted?.invoke(displayList.size)
        }
    }

    /** Применяет уже отфильтрованный список (вычисленный на `Dispatchers.Default`). */
    fun submitFilteredList(
        filtered: List<ComponentEntry>,
        query: String,
        onCommitted: ((Int) -> Unit)? = null
    ) {
        activeQuery = query
        differ.submitList(filtered) {
            onCommitted?.invoke(filtered.size)
        }
    }

    override fun getItemCount(): Int = differ.currentList.size

    fun toggleName(): Boolean {
        isFullName = !isFullName
        notifyDataSetChanged()
        return isFullName
    }

    fun setFullName(fullName: Boolean): Boolean {
        if (isFullName != fullName) {
            isFullName = fullName
            notifyDataSetChanged()
        }
        return isFullName
    }

    protected fun formatClassName(className: String?): String {
        if (className.isNullOrEmpty()) return ""
        if (isFullName) return className
        val dotIndex = className.lastIndexOf('.')
        return if (dotIndex >= 0) className.substring(dotIndex + 1) else className
    }

    companion object {
        private val ComponentDiffCallback = object : DiffUtil.ItemCallback<ComponentEntry>() {
            override fun areItemsTheSame(
                oldItem: ComponentEntry,
                newItem: ComponentEntry
            ): Boolean {
                return oldItem.stableKey() == newItem.stableKey()
            }

            override fun areContentsTheSame(
                oldItem: ComponentEntry,
                newItem: ComponentEntry
            ): Boolean {
                return oldItem === newItem || oldItem.hasSameContent(newItem)
            }
        }

        /** Чистая функция фильтрации компонентов, безопасная для вызова на `Dispatchers.Default`. */
        fun filterItems(
            source: List<ComponentEntry>,
            constraint: CharSequence?,
            fullName: Boolean
        ): List<ComponentEntry> {
            if (source.isEmpty() || TextUtils.isEmpty(constraint)) {
                return source
            }
            val locale = Locale.getDefault()
            val query = constraint.toString().trim { it <= ' ' }.lowercase(locale)
            if (query.isEmpty()) {
                return source
            }
            val filtered = ArrayList<ComponentEntry>()
            var isReceiverWithAction = -1
            for (entry in source) {
                if (isReceiverWithAction < 0) {
                    isReceiverWithAction = if (entry is ReceiverWithActionEntry) 1 else 0
                }
                val className = entry.className.orEmpty().lowercase(locale)
                val matchedName = if (fullName) {
                    className.contains(query)
                } else {
                    className.indexOf(query, className.lastIndexOf('.') + 1) >= 0
                }
                if (matchedName) {
                    filtered.add(entry)
                } else if (isReceiverWithAction > 0) {
                    val appName = (entry as ReceiverWithActionEntry).appName.orEmpty()
                    if (appName.lowercase(locale).contains(query)) {
                        filtered.add(entry)
                    }
                }
            }
            return filtered
        }
    }
}
