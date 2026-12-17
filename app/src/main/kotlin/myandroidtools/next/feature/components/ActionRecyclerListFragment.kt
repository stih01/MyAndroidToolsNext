package myandroidtools.next.feature.components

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
import android.widget.TextView
import androidx.core.database.sqlite.transaction
import androidx.fragment.app.FragmentTransaction
import androidx.lifecycle.lifecycleScope
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import myandroidtools.next.R
import myandroidtools.next.core.data.DBHelper
import myandroidtools.next.core.data.DBHelper.Companion.getInstance
import myandroidtools.next.core.privileges.IfwUtil
import myandroidtools.next.core.privileges.IfwUtil.IfwEntry
import myandroidtools.next.core.model.ActionEntry
import myandroidtools.next.core.model.ReceiverEntry
import myandroidtools.next.core.ui.base.RecyclerListFragment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.io.File
import java.io.IOException
import java.util.UUID
import myandroidtools.next.core.data.DataFileHelper
import myandroidtools.next.core.privileges.RootUtil

class ActionRecyclerListFragment : RecyclerListFragment() {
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
                ComponentInspector.ACTION_RECEIVER_FINISH
            )
        )

        if (AppForComponentRecyclerFragment.mReceiverFlag == 0x3) {
            isPrepared = true
            startLoadActions()
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setEmptyText(getString(R.string.empty))
        if (actionAdapter == null) {
            actionAdapter = ActionAdapter(mContext!!)
            setAdapter(actionAdapter)
            setListShown(shown = false, animate = true)
        } else if (clickedPos >= 0) {
            updateSingleLine(clickedPos)
        }
    }

    private fun updateSingleLine(position: Int) {
        val adapter = actionAdapter ?: return
        if (position < 0 || position >= adapter.itemCount) return
        val entry = adapter.getItem(position) as ActionEntry
        val actionName = entry.actionName ?: return
        val ctx = mContext?.applicationContext ?: return
        clickedPos = -1
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val (totalCount, disabledCount) = withContext(Dispatchers.IO) {
                    val isIfw = RootUtil.isPmByIfw(ctx)
                    val ifwEntry = if (isIfw) loadIfwReceiversForCount(ctx) else null
                    val db = getInstance(ctx).readableDatabase
                    countReceiversForAction(db, actionName, isIfw, ifwEntry)
                }
                entry.totalNum = totalCount
                entry.disabledNum = disabledCount
                if (isAdded) {
                    actionAdapter?.updateLine(position, entry)
                }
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

    private fun loadIfwReceiversForCount(ctx: Context): IfwEntry? {
        val cacheBase = DataFileHelper.getExternalCachePath(ctx) ?: ctx.cacheDir.absolutePath
        val tempDir = File(cacheBase, "action_ifw_${UUID.randomUUID()}")
        return try {
            IfwUtil.loadAllIfwFile(IfwUtil.COMPONENT_FLAG_RECEIVER, tempDir, false)
        } catch (e: Exception) {
            Log.e(TAG, "loadIfwReceiversForCount failed", e)
            null
        } finally {
            try {
                DataFileHelper.deleteFile(tempDir)
            } catch (_: Throwable) {
                // игнорируем ошибку очистки временной папки
            }
        }
    }

    private fun countReceiversForAction(
        db: SQLiteDatabase,
        actionName: String,
        isIfw: Boolean,
        ifwEntry: IfwEntry?
    ): Pair<Int, Int> {
        var total = 0
        var disabled = 0
        val sql = "select package_name, class_name, enabled from receiver where _id in " +
            "(select receiver_id from a_r where action_id = " +
            "(select _id from `action` where action_name=?))"
        db.rawQuery(sql, arrayOf(actionName)).use { cursor ->
            while (cursor.moveToNext()) {
                total++
                if (isIfw) {
                    val pkg = cursor.getString(0)
                    val cls = cursor.getString(1)
                    if (pkg != null && IfwUtil.isComponentInIfw(
                            pkg,
                            cls,
                            IfwUtil.COMPONENT_FLAG_RECEIVER,
                            ifwEntry
                        )
                    ) {
                        disabled++
                    }
                } else if (cursor.getInt(2) != 1) {
                    disabled++
                }
            }
        }
        return total to disabled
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
        val ctx = mContext ?: return ArrayList()
        val isIfw = RootUtil.isPmByIfw(ctx)
        // Загружаем IFW-правила до открытия транзакции SQLite, чтобы не держать write-lock во время root-команды.
        val ifwEntry = if (isIfw) loadIfwReceiversForCount(ctx) else null
        val db = getInstance(ctx.applicationContext).writableDatabase
        return db.transaction {
            delete(DBHelper.RECEIVER_TABLE_NAME, null, null)
            delete(DBHelper.ACTION_TABLE_NAME, null, null)
            delete(DBHelper.A_R_TABLE_NAME, null, null)

            val pm = ctx.getPackageManager()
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
                if (isIfw) {
                    val sql =
                        "select receiver.package_name, receiver.class_name, `action`.action_name " +
                            "from receiver, `action`, a_r where receiver._id=a_r.receiver_id and a_r.action_id=`action`._id"
                    val counts = HashMap<String, IntArray>()
                    rawQuery(sql, null).use { c ->
                        while (c.moveToNext()) {
                            val pkg = c.getString(0)
                            val cls = c.getString(1)
                            val actionName = c.getString(2) ?: continue
                            val stat = counts.getOrPut(actionName) { intArrayOf(0, 0) }
                            stat[0]++
                            if (pkg != null && IfwUtil.isComponentInIfw(
                                    pkg,
                                    cls,
                                    IfwUtil.COMPONENT_FLAG_RECEIVER,
                                    ifwEntry
                                )
                            ) {
                                stat[1]++
                            }
                        }
                    }
                    for ((actionName, stat) in counts) {
                        val entry = ActionEntry()
                        entry.totalNum = stat[0]
                        entry.disabledNum = stat[1]
                        entry.actionName = actionName
                        result.add(entry)
                    }
                    result.sortWith { a, b ->
                        val cmp = (b?.totalNum ?: 0).compareTo(a?.totalNum ?: 0)
                        if (cmp != 0) cmp else (b?.disabledNum ?: 0).compareTo(a?.disabledNum ?: 0)
                    }
                } else {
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
                }
            } else {
                for (action in allActions) {
                    val actionName = action ?: continue
                    val (total, disabled) = countReceiversForAction(this, actionName, isIfw, ifwEntry)
                    val entry = ActionEntry()
                    entry.actionName = actionName
                    entry.totalNum = total
                    entry.disabledNum = disabled
                    result.add(entry)
                }
            }
            return@transaction result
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
                        entry.className = ComponentInspector.getAttributeValueByName(parser, resources, "name")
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
                val name = ComponentInspector.getAttributeValueByName(parser, resources, "name") ?: continue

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
        v.put(DBHelper.RECEIVER_TABLE_COLUMNS[5], ComponentInspector.isComponentEnabled(receiverEntry, pm))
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
            if (ComponentInspector.ACTION_RECEIVER_FINISH == data.action) {
                isPrepared = true
                startLoadActions()
            }
        }
    }

    private inner class ActionAdapter(context: Context) : RecyclerView.Adapter<VHolder?>() {
        private val actions: Array<String?> =
            context.resources.getStringArray(R.array.ALL_ACTIONS_SUMMARY)
        private var list: MutableList<ActionEntry> = ArrayList()
        private var isAllShown = false

        fun setList(newList: MutableList<ActionEntry?>?, allShown: Boolean) {
            this.isAllShown = allShown
            val entries: MutableList<ActionEntry> =
                newList?.filterNotNull()?.toMutableList() ?: ArrayList()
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
    }

    private inner class VHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val name: TextView = itemView.findViewById(R.id.name)
        val totalNum: TextView = itemView.findViewById(R.id.total_num)
        val disableNum: TextView = itemView.findViewById(R.id.disabled_num)

        init {
            itemView.setOnClickListener { _: View? ->
                val pos = bindingAdapterPosition
                if (pos == RecyclerView.NO_POSITION) return@setOnClickListener
                val adapter = actionAdapter ?: return@setOnClickListener
                val action = adapter.getItem(pos) as ActionEntry
                if (action.totalNum == 0) return@setOnClickListener
                clickedPos = pos
                activity?.supportFragmentManager?.beginTransaction()
                    ?.replace(
                        R.id.content,
                        ReceiverWithActionParentFragment.newInstance(action.actionName)
                    )
                    ?.setTransition(FragmentTransaction.TRANSIT_NONE)
                    ?.addToBackStack(null)
                    ?.commit()
            }
        }
    }

    companion object {
        const val ANDROID_RESOURCES: String = "http://schemas.android.com/apk/res/android"
        private const val TAG = "ActionRecListFragment"
        private const val IS_ALL_SHOWN = false
    }
}
