package myandroidtools.next.feature.runtime.current

import android.app.Dialog
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.appcompat.app.AlertDialog
import androidx.core.os.BundleCompat
import androidx.fragment.app.DialogFragment
import myandroidtools.next.R
import myandroidtools.next.core.ui.theme.showToast

class FloatingPermissionDialogFragment : DialogFragment() {
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val args = requireArguments()
        val msg = args.getString(KEY_MESSAGE)
        val intent = BundleCompat.getParcelable(args, KEY_INTENT, Intent::class.java)

        val dialog = AlertDialog.Builder(requireContext())
            .setTitle(R.string.accessibility_dialog_title)
            .setMessage(msg)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.ok) { _, _ ->
                if (intent != null) {
                    try {
                        startActivity(intent)
                    } catch (e: Exception) {
                        Log.e(TAG, "No activity found to handle intent: $intent", e)
                        showToast(R.string.operation_failed)
                    }
                }
            }
            .create()
        dialog.setCanceledOnTouchOutside(false)
        return dialog
    }

    companion object {
        private const val KEY_MESSAGE = "KEY_MESSAGE"
        private const val KEY_INTENT = "KEY_INTENT"
        private const val TAG = "FloatingPermissionDlg"

        @JvmStatic
        fun newInstance(message: String?, intent: Intent?): FloatingPermissionDialogFragment {
            val bundle = Bundle().apply {
                putString(KEY_MESSAGE, message)
                putParcelable(KEY_INTENT, intent)
            }
            return FloatingPermissionDialogFragment().apply { arguments = bundle }
        }
    }
}
