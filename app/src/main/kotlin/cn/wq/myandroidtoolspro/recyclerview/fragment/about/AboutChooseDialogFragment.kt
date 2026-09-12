package cn.wq.myandroidtoolspro.recyclerview.fragment.about

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.DialogInterface
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.text.format.Formatter
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.CheckedTextView
import android.widget.CompoundButton
import android.widget.ImageButton
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.edit
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentResultListener
import androidx.lifecycle.lifecycleScope
import androidx.preference.PreferenceManager
import cn.wq.myandroidtoolspro.R
import cn.wq.myandroidtoolspro.helper.IfwUtil
import cn.wq.myandroidtoolspro.helper.Utils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Arrays
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * 备份、还原 选择弹出框
 */
class AboutChooseDialogFragment : DialogFragment() {
    private val checkedItems = booleanArrayOf(true, true, true, true)
    private var isOnly3rd = true
    private var type = 0
    private var listView: ListView? = null
    private var progressBar: ProgressBar? = null
    private var emptyView: TextView? = null
    private var listContainer: View? = null
    private var proAdapter: BackupFileAdapter? = null
    private var okButton: Button? = null
    private var mContext: Context? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        getParentFragmentManager().setFragmentResultListener(
            "edit_result",
            this,
            FragmentResultListener { _: String?, bundle: Bundle? ->
                // После пересоздания фрагмента (поворот, смерть процесса)
                // views ещё не созданы — выходим вместо NPE.
                val currentDialog = dialog ?: return@FragmentResultListener
                val currentProgress = progressBar ?: return@FragmentResultListener
                val currentList = listView ?: return@FragmentResultListener
                currentDialog.show()
                val resultCode = bundle!!.getInt("resultCode", Activity.RESULT_CANCELED)
                if (resultCode != Activity.RESULT_CANCELED) {
                    currentProgress.visibility = View.VISIBLE
                    currentList.visibility = View.INVISIBLE
                    if (resultCode == Activity.RESULT_FIRST_USER) {
                        // Файл переименован/изменён — прежний выбор сбрасываем.
                        proAdapter?.setCheckedPosition(-1)
                        okButton?.isEnabled = false
                    }
                    loadDataForPro()
                }
            })
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        mContext = context
    }

    private val allBackupFiles: List<BackupFileInfo>
        get() {
            val result = ArrayList<BackupFileInfo>()
            val dir = File(
                Environment.getExternalStorageDirectory().toString() + "/MyAndroidTools/"
            )
            val files = dir.listFiles() ?: return result
            Arrays.sort(
                files,
                Comparator { lhs: File?, rhs: File? ->
                    rhs!!.lastModified().compareTo(lhs!!.lastModified())
                })
            // isPmByIfw не зависит от файла — вынесено из цикла.
            val isPmByIfw = Utils.isPmByIfw(mContext!!)
            for (f in files) {
                if (!f.isFile) {
                    continue
                }
                val isIfwFile = f.name.endsWith(IfwUtil.BACKUP_LOCAL_FILE_EXT)
                if (isPmByIfw && !isIfwFile) {
                    continue
                } else if (!isPmByIfw && isIfwFile) {
                    continue
                }
                result.add(BackupFileInfo(f.name, f.absolutePath, f.lastModified(), f.length()))
            }
            return result
        }

    override fun onDestroyView() {
        super.onDestroyView()
        //onSaveIns..无效，只能在这里存
        if (type == 1 && listView != null) {
            if (arguments == null) {
                val args = Bundle()
                setArguments(args)
            }
            requireArguments().putInt("checkedPos", proAdapter?.checkedPosition ?: -1)
        }
    }

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        // lifecycleScope автоматически отменяется при onDestroy
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        // type     0:backup    1:restore
        type = requireArguments().getInt("type")
        if (type == 0) {
            isOnly3rd = PreferenceManager.getDefaultSharedPreferences(mContext!!)
                .getBoolean("backupOnly3rd", false)

            // Системный заголовок + переключатель в теле диалога. Кастомный заголовок
            // через setCustomTitle ломал вёрстку: inflate(layout, null) терял
            // layout-параметры (диалог растягивался пустотами), а длинный текст
            // переключателя вытеснял заголовок.
            val switchCompat = SwitchCompat(mContext!!)
            switchCompat.setText(R.string.backup_only_3rd_party)
            switchCompat.isChecked = isOnly3rd
            val switchPadding = (16 * resources.displayMetrics.density).toInt()
            switchCompat.setPadding(
                switchPadding,
                switchPadding / 2,
                switchPadding,
                switchPadding / 2
            )
            switchCompat.setOnCheckedChangeListener { _: CompoundButton?, b: Boolean ->
                isOnly3rd = b
                PreferenceManager.getDefaultSharedPreferences(mContext!!).edit {
                    putBoolean("backupOnly3rd", isOnly3rd)
                }
            }

            val dialog = AlertDialog.Builder(mContext!!)
                .setTitle(R.string.backup)
                .setView(switchCompat)
                .setMultiChoiceItems(
                    R.array.backup_choose,
                    checkedItems
                ) { dialog: DialogInterface?, which: Int, isChecked: Boolean ->
                    checkedItems[which] = isChecked
                    // Кнопка «ОК» доступна, только пока выбран хотя бы один тип
                    // компонентов — иначе получился бы пустой файл резервной копии.
                    updateOkButtonState()
                }
                .setPositiveButton(
                    R.string.ok
                ) { dialog: DialogInterface?, which: Int ->
                    val result = Bundle()
                    result.putBooleanArray("checkedItems", checkedItems)
                    result.putBoolean("isOnly3rd", isOnly3rd)
                    getParentFragmentManager().setFragmentResult("backup", result)
                    dismiss()
                }
                .setNegativeButton(
                    R.string.cancel
                ) { dialog: DialogInterface?, which: Int -> dismiss() }
                .create()
            dialog.setOnShowListener { d ->
                okButton = (d as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE)
                updateOkButtonState()
            }
            return dialog
        } else {
            return createProDialog()
        }
    }

    /** Кнопка «ОК» активна, только если отмечен хотя бы один тип компонентов. */
    private fun updateOkButtonState() {
        okButton?.isEnabled = checkedItems.any { it }
    }

    private fun loadDataForPro() {
        lifecycleScope.launch {
            try {
                val files = withContext(Dispatchers.IO) { allBackupFiles }
                progressBar?.visibility = View.GONE
                listView?.visibility = View.VISIBLE
                initListviewForPro(files)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "loadBackupFiles error", e)
                Toast.makeText(
                    mContext, R.string.operation_failed, Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun initListviewForPro(files: List<BackupFileInfo>) {
        val currentList = listView ?: return
        proAdapter = BackupFileAdapter(requireContext(), files)
        currentList.adapter = proAdapter
        emptyView?.visibility = if (files.isEmpty()) View.VISIBLE else View.GONE
        updateListContainerHeight()
        if (files.isEmpty()) {
            okButton?.isEnabled = false
            return
        }
        val pos = requireArguments().getInt("checkedPos", -1)
        if (pos >= 0 && pos < proAdapter!!.count) {
            proAdapter!!.setCheckedPosition(pos)
            okButton?.isEnabled = true
        }
        proAdapter!!.onEditClick = { info -> editBackupFile(info) }
        proAdapter!!.onDeleteClick = { info -> deleteBackupFile(info) }
    }

    /**
     * Высота списка = min(высота контента, ~45% экрана): при паре файлов
     * диалог компактный, при десятках — список растягивается и скроллится.
     */
    private fun updateListContainerHeight() {
        val container = listContainer ?: return
        val currentList = listView ?: return
        val adapter = proAdapter ?: return
        currentList.post {
            if (adapter.count == 0) {
                container.layoutParams.height = ViewGroup.LayoutParams.WRAP_CONTENT
                container.requestLayout()
                return@post
            }
            val widthSpec = View.MeasureSpec.makeMeasureSpec(
                currentList.width.coerceAtLeast(0), View.MeasureSpec.EXACTLY
            )
            val heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            var total = 0
            val divider = currentList.dividerHeight
            // Достаточно измерить первые элементы: если их много, всё равно
            // упрёмся в максимум, точная сумма не нужна.
            val limit = minOf(adapter.count, 30)
            for (i in 0 until limit) {
                val item = adapter.getView(i, null, currentList)
                item.measure(widthSpec, heightSpec)
                total += item.measuredHeight + divider
            }
            val maxHeight = (resources.displayMetrics.heightPixels * 0.45f).toInt()
            container.layoutParams.height = minOf(total, maxHeight)
            container.requestLayout()
        }
    }

    private fun createProDialog(): Dialog {
        val view = getLayoutInflater().inflate(R.layout.dialog_restore_view, null)
        val disableBtn = view.findViewById<RadioButton>(R.id.disable)
        disableBtn.setChecked(true)
        if (Utils.isPmByIfw(mContext!!)) {
            view.findViewById<RadioGroup>(R.id.disable_setting).visibility = View.GONE
            // Подсказка описывает режим disable/enable — вместе с группой скрыта.
            view.findViewById<View>(R.id.mode_hint).visibility = View.GONE
        }

        listView = view.findViewById(R.id.listview)
        listView?.setChoiceMode(ListView.CHOICE_MODE_SINGLE)
        progressBar = view.findViewById(R.id.progress_bar)
        emptyView = view.findViewById(R.id.empty_view)
        listContainer = view.findViewById(R.id.list_container)

        loadDataForPro()

        // Единственный источник истины для выбора — адаптер (checkedPosition).
        listView!!.onItemClickListener = AdapterView.OnItemClickListener { _, _, position, _ ->
            proAdapter?.setCheckedPosition(position)
            okButton?.isEnabled = true
        }

        val dialog = AlertDialog.Builder(mContext!!)
            .setTitle(R.string.restore)
            .setView(view)
            .setPositiveButton(R.string.ok, null)
            .setNegativeButton(R.string.cancel, null)
            .create()
        dialog.setOnShowListener { shown ->
            val button = (shown as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE)
            okButton = button
            // OK активен только когда выбран файл.
            button.isEnabled = (proAdapter?.checkedPosition ?: -1) >= 0
            button.setOnClickListener {
                val adapter = proAdapter
                val currentList = listView
                if (currentList != null && adapter != null) {
                    val position = adapter.checkedPosition
                    if (position >= 0 && position < adapter.count) {
                        val info = adapter.getItem(position)
                        val result = Bundle()
                        result.putInt("checkedItem", if (disableBtn.isChecked) 0 else 1)
                        result.putString("path", info.path)
                        getParentFragmentManager().setFragmentResult("restore", result)
                        shown.dismiss()
                        return@setOnClickListener
                    }
                }
                val toast = Toast.makeText(
                    mContext, R.string.backup_select_first, Toast.LENGTH_SHORT
                )
                toast.setGravity(Gravity.TOP, 0, 0)
                toast.show()
            }
        }
        return dialog
    }

    private fun editBackupFile(info: BackupFileInfo) {
        val currentDialog = dialog ?: return
        currentDialog.hide()

        val f: Fragment = BackupEditFragment()
        val args = Bundle()
        args.putString("path", info.path)
        f.setArguments(args)

        val ft = requireActivity().supportFragmentManager
            .beginTransaction()
        ft.replace(R.id.content, f)
        ft.addToBackStack(null)
        ft.commit()
    }

    private fun deleteBackupFile(info: BackupFileInfo) {
        // exists()/delete() обращаются к диску — выполняем на фоне.
        val file = File(info.path)
        thread(start = true) {
            var deleted: Boolean
            deleted = try {
                file.exists() && file.delete()
            } catch (_: Throwable) {
                false
            }
            val removed: BackupFileInfo? = if (deleted) info else null
            Handler(Looper.getMainLooper()).post {
                val adapter = proAdapter
                if (adapter != null && removed != null) {
                    adapter.remove(removed)
                    okButton?.isEnabled = false
                    updateListContainerHeight()
                    return@post
                }
                val toast = Toast.makeText(
                    mContext, R.string.backup_delete_failed, Toast.LENGTH_SHORT
                )
                toast.setGravity(Gravity.TOP, 0, 0)
                toast.show()
            }
        }
    }

    private data class BackupFileInfo(
        val name: String,
        val path: String,
        val lastModified: Long,
        val size: Long
    )

    private class BackupFileAdapter(
        context: Context,
        files: List<BackupFileInfo>
    ) : BaseAdapter() {
        private val inflater = LayoutInflater.from(context)
        private val dateFormat = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
        private val items = ArrayList(files)

        var onEditClick: ((BackupFileInfo) -> Unit)? = null
        var onDeleteClick: ((BackupFileInfo) -> Unit)? = null

        /** Позиция выбранного файла — единственный источник истины для выбора. */
        var checkedPosition = -1
            private set

        fun setCheckedPosition(position: Int) {
            checkedPosition = position
            notifyDataSetChanged()
        }

        fun remove(item: BackupFileInfo) {
            items.remove(item)
            checkedPosition = -1
            notifyDataSetChanged()
        }

        override fun getCount(): Int {
            return items.size
        }

        override fun getItem(position: Int): BackupFileInfo {
            return items[position]
        }

        override fun getItemId(position: Int): Long {
            return position.toLong()
        }

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row: View
            val holder: ViewHolder
            if (convertView == null) {
                row = inflater.inflate(R.layout.item_backup_file, parent, false)
                holder = ViewHolder(row)
                row.tag = holder
            } else {
                row = convertView
                holder = row.tag as ViewHolder
            }
            val info = getItem(position)
            holder.title.text = info.name
            holder.title.isChecked = position == checkedPosition
            holder.subtitle.text = dateFormat.format(Date(info.lastModified)) + " · " +
                    Formatter.formatFileSize(inflater.context, info.size)
            holder.editBtn.setOnClickListener { onEditClick?.invoke(info) }
            holder.deleteBtn.setOnClickListener { onDeleteClick?.invoke(info) }
            return row
        }

        private class ViewHolder(row: View) {
            val title: CheckedTextView = row.findViewById(R.id.title)
            val subtitle: TextView = row.findViewById(R.id.subtitle)
            val editBtn: ImageButton = row.findViewById(R.id.edit)
            val deleteBtn: ImageButton = row.findViewById(R.id.delete)
        }
    }

    companion object {
        private const val TAG = "AboutChooseDialog"
    }
}
