package myandroidtools.next.feature.about

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.text.format.Formatter
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.edit
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.preference.PreferenceManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import myandroidtools.next.R
import myandroidtools.next.core.data.ComponentBackupManager
import myandroidtools.next.core.data.ComponentBackupManager.BackupFileMeta
import myandroidtools.next.core.data.ComponentBackupManager.Mechanism
import myandroidtools.next.core.ui.dialog.EnsureDialogFragment
import myandroidtools.next.core.ui.theme.UiUtils
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Диалог выбора параметров резервного копирования или файла для восстановления.
 */
class AboutChooseDialogFragment : DialogFragment() {
    private var checkedItems = booleanArrayOf(true, true, true, true)
    private var isOnly3rd = true
    private var type = 0

    private var listView: ListView? = null
    private var progressBar: ProgressBar? = null
    private var emptyView: TextView? = null
    private var filesCountView: TextView? = null
    private var listContainer: View? = null
    private var proAdapter: BackupFileAdapter? = null
    private var okButton: Button? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            savedInstanceState.getBooleanArray(STATE_CHECKED_ITEMS)?.let { saved ->
                if (saved.size == checkedItems.size) {
                    checkedItems = saved
                }
            }
            isOnly3rd = savedInstanceState.getBoolean(STATE_ONLY_3RD, isOnly3rd)
        }

        parentFragmentManager.setFragmentResultListener(
            RESULT_EDIT,
            this
        ) { _, bundle ->
            // После пересоздания фрагмента views ещё не созданы — выходим вместо NPE.
            val currentDialog = dialog ?: return@setFragmentResultListener
            val currentProgress = progressBar ?: return@setFragmentResultListener
            val currentList = listView ?: return@setFragmentResultListener
            currentDialog.show()
            val resultCode = bundle.getInt(KEY_RESULT_CODE, Activity.RESULT_CANCELED)
            if (resultCode != Activity.RESULT_CANCELED) {
                emptyView?.visibility = View.GONE
                currentProgress.visibility = View.VISIBLE
                currentList.visibility = View.INVISIBLE
                if (resultCode == Activity.RESULT_FIRST_USER) {
                    // Файл переименован/удалён/изменён — прежний выбор сбрасываем.
                    proAdapter?.setCheckedPosition(-1)
                    okButton?.isEnabled = false
                }
                loadDataForPro()
            }
        }

        childFragmentManager.setFragmentResultListener(
            REQUEST_DELETE_BACKUP,
            this
        ) { _, bundle ->
            if (!bundle.getBoolean(EnsureDialogFragment.KEY_CONFIRMED, false)) {
                return@setFragmentResultListener
            }
            val filePath = bundle.getString(KEY_DELETE_PATH) ?: return@setFragmentResultListener
            performDeleteBackup(filePath)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBooleanArray(STATE_CHECKED_ITEMS, checkedItems)
        outState.putBoolean(STATE_ONLY_3RD, isOnly3rd)
        if (type == 1 && listView != null) {
            val args = arguments ?: Bundle().also { arguments = it }
            args.putInt(ARG_CHECKED_POS, proAdapter?.checkedPosition ?: -1)
        }
    }

    override fun onDestroyView() {
        if (type == 1 && listView != null) {
            val args = arguments ?: Bundle().also { arguments = it }
            args.putInt(ARG_CHECKED_POS, proAdapter?.checkedPosition ?: -1)
        }
        listView = null
        progressBar = null
        emptyView = null
        filesCountView = null
        listContainer = null
        okButton = null
        super.onDestroyView()
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        type = requireArguments().getInt(ARG_TYPE)
        return if (type == 0) {
            createBackupDialog(savedInstanceState)
        } else {
            createRestoreDialog()
        }
    }

    private fun createBackupDialog(savedInstanceState: Bundle?): Dialog {
        val context = requireContext()
        val isIfw = ComponentBackupManager.activeMechanism(context) == Mechanism.IFW
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        if (savedInstanceState == null) {
            isOnly3rd = prefs.getBoolean(PREF_BACKUP_ONLY_3RD, false)
        }
        if (isIfw && checkedItems.size > 3) {
            checkedItems[3] = false
        }

        val view = layoutInflater.inflate(R.layout.dialog_backup_choose, null)
        val typesContainer = view.findViewById<LinearLayout>(R.id.types_container)
        val typeLabels = resources.getStringArray(R.array.backup_choose)
        val dividerHeight = (1 * resources.displayMetrics.density).toInt().coerceAtLeast(1)
        val dividerColor = UiUtils.getColorFromAttr(context, R.attr.matDividerColor)

        typeLabels.forEachIndexed { index, label ->
            if (index > 0) {
                val divider = View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dividerHeight
                    )
                    setBackgroundColor(dividerColor)
                }
                typesContainer.addView(divider)
            }
            val row = layoutInflater.inflate(R.layout.item_backup_type_option, typesContainer, false)
            val checkBox = row.findViewById<CheckBox>(R.id.checkbox)
            val labelView = row.findViewById<TextView>(R.id.label)
            val isProviderInIfw = isIfw && index == 3
            if (isProviderInIfw) {
                labelView.text = getString(R.string.backup_provider_ifw_unsupported, label)
                checkBox.isChecked = false
                row.isEnabled = false
                row.alpha = 0.5f
            } else {
                labelView.text = label
                checkBox.isChecked = checkedItems.getOrElse(index) { true }
                row.setOnClickListener {
                    val nextChecked = !checkBox.isChecked
                    checkBox.isChecked = nextChecked
                    if (index < checkedItems.size) {
                        checkedItems[index] = nextChecked
                    }
                    updateOkButtonState(isIfw)
                }
            }
            typesContainer.addView(row)
        }

        val only3rdRow = view.findViewById<View>(R.id.only_3rd_row)
        val only3rdSwitch = view.findViewById<SwitchCompat>(R.id.only_3rd_switch)
        only3rdSwitch.isChecked = isOnly3rd
        only3rdRow.setOnClickListener {
            isOnly3rd = !isOnly3rd
            only3rdSwitch.isChecked = isOnly3rd
            prefs.edit { putBoolean(PREF_BACKUP_ONLY_3RD, isOnly3rd) }
        }

        val alertDialog = AlertDialog.Builder(context)
            .setTitle(R.string.backup)
            .setView(view)
            .setPositiveButton(R.string.ok) { _, _ ->
                val result = Bundle().apply {
                    putBooleanArray("checkedItems", checkedItems.copyOf())
                    putBoolean("isOnly3rd", isOnly3rd)
                }
                parentFragmentManager.setFragmentResult("backup", result)
                dismiss()
            }
            .setNegativeButton(R.string.cancel) { _, _ -> dismiss() }
            .create()

        alertDialog.setOnShowListener { d ->
            okButton = (d as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE)
            updateOkButtonState(isIfw)
        }
        return alertDialog
    }

    /** Кнопка «ОК» активна, только если отмечен хотя бы один поддерживаемый тип компонентов. */
    private fun updateOkButtonState(isIfw: Boolean) {
        val enabled = checkedItems.withIndex().any { (idx, checked) ->
            checked && !(isIfw && idx == 3)
        }
        okButton?.isEnabled = enabled
    }

    private fun createRestoreDialog(): Dialog {
        val context = requireContext()
        val isIfw = ComponentBackupManager.activeMechanism(context) == Mechanism.IFW
        val view = layoutInflater.inflate(R.layout.dialog_restore_view, null)
        val disableBtn = view.findViewById<RadioButton>(R.id.disable)
        val enableBtn = view.findViewById<RadioButton>(R.id.enable)
        val modeHint = view.findViewById<TextView>(R.id.mode_hint)
        disableBtn.isChecked = true
        if (isIfw) {
            disableBtn.setText(R.string.backup_action_block)
            enableBtn.setText(R.string.backup_action_unblock)
            modeHint.setText(R.string.restore_mode_hint_ifw)
        } else {
            disableBtn.setText(R.string.disable)
            enableBtn.setText(R.string.enable)
            modeHint.setText(R.string.restore_mode_hint)
        }

        listView = view.findViewById<ListView>(R.id.listview).apply {
            choiceMode = ListView.CHOICE_MODE_SINGLE
            onItemClickListener = AdapterView.OnItemClickListener { _, _, position, _ ->
                proAdapter?.setCheckedPosition(position)
                okButton?.isEnabled = true
            }
        }
        progressBar = view.findViewById(R.id.progress_bar)
        emptyView = view.findViewById(R.id.empty_view)
        filesCountView = view.findViewById(R.id.files_count)
        listContainer = view.findViewById(R.id.list_container)

        loadDataForPro()

        val alertDialog = AlertDialog.Builder(context)
            .setTitle(R.string.restore)
            .setView(view)
            .setPositiveButton(R.string.ok, null)
            .setNegativeButton(R.string.cancel, null)
            .create()

        alertDialog.setOnShowListener { shown ->
            val button = (shown as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE)
            okButton = button
            button.isEnabled = (proAdapter?.checkedPosition ?: -1) >= 0
            button.setOnClickListener {
                val adapter = proAdapter
                val currentList = listView
                if (currentList != null && adapter != null) {
                    val position = adapter.checkedPosition
                    if (position in 0 until adapter.count) {
                        val info = adapter.getItem(position)
                        val result = Bundle().apply {
                            putInt("checkedItem", if (disableBtn.isChecked) 0 else 1)
                            putString("path", info.path)
                        }
                        parentFragmentManager.setFragmentResult("restore", result)
                        shown.dismiss()
                        return@setOnClickListener
                    }
                }
                Toast.makeText(
                    requireContext(),
                    R.string.backup_select_first,
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        return alertDialog
    }

    private fun loadDataForPro() {
        lifecycleScope.launch {
            try {
                val mechanism = ComponentBackupManager.activeMechanism(requireContext())
                val files = withContext(Dispatchers.IO) {
                    ComponentBackupManager.listBackupFiles(mechanism)
                }
                if (!isAdded) return@launch
                progressBar?.visibility = View.GONE
                listView?.visibility = View.VISIBLE
                initListviewForPro(files)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "loadBackupFiles error", e)
                if (isAdded) {
                    progressBar?.visibility = View.GONE
                    listView?.visibility = View.GONE
                    emptyView?.visibility = View.VISIBLE
                    filesCountView?.visibility = View.GONE
                    okButton?.isEnabled = false
                    updateListContainerHeight()
                    Toast.makeText(
                        requireContext(),
                        R.string.operation_failed,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private fun initListviewForPro(files: List<BackupFileMeta>) {
        val currentList = listView ?: return
        val adapter = BackupFileAdapter(requireContext(), files).apply {
            onEditClick = { info -> editBackupFile(info) }
            onDeleteClick = { info -> confirmDeleteBackupFile(info) }
        }
        proAdapter = adapter
        currentList.adapter = adapter
        updateFilesMetaUi(files.size)
        updateListContainerHeight()

        if (files.isEmpty()) {
            okButton?.isEnabled = false
            return
        }
        val pos = arguments?.getInt(ARG_CHECKED_POS, -1) ?: -1
        if (pos in 0 until adapter.count) {
            adapter.setCheckedPosition(pos)
            okButton?.isEnabled = true
        } else {
            okButton?.isEnabled = false
        }
    }

    private fun updateFilesMetaUi(count: Int) {
        if (count == 0) {
            emptyView?.visibility = View.VISIBLE
            listView?.visibility = View.GONE
            filesCountView?.visibility = View.GONE
        } else {
            emptyView?.visibility = View.GONE
            listView?.visibility = View.VISIBLE
            filesCountView?.apply {
                text = getString(R.string.backup_files_count, count)
                visibility = View.VISIBLE
            }
        }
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
            if (!isAdded || listContainer == null || listView == null) return@post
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

    private fun editBackupFile(info: BackupFileMeta) {
        val currentDialog = dialog ?: return
        currentDialog.hide()

        val fragment: Fragment = BackupEditFragment().apply {
            arguments = Bundle().apply {
                putString("path", info.path)
            }
        }
        requireActivity().supportFragmentManager
            .beginTransaction()
            .replace(R.id.content, fragment)
            .addToBackStack(null)
            .commit()
    }

    private fun confirmDeleteBackupFile(info: BackupFileMeta) {
        if (childFragmentManager.findFragmentByTag(REQUEST_DELETE_BACKUP) != null) return
        val payload = Bundle().apply {
            putString(KEY_DELETE_PATH, info.path)
        }
        EnsureDialogFragment.newInstance(
            title = getString(R.string.backup_delete_confirm_title),
            message = getString(R.string.backup_delete_confirm_message, info.name),
            requestKey = REQUEST_DELETE_BACKUP,
            positiveButtonRes = R.string.delete,
            isDanger = true,
            payload = payload
        ).show(childFragmentManager, REQUEST_DELETE_BACKUP)
    }

    private fun performDeleteBackup(filePath: String) {
        lifecycleScope.launch {
            try {
                val deleted = withContext(Dispatchers.IO) {
                    val file = File(filePath)
                    file.exists() && file.delete()
                }
                if (!isAdded) return@launch
                val adapter = proAdapter
                if (deleted && adapter != null) {
                    adapter.removeByPath(filePath)
                    okButton?.isEnabled = false
                    updateFilesMetaUi(adapter.count)
                    updateListContainerHeight()
                    Toast.makeText(
                        requireContext(),
                        R.string.backup_file_deleted,
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    Toast.makeText(
                        requireContext(),
                        R.string.backup_delete_failed,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "deleteBackupFile error", e)
                if (isAdded) {
                    Toast.makeText(
                        requireContext(),
                        R.string.backup_delete_failed,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private class BackupFileAdapter(
        context: Context,
        files: List<BackupFileMeta>
    ) : BaseAdapter() {
        private val inflater = LayoutInflater.from(context)
        private val dateFormat = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
        private val items = ArrayList(files)

        var onEditClick: ((BackupFileMeta) -> Unit)? = null
        var onDeleteClick: ((BackupFileMeta) -> Unit)? = null

        /** Позиция выбранного файла — единственный источник истины для выбора. */
        var checkedPosition = -1
            private set

        fun setCheckedPosition(position: Int) {
            checkedPosition = position
            notifyDataSetChanged()
        }

        fun removeByPath(filePath: String) {
            val idx = items.indexOfFirst { it.path == filePath }
            if (idx >= 0) {
                items.removeAt(idx)
                checkedPosition = -1
                notifyDataSetChanged()
            }
        }

        override fun getCount(): Int = items.size

        override fun getItem(position: Int): BackupFileMeta = items[position]

        override fun getItemId(position: Int): Long = position.toLong()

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
            val isChecked = position == checkedPosition
            holder.title.text = info.name
            holder.radio.isChecked = isChecked
            holder.subtitle.text = inflater.context.getString(
                R.string.backup_file_meta_format,
                dateFormat.format(Date(info.lastModified)),
                Formatter.formatShortFileSize(inflater.context, info.size),
                info.count
            )
            holder.editBtn.setOnClickListener { onEditClick?.invoke(info) }
            holder.deleteBtn.setOnClickListener { onDeleteClick?.invoke(info) }
            return row
        }

        private class ViewHolder(row: View) {
            val radio: RadioButton = row.findViewById(R.id.radio)
            val title: TextView = row.findViewById(R.id.title)
            val subtitle: TextView = row.findViewById(R.id.subtitle)
            val editBtn: ImageButton = row.findViewById(R.id.edit)
            val deleteBtn: ImageButton = row.findViewById(R.id.delete)
        }
    }

    companion object {
        private const val TAG = "AboutChooseDialog"
        private const val ARG_TYPE = "type"
        private const val ARG_CHECKED_POS = "checkedPos"
        private const val STATE_CHECKED_ITEMS = "state_checked_items"
        private const val STATE_ONLY_3RD = "state_only_3rd"
        private const val PREF_BACKUP_ONLY_3RD = "backupOnly3rd"
        private const val RESULT_EDIT = "edit_result"
        private const val KEY_RESULT_CODE = "resultCode"
        private const val REQUEST_DELETE_BACKUP = "delete_backup_confirm"
        private const val KEY_DELETE_PATH = "delete_path"
    }
}
