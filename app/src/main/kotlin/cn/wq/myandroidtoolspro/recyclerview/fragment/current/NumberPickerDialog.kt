package cn.wq.myandroidtoolspro.recyclerview.fragment.current

import android.app.Dialog
import android.os.Bundle
import android.widget.NumberPicker
import androidx.appcompat.app.AlertDialog
import androidx.core.content.edit
import androidx.fragment.app.DialogFragment
import androidx.preference.PreferenceManager
import cn.wq.myandroidtoolspro.R

class NumberPickerDialog : DialogFragment() {
    private var picker: NumberPicker? = null

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(requireContext())
        val currentNum =
            (sharedPreferences.getInt("current_fragment_interval", DEFAULT_VALUE * 100) / 100)
                .coerceIn(MIN_VALUE, MAX_VALUE)

        val view = layoutInflater.inflate(R.layout.dialog_num_picker, null)
        val numberPicker = view.findViewById<NumberPicker>(R.id.picker).apply {
            minValue = MIN_VALUE
            maxValue = MAX_VALUE
            value = currentNum
            wrapSelectorWheel = false
        }
        picker = numberPicker

        return AlertDialog.Builder(requireContext())
            .setView(view)
            .setTitle(R.string.current_fragment_time_title)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.ok) { _, _ ->
                val picked = picker?.value ?: currentNum
                val value = picked * 100
                sharedPreferences.edit {
                    putInt("current_fragment_interval", value)
                }
                val result = Bundle().apply {
                    putInt("num", value)
                }
                parentFragmentManager.setFragmentResult("num_picker", result)
            }
            .create()
    }

    override fun onDestroyView() {
        picker = null
        super.onDestroyView()
    }

    companion object {
        const val MIN_VALUE: Int = 5
        const val MAX_VALUE: Int = 30
        const val DEFAULT_VALUE: Int = 15
    }
}
