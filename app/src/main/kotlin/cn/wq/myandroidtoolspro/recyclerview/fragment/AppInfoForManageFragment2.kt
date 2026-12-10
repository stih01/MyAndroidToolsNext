package cn.wq.myandroidtoolspro.recyclerview.fragment

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.util.Log
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentPagerAdapter
import androidx.lifecycle.lifecycleScope
import androidx.viewpager.widget.ViewPager
import androidx.viewpager.widget.ViewPager.OnPageChangeListener
import cn.wq.myandroidtoolspro.AppInfoActivity
import cn.wq.myandroidtoolspro.R
import cn.wq.myandroidtoolspro.ViewManifestActivity2
import cn.wq.myandroidtoolspro.helper.IfwUtil
import cn.wq.myandroidtoolspro.helper.IfwUtil.IfwEntry
import cn.wq.myandroidtoolspro.helper.TabStyleHelper
import cn.wq.myandroidtoolspro.helper.Utils
import cn.wq.myandroidtoolspro.recyclerview.fragment.CustomProgressDialogFragment.Companion.hideProgressDialog
import cn.wq.myandroidtoolspro.recyclerview.fragment.CustomProgressDialogFragment.Companion.showProgressDialog
import cn.wq.myandroidtoolspro.recyclerview.fragment.about.RenameDialogFragment
import cn.wq.myandroidtoolspro.recyclerview.multi.MultiSelectionRecyclerListFragment
import cn.wq.myandroidtoolspro.recyclerview.multi.MultiSelectionRecyclerListFragment.ActionModeLefecycleCallback
import cn.wq.myandroidtoolspro.recyclerview.toolbar.BaseFragment
import com.google.android.material.tabs.TabLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Objects

class AppInfoForManageFragment2 : BaseFragment() {
    private var mViewPager: ViewPager? = null
    private var mTabLayout: TabLayout? = null
    private var packageName: String? = null
    private var dialog: CustomProgressDialogFragment? = null
    private var mContext: Context? = null

    override fun onAttach(context: Context) {
        super.onAttach(context)
        mContext = context
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val data = arguments

        initActionbar(2, Objects.requireNonNull<Bundle?>(data).getString("title"))
        setToolbarLogo(packageName)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (mIfwEntry != null) {
            mIfwEntry!!.clear()
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        setHasOptionsMenu(true)

        val data = arguments
        if (data != null) {
            packageName = data.getString("packageName")
        }

        val root = inflater.inflate(R.layout.fragment_component_parent, container, false)
        if (!Utils.isPmByIfw(mContext!!)) {
            initViews(root)
        } else {
            lifecycleScope.launch {
                showProgressDialog("loadIfw", fragmentManager)
                try {
                    val ifwEntry = withContext(Dispatchers.IO) {
                        IfwUtil.loadIfwFileForPkg(
                            mContext!!,
                            packageName!!,
                            IfwUtil.COMPONENT_FLAG_ALL,
                            false
                        )
                    }
                    mIfwEntry = ifwEntry
                    if (mIfwEntry == null) {
                        Toast.makeText(
                            mContext,
                            R.string.load_ifw_by_root_failed,
                            Toast.LENGTH_SHORT
                        ).show()
                    } else if (mIfwEntry === IfwEntry.ROOT_ERROR) {
                        Toast.makeText(mContext, R.string.failed_to_gain_root, Toast.LENGTH_SHORT)
                            .show()
                    } else {
                        initViews(root)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    e.printStackTrace()
                    Log.e(TAG, "loadIfwFileForPkg error", e)
                    Toast.makeText(mContext, R.string.load_ifw_by_root_failed, Toast.LENGTH_SHORT)
                        .show()
                } finally {
                    hideProgressDialog("loadIfw", fragmentManager)
                }
            }
        }
        return root
    }

    private fun initViews(root: View) {
        mViewPager = root.findViewById(R.id.view_pager)
        mViewPager!!.setAdapter(MyPagerAdapter(requireArguments()))
        mTabLayout = root.findViewById(R.id.tab_layout)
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
    }

    override fun onCreateOptionsMenu(menu: Menu, inflater: MenuInflater) {
        super.onCreateOptionsMenu(menu, inflater)

        val manifest = menu.add(0, R.id.view_manifest, 0, R.string.view_manifest)
        manifest.setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)

        val backup = menu.add(0, R.id.backup, 1, R.string.backup_disabled_of_an_app)
        backup.setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        val id = item.itemId
        if (id == R.id.view_manifest) {
            val intent = Intent(context, ViewManifestActivity2::class.java)
            intent.putExtra("packageName", packageName)
            startActivity(intent)
            return true
        } else if (id == R.id.backup) {
            backup()
            return true
        }
        return false
    }

    private fun backup() {
        setProgressDialogVisibility(true)
        val context = mContext!!
        val pkg = packageName!!

        // Дисковые операции (чтение компонентов через pm, создание/запись файла)
        // выполняем на фоне, чтобы не ловить StrictMode DiskRead/DiskWriteViolation.
        lifecycleScope.launch {
            try {
                val path = withContext(Dispatchers.IO) {
                    val sb = StringBuilder()
                    val pm = context.packageManager

                    val services = Utils.getComponentModels(context, pkg, 4)
                    for (s in services) {
                        if (s == null) continue
                        if (!Utils.isComponentEnabled(s, pm)) {
                            sb.append(s.packageName)
                                .append("/")
                                .append(s.className)
                                .append("\n")
                        }
                    }

                    val dirString =
                        Environment.getExternalStorageDirectory().toString() + "/MyAndroidTools/"
                    val dir = File(dirString)
                    if (!dir.exists()) {
                        dir.mkdirs()
                    }

                    val dateFormat = SimpleDateFormat("ddMM_HHmmss", Locale.getDefault())
                    val path = dirString + "backup_" + dateFormat.format(Date())
                    val writer = FileWriter(path)
                    writer.write(sb.toString())
                    writer.flush()
                    writer.close()
                    path
                }
                setProgressDialogVisibility(false)
                val args = Bundle()
                args.putString("path", path)
                val renameDialog = RenameDialogFragment()
                renameDialog.setArguments(args)
                renameDialog.show(requireActivity().supportFragmentManager, "rename")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
                setProgressDialogVisibility(false)
                Toast.makeText(mContext, R.string.operation_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun setProgressDialogVisibility(visible: Boolean) {
        if (visible) {
            if (dialog == null) {
                dialog = CustomProgressDialogFragment()
                dialog!!.setStyle(DialogFragment.STYLE_NO_TITLE, 0)
                dialog!!.setCancelable(false)
            }

            if (!dialog!!.isVisible && activity != null && !requireActivity().isFinishing) {
                try {
                    dialog!!.show(requireActivity().supportFragmentManager, "dialog")
                } catch (ignored: Exception) {
                }
            }
        } else {
            if (dialog != null && fragmentManager != null) {
                dialog!!.dismissAllowingStateLoss()
            }
        }
    }

    private fun getFragment(position: Int): MultiSelectionRecyclerListFragment<*>? {
        return getChildFragmentManager().findFragmentByTag(
            ("android:switcher:" + mViewPager!!.id + ":"
                    + position)
        ) as MultiSelectionRecyclerListFragment<*>?
    }

    private inner class MyPagerAdapter(private val args: Bundle) :
        FragmentPagerAdapter(
            this@AppInfoForManageFragment2.childFragmentManager,
            BEHAVIOR_RESUME_ONLY_CURRENT_FRAGMENT
        ) {
        private val titles: Array<String> = arrayOf(
            this@AppInfoForManageFragment2.getString(R.string.service),
            this@AppInfoForManageFragment2.getString(R.string.broadcast_receiver),
            this@AppInfoForManageFragment2.getString(R.string.activity),
            this@AppInfoForManageFragment2.getString(R.string.content_provider)
        )
        private val actionModeBackground: Int =
            Utils.getColorFromAttr(mContext!!, androidx.appcompat.R.attr.actionModeBackground)
        private val defaultTabBackground: Int =
            Utils.getColorFromAttr(mContext!!, android.R.attr.windowBackground)
        private val mActionModeLefecycleCallback
                : ActionModeLefecycleCallback = object : ActionModeLefecycleCallback {
            override fun onModeCreated() {
                mTabLayout!!.setBackgroundColor(actionModeBackground)
            }

            override fun onModeDestroyed() {
                mTabLayout!!.setBackgroundColor(defaultTabBackground)

                if (activity != null && activity is AppInfoActivity) {
                    requireActivity().window.statusBarColor = Utils.getColorFromAttr(
                        requireContext(),
                        R.attr.matSurfaceColor
                    )
                }
            }
        }

        override fun getItem(position: Int): Fragment {
            args.putBoolean("ignoreToolbar", true)
            args.putBoolean("useParentIfw", true)

            val f: MultiSelectionRecyclerListFragment<*> = when (position) {
                0 -> ServiceRecyclerListFragment.newInstance(args)
                1 -> ReceiverRecyclerListFragment.newInstance(args)
                2 -> ActivityRecyclerListFragment.newInstance(args)
                else -> ProviderRecyclerListFragment.newInstance(args)
            }
            f.addActionModeLefecycleCallback(mActionModeLefecycleCallback)
            return f
        }

        override fun getCount(): Int {
            return titles.size
        }

        override fun getPageTitle(position: Int): CharSequence {
            return titles[position]
        }
    }

    companion object {
        private const val TAG = "AppInfoForManageFrag"

        @JvmField
        var mIfwEntry: IfwEntry? = null
        fun newInstance(args: Bundle?): AppInfoForManageFragment2 {
            val f = AppInfoForManageFragment2()
            f.setArguments(args)
            return f
        }
    }
}
