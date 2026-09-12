package cn.wq.myandroidtoolspro.recyclerview.fragment.about

import android.app.Dialog
import android.content.DialogInterface
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.View
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import cn.wq.myandroidtoolspro.R
import cn.wq.myandroidtoolspro.helper.IfwUtil
import java.io.File
import kotlin.concurrent.thread


class RenameDialogFragment : DialogFragment() {
    private var mEditText: EditText? = null
    private var path: String? = null

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val view = getLayoutInflater().inflate(R.layout.dialog_rename, null)
        mEditText = view.findViewById(R.id.edittext)
        path = requireArguments().getString("path")
        if (path != null) {
            val fileName = path!!.substring(path!!.lastIndexOf("/") + 1)
            mEditText!!.setText(fileName)
            mEditText!!.setSelection(fileName.length)
        }
        return AlertDialog.Builder(requireActivity())
            .setView(view)
            .setTitle(R.string.backup_rename_title)
            .setPositiveButton(
                R.string.ok
            ) { dialog1: DialogInterface?, which: Int -> }
            .setNegativeButton(
                R.string.cancel
            ) { dialog2: DialogInterface?, which: Int -> }
            .create()
    }

    override fun onCancel(dialog: DialogInterface) {
        super.onCancel(dialog)
    }

    override fun onStart() {
        super.onStart()

        val dialog = dialog as? AlertDialog? ?: return
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            .setOnClickListener(object : View.OnClickListener {
                override fun onClick(v: View?) {
                    if (TextUtils.isEmpty(mEditText!!.getText())) {
                        mEditText!!.error = getString(R.string.backup_file_name_empty)
                        return
                    }
                    if (arguments != null && requireArguments().getBoolean("isIfw")) {
                        if (!mEditText!!.getText().toString().trim { it <= ' ' }
                                .endsWith(IfwUtil.BACKUP_LOCAL_FILE_EXT)) {
                            mEditText!!.error = getString(R.string.backup_file_ext_wrong)
                            return
                        }
                    }
                    // Дисковые операции (exists/renameTo) выносим на фон, чтобы
                    // не ловить StrictMode DiskRead/DiskWriteViolation на главном.
                    val newName = mEditText!!.getText().toString()
                    val oldPath = path
                    thread(start = true) {
                        val file = File(
                            Environment.getExternalStorageDirectory()
                                .toString() + "/MyAndroidTools/" + newName
                        )
                        var exists: Boolean
                        exists = try {
                            !TextUtils.equals(file.absolutePath, oldPath) && file.exists()
                        } catch (_: Throwable) {
                            false
                        }
                        var renamed = false
                        if (!exists && oldPath != null) {
                            renamed = try {
                                File(oldPath).renameTo(file)
                            } catch (_: Throwable) {
                                false
                            }
                        }
                        val success = renamed
                        val targetPath = if (success) file.absolutePath else null
                        Handler(Looper.getMainLooper()).post {
                            if (exists) {
                                mEditText!!.error = getString(R.string.backup_file_exists)
                                return@post
                            }
                            if (success && targetPath != null) {
                                Toast.makeText(
                                    activity,
                                    getString(R.string.backup_done, targetPath),
                                    Toast.LENGTH_LONG
                                ).show()

                                val result = Bundle()
                                result.putString("path", newName)
                                getParentFragmentManager().setFragmentResult("rename", result)
                                dismiss()
                            } else {
                                Toast.makeText(
                                    activity,
                                    R.string.backup_file_rename_failed,
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                }
            })
    }

    companion object {
        @JvmStatic
        fun newInstance(isIfw: Boolean, backupFilePath: String?): RenameDialogFragment {
            val args = Bundle()
            args.putBoolean("isIfw", isIfw)
            args.putString("path", backupFilePath)
            val f = RenameDialogFragment()
            f.setArguments(args)
            return f
        }
    }
}
