package cn.wq.myandroidtoolspro.recyclerview.fragment.current

import android.app.Dialog
import android.content.DialogInterface
import android.os.Bundle
import android.widget.NumberPicker
import androidx.appcompat.app.AlertDialog
import androidx.core.content.edit
import androidx.fragment.app.DialogFragment
import androidx.preference.PreferenceManager
import cn.wq.myandroidtoolspro.R

/**
 * Created by wangqi on 2017/7/14.
 */
class NumberPickerDialog : DialogFragment() {
    private var picker: NumberPicker? = null

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(requireContext())
        val currentNum =
            sharedPreferences.getInt("current_fragment_interval", DEFAUT_VALUE * 100) / 100

        val view = getLayoutInflater().inflate(R.layout.dialog_num_picker, null)
        picker = view.findViewById(R.id.picker)
        picker!!.setMinValue(MIN_VALUE)
        picker!!.setMaxValue(MAX_VALUE)
        picker!!.value = currentNum

        return AlertDialog.Builder(requireContext())
            .setView(view)
            .setTitle(R.string.current_fragment_time_title)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(
                R.string.ok
            ) { dialog: DialogInterface?, which: Int ->
                val value: Int = picker!!.value * 100
                sharedPreferences.edit {
                    putInt("current_fragment_interval", value)
                }

                val result = Bundle()
                result.putInt("num", value)
                getParentFragmentManager().setFragmentResult("num_picker", result)
            }.show()
    }

    companion object {
        const val MIN_VALUE: Int = 5
        const val MAX_VALUE: Int = 30
        const val DEFAUT_VALUE: Int = 15
    }
}
