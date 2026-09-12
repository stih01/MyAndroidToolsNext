package cn.wq.myandroidtoolspro.recyclerview.adapter

import android.text.TextUtils
import java.util.Locale

/**
 * Общая логика поиска для адаптеров списков приложений (RecyclerView).
 *
 * Раньше один и тот же performFiltering-скелет был скопирован в 4 адаптера
 * (AppForManageRecyclerFragment, UninstalledRecyclerListFragment,
 * AppListForDataFragment, AppForComponentRecyclerFragment); в копиях
 * constraint.toString().lowercase(...) вычислялся на КАЖДУЮ запись — здесь запрос
 * нормализуется один раз до цикла.
 *
 * Функция возвращает отфильтрованный List: Filter.FilterResults — protected-вложенный
 * класс android.widget.Filter, его нельзя вернуть из публичной функции внешнего
 * объекта. Оборачивание в FilterResults адаптер делает в своём performFiltering
 * (там класс доступен по области видимости наследника Filter).
 *
 * publishResults у адаптеров различаются (присвоение ссылки списку vs clear+addAll),
 * поэтому обобщён только performFiltering: адаптер под своим lock'ом снимает копию
 * исходных данных и передаёт её в [filter].
 */
object ListQueryFilter {

    /**
     * Скелет Filter.performFiltering: при пустом запросе возвращается сам [original]
     * (адаптеры передают свежую копию под lock'ом), иначе — отфильтрованный список.
     * @param match предикат; [lowercaseQuery] уже приведён к нижнему регистру
     */
    fun <T> filter(
        original: List<T>,
        constraint: CharSequence?,
        match: (entry: T, lowercaseQuery: String) -> Boolean
    ): List<T> {
        if (TextUtils.isEmpty(constraint)) {
            return original
        }
        val lowercaseQuery = constraint.toString().lowercase(Locale.getDefault())
        val newValues: MutableList<T> = ArrayList()
        for (entry in original) {
            if (match(entry, lowercaseQuery)) {
                newValues.add(entry)
            }
        }
        return newValues
    }

    /**
     * Регистронезависимый матч записи приложения: по названию, а при заданном
     * [packageName] — ещё и по имени пакета. В исходных копиях стояло
     * entry.label!! / entry.packageName!! (падение на null); здесь null просто
     * не матчится — на практике поля всегда заполнены, поведение не меняется.
     * Для поиска только по названию передайте packageName = null.
     */
    fun matchesAppEntry(label: String?, packageName: String?, lowercaseQuery: String): Boolean {
        if (label != null && label.lowercase(Locale.getDefault()).contains(lowercaseQuery)) {
            return true
        }
        return packageName != null && packageName.lowercase(Locale.getDefault())
            .contains(lowercaseQuery)
    }
}

