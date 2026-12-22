package myandroidtools.next.core.ui.theme

import android.view.View
import android.widget.TextView
import androidx.fragment.app.Fragment
import myandroidtools.next.R
import java.util.WeakHashMap
import kotlin.math.roundToInt

/**
 * Оформляет [SoftTabBar] в стиле Soft Tint с опциональным счётчиком-пилюлей внутри вкладки.
 * Для 2–3 вкладок растягивает их на всю ширину, для 4+ вкладок (или при forceScrollable=true)
 * включает горизонтальный скролл, чтобы длинные названия не сжимались.
 */
object TabStyleHelper {

    // Кэш счётчиков по родительскому фрагменту переживает onDestroyView при навигации в backstack.
    private val tabCountsByHost = WeakHashMap<Fragment, MutableMap<Int, Int>>()

    private const val DEFAULT_SCROLLABLE_PADDING_DP = 14f

    fun applySoftTint(
        tabBar: SoftTabBar?,
        hostFragment: Fragment? = null,
        forceScrollable: Boolean = false,
        scrollablePaddingDp: Float = DEFAULT_SCROLLABLE_PADDING_DP
    ) {
        if (tabBar == null) return
        val headerContainer = tabBar.parent as? View
        if (headerContainer?.id == R.id.component_header_container) {
            headerContainer.findViewById<View?>(R.id.toolbar)?.background = null
            headerContainer.findViewById<View?>(R.id.toolbar_divider)?.visibility = View.GONE
        }

        val count = tabBar.tabCount
        val isScrollable = forceScrollable || count > 3
        val scrollablePaddingPx = if (isScrollable) {
            (scrollablePaddingDp * tabBar.resources.displayMetrics.density).roundToInt()
        } else {
            null
        }
        tabBar.configureStyle(scrollable = isScrollable, scrollablePaddingPx = scrollablePaddingPx)

        tabBar.setOnTabSelectedListener(object : SoftTabBar.OnTabSelectedListener {
            override fun onTabSelected(position: Int, tabView: View) {
                styleTabView(tabView, true)
            }

            override fun onTabUnselected(position: Int, tabView: View) {
                styleTabView(tabView, false)
            }

            override fun onTabReselected(position: Int, tabView: View) {
                styleTabView(tabView, true)
            }
        })

        for (i in 0 until count) {
            val tabView = tabBar.getTabViewAt(i) ?: continue
            styleTabView(tabView, tabView.isSelected)
        }

        if (hostFragment != null) {
            tabCountsByHost[hostFragment]?.forEach { (position, tabCount) ->
                updateTabCount(tabBar, position, tabCount)
            }
        }
    }

    fun updateParentTabCount(childFragment: Fragment, position: Int, count: Int) {
        val host = childFragment.parentFragment ?: return
        tabCountsByHost.getOrPut(host) { mutableMapOf() }[position] = count
        val tabBar = host.view?.findViewById<SoftTabBar?>(R.id.tab_layout)
        updateTabCount(tabBar, position, count)
    }

    fun updateTabCount(tabBar: SoftTabBar?, position: Int, count: Int) {
        if (tabBar == null || position !in 0 until tabBar.tabCount) return
        val tabView = tabBar.getTabViewAt(position) ?: return
        val countView = tabView.findViewById<TextView>(R.id.tab_count) ?: return
        countView.text = count.toString()
        countView.visibility = View.VISIBLE
        styleTabView(tabView, tabView.isSelected)
    }

    private fun styleTabView(tabView: View?, selected: Boolean) {
        if (tabView == null) return
        val ctx = tabView.context
        tabView.isSelected = selected
        val titleView = tabView.findViewById<TextView>(R.id.tab_title)
        val countView = tabView.findViewById<TextView>(R.id.tab_count)
        if (selected) {
            val accentText = UiUtils.getColorFromAttr(ctx, R.attr.matTintTextColor)
            titleView?.setTextColor(accentText)
            countView?.setTextColor(accentText)
        } else {
            val secondaryText = UiUtils.getColorFromAttr(ctx, R.attr.matTextSecondaryColor)
            titleView?.setTextColor(secondaryText)
            countView?.setTextColor(secondaryText)
        }
    }
}
