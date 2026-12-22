package myandroidtools.next.core.ui.dialog

import android.app.Dialog
import android.content.Intent
import android.os.Bundle
import androidx.annotation.ArrayRes
import androidx.appcompat.app.AlertDialog
import androidx.core.content.edit
import androidx.fragment.app.DialogFragment
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import myandroidtools.next.MatApp
import myandroidtools.next.R

/**
 * Универсальный диалог выбора режима сортировки с сохранением в SharedPreferences и рассылкой broadcast.
 */
class SortDialogFragment : DialogFragment() {
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val args = requireArguments()
        val arrayRes = args.getInt(ARG_ARRAY_RES)
        val prefKey = args.getString(ARG_PREF_KEY).orEmpty()
        val defaultIndex = args.getInt(ARG_DEFAULT_INDEX, 0)
        val broadcastAction = args.getString(ARG_BROADCAST_ACTION).orEmpty()

        val sp = MatApp.getPrefs(requireContext())
        return AlertDialog.Builder(requireContext())
            .setTitle(R.string.sort_by)
            .setSingleChoiceItems(arrayRes, sp.getInt(prefKey, defaultIndex)) { dialog, which ->
                sp.edit { putInt(prefKey, which) }
                if (broadcastAction.isNotEmpty()) {
                    LocalBroadcastManager.getInstance(requireContext())
                        .sendBroadcast(Intent(broadcastAction))
                }
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .create()
    }

    companion object {
        private const val ARG_ARRAY_RES = "array_res"
        private const val ARG_PREF_KEY = "pref_key"
        private const val ARG_DEFAULT_INDEX = "default_index"
        private const val ARG_BROADCAST_ACTION = "broadcast_action"

        @JvmStatic
        fun newInstance(
            @ArrayRes arrayRes: Int,
            prefKey: String,
            defaultIndex: Int,
            broadcastAction: String
        ): SortDialogFragment {
            return SortDialogFragment().apply {
                arguments = Bundle().apply {
                    putInt(ARG_ARRAY_RES, arrayRes)
                    putString(ARG_PREF_KEY, prefKey)
                    putInt(ARG_DEFAULT_INDEX, defaultIndex)
                    putString(ARG_BROADCAST_ACTION, broadcastAction)
                }
            }
        }
    }
}
