package myandroidtools.next.feature.data

import android.app.Dialog
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.text.InputType
import android.text.format.Formatter
import android.util.Base64
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import myandroidtools.next.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import myandroidtools.next.core.data.DataFileHelper

/**
 * Диалог добавления, редактирования или клонирования строки таблицы SQLite.
 * Выполняет чтение схемы и запись изменений на `Dispatchers.IO`,
 * возвращая результат через Fragment Result API.
 */
class TableEditDialogFragment : DialogFragment() {
    private data class ColumnSchema(
        val name: String,
        val type: String,
        val isPrimaryKey: Boolean
    )

    private class FieldBinding(
        val schema: ColumnSchema,
        val isBlob: Boolean,
        val wasNull: Boolean,
        val initialRawValue: String?,
        val input: EditText?
    )

    private var rawTableName: String = ""
    private var tableSqlId: String = ""
    private var requestKey: String = ""
    private var queryStatement: String? = null
    private var row: Int = -1
    private var page: Int = 1
    private var isAddMode: Boolean = false
    private var isCloneMode: Boolean = false
    private var valueList: ArrayList<String?>? = null
    private val fieldBindings = ArrayList<FieldBinding>()
    private var isSaving = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val args = requireArguments()
        requestKey = args.getString(KEY_REQUEST_KEY).orEmpty()
        rawTableName = args.getString("table_name").orEmpty()
        tableSqlId = DataFileHelper.quoteSqlId(rawTableName)
        row = args.getInt("row", -1)
        page = args.getInt("page", 1)
        isCloneMode = args.getBoolean("isClone", false)
        isAddMode = row < 0
        queryStatement = args.getString("query_statement")
        valueList = args.getStringArrayList("value")
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val ctx = requireContext()
        val rootView = LayoutInflater.from(ctx).inflate(R.layout.dialog_table_edit, null, false)
        val progressArea = rootView.findViewById<View>(R.id.progress_area)
        val scrollContent = rootView.findViewById<View>(R.id.scroll_content)
        val content = rootView.findViewById<LinearLayout>(R.id.content)

        val titleResOrText = when {
            isAddMode -> getString(R.string.db_add_row_title)
            isCloneMode -> getString(R.string.clone_record)
            else -> getString(R.string.db_row_title, row)
        }

        val dialog = AlertDialog.Builder(ctx)
            .setTitle(titleResOrText)
            .setView(rootView)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save, null)
            .create()

        dialog.setOnShowListener {
            dialog.window?.clearFlags(
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
            )
            val saveBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            saveBtn?.isEnabled = false
            saveBtn?.setOnClickListener {
                if (!isSaving) {
                    performSave(dialog, saveBtn)
                }
            }
            loadSchemaAndBuildFields(progressArea, scrollContent, content, saveBtn)
        }

        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        return dialog
    }

    private fun loadSchemaAndBuildFields(
        progressArea: View,
        scrollContent: View,
        content: LinearLayout,
        saveBtn: View?
    ) {
        val appContext = requireContext().applicationContext
        val sqlTable = tableSqlId
        lifecycleScope.launch {
            try {
                val prepared = withContext(Dispatchers.IO) {
                    val columns = ArrayList<ColumnSchema>()
                    SQLiteDatabase.openDatabase(
                        DataFileHelper.getTempDBPath(appContext),
                        null,
                        SQLiteDatabase.OPEN_READONLY
                    ).use { db ->
                        db.rawQuery("PRAGMA table_info($sqlTable)", null).use { cursor ->
                            val nameIdx = cursor.getColumnIndexOrThrow("name")
                            val typeIdx = cursor.getColumnIndexOrThrow("type")
                            val pkIdx = cursor.getColumnIndexOrThrow("pk")
                            while (cursor.moveToNext()) {
                                columns.add(
                                    ColumnSchema(
                                        name = cursor.getString(nameIdx).orEmpty(),
                                        type = cursor.getString(typeIdx).orEmpty(),
                                        isPrimaryKey = cursor.getInt(pkIdx) > 0
                                    )
                                )
                            }
                        }
                    }

                    val bitmaps = HashMap<Int, Bitmap>()
                    val byteCounts = HashMap<Int, Int>()
                    if (!isAddMode) {
                        for (i in columns.indices) {
                            if ("blob".equals(columns[i].type, ignoreCase = true)) {
                                val encodeStr = getInitialValue(i)
                                if (!encodeStr.isNullOrEmpty()) {
                                    try {
                                        val bytes = Base64.decode(encodeStr, Base64.DEFAULT)
                                        byteCounts[i] = bytes.size
                                        if (isSupportedImage(bytes)) {
                                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                                                ?.let { bitmaps[i] = it }
                                        }
                                    } catch (_: IllegalArgumentException) {
                                        // Некорректный Base64 — показываем как текст без падения
                                    }
                                }
                            }
                        }
                    }
                    Triple(columns, bitmaps, byteCounts)
                }

                if (!isAdded) return@launch
                val inflater = LayoutInflater.from(requireContext())
                fieldBindings.clear()
                content.removeAllViews()

                val (columns, bitmaps, byteCounts) = prepared
                var firstEditableInput: EditText? = null
                columns.forEachIndexed { index, schema ->
                    val card = inflater.inflate(R.layout.item_table_edit_field, content, false)
                    val colNameView = card.findViewById<TextView>(R.id.col_name)
                    val pkBadge = card.findViewById<TextView>(R.id.pk_badge)
                    val colTypeView = card.findViewById<TextView>(R.id.col_type)
                    val colInput = card.findViewById<EditText>(R.id.col_input)
                    val blobText = card.findViewById<TextView>(R.id.blob_text)
                    val blobImage = card.findViewById<ImageView>(R.id.blob_image)

                    colNameView.text = schema.name
                    if (schema.isPrimaryKey) {
                        pkBadge.visibility = View.VISIBLE
                    }
                    if (schema.type.isNotEmpty()) {
                        colTypeView.text = schema.type.uppercase(Locale.getDefault())
                    } else {
                        colTypeView.visibility = View.GONE
                    }

                    val isBlob = "blob".equals(schema.type, ignoreCase = true)
                    val rawVal = if (isAddMode) null else getInitialValue(index)
                    val wasNull = !isAddMode && rawVal == null

                    if (isBlob) {
                        if (isAddMode) {
                            blobText.visibility = View.VISIBLE
                            blobText.text = getString(R.string.db_blob_add_hint)
                        } else {
                            val bmp = bitmaps[index]
                            if (bmp != null) {
                                blobImage.visibility = View.VISIBLE
                                blobImage.setImageBitmap(bmp)
                            } else {
                                blobText.visibility = View.VISIBLE
                                blobText.text = if (rawVal.isNullOrEmpty()) {
                                    "NULL"
                                } else {
                                    val sizeLabel = Formatter.formatShortFileSize(
                                        requireContext(),
                                        (byteCounts[index] ?: 0).toLong()
                                    )
                                    getString(R.string.db_blob_binary, sizeLabel)
                                }
                            }
                        }
                        fieldBindings.add(
                            FieldBinding(
                                schema = schema,
                                isBlob = true,
                                wasNull = wasNull,
                                initialRawValue = rawVal,
                                input = null
                            )
                        )
                    } else {
                        colInput.visibility = View.VISIBLE
                        configureInputType(schema.type, colInput)
                        if (!isAddMode) {
                            if (rawVal == null) {
                                colInput.hint = "NULL"
                            } else {
                                colInput.setText(rawVal)
                            }
                        } else {
                            colInput.hint = getString(R.string.spref_value_hint)
                        }
                        val readOnlyPk = !isAddMode && !isCloneMode && schema.isPrimaryKey
                        if (readOnlyPk) {
                            colInput.isEnabled = false
                            colInput.alpha = 0.65f
                        } else if (firstEditableInput == null) {
                            firstEditableInput = colInput
                        }
                        fieldBindings.add(
                            FieldBinding(
                                schema = schema,
                                isBlob = false,
                                wasNull = wasNull,
                                initialRawValue = rawVal,
                                input = colInput
                            )
                        )
                    }
                    content.addView(card)
                }

                progressArea.visibility = View.GONE
                scrollContent.visibility = View.VISIBLE
                saveBtn?.isEnabled = true

                if (isAddMode) {
                    firstEditableInput?.let { input ->
                        input.requestFocus()
                        input.post {
                            if (!isAdded) return@post
                            val imm = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE)
                                as? InputMethodManager
                            imm?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Load table schema failed", e)
                if (isAdded) {
                    Toast.makeText(
                        requireContext(),
                        e.message ?: getString(R.string.spref_load_failed),
                        Toast.LENGTH_SHORT
                    ).show()
                    dismissAllowingStateLoss()
                }
            }
        }
    }

    private fun performSave(dialog: AlertDialog, saveBtn: View) {
        if (fieldBindings.isEmpty()) {
            dialog.dismiss()
            return
        }
        isSaving = true
        saveBtn.isEnabled = false

        val valuesOut = ArrayList<String?>(fieldBindings.size)
        val cv = ContentValues()
        val oldValuesSnapshot = valueList?.toList()

        for (binding in fieldBindings) {
            val isIgnoreOnEdit = !isAddMode && !isCloneMode && binding.schema.isPrimaryKey
            if (binding.isBlob) {
                val raw = if (isAddMode) null else binding.initialRawValue
                valuesOut.add(raw)
                if (!isIgnoreOnEdit) {
                    if (!raw.isNullOrEmpty()) {
                        try {
                            cv.put(binding.schema.name, Base64.decode(raw, Base64.DEFAULT))
                        } catch (_: IllegalArgumentException) {
                            cv.putNull(binding.schema.name)
                        }
                    } else {
                        cv.putNull(binding.schema.name)
                    }
                }
            } else {
                val entered = binding.input?.text?.toString().orEmpty()
                val preserveNull = binding.wasNull && entered.isEmpty()
                val leaveAutoPk = (isAddMode || isCloneMode) && binding.schema.isPrimaryKey && entered.isEmpty()
                val outVal: String? = if (preserveNull) null else entered
                valuesOut.add(outVal)

                if (!isIgnoreOnEdit && !leaveAutoPk) {
                    if (preserveNull) {
                        cv.putNull(binding.schema.name)
                    } else {
                        cv.put(binding.schema.name, entered)
                    }
                }
            }
        }

        val appContext = requireContext().applicationContext
        val sqlTable = tableSqlId
        val snapshotBindings = fieldBindings.toList()

        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    SQLiteDatabase.openDatabase(
                        DataFileHelper.getTempDBPath(appContext),
                        null,
                        SQLiteDatabase.OPEN_READWRITE
                    ).use { db ->
                        if (isAddMode || isCloneMode) {
                            db.insertOrThrow(sqlTable, null, cv)
                        } else {
                            if (cv.size() == 0) return@use
                            updateRow(db, sqlTable, cv, snapshotBindings, oldValuesSnapshot)
                        }
                    }
                }

                if (!isAdded) return@launch
                val resultBundle = Bundle().apply {
                    putString(KEY_ACTION, if (isAddMode || isCloneMode) ACTION_ADD else ACTION_EDIT)
                    putInt(KEY_ROW, row)
                    putStringArrayList(KEY_VALUES, valuesOut)
                }
                parentFragmentManager.setFragmentResult(requestKey, resultBundle)
                dialog.dismiss()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Save row failed", e)
                isSaving = false
                if (isAdded) {
                    saveBtn.isEnabled = true
                    Toast.makeText(
                        requireContext(),
                        e.message ?: getString(R.string.spref_save_failed),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun updateRow(
        db: SQLiteDatabase,
        sqlTable: String,
        cv: ContentValues,
        bindings: List<FieldBinding>,
        oldValues: List<String?>?
    ) {
        val rowidWhere = StringBuilder("rowid = (SELECT rowid FROM ").append(sqlTable)
        if (!queryStatement.isNullOrEmpty()) {
            rowidWhere.append(" WHERE ").append(queryStatement)
        }
        val offset = ((page - 1) * TableSingleFragment.NUM_PER_PAGE + row - 1).coerceAtLeast(0)
        rowidWhere.append(" LIMIT 1 OFFSET ").append(offset).append(")")

        try {
            db.update(sqlTable, cv, rowidWhere.toString(), null)
        } catch (e: Exception) {
            // Fallback для таблиц WITHOUT ROWID: обновляем по первичному ключу
            val pkWhereParts = ArrayList<String>()
            val pkArgs = ArrayList<String>()
            bindings.forEachIndexed { idx, b ->
                if (b.schema.isPrimaryKey) {
                    val colId = DataFileHelper.quoteSqlId(b.schema.name)
                    val oldVal = oldValues?.getOrNull(idx)
                    if (oldVal == null) {
                        pkWhereParts.add("$colId IS NULL")
                    } else {
                        pkWhereParts.add("$colId = ?")
                        pkArgs.add(oldVal)
                    }
                }
            }
            if (pkWhereParts.isEmpty()) throw e
            db.update(sqlTable, cv, pkWhereParts.joinToString(" AND "), pkArgs.toTypedArray())
        }
    }

    private fun getInitialValue(index: Int): String? {
        val list = valueList ?: return null
        if (index < 0 || index >= list.size) return null
        return list[index]
    }

    private fun configureInputType(type: String, editText: EditText) {
        when (type.lowercase(Locale.getDefault())) {
            "integer", "numeric", "int" -> {
                editText.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
            }
            "real", "float", "double" -> {
                editText.inputType =
                    InputType.TYPE_CLASS_NUMBER or
                        InputType.TYPE_NUMBER_FLAG_SIGNED or
                        InputType.TYPE_NUMBER_FLAG_DECIMAL
            }
            else -> {
                editText.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            }
        }
    }

    private fun isSupportedImage(bytes: ByteArray): Boolean {
        val len = bytes.size
        if (len >= 4 &&
            bytes[0].toInt() == -1 &&
            bytes[1].toInt() == -40 &&
            bytes[len - 2].toInt() == -1 &&
            bytes[len - 1].toInt() == -39
        ) {
            return true
        }
        return len >= 8 &&
            bytes[0].toInt() == -119 &&
            bytes[1].toInt() == 80 &&
            bytes[2].toInt() == 78 &&
            bytes[3].toInt() == 71 &&
            bytes[4].toInt() == 13 &&
            bytes[5].toInt() == 10 &&
            bytes[6].toInt() == 26 &&
            bytes[7].toInt() == 10
    }

    companion object {
        private const val TAG = "TableEditDialog"
        const val KEY_REQUEST_KEY = "request_key"
        const val KEY_ACTION = "action"
        const val KEY_ROW = "row"
        const val KEY_VALUES = "values"
        const val ACTION_ADD = "add"
        const val ACTION_EDIT = "edit"

        fun newAddInstance(requestKey: String, tableName: String): TableEditDialogFragment {
            val args = Bundle().apply {
                putString(KEY_REQUEST_KEY, requestKey)
                putString("table_name", tableName)
            }
            return TableEditDialogFragment().apply { arguments = args }
        }

        fun newEditInstance(
            requestKey: String,
            tableName: String,
            row: Int,
            page: Int,
            isClone: Boolean,
            queryStatement: String?,
            values: ArrayList<String?>?
        ): TableEditDialogFragment {
            val args = Bundle().apply {
                putString(KEY_REQUEST_KEY, requestKey)
                putString("table_name", tableName)
                putInt("row", row)
                putInt("page", page)
                putBoolean("isClone", isClone)
                putString("query_statement", queryStatement)
                putStringArrayList("value", values)
            }
            return TableEditDialogFragment().apply { arguments = args }
        }
    }
}
