package myandroidtools.next.feature.apps

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import myandroidtools.next.R
import myandroidtools.next.core.data.ComponentBackupManager
import myandroidtools.next.core.data.ComponentBackupManager.BackupErrorType
import myandroidtools.next.core.data.ComponentBackupManager.BackupResult
import myandroidtools.next.core.data.ComponentBackupManager.ComponentKind
import myandroidtools.next.core.privileges.IfwUtil
import myandroidtools.next.core.privileges.IfwUtil.IfwEntry
import myandroidtools.next.core.privileges.RootUtil
import myandroidtools.next.core.system.checkSDcard
import myandroidtools.next.core.system.launchStoragePermissionRequest
import myandroidtools.next.core.system.registerStoragePermissionLauncher
import myandroidtools.next.core.ui.base.BaseFragment
import myandroidtools.next.core.ui.dialog.CustomProgressDialogFragment.Companion.hideProgressDialog
import myandroidtools.next.core.ui.dialog.CustomProgressDialogFragment.Companion.showProgressDialog
import myandroidtools.next.core.ui.list.MultiSelectionRecyclerListFragment
import myandroidtools.next.core.ui.list.MultiSelectionRecyclerListFragment.ActionModeLefecycleCallback
import myandroidtools.next.core.ui.theme.SoftTabBar
import myandroidtools.next.core.ui.theme.TabStyleHelper
import myandroidtools.next.core.ui.theme.UiUtils
import myandroidtools.next.feature.about.RenameDialogFragment
import myandroidtools.next.feature.components.ActivityRecyclerListFragment
import myandroidtools.next.feature.components.ProviderRecyclerListFragment
import myandroidtools.next.feature.components.ReceiverRecyclerListFragment
import myandroidtools.next.feature.components.ServiceRecyclerListFragment
import java.util.Objects

class AppInfoForManageFragment : BaseFragment() {
    private var mViewPager: ViewPager? = null
    private var mTabLayout: SoftTabBar? = null
    private var packageName: String? = null
    private var mContext: Context? = null
    private var loadedWithoutRootInIfw: Boolean = false
    private var viewsInitialized: Boolean = false
    var mIfwEntry: IfwEntry? = null
    private val storagePermissionLauncher = registerStoragePermissionLauncher()

    override fun onAttach(context: Context) {
        super.onAttach(context)
        mContext = context
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val data = arguments

        val iconType = if (activity is AppInfoActivity) 2 else 1
        initActionbar(iconType, Objects.requireNonNull<Bundle?>(data).getString("title"))
        setToolbarLogo(packageName)

        val applyInitialTab = savedInstanceState == null
        if (!RootUtil.isPmByIfw(mContext!!)) {
            initViews(view, applyInitialTab = applyInitialTab)
            viewsInitialized = true
        } else {
            loadIfwAndInitViews(view, isReload = false, applyInitialTab = applyInitialTab)
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                RootUtil.rootStateFlow.collect { granted ->
                    if (granted == true && loadedWithoutRootInIfw
                        && mContext != null && RootUtil.isPmByIfw(mContext!!)
                    ) {
                        loadedWithoutRootInIfw = false
                        loadIfwAndInitViews(view, isReload = true, applyInitialTab = applyInitialTab)
                    }
                }
            }
        }
    }

    private fun loadIfwAndInitViews(
        rootView: View,
        isReload: Boolean,
        applyInitialTab: Boolean
    ) {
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
                    initViews(rootView, applyInitialTab = applyInitialTab)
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
                        initViews(rootView, applyInitialTab = applyInitialTab)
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

    private fun initViews(root: View, applyInitialTab: Boolean) {
        val initialTab = (arguments?.getInt(ARG_INITIAL_TAB, 0) ?: 0).coerceIn(0, 3)
        mViewPager = root.findViewById(R.id.view_pager)
        mViewPager!!.setAdapter(MyPagerAdapter(requireArguments()))
        mTabLayout = root.findViewById(R.id.tab_layout)
        mTabLayout!!.setupWithViewPager(mViewPager)
        if (applyInitialTab && initialTab != 0) {
            mViewPager!!.setCurrentItem(initialTab, false)
        }
        TabStyleHelper.applySoftTint(
            mTabLayout,
            this,
            scrollablePaddingDp = TAB_SCROLLABLE_PADDING_DP
        )
        if (applyInitialTab && initialTab != 0) {
            mTabLayout!!.post {
                if (isAdded) {
                    mTabLayout?.setScrollPosition(initialTab, 0f, true)
                }
            }
        }

        mViewPager!!.addOnPageChangeListener(object : OnPageChangeListener {
            private var pre_pos = if (applyInitialTab) initialTab else mViewPager!!.currentItem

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
        if (!checkSDcard(context)) {
            launchStoragePermissionRequest(storagePermissionLauncher)
            return
        }
        val dialogFm = activity?.takeIf { !it.isFinishing }?.supportFragmentManager
        val mechanism = ComponentBackupManager.activeMechanism(context)
        val types = ComponentKind.allFor(mechanism)

        viewLifecycleOwner.lifecycleScope.launch {
            showProgressDialog("backup", dialogFm)
            try {
                val result = ComponentBackupManager.createBackup(
                    context = context,
                    types = types,
                    only3rd = false,
                    targetPackage = pkg
                )
                if (!isAdded) return@launch
                when (result) {
                    is BackupResult.Success -> {
                        RenameDialogFragment.newInstance(result.path)
                            .show(requireActivity().supportFragmentManager, "rename")
                    }
                    BackupResult.Empty -> {
                        Toast.makeText(
                            requireContext(),
                            R.string.backup_no_disabled_found,
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    is BackupResult.Error -> {
                        val msgRes = when (result.errorType) {
                            BackupErrorType.ROOT_UNAVAILABLE -> R.string.failed_to_gain_root
                            BackupErrorType.EMPTY_TYPES -> R.string.backup_no_types_selected
                            BackupErrorType.IO_ERROR -> R.string.operation_failed
                        }
                        Toast.makeText(requireContext(), msgRes, Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Single app backup failed", e)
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
            val childArgs = Bundle(args).apply {
                putBoolean("ignoreToolbar", true)
                putBoolean("useParentIfw", true)
            }

            val f: MultiSelectionRecyclerListFragment<*> = when (position) {
                0 -> ServiceRecyclerListFragment.newInstance(childArgs)
                1 -> ReceiverRecyclerListFragment.newInstance(childArgs)
                2 -> ActivityRecyclerListFragment.newInstance(childArgs)
                else -> ProviderRecyclerListFragment.newInstance(childArgs)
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
        const val ARG_INITIAL_TAB = "initialTab"
        private const val TAB_SCROLLABLE_PADDING_DP = 8f

        fun newInstance(args: Bundle?): AppInfoForManageFragment {
            val f = AppInfoForManageFragment()
            f.setArguments(args)
            return f
        }
    }
}
