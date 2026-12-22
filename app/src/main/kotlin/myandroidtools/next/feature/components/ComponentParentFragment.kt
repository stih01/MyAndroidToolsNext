package myandroidtools.next.feature.components

import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentPagerAdapter
import androidx.lifecycle.lifecycleScope
import androidx.viewpager.widget.ViewPager
import myandroidtools.next.R
import myandroidtools.next.core.ui.theme.SoftTabBar
import myandroidtools.next.core.ui.theme.TabStyleHelper
import myandroidtools.next.feature.components.AppForComponentRecyclerFragment.Companion.newInstance
import myandroidtools.next.core.ui.base.BaseFragment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import myandroidtools.next.core.privileges.RootUtil


class ComponentParentFragment : BaseFragment() {
    private var type = 0
    private var hasCheckRoot = false

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val title = when (type) {
            0 -> getString(R.string.service)
            1 -> getString(R.string.broadcast_receiver)
            2 -> getString(R.string.activity)
            else -> getString(R.string.content_provider)
        }

        initActionbar(0, title)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        type = requireArguments().getInt("type")

        val rootView = inflater.inflate(R.layout.fragment_component_parent, container, false)

        if (type == 0 && !hasCheckRoot) { // На Android 8.0+ список запущенных сервисов запрашивается особо
            // Доступ к списку запущенных сервисов может дать либо запущенный
            // Shizuku (канал Shizuku выбран; права приложения здесь не нужны:
            // чтение `dumpsys activity services` выполняется с shell-правами
            // сервера), либо root.
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val byShizuku =
                            RootUtil.isPmByShizuku(requireContext()) && Shizuku.pingBinder()
                        val byRoot = RootUtil.isRootGrantedOrInit()
                        byShizuku || byRoot
                    }
                    hasCheckRoot = true
                    initViews(rootView) // строим UI независимо от результата проверки
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "check root error", e)
                    hasCheckRoot = true
                    // При ошибке всё равно строим UI, чтобы не оставлять пустым.
                    initViews(rootView)
                }
            }
        } else {
            initViews(rootView)
        }

        return rootView
    }

    private fun initViews(rootView: View) {
        val viewPager = rootView.findViewById<ViewPager>(R.id.view_pager)
        viewPager.setAdapter(MyPagerAdapter(this, type))

        val tabLayout = rootView.findViewById<SoftTabBar>(R.id.tab_layout)
        tabLayout.setupWithViewPager(viewPager)
        TabStyleHelper.applySoftTint(tabLayout, this)
    }

    private class MyPagerAdapter(fragment: Fragment, private val type: Int) : FragmentPagerAdapter(
        fragment.getChildFragmentManager(),
        BEHAVIOR_RESUME_ONLY_CURRENT_FRAGMENT
    ) {
        private val titles: Array<String?> = fragment.resources.getStringArray(
            R.array.component_listfragment_title
        )

        override fun getItem(position: Int): Fragment {
            return newInstance(position == 1, type)
        }

        override fun getCount(): Int {
            return titles.size
        }

        override fun getPageTitle(position: Int): CharSequence? {
            return titles[position]
        }
    }

    companion object {
        private const val TAG = "ComponentParentFragment"

        @JvmStatic
        fun newInstance(type: Int): ComponentParentFragment {
            val f = ComponentParentFragment()
            val bundle = Bundle()
            bundle.putInt("type", type)
            f.setArguments(bundle)
            return f
        }
    }
}
