package myandroidtools.next.core.ui.theme

import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import androidx.fragment.app.Fragment
import myandroidtools.next.R
import com.google.android.material.tabs.TabLayout
import java.util.WeakHashMap
import kotlin.math.roundToInt

/**
 * Оформляет TabLayout в стиле Soft Tint (вариант 2) с опциональным счётчиком-пилюлей внутри вкладки.
 * Для 2–3 вкладок растягивает их на всю ширину (MODE_FIXED + GRAVITY_FILL),
 * для 4+ вкладок (или при forceScrollable=true) включает горизонтальный скролл (MODE_SCROLLABLE),
 * чтобы длинные названия не сжимались.
 */
object TabStyleHelper {

    // Кэш счётчиков по родительскому фрагменту переживает onDestroyView при навигации в backstack.
    private val tabCountsByHost = WeakHashMap<Fragment, MutableMap<Int, Int>>()

    private const val DEFAULT_SCROLLABLE_PADDING_DP = 14f

    fun applySoftTint(
        tabLayout: TabLayout?,
        hostFragment: Fragment? = null,
        forceScrollable: Boolean = false,
        scrollablePaddingDp: Float = DEFAULT_SCROLLABLE_PADDING_DP
    ) {
        if (tabLayout == null) return
        val headerContainer = tabLayout.parent as? View
        if (headerContainer?.id == R.id.component_header_container) {
            headerContainer.findViewById<View?>(R.id.toolbar)?.background = null
            headerContainer.findViewById<View?>(R.id.toolbar_divider)?.visibility = View.GONE
        }

        val count = tabLayout.tabCount
        val isScrollable = forceScrollable || count > 3
        if (!isScrollable) {
            tabLayout.tabMode = TabLayout.MODE_FIXED
            tabLayout.tabGravity = TabLayout.GRAVITY_FILL
        } else {
            tabLayout.tabMode = TabLayout.MODE_SCROLLABLE
            tabLayout.tabGravity = TabLayout.GRAVITY_START
        }

        // Единый горизонтальный отступ для всех скроллируемых вкладок (в т.ч. при 4+ вкладках).
        val scrollablePaddingPx = if (isScrollable) {
            (scrollablePaddingDp * tabLayout.resources.displayMetrics.density).roundToInt()
        } else {
            null
        }

        val inflater = LayoutInflater.from(tabLayout.context)
        for (i in 0 until count) {
            val tab = tabLayout.getTabAt(i) ?: continue
            val existing = tab.customView
            val customView = existing ?: inflater.inflate(R.layout.tab_soft_tint, tabLayout, false)
            if (scrollablePaddingPx != null) {
                customView.setPaddingRelative(
                    scrollablePaddingPx,
                    customView.paddingTop,
                    scrollablePaddingPx,
                    customView.paddingBottom
                )
            }
            customView.findViewById<TextView>(R.id.tab_title)?.text = tab.text
            tab.customView = customView
            styleTabView(customView, tab.isSelected)
        }

        val oldListener = tabLayout.getTag(R.id.tab_layout) as? TabLayout.OnTabSelectedListener
        if (oldListener != null) {
            tabLayout.removeOnTabSelectedListener(oldListener)
        }
        val listener = object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                styleTabView(tab.customView, true)
            }

            override fun onTabUnselected(tab: TabLayout.Tab) {
                styleTabView(tab.customView, false)
            }

            override fun onTabReselected(tab: TabLayout.Tab) {
                styleTabView(tab.customView, true)
            }
        }
        tabLayout.setTag(R.id.tab_layout, listener)
        tabLayout.addOnTabSelectedListener(listener)

        if (hostFragment != null) {
            tabCountsByHost[hostFragment]?.forEach { (position, tabCount) ->
                updateTabCount(tabLayout, position, tabCount)
            }
        }
    }

    fun updateParentTabCount(childFragment: Fragment, position: Int, count: Int) {
        val host = childFragment.parentFragment ?: return
        tabCountsByHost.getOrPut(host) { mutableMapOf() }[position] = count
        val tabLayout = host.view?.findViewById<TabLayout?>(R.id.tab_layout)
        updateTabCount(tabLayout, position, count)
    }

    fun updateTabCount(tabLayout: TabLayout?, position: Int, count: Int) {
        if (tabLayout == null || position !in 0 until tabLayout.tabCount) return
        val tab = tabLayout.getTabAt(position) ?: return
        val customView = tab.customView ?: return
        val countView = customView.findViewById<TextView>(R.id.tab_count) ?: return
        countView.text = count.toString()
        countView.visibility = View.VISIBLE
        styleTabView(customView, tab.isSelected)
    }

    private fun styleTabView(customView: View?, selected: Boolean) {
        if (customView == null) return
        val ctx = customView.context
        customView.isSelected = selected
        val titleView = customView.findViewById<TextView>(R.id.tab_title)
        val countView = customView.findViewById<TextView>(R.id.tab_count)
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
