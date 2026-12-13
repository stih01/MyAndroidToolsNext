package cn.wq.myandroidtoolspro.recyclerview.fragment.FileChooseDialog

import android.app.Dialog
import android.content.DialogInterface
import android.content.res.ColorStateList
import android.os.Bundle
import android.os.Environment
import android.text.format.Formatter
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.ImageViewCompat
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.wq.myandroidtoolspro.R
import cn.wq.myandroidtoolspro.helper.Utils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Arrays
import java.util.Stack

class FileChooseDialogFragment : DialogFragment() {
    private var rootPath: String = ""
    private var currentPath: String = ""
    private var mFileAdapter: FileAdapter? = null
    private var mRecyclerView: RecyclerView? = null
    private var mLayoutManager: LinearLayoutManager? = null
    private var pathText: TextView? = null
    private var emptyView: TextView? = null
    private var loadJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        rootPath = Environment.getExternalStorageDirectory().absolutePath

        val initialPath = arguments?.getString(PATH_COME_IN)
        currentPath = if (initialPath != null &&
            (initialPath == rootPath || initialPath.startsWith("$rootPath/"))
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
        val ctx = requireContext()
        val view = LayoutInflater.from(ctx).inflate(R.layout.fragment_recyclerview, null, false)
        pathText = view.findViewById(R.id.path_text)
        emptyView = view.findViewById(R.id.empty_view)
        mRecyclerView = view.findViewById(R.id.recycler_view)
        mLayoutManager = LinearLayoutManager(ctx)
        mRecyclerView?.layoutManager = mLayoutManager
        mRecyclerView?.addItemDecoration(
            DividerItemDecoration(ctx, DividerItemDecoration.VERTICAL)
        )

        mFileAdapter = FileAdapter()
        mRecyclerView?.adapter = mFileAdapter

        val dialog = AlertDialog.Builder(ctx)
            .setTitle(R.string.choose_db_from_sdcard)
            .setView(view)
            .setNegativeButton(R.string.cancel) { _, _ ->
                sendCancelResult()
            }
            .setPositiveButton(R.string.parent_directory, null)
            .create()

        dialog.setOnShowListener {
            val positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            positive?.setOnClickListener {
                val curPath = currentPath
                if (curPath != rootPath) {
                    val parent = File(curPath).parent
                    val nextPath = if (parent != null &&
                        (parent == rootPath || parent.startsWith("$rootPath/"))
                    ) {
                        parent
                    } else {
                        rootPath
                    }
                    mFileAdapter?.navigateTo(nextPath, isGoingUp = true)
                }
            }
            mFileAdapter?.loadFiles(restoreScroll = false)
        }
        return dialog
    }

    override fun onCancel(dialog: DialogInterface) {
        super.onCancel(dialog)
        sendCancelResult()
    }

    override fun onDestroyView() {
        loadJob?.cancel()
        loadJob = null
        mRecyclerView = null
        mLayoutManager = null
        pathText = null
        emptyView = null
        mFileAdapter = null
        super.onDestroyView()
    }

    private fun sendCancelResult() {
        if (!isAdded) return
        val result = Bundle().apply {
            putBoolean(KEY_CONFIRMED, false)
            putString(PATH_SEND_BACK, currentPath)
        }
        parentFragmentManager.setFragmentResult(REQUEST_KEY, result)
    }

    private fun sendFileSelectedResult(filePath: String) {
        if (!isAdded) return
        val result = Bundle().apply {
            putBoolean(KEY_CONFIRMED, true)
            putString(PATH_SEND_BACK, filePath)
        }
        parentFragmentManager.setFragmentResult(REQUEST_KEY, result)
    }

    private class FileHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val icon: ImageView = itemView.findViewById(R.id.icon)
        val name: TextView = itemView.findViewById(R.id.name)
        val size: TextView = itemView.findViewById(R.id.size)
    }

    private data class FileEntry(
        val path: String?,
        val type: Int,
        val fileSize: Long = 0L
    ) {
        companion object {
            const val TYPE_FILE: Int = 0
            const val TYPE_DIRECTORY: Int = 1
            const val TYPE_PARENT: Int = 2
        }
    }

    private inner class FileAdapter : RecyclerView.Adapter<FileHolder>() {
        private val data = ArrayList<FileEntry>()
        private val lastTopIndexStack = Stack<Int>()
        private val lastTopPosStack = Stack<Int>()

        private val mFileComparator = Comparator<File> { lhs, rhs ->
            if (lhs.isDirectory xor rhs.isDirectory) {
                return@Comparator if (lhs.isDirectory) -1 else 1
            }
            val lhsHidden = lhs.name.startsWith(".")
            val rhsHidden = rhs.name.startsWith(".")
            if (lhsHidden && !rhsHidden) return@Comparator 1
            if (!lhsHidden && rhsHidden) return@Comparator -1
            lhs.name.compareTo(rhs.name, ignoreCase = true)
        }

        fun navigateTo(targetPath: String, isGoingUp: Boolean) {
            if (!isGoingUp) {
                val lm = mLayoutManager
                val rv = mRecyclerView
                val firstIdx = lm?.findFirstVisibleItemPosition() ?: 0
                val topOffset = if (lm != null && lm.childCount > 0 && rv != null) {
                    (lm.getChildAt(0)?.top ?: 0) - rv.paddingTop
                } else {
                    0
                }
                lastTopIndexStack.push(firstIdx.coerceAtLeast(0))
                lastTopPosStack.push(topOffset)
            }
            currentPath = targetPath
            loadFiles(restoreScroll = isGoingUp)
        }

        fun loadFiles(restoreScroll: Boolean) {
            val requestPath = currentPath
            if (requestPath.isEmpty()) return

            loadJob?.cancel()
            loadJob = lifecycleScope.launch {
                try {
                    val outcome = withContext(Dispatchers.IO) {
                        val file = File(requestPath)
                        if (!file.exists() || !file.isDirectory) {
                            return@withContext null
                        }
                        val local = ArrayList<FileEntry>()
                        val list = file.listFiles()
                        if (list != null) {
                            Arrays.sort(list, mFileComparator)
                            for (f in list) {
                                val isDir = f.isDirectory
                                local.add(
                                    FileEntry(
                                        path = f.absolutePath,
                                        type = if (isDir) FileEntry.TYPE_DIRECTORY else FileEntry.TYPE_FILE,
                                        fileSize = if (isDir) 0L else f.length()
                                    )
                                )
                            }
                        }
                        Pair(file.parent, local)
                    }

                    if (!isAdded || currentPath != requestPath) return@launch

                    if (outcome == null) {
                        Toast.makeText(
                            requireContext(),
                            getString(R.string.db_file_not_exists, requestPath),
                            Toast.LENGTH_SHORT
                        ).show()
                        if (requestPath != rootPath) {
                            currentPath = rootPath
                            lastTopIndexStack.clear()
                            lastTopPosStack.clear()
                            loadFiles(restoreScroll = false)
                        } else {
                            applyFiles(requestPath, null, emptyList(), restoreScroll = false)
                        }
                        return@launch
                    }

                    applyFiles(requestPath, outcome.first, outcome.second, restoreScroll)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "loadFiles failed for $requestPath", e)
                }
            }
        }

        private fun applyFiles(
            requestPath: String,
            parentPath: String?,
            fileEntries: List<FileEntry>,
            restoreScroll: Boolean
        ) {
            data.clear()
            pathText?.text = requestPath

            val alertDialog = dialog as? AlertDialog
            val canGoUp = requestPath != rootPath
            val positive = alertDialog?.getButton(AlertDialog.BUTTON_POSITIVE)
            if (positive != null && positive.isEnabled != canGoUp) {
                positive.isEnabled = canGoUp
            }
            if (canGoUp) {
                data.add(FileEntry(parentPath, FileEntry.TYPE_PARENT))
            }
            data.addAll(fileEntries)
            notifyDataSetChanged()

            val showEmpty = fileEntries.isEmpty() && !canGoUp
            emptyView?.visibility = if (showEmpty) View.VISIBLE else View.GONE

            if (restoreScroll) {
                restoreUpperScrollPosition()
            } else {
                mLayoutManager?.scrollToPositionWithOffset(0, 0)
            }
        }

        private fun restoreUpperScrollPosition() {
            val lm = mLayoutManager ?: return
            if (lastTopIndexStack.isNotEmpty() && lastTopPosStack.isNotEmpty()) {
                val idx = lastTopIndexStack.pop()
                val top = lastTopPosStack.pop()
                if (idx in 0 until itemCount) {
                    lm.scrollToPositionWithOffset(idx, top)
                    return
                }
                lastTopIndexStack.clear()
                lastTopPosStack.clear()
            }
            lm.scrollToPositionWithOffset(0, 0)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FileHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_file_choose, parent, false)
            return FileHolder(view)
        }

        override fun onBindViewHolder(holder: FileHolder, position: Int) {
            val ctx = holder.itemView.context
            val entry = data[position]
            when (entry.type) {
                FileEntry.TYPE_PARENT -> {
                    holder.icon.setImageResource(R.drawable.ic_arrow_back_white_24dp)
                    ImageViewCompat.setImageTintList(
                        holder.icon,
                        ColorStateList.valueOf(Utils.getColorFromAttr(ctx, R.attr.matTextSecondaryColor))
                    )
                    holder.name.setText(R.string.db_parent_dir_label)
                    holder.name.setTextColor(Utils.getColorFromAttr(ctx, R.attr.matTextSecondaryColor))
                    holder.size.visibility = View.GONE
                }
                FileEntry.TYPE_DIRECTORY -> {
                    holder.icon.setImageResource(R.drawable.ic_folder_open_white_24dp)
                    ImageViewCompat.setImageTintList(
                        holder.icon,
                        ColorStateList.valueOf(Utils.getColorFromAttr(ctx, R.attr.matTintTextColor))
                    )
                    val dirName = entry.path.orEmpty().substringAfterLast('/')
                    holder.name.text = dirName
                    holder.name.setTextColor(Utils.getColorFromAttr(ctx, R.attr.matTextPrimaryColor))
                    holder.size.visibility = View.GONE
                }
                else -> {
                    val fileName = entry.path.orEmpty().substringAfterLast('/')
                    val lowerName = fileName.lowercase()
                    val isDbLike = lowerName.endsWith(".db") ||
                        lowerName.endsWith(".sqlite") ||
                        lowerName.endsWith(".sqlite3") ||
                        lowerName.endsWith(".db3")
                    if (isDbLike) {
                        holder.icon.setImageResource(R.drawable.ic_sqlite)
                        ImageViewCompat.setImageTintList(holder.icon, null)
                    } else {
                        holder.icon.setImageResource(R.drawable.ic_description_white_24dp)
                        ImageViewCompat.setImageTintList(
                            holder.icon,
                            ColorStateList.valueOf(Utils.getColorFromAttr(ctx, R.attr.matTextSecondaryColor))
                        )
                    }
                    holder.name.text = fileName
                    holder.name.setTextColor(Utils.getColorFromAttr(ctx, R.attr.matTextPrimaryColor))
                    holder.size.visibility = View.VISIBLE
                    holder.size.text = Formatter.formatShortFileSize(ctx, entry.fileSize)
                }
            }

            holder.itemView.setOnClickListener {
                val path = entry.path ?: return@setOnClickListener
                if (entry.type == FileEntry.TYPE_FILE) {
                    lastTopPosStack.clear()
                    lastTopIndexStack.clear()
                    sendFileSelectedResult(path)
                    dismiss()
                    return@setOnClickListener
                }
                navigateTo(path, isGoingUp = entry.type == FileEntry.TYPE_PARENT)
            }
        }

        override fun getItemCount(): Int = data.size
    }

    companion object {
        const val TAG = "FileChooseDialog"
        const val REQUEST_KEY = "req_file_choose"
        const val KEY_CONFIRMED = "confirmed"
        const val PATH_COME_IN: String = "PATH_COME_IN"
        const val PATH_SEND_BACK: String = "PATH_SEND_BACK"
    }
}
