package myandroidtools.next.feature.data

import android.app.Dialog
import android.database.DatabaseUtils
import android.os.Bundle
import android.view.LayoutInflater
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Spinner
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import myandroidtools.next.R
import myandroidtools.next.core.data.DataFileHelper

/**
 * Диалог построения условия фильтрации (WHERE) для таблицы SQLite.
 */
class TableQueryDialogFragment : DialogFragment() {
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val ctx = requireContext()
        val args = requireArguments()
        val requestKey = args.getString(KEY_REQUEST_KEY).orEmpty()
        val fieldNames = args.getStringArray("fields") ?: emptyArray()
        val initialFieldPos = args.getInt(KEY_FIELD_POS, 0)
        val initialOpPos = args.getInt(KEY_OPERATION_POS, 0)
        val initialQueryValue = args.getString(KEY_QUERY_VALUE)
        val hasActiveFilter = args.getBoolean(KEY_HAS_ACTIVE_FILTER, false)

        val rootView = LayoutInflater.from(ctx).inflate(R.layout.dialog_table_query, null, false)
        val fieldsSpinner = rootView.findViewById<Spinner>(R.id.fields)
        val operationsSpinner = rootView.findViewById<Spinner>(R.id.operation)
        val editText = rootView.findViewById<EditText>(R.id.value)

        val nameAdapter = ArrayAdapter(
            ctx,
            R.layout.item_spinner_obsidian,
            fieldNames.map { it.orEmpty() }
        )
        nameAdapter.setDropDownViewResource(R.layout.item_spinner_obsidian)
        fieldsSpinner.adapter = nameAdapter
        if (fieldNames.isNotEmpty()) {
            fieldsSpinner.setSelection(initialFieldPos.coerceIn(0, fieldNames.lastIndex))
        }

        val operations = resources.getStringArray(R.array.query_operation)
        val operationAdapter = ArrayAdapter(ctx, R.layout.item_spinner_obsidian, operations)
        operationAdapter.setDropDownViewResource(R.layout.item_spinner_obsidian)
        operationsSpinner.adapter = operationAdapter
        if (operations.isNotEmpty()) {
            operationsSpinner.setSelection(initialOpPos.coerceIn(0, operations.lastIndex))
        }

        if (!initialQueryValue.isNullOrEmpty()) {
            editText.setText(initialQueryValue)
            editText.setSelection(initialQueryValue.length)
        }

        val builder = AlertDialog.Builder(ctx)
            .setTitle(R.string.query)
            .setView(rootView)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.ok) { _, _ ->
                if (fieldNames.isEmpty()) return@setPositiveButton
                val selectedField = fieldNames[fieldsSpinner.selectedItemPosition].orEmpty()
                val opIndex = operationsSpinner.selectedItemPosition
                val rawValue = editText.text.toString()

                val sqlStatement = buildSafeWhereClause(selectedField, opIndex, rawValue)
                val result = Bundle().apply {
                    putBoolean(KEY_RESET, false)
                    putInt(KEY_FIELD_POS, fieldsSpinner.selectedItemPosition)
                    putInt(KEY_OPERATION_POS, opIndex)
                    putString(KEY_QUERY_VALUE, rawValue)
                    putString(KEY_QUERY_STATEMENT, sqlStatement)
                }
                parentFragmentManager.setFragmentResult(requestKey, result)
            }

        if (hasActiveFilter) {
            builder.setNeutralButton(R.string.db_query_reset) { _, _ ->
                val result = Bundle().apply { putBoolean(KEY_RESET, true) }
                parentFragmentManager.setFragmentResult(requestKey, result)
            }
        }

        val dialog = builder.create()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        return dialog
    }

    private fun buildSafeWhereClause(fieldName: String, opIndex: Int, rawValue: String): String {
        val quotedCol = DataFileHelper.quoteSqlId(fieldName)
        if (opIndex == 0) {
            val escapedLike = rawValue
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_")
            val sqlLiteral = DatabaseUtils.sqlEscapeString(escapedLike)
            return "$quotedCol LIKE ('%' || $sqlLiteral || '%') ESCAPE '\\'"
        }
        val sqlOp = when (opIndex) {
            1 -> "="
            2 -> ">"
            3 -> ">="
            4 -> "<"
            5 -> "<="
            else -> "="
        }
        return "$quotedCol $sqlOp ${DatabaseUtils.sqlEscapeString(rawValue)}"
    }

    companion object {
        private const val KEY_REQUEST_KEY = "request_key"
        const val KEY_FIELD_POS = "field_pos"
        const val KEY_OPERATION_POS = "operation_pos"
        const val KEY_QUERY_VALUE = "query_value"
        const val KEY_QUERY_STATEMENT = "query_statement"
        const val KEY_RESET = "reset"
        private const val KEY_HAS_ACTIVE_FILTER = "has_active_filter"

        fun newInstance(
            requestKey: String,
            fields: Array<String?>,
            fieldPos: Int,
            operationPos: Int,
            queryValue: String?,
            hasActiveFilter: Boolean
        ): TableQueryDialogFragment {
            val args = Bundle().apply {
                putString(KEY_REQUEST_KEY, requestKey)
                putStringArray("fields", fields)
                putInt(KEY_FIELD_POS, fieldPos)
                putInt(KEY_OPERATION_POS, operationPos)
                putString(KEY_QUERY_VALUE, queryValue)
                putBoolean(KEY_HAS_ACTIVE_FILTER, hasActiveFilter)
            }
            return TableQueryDialogFragment().apply { arguments = args }
        }
    }
}
