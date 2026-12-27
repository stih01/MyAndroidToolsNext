package myandroidtools.next.feature.components

import android.content.Context
import android.os.Bundle
import android.text.Spannable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.core.database.sqlite.transaction
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import myandroidtools.next.R
import myandroidtools.next.core.system.ApkIconLoader
import myandroidtools.next.core.data.DBHelper
import myandroidtools.next.core.data.DBHelper.Companion.getInstance
import myandroidtools.next.core.data.DBHelper.Companion.updateReceiver
import myandroidtools.next.core.privileges.IfwUtil
import myandroidtools.next.core.privileges.IfwUtil.IfwEntry
import myandroidtools.next.core.model.ReceiverWithActionEntry
import myandroidtools.next.core.ui.list.AbstractComponentAdapter
import myandroidtools.next.core.ui.list.MultiSelectableViewHolder
import myandroidtools.next.core.ui.list.MultiSelectionRecyclerListFragment
import myandroidtools.next.core.ui.list.MultiSelectionUtils
import java.io.File
import java.util.Objects
import java.util.UUID
import kotlin.concurrent.thread
import myandroidtools.next.core.data.DataFileHelper
import myandroidtools.next.core.data.ManualEnableStore
import myandroidtools.next.core.privileges.RootUtil
import myandroidtools.next.core.ui.theme.ThemeHelper
import myandroidtools.next.core.ui.theme.UiUtils

class ReceiverWithActionListFragment :
    MultiSelectionRecyclerListFragment<ReceiverWithActionEntry>() {
    private var adapter: ReceiverInActionAdapter? = null
    private var mContext: Context? = null
    private var mAction: String? = null
    private var mIsSystem = false
    private var ifwTempDir: File? = null
    private val mIconLoader = ApkIconLoader.instance

    override fun onAttach(context: Context) {
        super.onAttach(context)
        mContext = context
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ctx = mContext ?: requireContext()
        val cacheBase = DataFileHelper.getExternalCachePath(ctx) ?: ctx.cacheDir.absolutePath
        ifwTempDir = File(cacheBase, UUID.randomUUID().toString())
    }

    override fun onDestroy() {
        super.onDestroy()
        val tempDir = ifwTempDir
        if (tempDir != null) {
            thread(start = true) {
                try {
                    DataFileHelper.deleteFile(tempDir)
                } catch (_: Throwable) {
                    // игнорируем — временный каталог уже может отсутствовать
                }
            }
        }
    }

    override fun generateAdapter(): AbstractComponentAdapter<ReceiverWithActionEntry?> {
        val ctx = mContext ?: context
        return ReceiverInActionAdapter(ctx).also { adapter = it }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val data = arguments
        mAction = Objects.requireNonNull<Bundle?>(data).getString("action")
        mIsSystem = data!!.getBoolean("isSystem")

        super.onViewCreated(view, savedInstanceState)
    }

    override suspend fun loadData(): MutableList<ReceiverWithActionEntry?> {
        val receivers: MutableList<ReceiverWithActionEntry?> = ArrayList()
        val action = mAction ?: return receivers
        val ctx = mContext ?: context ?: return receivers
        val isIfw = RootUtil.isPmByIfw(ctx)
        if (isIfw) {
            ifwTempDir?.let { loadAllMyIfw(it) }
        }

        val db = getInstance(ctx).readableDatabase
        val sql = "select receiver.* from receiver,apps where receiver._id in " +
            "(select receiver_id from a_r where action_id = " +
            "(select _id from `action` where action_name=?)) " +
            "and receiver.package_name=apps.package_name and apps.is_system=? " +
            "order by app_name"

        db.rawQuery(sql, arrayOf(action, if (mIsSystem) "1" else "0")).use { cursor ->
            val appNameIdx = cursor.getColumnIndex(DBHelper.RECEIVER_TABLE_COLUMNS[1])
            val packageNameIdx = cursor.getColumnIndex(DBHelper.RECEIVER_TABLE_COLUMNS[2])
            val classNameIdx = cursor.getColumnIndex(DBHelper.RECEIVER_TABLE_COLUMNS[3])
            val actionsIdx = cursor.getColumnIndex(DBHelper.RECEIVER_TABLE_COLUMNS[4])
            val enabledIdx = cursor.getColumnIndex(DBHelper.RECEIVER_TABLE_COLUMNS[5])
            val enabledInManifestIdx = cursor.getColumnIndex(DBHelper.RECEIVER_TABLE_COLUMNS[6])
            while (cursor.moveToNext()) {
                val entry = ReceiverWithActionEntry()
                entry.appName = cursor.getString(appNameIdx)
                entry.packageName = cursor.getString(packageNameIdx)
                entry.className = cursor.getString(classNameIdx)
                entry.actions = cursor.getString(actionsIdx)
                entry.enabledInManifest = if (enabledInManifestIdx >= 0) {
                    cursor.getInt(enabledInManifestIdx) != 0
                } else {
                    true
                }
                if (isIfw) {
                    val pkg = entry.packageName
                    if (pkg != null) {
                        entry.isIfwed = IfwUtil.isComponentInIfw(
                            pkg,
                            entry.className,
                            IfwUtil.COMPONENT_FLAG_RECEIVER,
                            mIfwEntry
                        )
                    }
                } else {
                    entry.enabled = cursor.getInt(enabledIdx) == 1
                }
                receivers.add(entry)
            }
        }
        return receivers
    }

    override val isSupportIfw: Boolean = true

    override fun disableByIfw(vararg positions: Int?): Boolean {
        if (positions.isEmpty()) {
            return true
        }
        val ctx = mContext ?: return false
        val adapterRef = adapter ?: return false
        val tempDir = ifwTempDir ?: return false
        if (mIfwEntry == null || mIfwEntry === IfwEntry.ROOT_ERROR) {
            loadAllMyIfw(tempDir)
        }
        var targetIfw = mIfwEntry
        if (targetIfw == null || targetIfw === IfwEntry.ROOT_ERROR) {
            return false
        }
        if (targetIfw === IfwEntry.EMPTY) {
            targetIfw = IfwEntry()
            mIfwEntry = targetIfw
        }
        return saveGroupedIfw(positions, IfwUtil.COMPONENT_FLAG_RECEIVER, tempDir, targetIfw, adapterRef)
    }

    override fun reloadData(vararg checkedItemPositions: Int?) {
        val ctx = mContext ?: context ?: return
        val adapterRef = adapter ?: return
        if (RootUtil.isPmByIfw(ctx)) {
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val data = withContext(Dispatchers.IO) { loadData() }
                    if (isAdded) {
                        adapterRef.setData(data)
                        reapplySearchFilterIfExpanded()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Reload receiver with action IFW data failed", e)
                }
            }
        } else {
            adapterRef.toggleLines(*checkedItemPositions)
        }
    }

    private inner class ReceiverInActionAdapter(context: Context?) :
        AbstractComponentAdapter<ReceiverWithActionEntry?>(context!!) {
        private val isDarkTheme: Boolean = UiUtils.isSystemNightMode(context!!)
        private val foundTextColor: Int =
            UiUtils.getColorFromAttr(mContext!!, R.attr.matAccentColor)

        fun toggleLines(vararg checkedItemPositions: Int?) {
            // Переключаем состояние в памяти сразу для консистентности UI,
            // затем сохраняем все изменения в одной фоновой транзакции БД.
            val changedPositions: MutableList<Int> = ArrayList()
            val updatedEntries: MutableList<ReceiverWithActionEntry> = ArrayList()
            for (position in checkedItemPositions) {
                if (position == null || position < 0 || position >= itemCount) {
                    continue
                }
                val entry = getItem(position)
                if (entry != null) {
                    entry.enabled = !entry.enabled
                    updatedEntries.add(entry)
                }
                changedPositions.add(position)
            }

            val appCtx = mContext?.applicationContext ?: return
            this@ReceiverWithActionListFragment.viewLifecycleOwner.lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val db = getInstance(appCtx).writableDatabase
                        db.transaction {
                            for (entry in updatedEntries) {
                                updateReceiver(entry, this)
                            }
                        }
                    }
                    if (isAdded) {
                        for (position in changedPositions) {
                            notifyItemChanged(position)
                        }
                        reapplySearchFilterIfExpanded()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Update receiver state failed", e)
                }
            }
        }

        override fun onCreateViewHolder(
            parent: ViewGroup,
            viewType: Int
        ): RecyclerView.ViewHolder {
            return this@ReceiverWithActionListFragment.VHolder(
                LayoutInflater.from(mContext).inflate(
                    R.layout.item_receiver_with_action_list, parent, false
                )
            )
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val vHolder = holder as VHolder
            val entry = getItem(position)
            if (entry == null) {
                vHolder.appName.text = ""
                vHolder.receiverName.text = ""
                vHolder.checkBox.isChecked = false
                vHolder.wall.visibility = View.GONE
                vHolder.actions.visibility = View.GONE
                vHolder.isSelected = false
                return
            }

            vHolder.appName.text = entry.appName

            if (isFullName) {
                vHolder.receiverName.text = entry.className
            } else {
                vHolder.receiverName.text = entry.className
                    ?.substring(entry.className!!.lastIndexOf(".") + 1)
            }

            if (isIfwMode) {
                vHolder.checkBox.visibility = View.GONE
                vHolder.wall.visibility = if (entry.isIfwed) View.VISIBLE else View.INVISIBLE
                vHolder.receiverName.setTextColor(primaryTextColor)
            } else {
                vHolder.checkBox.visibility = View.VISIBLE
                vHolder.checkBox.isChecked = entry.enabled
                vHolder.wall.visibility = View.GONE
                val showManifestDisabled = ManualEnableStore.shouldShowManifestDisabledMark(entry)
                if (vHolder.lastManifestDisabledMark != showManifestDisabled) {
                    vHolder.lastManifestDisabledMark = showManifestDisabled
                    ThemeHelper.applySwitchThumb(vHolder.checkBox, isDarkTheme, showManifestDisabled)
                }
                vHolder.receiverName.setTextColor(if (entry.enabled) primaryTextColor else redTextColor)
            }

            mIconLoader.load(mContext, entry.packageName, vHolder.icon)

            if (TextUtils.isEmpty(entry.actions)) {
                vHolder.actions.visibility = View.GONE
            } else {
                vHolder.actions.visibility = View.VISIBLE
                val actionText = entry.actions!!
                val index = mAction?.let { actionText.indexOf(it) } ?: -1
                if (index >= 0 && mAction != null) {
                    val spannable: Spannable = SpannableString(actionText)
                    spannable.setSpan(
                        ForegroundColorSpan(foundTextColor),
                        index,
                        index + mAction!!.length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                    vHolder.actions.text = spannable
                } else {
                    vHolder.actions.text = actionText
                }
            }

            vHolder.isSelected = multiController?.isSelected(entry.stableKey()) == true
        }
    }

    private inner class VHolder(itemView: View) : MultiSelectableViewHolder(itemView) {
        val checkBox: SwitchCompat = itemView.findViewById(R.id.checkbox)
        val wall: ImageView = itemView.findViewById(R.id.wall)
        val appName: TextView = itemView.findViewById(R.id.app_name)
        val receiverName: TextView = itemView.findViewById(R.id.receiver_name)
        val actions: TextView = itemView.findViewById(R.id.actions)
        val icon: ImageView? = itemView.findViewById(R.id.icon)
        var lastManifestDisabledMark: Boolean? = null


        override fun loadMultiController(): MultiSelectionUtils.Controller? {
            return multiController
        }
    }

    companion object {
        private const val TAG = "ReceiverWithActionLF"

        @JvmStatic
        fun newInstance(isSystem: Boolean, action: String?): ReceiverWithActionListFragment {
            val data = Bundle()
            data.putBoolean("isSystem", isSystem)
            data.putString("action", action)
            data.putBoolean("part", true)

            val f = ReceiverWithActionListFragment()
            f.setArguments(data)
            return f
        }
    }
}
