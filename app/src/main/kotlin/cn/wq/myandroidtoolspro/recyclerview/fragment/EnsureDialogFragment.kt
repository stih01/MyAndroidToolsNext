package cn.wq.myandroidtoolspro.recyclerview.fragment

import android.app.Activity
import android.app.Dialog
import android.content.DialogInterface
import android.os.Bundle
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import cn.wq.myandroidtoolspro.R

class EnsureDialogFragment : DialogFragment() {
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val bundle = requireArguments()

        return AlertDialog.Builder(requireContext())
            .setTitle(bundle.getString("title"))
            .setMessage(bundle.getString("message"))
            .setPositiveButton(
                R.string.ok
            ) { _: DialogInterface?, _: Int ->
                targetFragment!!
                    .onActivityResult(targetRequestCode, Activity.RESULT_OK, null)
            }
            .setNegativeButton(
                R.string.cancel
            ) { _: DialogInterface?, _: Int ->
                targetFragment!!
                    .onActivityResult(targetRequestCode, Activity.RESULT_CANCELED, null)
            }
            .create()
    }

    companion object {
        fun newInstance(title: String?, message: String?): EnsureDialogFragment {
            val bundle = Bundle()
            bundle.putString("title", title)
            bundle.putString("message", message)

            val f = EnsureDialogFragment()
            f.setArguments(bundle)
            return f
        }
    }
}
