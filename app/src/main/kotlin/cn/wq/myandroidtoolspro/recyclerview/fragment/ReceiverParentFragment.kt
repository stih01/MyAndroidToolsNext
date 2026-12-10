package cn.wq.myandroidtoolspro.recyclerview.fragment

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentPagerAdapter
import androidx.viewpager.widget.ViewPager
import cn.wq.myandroidtoolspro.R
import cn.wq.myandroidtoolspro.helper.TabStyleHelper
import cn.wq.myandroidtoolspro.recyclerview.fragment.AppForComponentRecyclerFragment.Companion.newInstance
import cn.wq.myandroidtoolspro.recyclerview.toolbar.BaseFragment
import com.google.android.material.tabs.TabLayout

class ReceiverParentFragment : BaseFragment() {
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        initActionbar(0, getString(R.string.broadcast_receiver))
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val rootView = inflater.inflate(R.layout.fragment_component_parent, container, false)
        val mViewPager = rootView.findViewById<ViewPager>(R.id.view_pager)
        mViewPager.setAdapter(MyPagerAdapter(this))
        mViewPager.setCurrentItem(1)
        mViewPager.setOffscreenPageLimit(2)

        val mTabLayout = rootView.findViewById<TabLayout>(R.id.tab_layout)
        mTabLayout.setupWithViewPager(mViewPager)
        TabStyleHelper.applySoftTint(mTabLayout, this)
        return rootView
    }

    private class MyPagerAdapter(fragment: Fragment) : FragmentPagerAdapter(
        fragment.getChildFragmentManager(),
        BEHAVIOR_RESUME_ONLY_CURRENT_FRAGMENT
    ) {
        private val titles: Array<String?> = fragment.resources.getStringArray(
            R.array.receiver_fragment_title
        )

        override fun getItem(position: Int): Fragment {
            return if (position == 0) {
                ActionRecyclerListFragment()
            } else {
                newInstance(position == 2, 1)
            }
        }

        override fun getCount(): Int {
            return titles.size
        }

        override fun getPageTitle(position: Int): CharSequence? {
            return titles[position]
        }
    }
}
