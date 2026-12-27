package myandroidtools.next.core.ui.dialog

import android.app.Dialog
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import myandroidtools.next.R
import myandroidtools.next.core.system.UpdateCheckerHelper
import myandroidtools.next.core.system.UpdateCheckerHelper.UpdateInfo

/**
 * Диалог уведомления о выходе новой версии с локализованным списком изменений
 * и переходом на страницу загрузки (GitHub).
 */
class UpdateDialogFragment : DialogFragment() {

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val ctx = requireContext()
        val args = requireArguments()
        val version = args.getString(ARG_VERSION).orEmpty()
        val url = args.getString(ARG_URL).orEmpty()
        val changelog = args.getString(ARG_CHANGELOG).orEmpty()

        val view = layoutInflater.inflate(R.layout.dialog_update_available, null)
        val changelogCard = view.findViewById<View>(R.id.update_changelog_card)
        val changelogView = view.findViewById<TextView>(R.id.update_changelog_text)
        if (changelog.isBlank()) {
            changelogCard.visibility = View.GONE
        } else {
            changelogCard.visibility = View.VISIBLE
            changelogView.text = changelog
        }

        return AlertDialog.Builder(ctx)
            .setTitle(getString(R.string.update_available_title, version))
            .setView(view)
            .setPositiveButton(R.string.update_open_github) { _, _ ->
                if (!UpdateCheckerHelper.openDownloadPage(ctx, url)) {
                    Toast.makeText(ctx, R.string.update_open_failed, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(R.string.update_later, null)
            .setNeutralButton(R.string.update_skip_version) { _, _ ->
                UpdateCheckerHelper.skipVersion(ctx.applicationContext, version)
            }
            .create()
    }

    companion object {
        private const val ARG_VERSION = "version"
        private const val ARG_URL = "url"
        private const val ARG_CHANGELOG = "changelog"

        fun newInstance(info: UpdateInfo, changelog: String): UpdateDialogFragment {
            return UpdateDialogFragment().apply {
                arguments = Bundle().apply {
                    putString(ARG_VERSION, info.version)
                    putString(ARG_URL, info.url)
                    putString(ARG_CHANGELOG, changelog)
                }
            }
        }
    }
}
