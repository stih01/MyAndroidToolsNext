package cn.wq.myandroidtoolspro.recyclerview.fragment

import android.app.Dialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.IntentFilter
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.os.Bundle
import android.text.TextUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentTransaction
import androidx.lifecycle.lifecycleScope
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.recyclerview.widget.RecyclerView
import cn.wq.myandroidtoolspro.R
import cn.wq.myandroidtoolspro.helper.Utils
import cn.wq.myandroidtoolspro.recyclerview.toolbar.RecyclerWithToolbarFragment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class TableListFragment : RecyclerWithToolbarFragment() {
    private var mAdapter: TableAdapter? = null
    private var packageName: String? = null
    private var name: String? = null
    private var source_dir: String? = null
    private var hasWal = false
    private var mContext: Context? = null
    private val mBroadcastReceiver: BroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent) {
            val position = intent.getIntExtra("position", -1)
            if (position < 0) return
            val tableName = mAdapter!!.getItem(position) as String?
            if ("sqlite_sequence" == tableName) return

            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        SQLiteDatabase.openDatabase(
                            Utils.getTempDBPath(mContext!!),
                            null,
                            SQLiteDatabase.OPEN_READWRITE
                        ).use { db ->
                            db.execSQL("DROP TABLE `" + tableName + "`")
                        }
                        saveToSourceDataInternal()
                    }
                    startLoadTableNames(false)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Toast.makeText(mContext, e.message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        mContext = context
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mAdapter = TableAdapter(mContext, this)
        setHasOptionsMenu(true)

        val data = arguments
        if (data != null) {
            packageName = data.getString("packageName")
            name = data.getString("name")
            source_dir = data.getString("dir")
            hasWal = data.getBoolean("hasWal")
        }
        LocalBroadcastManager.getInstance(mContext!!).registerReceiver(
            mBroadcastReceiver, IntentFilter(
                ACTION_DIALOG_ACTION
            )
        )
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setAdapter(mAdapter)
        initActionbar(1, name)
        setToolbarLogo(packageName)
        startLoadTableNames(true)
    }

    private fun startLoadTableNames(isFirstTime: Boolean) {
        viewLifecycleOwner.lifecycleScope.launch {
            setListShown(shown = false, animate = true)
            try {
                val result = withContext(Dispatchers.IO) {
                    if (isFirstTime && !copyDBToTemp()) throw Exception("ROOT_ERROR")
                    val list: MutableList<String?> = ArrayList()
                    try {
                        SQLiteDatabase.openDatabase(
                            Utils.getTempDBPath(mContext!!),
                            null,
                            SQLiteDatabase.OPEN_READONLY
                        ).use { db ->
                            val cursor = db.rawQuery(
                                "SELECT name FROM sqlite_master WHERE type='table' order by name collate nocase",
                                null
                            )
                            while (cursor.moveToNext()) list.add(cursor.getString(0))
                            cursor.close()
                        }
                    } catch (_: SQLiteException) {
                        throw Exception("INVALID_DB")
                    }
                    list
                }
                setListShown(true, isResumed)
                mAdapter?.setData(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                setListShown(shown = true, animate = true)
                when (e.message) {
                    "ROOT_ERROR" -> {
                        Toast.makeText(mContext, R.string.failed_to_gain_root, Toast.LENGTH_SHORT)
                            .show()
                    }

                    "INVALID_DB" -> {
                        if (parentFragmentManager.backStackEntryCount > 0) parentFragmentManager.popBackStack()
                        Toast.makeText(mContext, R.string.invalid_db_file, Toast.LENGTH_SHORT)
                            .show()
                    }
                }
            }
        }
    }

    private fun copyDBToTemp(): Boolean {
        val fullPath = "$source_dir/$name"
        val prefix: String = suPrefix
        val tempPath = Utils.getTempDBPath(mContext!!)
        val cmd =
            (if (TextUtils.isEmpty(prefix)) "" else "$prefix'") + "cat " + fullPath + " > " + tempPath + (if (TextUtils.isEmpty(
                    prefix
                )
            ) "" else "'")
        if (!hasWal) return Utils.runRootCommand(cmd)
        val cmdWal =
            (if (TextUtils.isEmpty(prefix)) "" else "$prefix'") + "cat " + fullPath + "-wal > " + Utils.getTempDBWalPath(
                mContext!!
            ) + (if (TextUtils.isEmpty(prefix)) "" else "'")
        return Utils.runRootCommand(cmd, cmdWal)
    }

    @Throws(Exception::class)
    private fun saveToSourceDataInternal() {
        Utils.saveTempDbToSource(mContext!!, suPrefix, "$source_dir/$name", hasWal)
    }

    override fun onDestroy() {
        super.onDestroy()
        LocalBroadcastManager.getInstance(mContext!!).unregisterReceiver(mBroadcastReceiver)
        Utils.deleteFile(File(Utils.getTempDBWalPath(mContext!!)))
    }

    class InnerDialogFragment : DialogFragment() {
        override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
            return AlertDialog.Builder(requireContext()).setItems(
                arrayOf(getString(R.string.delete))
            ) { _: DialogInterface?, which: Int ->
                if (which == 0) {
                    val intent = Intent(ACTION_DIALOG_ACTION)
                    intent.putExtra(
                        "position",
                        requireArguments().getInt("position", -1)
                    )
                    LocalBroadcastManager.getInstance(requireContext()).sendBroadcast(intent)
                }
            }.create()
        }

        companion object {
            fun newInstance(position: Int): InnerDialogFragment {
                val bundle = Bundle()
                bundle.putInt("position", position)
                val f = InnerDialogFragment()
                f.setArguments(bundle)
                return f
            }
        }
    }

    private class TableAdapter(
        private val context: Context?,
        private val fragment: TableListFragment
    ) :
        RecyclerView.Adapter<VHolder?>() {
        private val list: MutableList<String?> = ArrayList()

        fun setData(newList: MutableList<String?>?) {
            this.list.clear()
            if (newList != null) this.list.addAll(newList)
            notifyDataSetChanged()
        }

        fun getItem(pos: Int): Any? {
            return list[pos]
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VHolder {
            return fragment.VHolder(
                LayoutInflater.from(context).inflate(R.layout.item_file_list, parent, false)
            )
        }

        override fun onBindViewHolder(holder: VHolder, position: Int) {
            (holder.itemView as TextView).text = list[position]
        }

        override fun getItemCount(): Int {
            return list.size
        }
    }

    private inner class VHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        init {
            val textView = itemView as TextView
            textView.setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_sql_table, 0, 0, 0)
            itemView.setOnClickListener { _: View? ->
                val args = Bundle()
                args.putString("packageName", packageName)
                args.putString("table", (mAdapter!!.getItem(layoutPosition)) as String?)
                args.putString("fullPath", "$source_dir/$name")
                args.putBoolean("hasWal", hasWal)
                val activity = getActivity()
                activity?.supportFragmentManager?.beginTransaction()
                    ?.replace(R.id.content, TableSingleFragment.newInstance(args))
                    ?.setTransition(FragmentTransaction.TRANSIT_NONE)
                    ?.addToBackStack(null)?.commit()
            }
            itemView.setOnLongClickListener { _: View? ->
                InnerDialogFragment.newInstance(layoutPosition)
                    .show(getChildFragmentManager(), "delete")
                true
            }
        }
    }

    companion object {
        private const val ACTION_DIALOG_ACTION = "action_dialog_action"
        private var sSuPrefix: String? = null

        @get:Synchronized
        private val suPrefix: String
            get() {
                if (sSuPrefix == null) {
                    val mmDiag =
                        Utils.runRootCommandForResult("su -mm -c 'ls -1 /data/data 2>/dev/null'")
                    sSuPrefix =
                        if (mmDiag != null && mmDiag.size > 5) "su -mm -c " else ""
                }
                return sSuPrefix!!
            }

        @JvmStatic
        fun newInstance(args: Bundle?): TableListFragment {
            val fragment = TableListFragment()
            fragment.setArguments(args)
            return fragment
        }
    }
}
