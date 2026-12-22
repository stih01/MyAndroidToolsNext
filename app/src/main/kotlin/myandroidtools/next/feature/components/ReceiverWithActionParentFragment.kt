package myandroidtools.next.feature.components

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentPagerAdapter
import androidx.viewpager.widget.ViewPager
import androidx.viewpager.widget.ViewPager.OnPageChangeListener
import myandroidtools.next.R
import myandroidtools.next.core.ui.theme.SoftTabBar
import myandroidtools.next.core.ui.theme.TabStyleHelper
import myandroidtools.next.feature.components.ReceiverWithActionListFragment.Companion.newInstance
import myandroidtools.next.core.ui.list.MultiSelectionRecyclerListFragment
import myandroidtools.next.core.ui.list.MultiSelectionRecyclerListFragment.ActionModeLefecycleCallback
import myandroidtools.next.core.ui.base.BaseFragment

class ReceiverWithActionParentFragment : BaseFragment() {
    private var action: String? = null
    private var mViewPager: ViewPager? = null
    private var mTabLayout: SoftTabBar? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        initActionbar(1, action)
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        action = requireArguments().getString("action")

        val rootView = inflater.inflate(R.layout.fragment_component_parent, container, false)
        mViewPager = rootView.findViewById(R.id.view_pager)
        mViewPager!!.setAdapter(MyPagerAdapter(this, action))

        mTabLayout = rootView.findViewById(R.id.tab_layout)
        mTabLayout!!.setupWithViewPager(mViewPager)
        TabStyleHelper.applySoftTint(mTabLayout, this)

        mViewPager!!.addOnPageChangeListener(object : OnPageChangeListener {
            private var pre_pos = 0

            override fun onPageScrolled(
                position: Int,
                positionOffset: Float,
                positionOffsetPixels: Int
            ) {
            }

            override fun onPageSelected(position: Int) {
                if (pre_pos == position) {
                    return
                }
                val fragment = getFragment(pre_pos)
                fragment?.closeActionMode()
                pre_pos = position
            }

            override fun onPageScrollStateChanged(state: Int) {
            }
        })
        return rootView
    }

    private fun getFragment(position: Int): MultiSelectionRecyclerListFragment<*>? {
        return getChildFragmentManager().findFragmentByTag(
            ("android:switcher:" + mViewPager!!.id + ":"
                    + position)
        ) as MultiSelectionRecyclerListFragment<*>?
    }

    private inner class MyPagerAdapter(fragment: Fragment, private val action: String?) :
        FragmentPagerAdapter(
            fragment.getChildFragmentManager(),
            BEHAVIOR_RESUME_ONLY_CURRENT_FRAGMENT
        ) {
        private val titles: Array<String?> = fragment.resources.getStringArray(
            R.array.component_listfragment_title
        )
        private val mActionModeLefecycleCallback: ActionModeLefecycleCallback =
            object : ActionModeLefecycleCallback {
                override fun onModeCreated() {
                }

                override fun onModeDestroyed() {
                }
            }

        override fun getItem(position: Int): Fragment {
            val f: MultiSelectionRecyclerListFragment<*> = newInstance(position == 1, action)
            f.addActionModeLefecycleCallback(mActionModeLefecycleCallback)
            return f
        }

        override fun getCount(): Int {
            return titles.size
        }

        override fun getPageTitle(position: Int): CharSequence? {
            return titles[position]
        }
    }

    companion object {
        fun newInstance(action: String?): ReceiverWithActionParentFragment {
            val f = ReceiverWithActionParentFragment()

            val data = Bundle()
            data.putString("action", action)
            f.setArguments(data)
            return f
        }
    }
}
