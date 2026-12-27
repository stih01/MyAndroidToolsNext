package myandroidtools.next.core.ui.navigation

import android.content.Context
import android.util.AttributeSet
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/**
 * Список пунктов меню (RecyclerView). Раньше реализовывал внутренний интерфейс
 * androidx.appcompat.view.menu.MenuView — теперь это обычный RecyclerView.
 */
class NavigationMenuView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : RecyclerView(context, attrs, defStyleAttr) {
    init {
        setLayoutManager(LinearLayoutManager(context, LinearLayoutManager.VERTICAL, false))
    }
}