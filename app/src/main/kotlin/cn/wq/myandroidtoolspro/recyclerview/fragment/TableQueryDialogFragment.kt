package cn.wq.myandroidtoolspro.recyclerview.fragment

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Spinner
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import cn.wq.myandroidtoolspro.R
import java.util.Objects

/**
 * Created by wangqi on 2017/8/18.
 * db single table search condition dialog
 */
class TableQueryDialogFragment : DialogFragment(), View.OnClickListener {
    private var fields: Spinner? = null
    private var operations: Spinner? = null
    private var editText: EditText? = null

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        Objects.requireNonNull<Dialog?>(dialog).setTitle(R.string.query)
        val args = arguments

        val rootView = inflater.inflate(
            R.layout.dialog_table_query,
            container, false
        )
        fields = rootView.findViewById(R.id.fields)
        val nameAdapter: ArrayAdapter<String?> = ArrayAdapter<String?>(
            requireContext(), android.R.layout.simple_spinner_item,
            requireArguments().getStringArray("fields") ?: emptyArray<String>()
        )
        nameAdapter
            .setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        fields!!.setAdapter(nameAdapter)
        fields!!.setSelection(Objects.requireNonNull<Bundle?>(args).getInt("field_pos"))

        operations = rootView.findViewById(R.id.operation)
        val operationAdapter = ArrayAdapter(
            requireActivity(), android.R.layout.simple_spinner_item,
            resources.getStringArray(R.array.query_operation)
        )
        operationAdapter
            .setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        operations!!.setAdapter(operationAdapter)
        operations!!.setSelection(args!!.getInt("operation_pos"))

        editText = rootView.findViewById(R.id.value)
        val query_value = args.getString("query_value")
        editText!!.setText(query_value)
        if (query_value != null) {
            editText!!.setSelection(query_value.length)
        }

        rootView.findViewById<View?>(R.id.cancel).setOnClickListener(this)
        rootView.findViewById<View?>(R.id.ok).setOnClickListener(this)
        return rootView
    }

    override fun onStart() {
        super.onStart()
        Objects.requireNonNull<Dialog?>(dialog).window!!.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
        )
    }

    override fun onClick(view: View) {
        when (view.id) {
            R.id.cancel -> dismiss()
            R.id.ok -> {
                val intent = Intent()
                intent.putExtra("field_pos", fields!!.selectedItemPosition)
                intent.putExtra(
                    "operation_pos",
                    operations!!.selectedItemPosition
                )
                intent.putExtra("query_value", editText!!.getText().toString())

                val sb = StringBuilder()
                sb.append(fields!!.getSelectedItem())
                // operation:contains
                if (operations!!.selectedItemPosition == 0) {
                    sb.append(" LIKE '%")
                    sb.append(editText!!.getText().toString())
                    sb.append("%'")
                } else {
                    sb.append(" ")
                    sb.append(operations!!.getSelectedItem())
                    sb.append(" '")
                    sb.append(editText!!.getText().toString())
                    sb.append("'")
                }

                intent.putExtra("query_statement", sb.toString())
                Objects.requireNonNull<Fragment?>(targetFragment).onActivityResult(
                    getTargetRequestCode(),
                    Activity.RESULT_OK, intent
                )
                dismiss()
            }

            else -> {}
        }
    }
}
