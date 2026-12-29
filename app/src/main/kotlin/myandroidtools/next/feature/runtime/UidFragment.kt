package myandroidtools.next.feature.runtime

import android.content.Context
import android.os.Bundle
import android.text.TextUtils
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Filter
import android.widget.Filterable
import android.widget.ImageView
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.RecyclerView
import myandroidtools.next.R
import myandroidtools.next.core.privileges.RootUtil
import myandroidtools.next.core.privileges.ShizukuUtil
import myandroidtools.next.core.system.ApkIconLoader
import myandroidtools.next.core.ui.base.BaseActivity
import myandroidtools.next.core.ui.base.SearchWithToolbarRecyclerFragment
import myandroidtools.next.core.ui.theme.showToast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.Objects
import java.util.regex.Pattern

class UidFragment : SearchWithToolbarRecyclerFragment() {
    private val pattern: Pattern = Pattern.compile("[\\d,]+,i,uid,(\\d+),\"?([\\w.-]+)\"?")
    private val mIconLoader = ApkIconLoader.instance
    private var mAdapter: UidAdapter? = null
    private var loadJob: Job? = null
    private var loadedChannel: Int? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        mAdapter = UidAdapter(requireContext())
        setAdapter(mAdapter)

        initActionbar(0, getString(R.string.uid))
        startLoadBatteryStats()

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                RootUtil.channelFlow.collect { channel ->
                    if (loadedChannel != null && loadedChannel != channel) {
                        startLoadBatteryStats()
                    }
                }
            }
        }
    }

    override fun onDestroyView() {
        loadJob?.cancel()
        loadJob = null
        mAdapter = null
        super.onDestroyView()
    }

    private fun startLoadBatteryStats() {
        val taskChannel = RootUtil.channelFlow.value
        val useShizuku = taskChannel == BaseActivity.PM_CHANNEL_SHIZUKU
        loadJob?.cancel()
        loadJob = viewLifecycleOwner.lifecycleScope.launch {
            setListShown(shown = false, animate = true)
            try {
                val result = withContext(Dispatchers.IO) {
                    loadBatteryStatsInternal(useShizuku)
                }
                if (!isAdded) return@launch
                loadedChannel = taskChannel
                if (result == null) {
                    val errRes = if (useShizuku) {
                        R.string.restore_shizuku_unavailable
                    } else {
                        R.string.failed_to_gain_root
                    }
                    setEmptyText(getString(errRes))
                    mAdapter?.setData(mutableListOf())
                    setListShown(true, isResumed)
                    showToast(errRes)
                } else {
                    setEmptyText(getString(R.string.empty))
                    mAdapter?.setData(result)
                    setListShown(true, isResumed)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Load battery stats failed", e)
                setListShown(shown = true, animate = true)
            }
        }
    }

    private fun loadBatteryStatsInternal(useShizuku: Boolean): MutableList<UidEntry?>? {
        val sCommand = "dumpsys batterystats --checkin"
        val rawResult = if (useShizuku) {
            if (!ShizukuUtil.isAuthorisedSync()) null
            else ShizukuUtil.runShizukuCommandForAllResult(sCommand)
        } else {
            RootUtil.runRootCommandForResult(sCommand)
        } ?: return null

        val result: MutableList<UidEntry?> = ArrayList()
        for (line in rawResult) {
            val trimmed = line?.trim() ?: continue
            val matcher = pattern.matcher(trimmed)
            if (matcher.matches()) {
                val entry = UidEntry()
                entry.packageName = matcher.group(2)
                try {
                    entry.uid = Objects.requireNonNull(matcher.group(1)).toInt()
                } catch (_: NumberFormatException) {
                    continue
                }
                result.add(entry)
            }
        }
        return result
    }

    private class UidEntry {
        var uid: Int = 0
        var packageName: String? = null
    }

    private class VHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val icon: ImageView? = itemView.findViewById(R.id.icon)
        val name: TextView = itemView.findViewById(R.id.name)
        val uid: TextView = itemView.findViewById(R.id.uid)
    }

    private inner class UidAdapter(private val context: Context?) :
        RecyclerView.Adapter<VHolder?>(), Filterable {
        private val mLock = Any()
        private var mList: MutableList<UidEntry?> = ArrayList()
        private var originalData: MutableList<UidEntry?>? = null
        private var mFilter: UidFilter? = null

        fun setData(list: MutableList<UidEntry?>?) {
            val oldSize = mList.size
            this.mList.clear()
            if (list != null) {
                this.mList.addAll(list)
            }
            synchronized(mLock) {
                originalData = null
            }
            if (oldSize > 0) {
                notifyItemRangeRemoved(0, oldSize)
            }
            if (!mList.isEmpty()) {
                notifyItemRangeInserted(0, mList.size)
            }
        }

        fun getItem(position: Int): Any? {
            return mList[position]
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VHolder {
            return VHolder(
                LayoutInflater.from(context).inflate(R.layout.item_uid_list, parent, false)
            )
        }

        override fun onBindViewHolder(holder: VHolder, position: Int) {
            val entry: UidEntry = getItem(position) as UidEntry

            if (position == 0) {
                holder.uid.text = "UID ${entry.uid}"
                holder.uid.visibility = View.VISIBLE
            } else {
                val previous: UidEntry = getItem(position - 1) as UidEntry
                if (previous.uid == entry.uid) {
                    holder.uid.visibility = View.GONE
                } else {
                    holder.uid.visibility = View.VISIBLE
                    holder.uid.text = "UID ${entry.uid}"
                }
            }

            mIconLoader.load(context, entry.packageName, holder.icon)
            holder.name.text = entry.packageName
        }

        override fun getItemCount(): Int {
            return mList.size
        }

        override fun getFilter(): Filter {
            if (mFilter == null) {
                mFilter = UidFilter()
            }
            return mFilter!!
        }

        private inner class UidFilter : Filter() {
            override fun publishResults(constraint: CharSequence?, results: FilterResults) {
                val oldSize = mList.size
                mList = results.values as MutableList<UidEntry?>
                if (oldSize > 0) {
                    notifyItemRangeRemoved(0, oldSize)
                }
                if (!mList.isEmpty()) {
                    notifyItemRangeInserted(0, mList.size)
                }
            }

            override fun performFiltering(constraint: CharSequence?): FilterResults {
                val results = FilterResults()
                synchronized(mLock) {
                    if (originalData == null) {
                        originalData = ArrayList(mList)
                    }
                }

                val sourceList: MutableList<UidEntry>?
                synchronized(mLock) {
                    sourceList = originalData?.filterNotNull()?.let { ArrayList(it) }
                }

                if (TextUtils.isEmpty(constraint)) {
                    results.values = sourceList
                    results.count = sourceList!!.size
                } else {
                    val newValues: MutableList<UidEntry?> = ArrayList()
                    val q = constraint.toString().lowercase(Locale.getDefault())
                    for (entry in sourceList!!) {
                        if (entry.packageName!!.lowercase(Locale.getDefault()).contains(q)
                            || entry.uid.toString().contains(q)
                        ) {
                            newValues.add(entry)
                        }
                    }
                    results.values = newValues
                    results.count = newValues.size
                }
                return results
            }
        }
    }

    companion object {
        private const val TAG = "UidFragment"
    }
}
