package cn.wq.myandroidtoolspro.recyclerview.fragment.current

import android.app.Dialog
import android.content.DialogInterface
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import cn.wq.myandroidtoolspro.R

class FloatingPermissionDialogFragment : DialogFragment() {
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val msg = requireArguments().getString(KEY_MESSAGE)
        val intent = requireArguments().getParcelable<Intent?>(KEY_INTENT)

        val dialog = AlertDialog.Builder(requireContext())
            .setTitle(R.string.accessibility_dialog_title)
            .setMessage(msg)
            .setNegativeButton(R.string.cancel, null) //无效，需要设置调用 DialogFragment 的相同方法
            //                .setCancelable(false)
            .setPositiveButton(
                R.string.ok
            ) { dialog1: DialogInterface?, which: Int ->
                if (intent != null) {
                    try {
                        startActivity(intent)
                    } catch (e: Exception) {
                        Log.e(TAG, "not found activity to handle intent:$intent")
                        Toast.makeText(
                            context,
                            R.string.operation_failed,
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }.create()
        dialog.setCanceledOnTouchOutside(false)
        return dialog
    }

    companion object {
        private const val KEY_MESSAGE = "KEY_MESSAGE"
        private const val KEY_INTENT = "KEY_INTENT"
        private const val TAG = "FloatingPermissionDialo"

        @JvmStatic
        fun newInstance(message: String?, intent: Intent?): FloatingPermissionDialogFragment {
            val bundle = Bundle()
            bundle.putString(KEY_MESSAGE, message)
            bundle.putParcelable(KEY_INTENT, intent)

            val f = FloatingPermissionDialogFragment()
            f.setArguments(bundle)
            return f
        }
    }
}
