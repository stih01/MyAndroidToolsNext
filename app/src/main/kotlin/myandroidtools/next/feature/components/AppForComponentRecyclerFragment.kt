package myandroidtools.next.feature.components

import android.app.Dialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Bundle
import android.text.TextUtils
import android.util.Log
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Filter
import android.widget.Filterable
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.edit
import androidx.core.view.MenuProvider
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentTransaction
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.RecyclerView
import myandroidtools.next.R
import myandroidtools.next.core.ui.theme.TabStyleHelper
import myandroidtools.next.core.system.ApkIconLoader
import myandroidtools.next.core.data.DBHelper
import myandroidtools.next.core.data.DBHelper.Companion.getInstance
import myandroidtools.next.core.model.AppEntry
import myandroidtools.next.core.ui.list.ListQueryFilter
import myandroidtools.next.core.ui.list.RecyclerListView.OnRecyclerItemClickListener
import myandroidtools.next.core.ui.base.SearchRecyclerListFragment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import myandroidtools.next.core.privileges.RootUtil

class AppForComponentRecyclerFragment : SearchRecyclerListFragment(), OnRecyclerItemClickListener {
    private val mIconLoader = ApkIconLoader.instance
    private var isSystem = false
    private var type = 0
    private var mAdapter: ComponentAdapter? = null
    private var mChangeReceiver: SortChangeReceiver? = null
    private var clicked_pos = -1
    private var mContext: Context? = null
    private var queryBefore: CharSequence? = null
    private var loadedChannel: Int? = null

    override fun onAttach(context: Context) {
        super.onAttach(context)
        mContext = context
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        requireActivity().addMenuProvider(object : MenuProvider {
            override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
                if (type == 0) {
                    val menuItem = menu.add(0, R.id.menu_sort_id, 0, R.string.sort_by)
                    menuItem.setIcon(R.drawable.ic_sort_white)
                    menuItem.setShowAsAction(
                        MenuItem.SHOW_AS_ACTION_IF_ROOM
                                or MenuItem.SHOW_AS_ACTION_COLLAPSE_ACTION_VIEW
                    )
                }

                val searchAllAppsItem = menu.findItem(R.id.search_component_in_all_apps)
                if (searchAllAppsItem != null) {
                    searchAllAppsItem.isVisible = true
                    searchAllAppsItem.setTitle(
                        when (type) {
                            0 -> R.string.search_all_services_menu
                            1 -> R.string.search_all_receivers_menu
                            2 -> R.string.search_all_activities_menu
                            else -> R.string.search_all_providers_menu
                        }
                    )
                }
            }

            override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
                val itemId = menuItem.itemId
                if (itemId == R.id.menu_sort_id) {
                    val dialog = SortDialogFragment()
                    dialog.show(getChildFragmentManager(), "sort")
                    return true
                } else if (itemId == R.id.search_component_in_all_apps) {
                    if (activity != null) {
                        val fragment: Fragment = SearchComponentInAllParentFragment.newInstance(type)
                        requireActivity().supportFragmentManager.beginTransaction()
                            .replace(R.id.content, fragment)
                            .setTransition(FragmentTransaction.TRANSIT_NONE)
                            .addToBackStack(null)
                            .commit()
                    }
                    return true
                }
                return false
            }
        }, getViewLifecycleOwner(), Lifecycle.State.RESUMED)
        if (mAdapter == null) {
            val bundle = arguments
            if (bundle != null) {
                isSystem = bundle.getBoolean("isSystem")
                type = bundle.getInt("type")
            }

            mAdapter = ComponentAdapter(mContext)
            setAdapter(mAdapter)
            executeTask()
        } else {
            if (mAdapter!!.itemCount == 0 || (loadedChannel != null && loadedChannel != RootUtil.channelFlow.value)) {
                executeTask()
            } else if (clicked_pos >= 0) {
                mAdapter!!.updateLine(clicked_pos, type)
                clicked_pos = -1
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                RootUtil.channelFlow.collect { channel ->
                    if (loadedChannel != null && loadedChannel != channel) {
                        executeTask()
                    }
                }
            }
        }
    }

    private fun executeTask() {
        val taskChannel = RootUtil.channelFlow.value
        viewLifecycleOwner.lifecycleScope.launch {
            setListShown(shown = false, animate = true)
            try {
                val result = withContext(Dispatchers.IO) {
                    if (type == 1) {
                        synchronized(AppForComponentRecyclerFragment::class.java) {
                            if (mReceiverFlag == 0 || mReceiverFlag == 0x3) {
                                mReceiverFlag = 0
                                val db = getInstance(mContext?.applicationContext).writableDatabase
                                db.delete(DBHelper.APPS_TABLE_NAME, null, null)
                            }
                        }
                    }
                    ComponentInspector.getAppsWithType(mContext!!, isSystem, type)
                }
                loadedChannel = taskChannel
                mAdapter!!.setData(result)
                val tabIndex = if (type == 1) {
                    if (isSystem) 2 else 1
                } else {
                    if (isSystem) 1 else 0
                }
                TabStyleHelper.updateParentTabCount(
                    this@AppForComponentRecyclerFragment,
                    tabIndex,
                    result?.size ?: 0
                )
                scrollToPosition(0)
                setListShown(true, isResumed)
                if (type == 1) {
                    synchronized(AppForComponentRecyclerFragment::class.java) {
                        mReceiverFlag = mReceiverFlag or (if (isSystem) 0x1 else 0x2)
                        if (mReceiverFlag == 0x3 && activity != null) {
                            LocalBroadcastManager.getInstance(requireActivity())
                                .sendBroadcast(Intent(ComponentInspector.ACTION_RECEIVER_FINISH))
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load components", e)
                setListShown(shown = true, animate = true)
            }
        }
    }

    override fun onStop() {
        super.onStop()
        if (type == 0 && mChangeReceiver != null) {
            LocalBroadcastManager.getInstance(mContext!!).unregisterReceiver(mChangeReceiver!!)
        }
    }

    override fun onResume() {
        super.onResume()
        if (type == 0) {
            if (mChangeReceiver == null) {
                mChangeReceiver = SortChangeReceiver()
            }
            LocalBroadcastManager.getInstance(mContext!!).registerReceiver(
                mChangeReceiver!!,
                IntentFilter(ComponentInspector.ACTION_SORT_CHANGE)
            )
        }
    }

    override fun onItemClick(position: Int, v: View?) {
        if (searchView != null) {
            if (!TextUtils.isEmpty(searchView!!.query)) {
                searchView!!.clearFocus()
            }
            queryBefore = searchView!!.query
        }

        val entry = mAdapter!!.getItem(position) as AppEntry
        try {
            mContext!!.getPackageManager().getPackageInfo(entry.packageName!!, 0)
        } catch (e: PackageManager.NameNotFoundException) {
            Toast.makeText(activity, R.string.app_has_been_uninstalled, Toast.LENGTH_SHORT)
                .show()
            return
        }

        val args = Bundle()
        args.putString("packageName", entry.packageName)
        args.putString("title", entry.label)
        clicked_pos = position

        val fragment: Fragment = when (type) {
            0 -> ServiceRecyclerListFragment.newInstance(args)
            1 -> ReceiverRecyclerListFragment.newInstance(args)
            2 -> ActivityRecyclerListFragment.newInstance(args)
            else -> ProviderRecyclerListFragment.newInstance(args)
        }

        if (activity != null) {
            requireActivity().supportFragmentManager.beginTransaction()
                .replace(R.id.content, fragment)
                .setTransition(FragmentTransaction.TRANSIT_NONE)
                .addToBackStack(null)
                .commit()
        }
    }

    class SortDialogFragment : DialogFragment() {
        override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
            val sp = PreferenceManager.getDefaultSharedPreferences(requireContext())
            return AlertDialog.Builder(requireContext())
                .setTitle(R.string.sort_by)
                .setSingleChoiceItems(
                    R.array.sort_service, sp.getInt("sort_service", 0)
                ) { dialog: DialogInterface?, which: Int ->
                    sp.edit { putInt("sort_service", which) }
                    LocalBroadcastManager.getInstance(requireContext())
                        .sendBroadcast(Intent(ComponentInspector.ACTION_SORT_CHANGE))
                    dialog!!.dismiss()
                }
                .setNegativeButton(R.string.cancel, null).create()
        }
    }

    private inner class SortChangeReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent) {
            if (ComponentInspector.ACTION_SORT_CHANGE == intent.action) {
                executeTask()
            }
        }
    }

    private inner class VHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val icon: ImageView? = itemView.findViewById(R.id.icon)
        val nameText: TextView = itemView.findViewById(R.id.name)
        val totalNum: TextView = itemView.findViewById(R.id.total_num)
        val disableNum: TextView = itemView.findViewById(R.id.disabled_num)
        val runningNum: TextView = itemView.findViewById(R.id.running_num)

        init {

            itemView.setOnClickListener { view: View? ->
                onItemClick(
                    layoutPosition,
                    view
                )
            }
        }
    }

    private inner class ComponentAdapter(private val context: Context?) :
        RecyclerView.Adapter<VHolder?>(), Filterable {
        private val mLock = Any()
        private var list: MutableList<AppEntry>?
        private var originalData: MutableList<AppEntry>? = null
        private var mFilter: AppFilter? = null

        init {
            list = ArrayList()
        }

        fun setData(newList: MutableList<AppEntry?>?) {
            this.list!!.clear()
            if (newList != null) {
                this.list!!.addAll(newList.filterNotNull())
            }
            synchronized(mLock) {
                originalData = null
            }
            notifyDataSetChanged()
        }

        fun getItem(position: Int): Any {
            return list!![position]
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VHolder {
            return VHolder(
                LayoutInflater.from(parent.context)
                    .inflate(R.layout.item_app_list_for_component, parent, false)
            )
        }

        override fun onBindViewHolder(holder: VHolder, position: Int) {
            val entry = list!![position]
            mIconLoader.load(mContext, entry.packageName, holder.icon)
            holder.nameText.text = entry.label
            holder.totalNum.text = entry.totalNum.toString()

            if (entry.disabledNum == 0) {
                holder.disableNum.visibility = View.INVISIBLE
            } else {
                holder.disableNum.visibility = View.VISIBLE
                holder.disableNum.text = entry.disabledNum.toString()
            }

            val runningNum = entry.runningNum
            if (runningNum == 0) {
                holder.runningNum.visibility = View.GONE
            } else {
                holder.runningNum.visibility = View.VISIBLE
                holder.runningNum.text = runningNum.toString()
            }
        }

        override fun getItemCount(): Int {
            return list!!.size
        }

        fun updateLine(position: Int, type: Int) {
            if (position < 0 || list == null || position >= list!!.size) {
                return
            }

            this@AppForComponentRecyclerFragment.viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val entry = withContext(Dispatchers.IO) {
                        val item = getItem(position) as AppEntry
                        item.disabledNum = ComponentInspector.getDisabledNum(type, item.packageName!!, context!!)
                        if (type == 0) {
                            item.runningNum = ComponentInspector.getRunningNum(
                                item.packageName,
                                ComponentInspector.getRunningServiceInfos(context!!, item.packageName)
                            )
                        }
                        item
                    }
                    if (position < list!!.size) {
                        list!![position] = entry
                        notifyItemChanged(position)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(
                        TAG,
                        "Failed to update line",
                        e
                    )
                }
            }
        }

        override fun getFilter(): Filter {
            if (mFilter == null) {
                mFilter = AppFilter()
            }
            return mFilter!!
        }

        private inner class AppFilter : Filter() {
            override fun publishResults(constraint: CharSequence?, results: FilterResults) {
                list = results.values as MutableList<AppEntry>?
                notifyDataSetChanged()
            }

            override fun performFiltering(constraint: CharSequence?): FilterResults {
                // Снимок под lock'ом: защищает от setData(), обнуляющего originalData
                // параллельно с фильтрацией (фильтрация — на фоновом потоке).
                val snapshot: MutableList<AppEntry>
                synchronized(mLock) {
                    if (originalData == null) {
                        originalData = ArrayList(list ?: emptyList())
                    }
                    snapshot = ArrayList(originalData!!)
                }
                return ListQueryFilter.filter(snapshot, constraint) { entry, query ->
                    ListQueryFilter.matchesAppEntry(entry.label, null, query)
                }.let { filtered ->
                    FilterResults().apply {
                        values = filtered
                        count = filtered.size
                    }
                }
            }
        }
    }

    companion object {
        private const val TAG = "AppForComponentRecFrag"
        var mReceiverFlag: Int = 0

        @JvmStatic
        fun newInstance(isSystem: Boolean, type: Int): AppForComponentRecyclerFragment {
            val f = AppForComponentRecyclerFragment()
            val bundle = Bundle()
            bundle.putBoolean("isSystem", isSystem)
            bundle.putInt("type", type)
            f.setArguments(bundle)
            return f
        }
    }
}
