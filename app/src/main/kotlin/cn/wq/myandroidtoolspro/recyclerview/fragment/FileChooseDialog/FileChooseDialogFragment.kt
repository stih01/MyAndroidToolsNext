package cn.wq.myandroidtoolspro.recyclerview.fragment.FileChooseDialog

import android.app.Activity
import android.app.Dialog
import android.content.DialogInterface
import android.content.Intent
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.wq.myandroidtoolspro.R
import java.io.File
import java.util.Arrays
import java.util.Objects
import java.util.Stack
import kotlin.concurrent.thread


class FileChooseDialogFragment : DialogFragment() {
    private var rootPath: String? = null
    private var currentPath: String? = null
    private var mFileAdapter: FileAdapter? = null
    private var mRecyclerView: RecyclerView? = null
    private var mLayoutManager: LinearLayoutManager? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        rootPath = Environment.getExternalStorageDirectory().absolutePath

        val initialPath = requireArguments().getString(PATH_COME_IN)
        // Валидность пути проверяем без обращения к диску (только по префиксу);
        // существование каталога проверяется далее в loadFiles на фоне.
        currentPath = if (initialPath != null
            && (initialPath == rootPath || initialPath.startsWith("$rootPath/"))
        ) {
            initialPath
        } else {
            Log.w(
                TAG,
                "onCreate: PATH_COME_IN empty, not found or outside external storage, fallback to external storage"
            )
            rootPath
        }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        //手动设置 scrollbar 无效

        val view = LayoutInflater.from(context).inflate(R.layout.fragment_recyclerview, null)
        mRecyclerView = view.findViewById(R.id.recycler_view)
        mLayoutManager = LinearLayoutManager(context)
        mRecyclerView!!.setLayoutManager(mLayoutManager)

        mFileAdapter = FileAdapter()
        mRecyclerView!!.setAdapter(mFileAdapter)

        val dialog = AlertDialog.Builder(requireActivity())
            .setTitle(R.string.choose_db_from_sdcard)
            .setView(view)
            .setNegativeButton(
                R.string.cancel
            ) { dialog2: DialogInterface?, which: Int ->
                val intent = Intent() //取消的时候也保存当前目录
                intent.putExtra(PATH_SEND_BACK, currentPath)
                Objects.requireNonNull<Fragment?>(targetFragment)
                    .onActivityResult(getTargetRequestCode(), Activity.RESULT_CANCELED, intent)
                dismiss()
            }
            .setPositiveButton(R.string.parent_directory, null)
            .create()
        dialog.setOnShowListener { dialog1: DialogInterface? ->
            val positive = (dialog1 as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE)
            if (positive != null) {
                positive.setOnClickListener { v: View? ->
                    val curPath = currentPath
                    if (curPath != null && !TextUtils.equals(curPath, rootPath)) {
                        val curFile = File(curPath)
                        currentPath = curFile.getParent()
                        if (checkCurrentPath()) {
                            Toast.makeText(
                                context,
                                "The file '" + (if (currentPath == null) "" else currentPath) + "' not exists!",
                                Toast.LENGTH_SHORT
                            ).show()
                            currentPath =
                                Environment.getExternalStorageDirectory().absolutePath
                        }
                        mFileAdapter!!.changeCurrentPath()
                        mFileAdapter!!.toUpperPath()

                        val enable = currentPath != rootPath
                        if (positive.isEnabled != enable) {
                            positive.setEnabled(enable)
                        }
                    }
                }
            }
            mFileAdapter!!.changeCurrentPath()
        }
        return dialog
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        mFileAdapter!!.changeCurrentPath()
    }

    private fun checkCurrentPath(): Boolean {
        val path = currentPath
        val invalid = path == null || TextUtils.isEmpty(path) || !File(path).exists()
        return invalid
    }

    private class FileHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val icon: ImageView = itemView.findViewById(R.id.icon)
        val name: TextView = itemView.findViewById(R.id.name)
    }

    @JvmRecord
    private data class FileEntry(val path: String?, val type: Int) {
        companion object {
            const val TYPE_FILE: Int = 0
            const val TYPE_DIRECTORY: Int = 1
            const val TYPE_PARENT: Int = 2
        }
    }

    private inner class FileAdapter : RecyclerView.Adapter<FileHolder>() {
        private val data: MutableList<FileEntry> = ArrayList()
        private val lastTopIndexStack: Stack<Int?> = Stack<Int?>()
        private val lastTopPosStack: Stack<Int?> = Stack<Int?>()
        private val mFileComparator = Comparator { lhs: File?, rhs: File? ->
            if (lhs!!.isDirectory() xor rhs!!.isDirectory()) {
                return@Comparator if (lhs.isDirectory()) -1 else 1
            } else {
                if (lhs.getName().startsWith(".") && !rhs.getName().startsWith(".")) {
                    return@Comparator 1
                } else if (!lhs.getName().startsWith(".") && rhs.getName().startsWith(".")) {
                    return@Comparator -1
                } else {
                    return@Comparator lhs.getName().compareTo(rhs.getName(), ignoreCase = true)
                }
            }
        }

        fun changeCurrentPath() {
            loadFiles()
        }

        fun loadFiles() {
            val requestPath = currentPath
            if (requestPath == null || TextUtils.isEmpty(requestPath)) {
                // Нет пути — нечего показывать; существующий код здесь не сбрасывал
                // на null, так что просто выходим.
                return
            }
            // Все обращения к файловой системе (exists/listFiles/isDirectory)
            // выполняем на фоне, чтобы не ловить StrictMode DiskReadViolation.
            thread(start = true) {
                var fileEntries: ArrayList<FileEntry>? = null
                var requestParent: String? = null
                var valid = false
                try {
                    val file = File(requestPath)
                    if (file.exists() && file.isDirectory()) {
                        val local = ArrayList<FileEntry>()
                        val list = file.listFiles()
                        if (list != null) {
                            Arrays.sort(list, mFileComparator)
                            for (f in list) {
                                local.add(
                                    FileEntry(
                                        f.absolutePath,
                                        if (f.isDirectory()) FileEntry.TYPE_DIRECTORY
                                        else FileEntry.TYPE_FILE
                                    )
                                )
                            }
                        }
                        requestParent = file.getParent()
                        fileEntries = local
                        valid = true
                    }
                } catch (_: Throwable) {
                    valid = false
                }

                Handler(Looper.getMainLooper()).post {
                    if (currentPath != requestPath) {
                        // Путь изменился, пока читали файлы — результат устарел.
                        return@post
                    }
                    if (!valid) {
                        Toast.makeText(
                            context,
                            "The file '$requestPath' not exists!",
                            Toast.LENGTH_SHORT
                        ).show()
                        currentPath = Environment.getExternalStorageDirectory().absolutePath
                        loadFiles()
                        return@post
                    }
                    applyFiles(requestPath, requestParent, fileEntries)
                }
            }
        }

        private fun applyFiles(
            requestPath: String,
            parentPath: String?,
            fileEntries: ArrayList<FileEntry>?
        ) {
            data.clear()

            val positive = (Objects.requireNonNull<Dialog?>(dialog) as AlertDialog).getButton(
                AlertDialog.BUTTON_POSITIVE
            )
            val enable = requestPath != rootPath
            if (positive != null && positive.isEnabled != enable) {
                positive.setEnabled(enable)
            }
            if (enable) {
                data.add(FileEntry(parentPath, FileEntry.TYPE_PARENT))

                val title = requestPath.substring(requestPath.lastIndexOf("/") + 1)
                dialog!!.setTitle(title)
            } else {
                dialog!!.setTitle(getString(R.string.choose_db_from_sdcard))
            }

            if (fileEntries != null) {
                data.addAll(fileEntries)
            }
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FileHolder {
            return FileHolder(
                LayoutInflater.from(activity).inflate(R.layout.item_file_choose, parent, false)
            )
        }

        override fun onBindViewHolder(holder: FileHolder, position: Int) {
            val entry = data[position]
            if (entry.type == FileEntry.TYPE_FILE) {
                holder.icon.setImageResource(R.drawable.ic_description_white_24dp)
            } else {
                holder.icon.setImageResource(R.drawable.ic_folder_open_white_24dp)
            }

            if (entry.type == FileEntry.TYPE_PARENT) {
                holder.name.text = " ·· "
            } else {
                val fileName = entry.path!!.substring(entry.path.lastIndexOf("/") + 1)
                holder.name.text = fileName
            }

            holder.itemView.setOnClickListener(object : View.OnClickListener {
                override fun onClick(v: View?) {
                    if (entry.type == FileEntry.TYPE_FILE) {
                        val intent = Intent()
                        intent.putExtra(PATH_SEND_BACK, entry.path)
                        Objects.requireNonNull<Fragment?>(targetFragment)
                            .onActivityResult(getTargetRequestCode(), Activity.RESULT_OK, intent)
                        dismiss()

                        lastTopPosStack.clear()
                        lastTopIndexStack.clear()
                        return
                    }
                    currentPath = entry.path

                    val index = mLayoutManager!!.findFirstVisibleItemPosition()
                    var top = 0
                    if (mLayoutManager!!.getItemCount() > 0) {
                        top = Objects.requireNonNull<View?>(mLayoutManager!!.getChildAt(0))
                            .top - mRecyclerView!!.paddingTop
                    }

                    changeCurrentPath()
                    if (entry.type == FileEntry.TYPE_PARENT) {
                        toUpperPath()
                    } else {
                        //TYPE_DIRECTORY
                        lastTopPosStack.push(top)
                        lastTopIndexStack.push(index)
                        mLayoutManager!!.scrollToPositionWithOffset(0, 0)
                    }
                }
            })
        }

        fun toUpperPath() {
            if (!lastTopIndexStack.isEmpty()) {
                val lastTopIndex = lastTopIndexStack.pop()!!
                if (lastTopIndex in 0..<itemCount) {
                    if (!lastTopPosStack.isEmpty()) {
                        mLayoutManager!!.scrollToPositionWithOffset(
                            lastTopIndex,
                            lastTopPosStack.pop()!!
                        )
                        return
                    }
                } else {
                    //未知原因
                    lastTopIndexStack.clear()
                    lastTopPosStack.clear()
                }
            }
            mLayoutManager!!.scrollToPositionWithOffset(0, 0)
        }

        override fun getItemCount(): Int {
            return data.size
        }
    }

    companion object {
        const val TAG = "FileChooseDialog"

        const val PATH_COME_IN: String = "PATH_COME_IN"
        const val PATH_SEND_BACK: String = "PATH_SEND_BACK"
    }
}
