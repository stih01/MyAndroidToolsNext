package cn.wq.myandroidtoolspro.recyclerview.fragment.about

import android.app.Dialog
import android.os.Bundle
import android.os.Environment
import android.util.Log
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import cn.wq.myandroidtoolspro.R
import cn.wq.myandroidtoolspro.helper.IfwUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class RenameDialogFragment : DialogFragment() {
    private var mEditText: EditText? = null
    private var path: String? = null
    private var isRenaming = false

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val view = layoutInflater.inflate(R.layout.dialog_rename, null)
        val editText = view.findViewById<EditText>(R.id.edittext)
        mEditText = editText
        editText.doAfterTextChanged {
            if (editText.error != null) {
                editText.error = null
            }
        }

        path = arguments?.getString(ARG_PATH)
        if (savedInstanceState == null && !path.isNullOrEmpty()) {
            val fileName = File(path!!).name
            editText.setText(fileName)
            val dotIdx = fileName.lastIndexOf('.')
            if (dotIdx > 0 && fileName.endsWith(IfwUtil.BACKUP_LOCAL_FILE_EXT)) {
                editText.setSelection(0, dotIdx)
            } else {
                editText.setSelection(fileName.length)
            }
        }

        return AlertDialog.Builder(requireContext())
            .setView(view)
            .setTitle(R.string.backup_rename_title)
            .setPositiveButton(R.string.ok, null)
            .setNegativeButton(R.string.cancel, null)
            .create()
    }

    override fun onStart() {
        super.onStart()
        val alertDialog = dialog as? AlertDialog ?: return
        val positiveButton = alertDialog.getButton(AlertDialog.BUTTON_POSITIVE)
        positiveButton.setOnClickListener {
            if (isRenaming) return@setOnClickListener
            val editText = mEditText ?: return@setOnClickListener
            val newName = editText.text.toString().trim()
            if (newName.isEmpty()) {
                editText.error = getString(R.string.backup_file_name_empty)
                return@setOnClickListener
            }
            if (newName.contains("/") || newName.contains("\\") || newName.contains("..")) {
                editText.error = getString(R.string.backup_file_name_invalid)
                return@setOnClickListener
            }
            val isIfw = arguments?.getBoolean(ARG_IS_IFW, false) == true
            if (isIfw && !newName.endsWith(IfwUtil.BACKUP_LOCAL_FILE_EXT)) {
                editText.error = getString(R.string.backup_file_ext_wrong)
                return@setOnClickListener
            }

            val oldPath = path
            if (oldPath.isNullOrEmpty()) {
                Toast.makeText(
                    requireContext(),
                    R.string.backup_file_rename_failed,
                    Toast.LENGTH_SHORT
                ).show()
                return@setOnClickListener
            }
            if (File(oldPath).name == newName) {
                dismiss()
                return@setOnClickListener
            }

            isRenaming = true
            positiveButton.isEnabled = false
            lifecycleScope.launch {
                try {
                    val outcome = withContext(Dispatchers.IO) {
                        val oldFile = File(oldPath)
                        val parentDir = oldFile.parentFile
                            ?: File(Environment.getExternalStorageDirectory(), "MyAndroidTools")
                        val targetFile = File(parentDir, newName)
                        val alreadyExists = try {
                            targetFile.absolutePath != oldFile.absolutePath && targetFile.exists()
                        } catch (e: Exception) {
                            Log.w(TAG, "exists check failed", e)
                            false
                        }
                        if (alreadyExists) {
                            return@withContext RenameOutcome.AlreadyExists
                        }
                        val renamed = try {
                            oldFile.renameTo(targetFile)
                        } catch (e: Exception) {
                            Log.e(TAG, "renameTo failed", e)
                            false
                        }
                        if (renamed) {
                            RenameOutcome.Success(targetFile.absolutePath)
                        } else {
                            RenameOutcome.Failed
                        }
                    }

                    if (!isAdded) return@launch
                    when (outcome) {
                        RenameOutcome.AlreadyExists -> {
                            mEditText?.error = getString(R.string.backup_file_exists)
                        }
                        is RenameOutcome.Success -> {
                            Toast.makeText(
                                requireContext(),
                                getString(R.string.backup_done, outcome.targetPath),
                                Toast.LENGTH_LONG
                            ).show()
                            val result = Bundle().apply {
                                putString(ARG_PATH, newName)
                                putString(RESULT_FULL_PATH, outcome.targetPath)
                            }
                            parentFragmentManager.setFragmentResult(RESULT_KEY, result)
                            dismiss()
                        }
                        RenameOutcome.Failed -> {
                            Toast.makeText(
                                requireContext(),
                                R.string.backup_file_rename_failed,
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Rename error", e)
                    if (isAdded) {
                        Toast.makeText(
                            requireContext(),
                            R.string.backup_file_rename_failed,
                            Toast.LENGTH_LONG
                        ).show()
                    }
                } finally {
                    isRenaming = false
                    if (isAdded) {
                        positiveButton.isEnabled = true
                    }
                }
            }
        }
    }

    override fun onDestroyView() {
        mEditText = null
        super.onDestroyView()
    }

    private sealed interface RenameOutcome {
        data object AlreadyExists : RenameOutcome
        data class Success(val targetPath: String) : RenameOutcome
        data object Failed : RenameOutcome
    }

    companion object {
        private const val TAG = "RenameDialogFragment"
        const val RESULT_KEY = "rename"
        const val RESULT_FULL_PATH = "fullPath"
        private const val ARG_IS_IFW = "isIfw"
        private const val ARG_PATH = "path"

        @JvmStatic
        fun newInstance(isIfw: Boolean, backupFilePath: String?): RenameDialogFragment {
            val args = Bundle().apply {
                putBoolean(ARG_IS_IFW, isIfw)
                putString(ARG_PATH, backupFilePath)
            }
            return RenameDialogFragment().apply { arguments = args }
        }
    }
}
