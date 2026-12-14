package cn.wq.myandroidtoolspro.recyclerview.fragment

import android.content.Context
import android.os.Bundle
import android.text.Spannable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.core.database.sqlite.transaction
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import cn.wq.myandroidtoolspro.R
import cn.wq.myandroidtoolspro.helper.ApkIconLoader
import cn.wq.myandroidtoolspro.helper.DBHelper
import cn.wq.myandroidtoolspro.helper.DBHelper.Companion.getInstance
import cn.wq.myandroidtoolspro.helper.DBHelper.Companion.updateReceiver
import cn.wq.myandroidtoolspro.helper.Utils
import cn.wq.myandroidtoolspro.model.ReceiverWithActionEntry
import cn.wq.myandroidtoolspro.recyclerview.adapter.AbstractComponentAdapter
import cn.wq.myandroidtoolspro.recyclerview.multi.MultiSelectableViewHolder
import cn.wq.myandroidtoolspro.recyclerview.multi.MultiSelectionRecyclerListFragment
import cn.wq.myandroidtoolspro.recyclerview.multi.MultiSelectionUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Objects

class ReceiverWithActionListFragment :
    MultiSelectionRecyclerListFragment<ReceiverWithActionEntry>() {
    private var adapter: ReceiverInActionAdapter? = null
    private var mAction: String? = null
    private var mIsSystem = false
    private val mIconLoader = ApkIconLoader.instance

    override fun generateAdapter(): AbstractComponentAdapter<ReceiverWithActionEntry?> {
        return ReceiverInActionAdapter(context).also { adapter = it }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val data = arguments
        mAction = Objects.requireNonNull<Bundle?>(data).getString("action")
        mIsSystem = data!!.getBoolean("isSystem")

        super.onViewCreated(view, savedInstanceState)
    }

    override fun loadData(): MutableList<ReceiverWithActionEntry?> {
        val receivers: MutableList<ReceiverWithActionEntry?> = ArrayList()
        val action = mAction ?: return receivers

        val db = getInstance(context).readableDatabase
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
            while (cursor.moveToNext()) {
                val entry = ReceiverWithActionEntry()
                entry.appName = cursor.getString(appNameIdx)
                entry.packageName = cursor.getString(packageNameIdx)
                entry.className = cursor.getString(classNameIdx)
                entry.actions = cursor.getString(actionsIdx)
                entry.enabled = cursor.getInt(enabledIdx) == 1
                receivers.add(entry)
            }
        }
        return receivers
    }

    override fun disableByIfw(vararg positions: Int?): Boolean {
        return false
    }

    override fun reloadData(vararg checkedItemPositions: Int?) {
        adapter!!.toggleLines(*checkedItemPositions)
    }

    private inner class ReceiverInActionAdapter(context: Context?) :
        AbstractComponentAdapter<ReceiverWithActionEntry?>(context!!) {
        private val foundTextColor: Int =
            Utils.getColorFromAttr(mContext!!, R.attr.matAccentColor)

        fun toggleLines(vararg checkedItemPositions: Int?) {
            // Toggle the state immediately so the UI stays consistent,
            // then persist all changes in a single background transaction.
            val changedPositions: MutableList<Int> = ArrayList()
            for (position in checkedItemPositions) {
                if (position == null) {
                    continue
                }
                val entry = getItem(position)
                if (entry != null) {
                    entry.enabled = !entry.enabled
                }
                changedPositions.add(position)
            }

            this@ReceiverWithActionListFragment.viewLifecycleOwner.lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val db = getInstance(context).writableDatabase
                        db.transaction {
                            for (position in changedPositions) {
                                val entry = getItem(position)
                                if (entry != null) {
                                    updateReceiver(entry, this)
                                }
                            }
                        }
                    }
                    for (position in changedPositions) {
                        adapter!!.notifyItemChanged(position)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // onError в оригинале был пустым (Consumer { _: Throwable? -> })
                }
            }


            //\t\t\tadapter.notifyDataSetChanged();


            //			adapter.notifyDataSetChanged();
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
            vHolder.appName.text = entry?.appName

            if (isFullName) {
                vHolder.receiverName.text = entry?.className
            } else {
                vHolder.receiverName.text = entry?.className
                    ?.substring(entry.className!!.lastIndexOf(".") + 1)
            }

            vHolder.receiverName.setTextColor(if (entry?.enabled == true) primaryTextColor else redTextColor)


            vHolder.checkBox.setChecked(entry?.enabled ?: false)
            mIconLoader.load(mContext, entry?.packageName, vHolder.icon)

            if (TextUtils.isEmpty(entry?.actions)) {
                vHolder.actions.visibility = View.GONE
            } else {
                vHolder.actions.visibility = View.VISIBLE
                val index = entry?.actions!!.indexOf(mAction!!)
                if (index >= 0) {
                    val spannable: Spannable = SpannableString(entry.actions)
                    spannable.setSpan(
                        ForegroundColorSpan(foundTextColor),
                        index,
                        index + mAction!!.length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                    vHolder.actions.text = spannable
                } else {
                    vHolder.actions.text = entry.actions
                }
            }
        }
    }

    private inner class VHolder(itemView: View) : MultiSelectableViewHolder(itemView) {
        val checkBox: SwitchCompat = itemView.findViewById(R.id.checkbox)
        val appName: TextView = itemView.findViewById(R.id.app_name)
        val receiverName: TextView = itemView.findViewById(R.id.receiver_name)
        val actions: TextView = itemView.findViewById(R.id.actions)
        val icon: ImageView? = itemView.findViewById(R.id.icon)


        override fun loadMultiController(): MultiSelectionUtils.Controller? {
            return multiController
        }
    }

    companion object {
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
