package cn.wq.myandroidtoolspro.recyclerview.fragment

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PorterDuff
import android.os.Bundle
import android.text.TextUtils
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import cn.wq.myandroidtoolspro.R
import cn.wq.myandroidtoolspro.helper.Utils
import cn.wq.myandroidtoolspro.recyclerview.toolbar.RecyclerWithToolbarFragment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DataFileListFragment : RecyclerWithToolbarFragment() {
    private var packageName: String? = null
    private var directoryPath: String? = null
    private var mAdapter: FileAdapter? = null
    private var type = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mAdapter = FileAdapter(requireContext(), this)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setHasOptionsMenu(false)
        setAdapter(mAdapter)

        val data = arguments
        if (data != null) {
            packageName = data.getString("packageName")
            directoryPath = data.getString("directoryPath")
            type = data.getInt("type")
            initActionbar(1, data.getString("title"))
            setToolbarLogo(packageName)
        }
        startLoadFiles()
    }

    private fun startLoadFiles() {
        viewLifecycleOwner.lifecycleScope.launch {
            setListShown(shown = false, animate = true)
            try {
                val result = withContext(Dispatchers.IO) {
                    val prefix: String = suPrefix
                    val cmd = (if (TextUtils.isEmpty(prefix)) "" else "$prefix'") +
                            "find \"" + directoryPath + "\" -maxdepth 1 -not -type d 2>/dev/null" +
                            (if (TextUtils.isEmpty(prefix)) "" else "'")

                    val fileList = Utils.runRootCommandForResult(cmd)
                    val result = ArrayList<FileEntry>()
                    val walFiles = HashSet<String?>()

                    if (fileList != null) {
                        for (fullPath in fileList) {
                            if (TextUtils.isEmpty(fullPath)) continue
                            val fileName = fullPath!!.substring(fullPath.lastIndexOf("/") + 1)
                            if (type == 1) { // Databases
                                if (fileName.endsWith("-journal") || fileName.endsWith("-shm")) continue
                                if (fileName.endsWith("-wal")) {
                                    walFiles.add(fullPath)
                                    continue
                                }
                            }
                            val entry = FileEntry()
                            entry.name = fileName
                            entry.fileDir = directoryPath
                            result.add(entry)
                        }
                        for (entry in result) {
                            if (walFiles.contains(entry.fileDir + "/" + entry.name + "-wal")) {
                                entry.hasWal = true
                            }
                        }
                    }
                    result
                }
                // Ниже — снова на главном потоке
                setListShown(true, isResumed)
                if (result.isEmpty()) {
                    setEmptyText(getString(R.string.no_files_found))
                } else {
                    mAdapter!!.setList(result)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Load files failed", e)
                setListShown(shown = true, animate = true)
            }
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode == Activity.RESULT_OK && requestCode == REQUEST_CODE_DIALOG_CLICK) {
            if (data != null) {
                handleDelete(data)
            }
        }
    }

    private fun handleDelete(intent: Intent) {
        val position = intent.getIntExtra("position", -1)
        if (position < 0) return
        val fileEntry = mAdapter!!.getItem(position) as FileEntry

        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val success = withContext(Dispatchers.IO) {
                    val prefix: String = suPrefix
                    val cmd = (if (TextUtils.isEmpty(prefix)) "" else "$prefix'") +
                            "rm \"" + fileEntry.fileDir + "/" + fileEntry.name + "\"" +
                            (if (TextUtils.isEmpty(prefix)) "" else "'")
                    Utils.runRootCommandForResult(cmd) != null
                }
                if (success) startLoadFiles()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Delete failed", e)
            }
        }
    }

    private class FileEntry {
        var fileDir: String? = null
        var name: String? = null
        var hasWal: Boolean = false
    }

    private class FileAdapter(
        private val context: Context?,
        private val fragment: DataFileListFragment
    ) :
        RecyclerView.Adapter<VHolder?>() {
        private val list: MutableList<FileEntry> = ArrayList()

        fun setList(newList: MutableList<FileEntry>?) {
            this.list.clear()
            if (newList != null) this.list.addAll(newList)
            notifyDataSetChanged()
        }

        fun getItem(pos: Int): Any {
            return list[pos]
        }

        override fun getItemCount(): Int {
            return list.size
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VHolder {
            return fragment.VHolder(
                LayoutInflater.from(context).inflate(R.layout.item_data_in_app_list, parent, false)
            )
        }

        override fun onBindViewHolder(holder: VHolder, position: Int) {
            val item = list[position]
            holder.textView.text = item.name
            holder.descView.text = item.fileDir
        }
    }

    private inner class VHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val textView: TextView = itemView.findViewById(R.id.name)
        val descView: TextView = itemView.findViewById(R.id.desc)

        init {
            val icon = itemView.findViewById<ImageView>(R.id.icon)
            icon.setImageResource(if (type == 1) R.drawable.ic_sqlite else R.drawable.ic_description_white_24dp)
            if (type != 1) icon.setColorFilter(Color.GRAY, PorterDuff.Mode.SRC_ATOP)

            itemView.setOnClickListener(View.OnClickListener { _: View? ->
                val pos = layoutPosition
                if (pos < 0) return@OnClickListener
                val file = mAdapter!!.getItem(pos) as FileEntry
                val args = Bundle()
                args.putString("packageName", packageName)
                args.putString("name", file.name)
                args.putString("dir", file.fileDir)
                args.putBoolean("hasWal", file.hasWal)
                args.putString("title", file.name)

                val activity = activity as AppCompatActivity?
                if (activity != null) {
                    val ft = activity.supportFragmentManager.beginTransaction()
                    ft.replace(
                        R.id.content,
                        if (type == 0) SPreferenceFragment.newInstance(args) else TableListFragment.newInstance(
                            args
                        )
                    )
                    ft.addToBackStack(null).commit()
                }
            })
        }
    }

    companion object {
        private const val TAG = "DataFileListFragment"
        private const val REQUEST_CODE_DIALOG_CLICK = 1000
        private var sSuPrefix: String? = null
        fun newInstance(args: Bundle?): DataFileListFragment {
            val fragment = DataFileListFragment()
            fragment.setArguments(args)
            return fragment
        }

        @get:Synchronized
        private val suPrefix: String
            get() {
                if (sSuPrefix == null) {
                    val mmDiag =
                        Utils.runRootCommandForResult("su -mm -c 'ls -1 /data/data 2>/dev/null'")
                    sSuPrefix = if (mmDiag != null && mmDiag.size > 5) {
                        "su -mm -c "
                    } else {
                        ""
                    }
                }
                return sSuPrefix!!
            }
    }
}
