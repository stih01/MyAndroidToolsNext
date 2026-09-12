package cn.wq.myandroidtoolspro.recyclerview.fragment

import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.AssetManager
import android.content.res.Resources
import android.content.res.XmlResourceParser
import android.database.sqlite.SQLiteDatabase
import android.net.wifi.WifiManager
import android.os.Bundle
import android.text.TextUtils
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Filter
import android.widget.Filterable
import android.widget.TextView
import androidx.core.database.sqlite.transaction
import androidx.fragment.app.FragmentTransaction
import androidx.lifecycle.lifecycleScope
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import cn.wq.myandroidtoolspro.R
import cn.wq.myandroidtoolspro.helper.DBHelper
import cn.wq.myandroidtoolspro.helper.DBHelper.Companion.getInstance
import cn.wq.myandroidtoolspro.helper.Utils
import cn.wq.myandroidtoolspro.model.ActionEntry
import cn.wq.myandroidtoolspro.model.ReceiverEntry
import cn.wq.myandroidtoolspro.recyclerview.base.SearchRecyclerListFragment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.io.IOException
import java.util.Locale

class ActionRecyclerListFragment : SearchRecyclerListFragment() {
    private val allActions = arrayOf<String?>(
        Intent.ACTION_BOOT_COMPLETED,
        "android.net.conn.CONNECTIVITY_CHANGE", // ConnectivityManager.CONNECTIVITY_ACTION (deprecated)
        WifiManager.NETWORK_STATE_CHANGED_ACTION,
        WifiManager.WIFI_STATE_CHANGED_ACTION,
        Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
        Intent.ACTION_PACKAGE_ADDED, Intent.ACTION_PACKAGE_REMOVED,
        Intent.ACTION_SCREEN_ON, Intent.ACTION_SCREEN_OFF,
        Intent.ACTION_USER_PRESENT
    )
    private var actionAdapter: ActionAdapter? = null
    private var clickedPos = -1
    private var mReceiver: FinishReceiver? = null
    private var isPrepared = false
    private var mContext: Context? = null

    override fun onAttach(context: Context) {
        super.onAttach(context)
        mContext = context
    }

    override fun onStop() {
        super.onStop()
        if (mReceiver != null) {
            LocalBroadcastManager.getInstance(mContext!!).unregisterReceiver(mReceiver!!)
        }
    }

    override fun onResume() {
        super.onResume()
        if (mReceiver == null) mReceiver = FinishReceiver()
        LocalBroadcastManager.getInstance(mContext!!).registerReceiver(
            mReceiver!!, IntentFilter(
                Utils.ACTION_RECEIVER_FINISH
            )
        )

        if (AppForComponentRecyclerFragment.mReceiverFlag == 0x3) {
            isPrepared = true
            startLoadActions()
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        if (actionAdapter == null) {
            actionAdapter = ActionAdapter(mContext!!)
            setAdapter(actionAdapter)
            setListShown(shown = false, animate = true)
        } else if (clickedPos >= 0) {
            updateSingleLine(clickedPos)
        }
    }

    private fun updateSingleLine(position: Int) {
        val entry = actionAdapter!!.getItem(position) as ActionEntry
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val updatedEntry = withContext(Dispatchers.IO) {
                    val db = getInstance(mContext?.applicationContext).readableDatabase
                    val sql = "select sum(enabled) from receiver where _id in " +
                            "(select receiver_id from a_r where action_id= " +
                            "(select _id from `action` where action_name=?))"
                    db.rawQuery(sql, arrayOf(entry.actionName)).use { cursor ->
                        if (cursor.moveToFirst()) {
                            entry.disabledNum = entry.totalNum - cursor.getInt(0)
                        }
                    }
                    entry
                }
                actionAdapter!!.updateLine(
                    position,
                    updatedEntry
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(
                    TAG,
                    "Update line failed",
                    e
                )
            }
        }
    }

    private fun startLoadActions() {
        if (isRemoving || !isPrepared || view == null) return

        viewLifecycleOwner.lifecycleScope.launch {
            setListShown(shown = false, animate = true)
            try {
                val list = withContext(Dispatchers.IO) { loadActionsInternal() }
                actionAdapter!!.setList(list, IS_ALL_SHOWN)
                setListShown(true, isResumed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Load actions failed", e)
                setListShown(shown = true, animate = true)
            }
        }
    }

    @Throws(Exception::class)
    private fun loadActionsInternal(): MutableList<ActionEntry?> {
        val db = getInstance(mContext?.applicationContext).writableDatabase
        return db.transaction {
            try {
                delete(DBHelper.RECEIVER_TABLE_NAME, null, null)
                delete(DBHelper.ACTION_TABLE_NAME, null, null)
                delete(DBHelper.A_R_TABLE_NAME, null, null)

                val pm = mContext!!.getPackageManager()
                query(
                    DBHelper.APPS_TABLE_NAME,
                    DBHelper.APPS_TABLE_COLUMNS,
                    null,
                    null,
                    null,
                    null,
                    null
                ).use { cursor ->
                    val nameIdx = cursor.getColumnIndex(DBHelper.APPS_TABLE_COLUMNS[1])
                    val pkgIdx = cursor.getColumnIndex(DBHelper.APPS_TABLE_COLUMNS[2])
                    while (cursor.moveToNext()) {
                        val appName = cursor.getString(nameIdx)
                        val packageName = cursor.getString(pkgIdx)
                        processPackageManifest(this, pm, packageName, appName)
                    }
                }
                val result: MutableList<ActionEntry?> = ArrayList()
                if (IS_ALL_SHOWN) {
                    val sql =
                        "select count(receiver._id) as total, sum(receiver.enabled) as enable_num, `action`.action_name " +
                                "from receiver, `action`, a_r where receiver._id=a_r.receiver_id and a_r.action_id=`action`._id " +
                                "group by a_r.action_id order by total desc, total-enable_num desc"
                    rawQuery(sql, null).use { c ->
                        while (c.moveToNext()) {
                            val entry = ActionEntry()
                            entry.totalNum = c.getInt(0)
                            entry.disabledNum = c.getInt(0) - c.getInt(1)
                            entry.actionName = c.getString(2)
                            result.add(entry)
                        }
                    }
                } else {
                    for (action in allActions) {
                        val sql = "select count(_id), sum(enabled) from receiver where _id in " +
                                "(select receiver_id from a_r where action_id =" +
                                "(select _id from `action` where action_name=?))"
                        rawQuery(sql, arrayOf(action)).use { c ->
                            if (c.moveToFirst()) {
                                val entry = ActionEntry()
                                entry.actionName = action
                                entry.totalNum = c.getInt(0)
                                entry.disabledNum = c.getInt(0) - c.getInt(1)
                                result.add(entry)
                            }
                        }
                    }
                }
                return@transaction result
            } finally {
            }
        }
    }

    private fun processPackageManifest(
        db: SQLiteDatabase,
        pm: PackageManager,
        packageName: String,
        appName: String?
    ) {
        try {
            val targetContent = mContext!!.createPackageContext(packageName, 0)
            val assetManager = targetContent.assets
            val sourceDir = pm.getApplicationInfo(packageName, 0).sourceDir
            val addAssetPath =
                AssetManager::class.java.getMethod("addAssetPath", String::class.java)
            val cookie = addAssetPath.invoke(assetManager, sourceDir) as Int
            assetManager.openXmlResourceParser(cookie, "AndroidManifest.xml").use { parser ->
                val resources = targetContent.resources
                var type: Int
                while ((parser.next().also { type = it }) != XmlPullParser.END_DOCUMENT) {
                    if (type == XmlPullParser.START_TAG && "receiver" == parser.name) {
                        val entry = ReceiverEntry()
                        entry.packageName = packageName
                        entry.className = Utils.getAttributeValueByName(parser, resources, "name")
                        if (entry.className == null) continue
                        if (!entry.className!!.contains(".")) entry.className =
                            packageName + "." + entry.className
                        else if (entry.className!!.startsWith(".")) entry.className =
                            packageName + entry.className
                        entry.enabledInManifest =
                            parser.getAttributeBooleanValue(ANDROID_RESOURCES, "enabled", true)
                        parseActionTags(parser, resources, db, appName, entry, pm)
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    @Throws(IOException::class, XmlPullParserException::class)
    private fun parseActionTags(
        parser: XmlResourceParser,
        resources: Resources,
        db: SQLiteDatabase,
        appName: String?,
        receiverEntry: ReceiverEntry,
        pm: PackageManager
    ) {
        val actionIds: MutableList<Long?> = ArrayList()
        val actionsListBuilder = StringBuilder()
        val depth = parser.depth
        var type: Int
        while ((parser.next().also {
                type = it
            }) != XmlPullParser.END_DOCUMENT && (type != XmlPullParser.END_TAG || parser.depth > depth)) {
            if (type == XmlPullParser.START_TAG && "action" == parser.name) {
                val name = Utils.getAttributeValueByName(parser, resources, "name") ?: continue

                var actionId: Long = -1
                db.rawQuery(
                    "select _id from " + DBHelper.ACTION_TABLE_NAME + " where action_name=?",
                    arrayOf(name)
                ).use { cr ->
                    if (cr.moveToFirst()) actionId = cr.getLong(0)
                }
                if (actionId == -1L) {
                    val cv = ContentValues()
                    cv.put("action_name", name)
                    actionId = db.insert(DBHelper.ACTION_TABLE_NAME, null, cv)
                }
                actionIds.add(actionId)
                actionsListBuilder.append(name).append("\n")
            }
        }

        if (actionsListBuilder.isNotEmpty()) actionsListBuilder.setLength(actionsListBuilder.length - 1)

        val v = ContentValues()
        v.put(DBHelper.RECEIVER_TABLE_COLUMNS[1], appName)
        v.put(DBHelper.RECEIVER_TABLE_COLUMNS[2], receiverEntry.packageName)
        v.put(DBHelper.RECEIVER_TABLE_COLUMNS[3], receiverEntry.className)
        v.put(DBHelper.RECEIVER_TABLE_COLUMNS[4], actionsListBuilder.toString())
        v.put(DBHelper.RECEIVER_TABLE_COLUMNS[5], Utils.isComponentEnabled(receiverEntry, pm))
        val receiverId = db.insert(DBHelper.RECEIVER_TABLE_NAME, null, v)
        for (aid in actionIds) {
            val cv = ContentValues()
            cv.put(DBHelper.A_R_TABLE_COLUMNS[1], aid)
            cv.put(DBHelper.A_R_TABLE_COLUMNS[2], receiverId)
            db.insert(DBHelper.A_R_TABLE_NAME, null, cv)
        }
    }


    private inner class FinishReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context?, data: Intent) {
            if (Utils.ACTION_RECEIVER_FINISH == data.action) {
                isPrepared = true
                startLoadActions()
            }
        }
    }

    private inner class ActionAdapter(context: Context) : RecyclerView.Adapter<VHolder?>(),
        Filterable {
        private val actions: Array<String?> =
            context.resources.getStringArray(R.array.ALL_ACTIONS_SUMMARY)
        private val originalData: MutableList<ActionEntry> = ArrayList()
        private val mLock = Any()
        private var list: MutableList<ActionEntry> = ArrayList()
        private var isAllShown = false
        private var mFilter: ActionFilter? = null

        override fun getFilter(): Filter {
            if (mFilter == null) mFilter = ActionFilter()
            return mFilter!!
        }

        fun setList(newList: MutableList<ActionEntry?>?, allShown: Boolean) {
            this.isAllShown = allShown
            val entries: MutableList<ActionEntry> =
                newList?.filterNotNull()?.toMutableList() ?: ArrayList()
            synchronized(mLock) {
                originalData.clear()
                originalData.addAll(entries)
            }
            val diffResult = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
                override fun getOldListSize(): Int = list.size

                override fun getNewListSize(): Int = entries.size

                override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                    return TextUtils.equals(
                        list[oldItemPosition].actionName,
                        entries[newItemPosition].actionName
                    )
                }

                override fun areContentsTheSame(
                    oldItemPosition: Int,
                    newItemPosition: Int
                ): Boolean {
                    val old = list[oldItemPosition]
                    val new = entries[newItemPosition]
                    return TextUtils.equals(old.actionName, new.actionName) &&
                            old.totalNum == new.totalNum &&
                            old.disabledNum == new.disabledNum
                }
            })
            list = entries
            diffResult.dispatchUpdatesTo(this@ActionAdapter)
        }

        fun updateLine(pos: Int, entry: ActionEntry) {
            if (pos < 0 || pos >= list.size) return
            list[pos] = entry
            synchronized(mLock) {
                for (e in originalData) {
                    if (TextUtils.equals(entry.actionName, e.actionName)) {
                        e.disabledNum = entry.disabledNum
                        break
                    }
                }
            }
            notifyItemChanged(pos)
        }

        fun getItem(pos: Int): Any {
            return list[pos]
        }

        override fun onBindViewHolder(holder: VHolder, position: Int) {
            val entry = list[position]
            holder.name.text =
                if (isAllShown) entry.actionName else (if (position < actions.size) actions[position] else entry.actionName)
            holder.name.textSize = (if (isAllShown) 14 else 16).toFloat()
            holder.totalNum.text = entry.totalNum.toString()
            if (entry.disabledNum <= 0) holder.disableNum.visibility = View.INVISIBLE
            else {
                holder.disableNum.visibility = View.VISIBLE
                holder.disableNum.text = entry.disabledNum.toString()
            }
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VHolder {
            return VHolder(
                LayoutInflater.from(parent.context)
                    .inflate(R.layout.item_receiver_action_list, parent, false)
            )
        }

        override fun getItemCount(): Int {
            return list.size
        }

        private inner class ActionFilter : Filter() {
            override fun performFiltering(constraint: CharSequence?): FilterResults {
                val results = FilterResults()
                val source: MutableList<ActionEntry>?
                synchronized(mLock) {
                    source = ArrayList(originalData)
                }
                if (TextUtils.isEmpty(constraint)) {
                    results.values = source
                    results.count = source!!.size
                } else {
                    val filtered: MutableList<ActionEntry> = ArrayList()
                    val q = constraint.toString().lowercase(Locale.getDefault())
                    for (e in source!!) {
                        if (e.actionName!!.lowercase(Locale.getDefault()).contains(q)) filtered.add(
                            e
                        )
                    }
                    results.values = filtered
                    results.count = filtered.size
                }
                return results
            }

            override fun publishResults(constraint: CharSequence?, results: FilterResults) {
                val newList = (results.values as List<*>).filterIsInstance<ActionEntry>()
                val diffResult = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
                    override fun getOldListSize(): Int = list.size

                    override fun getNewListSize(): Int = newList.size

                    override fun areItemsTheSame(
                        oldItemPosition: Int,
                        newItemPosition: Int
                    ): Boolean {
                        return TextUtils.equals(
                            list[oldItemPosition].actionName,
                            newList[newItemPosition].actionName
                        )
                    }

                    override fun areContentsTheSame(
                        oldItemPosition: Int,
                        newItemPosition: Int
                    ): Boolean {
                        val old = list[oldItemPosition]
                        val new = newList[newItemPosition]
                        return TextUtils.equals(old.actionName, new.actionName) &&
                                old.totalNum == new.totalNum &&
                                old.disabledNum == new.disabledNum
                    }
                })
                list = newList.toMutableList()
                diffResult.dispatchUpdatesTo(this@ActionAdapter)
            }
        }
    }

    private inner class VHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val name: TextView = itemView.findViewById(R.id.name)
        val totalNum: TextView = itemView.findViewById(R.id.total_num)
        val disableNum: TextView = itemView.findViewById(R.id.disabled_num)

        init {
            itemView.setOnClickListener { _: View? ->
                val pos = layoutPosition
                if (pos < 0) return@setOnClickListener
                val action = actionAdapter!!.getItem(pos) as ActionEntry
                if (action.totalNum == 0) return@setOnClickListener
                clickedPos = pos
                if (activity != null) {
                    requireActivity().supportFragmentManager.beginTransaction()
                        .replace(
                            R.id.content,
                            ReceiverWithActionParentFragment.newInstance(action.actionName)
                        )
                        .setTransition(FragmentTransaction.TRANSIT_NONE)
                        .addToBackStack(null).commit()
                }
            }
        }
    }

    companion object {
        const val ANDROID_RESOURCES: String = "http://schemas.android.com/apk/res/android"
        private const val TAG = "ActionRecListFragment"
        private const val IS_ALL_SHOWN = false
    }
}
