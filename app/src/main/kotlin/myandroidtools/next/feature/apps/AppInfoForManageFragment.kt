package myandroidtools.next.feature.apps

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
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentPagerAdapter
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.viewpager.widget.ViewPager
import androidx.viewpager.widget.ViewPager.OnPageChangeListener
import myandroidtools.next.R
import myandroidtools.next.core.privileges.IfwUtil
import myandroidtools.next.core.privileges.IfwUtil.IfwEntry
import myandroidtools.next.core.ui.theme.TabStyleHelper
import myandroidtools.next.core.ui.dialog.CustomProgressDialogFragment.Companion.hideProgressDialog
import myandroidtools.next.core.ui.dialog.CustomProgressDialogFragment.Companion.showProgressDialog
import myandroidtools.next.feature.about.RenameDialogFragment
import myandroidtools.next.core.ui.list.MultiSelectionRecyclerListFragment
import myandroidtools.next.core.ui.list.MultiSelectionRecyclerListFragment.ActionModeLefecycleCallback
import myandroidtools.next.core.ui.base.BaseFragment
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
import myandroidtools.next.feature.components.ActivityRecyclerListFragment
import myandroidtools.next.feature.components.ProviderRecyclerListFragment
import myandroidtools.next.feature.components.ReceiverRecyclerListFragment
import myandroidtools.next.feature.components.ServiceRecyclerListFragment
import myandroidtools.next.core.privileges.RootUtil
import myandroidtools.next.core.ui.theme.UiUtils
import myandroidtools.next.feature.components.ComponentInspector

class AppInfoForManageFragment : BaseFragment() {
    private var mViewPager: ViewPager? = null
    private var mTabLayout: TabLayout? = null
    private var packageName: String? = null
    private var mContext: Context? = null
    private var loadedWithoutRootInIfw: Boolean = false
    private var viewsInitialized: Boolean = false
    var mIfwEntry: IfwEntry? = null

    override fun onAttach(context: Context) {
        super.onAttach(context)
        mContext = context
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val data = arguments

        initActionbar(2, Objects.requireNonNull<Bundle?>(data).getString("title"))
        setToolbarLogo(packageName)

        if (!RootUtil.isPmByIfw(mContext!!)) {
            initViews(view)
            viewsInitialized = true
        } else {
            loadIfwAndInitViews(view, isReload = false)
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                RootUtil.rootStateFlow.collect { granted ->
                    if (granted == true && loadedWithoutRootInIfw
                        && mContext != null && RootUtil.isPmByIfw(mContext!!)
                    ) {
                        loadedWithoutRootInIfw = false
                        loadIfwAndInitViews(view, isReload = true)
                    }
                }
            }
        }
    }

    private fun loadIfwAndInitViews(rootView: View, isReload: Boolean) {
        val ctx = mContext ?: return
        val pkg = packageName ?: return
        val appCtx = ctx.applicationContext
        val fm = if (isAdded) parentFragmentManager else null
        viewLifecycleOwner.lifecycleScope.launch {
            showProgressDialog("loadIfw", fm)
            try {
                val ifwEntry = withContext(Dispatchers.IO) {
                    IfwUtil.loadIfwFileForPkg(
                        appCtx,
                        pkg,
                        IfwUtil.COMPONENT_FLAG_ALL,
                        false
                    )
                }
                mIfwEntry = ifwEntry
                loadedWithoutRootInIfw = (ifwEntry === IfwEntry.ROOT_ERROR)
                if (!isAdded) return@launch
                if (mIfwEntry === IfwEntry.ROOT_ERROR && !isReload) {
                    Toast.makeText(mContext, R.string.failed_to_gain_root, Toast.LENGTH_SHORT)
                        .show()
                }
                if (!viewsInitialized) {
                    initViews(rootView)
                    viewsInitialized = true
                } else if (isReload) {
                    for (i in 0 until 4) {
                        getFragment(i)?.reloadFromParentIfw()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "loadIfwFileForPkg error", e)
                loadedWithoutRootInIfw = true
                if (isAdded) {
                    if (!isReload) {
                        Toast.makeText(
                            mContext,
                            R.string.load_ifw_by_root_failed,
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    if (!viewsInitialized) {
                        initViews(rootView)
                        viewsInitialized = true
                    }
                }
            } finally {
                hideProgressDialog("loadIfw", fm)
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (mIfwEntry != null && mIfwEntry !== IfwEntry.ROOT_ERROR && mIfwEntry !== IfwEntry.EMPTY) {
            mIfwEntry!!.clear()
        }
        mIfwEntry = null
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

        return inflater.inflate(R.layout.fragment_component_parent, container, false)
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
            val intent = Intent(context, ViewManifestActivity::class.java)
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
        val context = mContext ?: return
        val pkg = packageName ?: return
        val dialogFm = activity?.takeIf { !it.isFinishing }?.supportFragmentManager

        // Дисковые операции (чтение компонентов через pm, создание/запись файла)
        // выполняем на фоне, чтобы не ловить StrictMode DiskRead/DiskWriteViolation.
        viewLifecycleOwner.lifecycleScope.launch {
            showProgressDialog("backup", dialogFm)
            try {
                val path = withContext(Dispatchers.IO) {
                    val sb = StringBuilder()
                    val pm = context.packageManager

                    val services = ComponentInspector.getComponentModels(context, pkg, 4)
                    for (s in services) {
                        if (s == null) continue
                        if (!ComponentInspector.isComponentEnabled(s, pm)) {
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
                if (!isAdded) return@launch
                val args = Bundle()
                args.putString("path", path)
                val renameDialog = RenameDialogFragment()
                renameDialog.setArguments(args)
                renameDialog.show(requireActivity().supportFragmentManager, "rename")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
                if (isAdded) {
                    Toast.makeText(mContext, R.string.operation_failed, Toast.LENGTH_SHORT).show()
                }
            } finally {
                hideProgressDialog("backup", dialogFm)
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
            this@AppInfoForManageFragment.childFragmentManager,
            BEHAVIOR_RESUME_ONLY_CURRENT_FRAGMENT
        ) {
        private val titles: Array<String> = arrayOf(
            this@AppInfoForManageFragment.getString(R.string.service),
            this@AppInfoForManageFragment.getString(R.string.broadcast_receiver),
            this@AppInfoForManageFragment.getString(R.string.activity),
            this@AppInfoForManageFragment.getString(R.string.content_provider)
        )
        private val mActionModeLefecycleCallback
                : ActionModeLefecycleCallback = object : ActionModeLefecycleCallback {
            override fun onModeCreated() {
            }

            override fun onModeDestroyed() {
                if (activity != null && activity is AppInfoActivity) {
                    requireActivity().window.statusBarColor = UiUtils.getColorFromAttr(
                        requireContext(),
                        R.attr.matHeaderGradStartColor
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

        fun newInstance(args: Bundle?): AppInfoForManageFragment {
            val f = AppInfoForManageFragment()
            f.setArguments(args)
            return f
        }
    }
}
