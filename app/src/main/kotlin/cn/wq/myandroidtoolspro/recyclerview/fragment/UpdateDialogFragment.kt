package cn.wq.myandroidtoolspro.recyclerview.fragment

import android.app.Dialog
import android.content.DialogInterface
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import cn.wq.myandroidtoolspro.R

class UpdateDialogFragment : DialogFragment() {
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val root = getLayoutInflater().inflate(R.layout.dialog_update_check, null) as ViewGroup
        val versionTv = root.findViewById<TextView>(R.id.version)
        val infoTv = root.findViewById<TextView>(R.id.info)

        versionTv.text = requireArguments().getString("version")
        infoTv.text = requireArguments().getString("info")


        return AlertDialog.Builder(requireContext())
            .setTitle(R.string.has_new_version)
            .setView(root)
            .setPositiveButton(
                R.string.download
            ) { _: DialogInterface?, _: Int ->
                val intent =
                    Intent(Intent.ACTION_VIEW, Uri.parse(requireArguments().getString("url")))
                startActivity(intent)
            }
            .setNegativeButton(R.string.cancel, null)
            .create()
    }

    companion object {
        @JvmStatic
        fun create(version: String?, info: String?, url: String?): UpdateDialogFragment {
            val args = Bundle()
            args.putString("version", version)
            args.putString("info", info)
            args.putString("url", url)

            val dialog = UpdateDialogFragment()
            dialog.setArguments(args)
            return dialog
        }
    }
}
