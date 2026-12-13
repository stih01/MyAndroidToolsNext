package cn.wq.myandroidtoolspro.recyclerview.fragment

import android.app.Dialog
import android.os.Bundle
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import cn.wq.myandroidtoolspro.R
import cn.wq.myandroidtoolspro.helper.Utils

/**
 * Диалог подтверждения деструктивного или важного действия.
 * Возвращает результат через Fragment Result API (`requestKey`).
 */
class EnsureDialogFragment : DialogFragment() {
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val args = requireArguments()
        val requestKey = args.getString(KEY_REQUEST_KEY) ?: DEFAULT_REQUEST_KEY
        val positiveRes = args.getInt(KEY_POSITIVE_RES, R.string.ok)
        val isDanger = args.getBoolean(KEY_IS_DANGER, false)
        val payload = args.getBundle(KEY_PAYLOAD)

        val builder = AlertDialog.Builder(requireContext())
            .setTitle(args.getString(KEY_TITLE))
            .setMessage(args.getString(KEY_MESSAGE))
            .setPositiveButton(positiveRes) { _, _ ->
                val result = Bundle().apply {
                    putBoolean(KEY_CONFIRMED, true)
                    if (payload != null) putAll(payload)
                }
                parentFragmentManager.setFragmentResult(requestKey, result)
            }
            .setNegativeButton(R.string.cancel, null)

        val dialog = builder.create()
        if (isDanger) {
            dialog.setOnShowListener {
                val positiveBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                positiveBtn?.setTextColor(
                    Utils.getColorFromAttr(requireContext(), R.attr.matDangerTextColor)
                )
            }
        }
        return dialog
    }

    companion object {
        const val DEFAULT_REQUEST_KEY = "ensure_dialog_result"
        const val KEY_CONFIRMED = "confirmed"
        private const val KEY_TITLE = "title"
        private const val KEY_MESSAGE = "message"
        private const val KEY_REQUEST_KEY = "request_key"
        private const val KEY_POSITIVE_RES = "positive_res"
        private const val KEY_IS_DANGER = "is_danger"
        private const val KEY_PAYLOAD = "payload"

        fun newInstance(
            title: String?,
            message: String?,
            requestKey: String = DEFAULT_REQUEST_KEY,
            @StringRes positiveButtonRes: Int = R.string.ok,
            isDanger: Boolean = false,
            payload: Bundle? = null
        ): EnsureDialogFragment {
            val bundle = Bundle().apply {
                putString(KEY_TITLE, title)
                putString(KEY_MESSAGE, message)
                putString(KEY_REQUEST_KEY, requestKey)
                putInt(KEY_POSITIVE_RES, positiveButtonRes)
                putBoolean(KEY_IS_DANGER, isDanger)
                if (payload != null) putBundle(KEY_PAYLOAD, payload)
            }
            return EnsureDialogFragment().apply { arguments = bundle }
        }
    }
}
