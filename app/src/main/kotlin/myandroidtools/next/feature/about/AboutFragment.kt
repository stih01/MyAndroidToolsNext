package myandroidtools.next.feature.about

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import myandroidtools.next.R
import myandroidtools.next.core.data.ComponentBackupManager
import myandroidtools.next.core.data.ComponentBackupManager.BackupErrorType
import myandroidtools.next.core.data.ComponentBackupManager.BackupResult
import myandroidtools.next.core.data.ComponentBackupManager.ComponentKind
import myandroidtools.next.core.data.ComponentBackupManager.FatalRestoreError
import myandroidtools.next.core.data.ComponentBackupManager.ReasonKey
import myandroidtools.next.core.data.ComponentBackupManager.RestoreReport
import myandroidtools.next.core.system.UpdateCheckerHelper
import myandroidtools.next.core.system.UpdateCheckerHelper.UpdateCheckResult
import myandroidtools.next.core.system.UpdateCheckerHelper.UpdateInfo
import myandroidtools.next.core.system.checkSDcard
import myandroidtools.next.core.system.launchStoragePermissionRequest
import myandroidtools.next.core.system.registerStoragePermissionLauncher
import myandroidtools.next.core.ui.base.BaseFragment
import myandroidtools.next.core.ui.dialog.CustomProgressDialogFragment
import myandroidtools.next.core.ui.dialog.ReportDialogFragment
import myandroidtools.next.core.ui.dialog.UpdateDialogFragment
import myandroidtools.next.core.ui.theme.ThemeHelper
import myandroidtools.next.core.ui.theme.UiUtils

class AboutFragment : BaseFragment(), View.OnClickListener {
    private var pm: PackageManager? = null
    private var mContext: Context? = null
    private var restoreBtn: Button? = null
    private var checkUpdatesBtn: Button? = null
    private var isCheckingUpdates = false

    private val storagePermissionLauncher = registerStoragePermissionLauncher()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        parentFragmentManager.setFragmentResultListener(
            "backup",
            this
        ) { _, bundle ->
            val checkedItems = bundle.getBooleanArray("checkedItems")
            val only3rd = bundle.getBoolean("isOnly3rd", false)
            startBackup(checkedItems, only3rd)
        }
        parentFragmentManager.setFragmentResultListener(
            "restore",
            this
        ) { _, bundle ->
            val enableTarget = bundle.getInt("checkedItem", 0) != 0
            val path = bundle.getString("path") ?: return@setFragmentResultListener
            startRestore(path, enableTarget)
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        initActionbar(0, getString(R.string.about))
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        mContext = context
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val rootView = inflater.inflate(R.layout.fragment_about, container, false)

        pm = mContext!!.packageManager
        val version = rootView.findViewById<TextView>(R.id.version)
        try {
            val versionName = pm!!.getPackageInfo(mContext!!.packageName, 0).versionName
            if (!versionName.isNullOrEmpty()) {
                version.text = getString(R.string.drawer_version_format, versionName)
            }
        } catch (_: PackageManager.NameNotFoundException) {
        }

        val backupBtn = rootView.findViewById<Button>(R.id.backup)
        restoreBtn = rootView.findViewById(R.id.restore)
        checkUpdatesBtn = rootView.findViewById(R.id.check_updates)

        backupBtn.setOnClickListener(this)
        restoreBtn!!.setOnClickListener(this)
        checkUpdatesBtn?.setOnClickListener(this)
        rootView.findViewById<Button>(R.id.report_issue)?.setOnClickListener(this)

        // Иконка в шапке: зависит и от системного ночного режима, и от выбранного
        // цветового акцента (Мятный / Синий / Графит). Иконку лаунчера держим единой,
        // поэтому внутри приложения логотип переключаем кодом.
        val isDark = UiUtils.isSystemNightMode(mContext!!)
        val iconView = rootView.findViewById<ImageView>(R.id.icon)
        iconView?.setImageResource(ThemeHelper.getAppLogoRes(isDark))

        bindAccentSelector(rootView, isDark)

        return rootView
    }

    private fun bindAccentSelector(rootView: View, isDark: Boolean) {
        val ctx = mContext ?: return
        val currentAccent = ThemeHelper.getAccent()
        val activeColor = UiUtils.getColorFromAttr(ctx, R.attr.matTintTextColor)
        val idleColor = UiUtils.getColorFromAttr(ctx, R.attr.matTextSecondaryColor)

        data class AccentOption(
            val accent: ThemeHelper.Accent,
            val pillId: Int,
            val dotId: Int,
            val labelId: Int,
            val darkColorRes: Int,
            val lightColorRes: Int
        )

        val options = listOf(
            AccentOption(
                ThemeHelper.Accent.MINT,
                R.id.accent_mint,
                R.id.accent_mint_dot,
                R.id.accent_mint_label,
                R.color.obsidian_dark_accent,
                R.color.obsidian_light_accent
            ),
            AccentOption(
                ThemeHelper.Accent.BLUE,
                R.id.accent_blue,
                R.id.accent_blue_dot,
                R.id.accent_blue_label,
                R.color.obsidian_blue_dark_accent,
                R.color.obsidian_blue_light_accent
            ),
            AccentOption(
                ThemeHelper.Accent.GRAPHITE,
                R.id.accent_graphite,
                R.id.accent_graphite_dot,
                R.id.accent_graphite_label,
                R.color.obsidian_graphite_dark_accent,
                R.color.obsidian_graphite_light_accent
            )
        )

        for (opt in options) {
            val pill = rootView.findViewById<View>(opt.pillId) ?: continue
            val dot = rootView.findViewById<View>(opt.dotId)
            val label = rootView.findViewById<TextView>(opt.labelId)
            val dotColor = ContextCompat.getColor(
                ctx,
                if (isDark) opt.darkColorRes else opt.lightColorRes
            )
            dot?.let { ViewCompat.setBackgroundTintList(it, ColorStateList.valueOf(dotColor)) }

            val selected = currentAccent == opt.accent
            pill.isSelected = selected
            label?.setTextColor(if (selected) activeColor else idleColor)
            label?.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)

            pill.setOnClickListener {
                if (ThemeHelper.getAccent() != opt.accent) {
                    ThemeHelper.setAccent(opt.accent)
                    activity?.recreate()
                }
            }
        }
    }

    override fun onClick(view: View) {
        val id = view.id
        if (id == R.id.backup) {
            if (!checkSDcard(mContext)) {
                launchStoragePermissionRequest(storagePermissionLauncher)
                return
            }
            showChooseDialog(true)
        } else if (id == R.id.restore) {
            if (!checkSDcard(mContext)) {
                launchStoragePermissionRequest(storagePermissionLauncher)
                return
            }
            showChooseDialog(false)
        } else if (id == R.id.report_issue) {
            showReportDialog()
        } else if (id == R.id.check_updates) {
            checkForUpdatesManually()
        }
    }

    private fun checkForUpdatesManually() {
        val ctx = mContext ?: return
        if (isCheckingUpdates) return
        if (!UpdateCheckerHelper.isConfigured()) {
            Toast.makeText(ctx, R.string.update_not_configured, Toast.LENGTH_SHORT).show()
            return
        }

        isCheckingUpdates = true
        checkUpdatesBtn?.isEnabled = false
        checkUpdatesBtn?.setText(R.string.update_checking)

        val appCtx = ctx.applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val result = UpdateCheckerHelper.checkForUpdate(appCtx, manual = true)
                if (!isAdded) return@launch
                when (result) {
                    is UpdateCheckResult.UpdateAvailable -> showUpdateDialog(result.info)
                    UpdateCheckResult.UpToDate -> Toast.makeText(
                        requireContext(),
                        R.string.update_up_to_date,
                        Toast.LENGTH_SHORT
                    ).show()
                    is UpdateCheckResult.Error -> Toast.makeText(
                        requireContext(),
                        R.string.update_check_failed,
                        Toast.LENGTH_SHORT
                    ).show()
                    UpdateCheckResult.Disabled -> Toast.makeText(
                        requireContext(),
                        R.string.update_not_configured,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Manual update check failed", e)
                if (isAdded) {
                    Toast.makeText(requireContext(), R.string.update_check_failed, Toast.LENGTH_SHORT).show()
                }
            } finally {
                isCheckingUpdates = false
                checkUpdatesBtn?.isEnabled = true
                checkUpdatesBtn?.setText(R.string.update_check_button)
            }
        }
    }

    private fun showUpdateDialog(info: UpdateInfo) {
        val ctx = context ?: return
        val fm = parentFragmentManager
        if (!isAdded || fm.isStateSaved) return
        if (fm.findFragmentByTag(TAG_UPDATE_DIALOG) == null) {
            val changelog = info.localizedChangelog(ctx)
            UpdateDialogFragment.newInstance(info, changelog).show(fm, TAG_UPDATE_DIALOG)
        }
    }

    private fun showReportDialog() {
        val fm = parentFragmentManager
        if (!isAdded || fm.isStateSaved) return
        if (fm.findFragmentByTag(TAG_REPORT_DIALOG) == null) {
            ReportDialogFragment.newFeedbackInstance().show(fm, TAG_REPORT_DIALOG)
        }
    }

    private fun showChooseDialog(isBackup: Boolean) {
        val tag = if (isBackup) "choose_backup" else "choose_restore"
        if (parentFragmentManager.findFragmentByTag(tag) == null) {
            val dialog = AboutChooseDialogFragment()
            val data = Bundle()
            data.putInt("type", if (isBackup) 0 else 1)
            dialog.arguments = data
            dialog.show(parentFragmentManager, tag)
        }
    }

    private fun startBackup(checkedItems: BooleanArray?, only3rd: Boolean) {
        val ctx = mContext ?: return
        val mechanism = ComponentBackupManager.activeMechanism(ctx)
        val types = ComponentKind.fromCheckedArray(checkedItems, mechanism)
        val fm = activity?.takeIf { !it.isFinishing }?.supportFragmentManager

        viewLifecycleOwner.lifecycleScope.launch {
            CustomProgressDialogFragment.showProgressDialog("dialog", fm)
            try {
                val result = ComponentBackupManager.createBackup(
                    context = ctx,
                    types = types,
                    only3rd = only3rd,
                    targetPackage = null
                )
                if (!isAdded) return@launch
                when (result) {
                    is BackupResult.Success -> {
                        Toast.makeText(
                            requireContext(),
                            getString(R.string.backup_done_count, result.count, result.path),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    BackupResult.Empty -> {
                        Toast.makeText(
                            requireContext(),
                            R.string.backup_no_disabled_found,
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    is BackupResult.Error -> {
                        val msgRes = when (result.errorType) {
                            BackupErrorType.ROOT_UNAVAILABLE -> R.string.failed_to_gain_root
                            BackupErrorType.EMPTY_TYPES -> R.string.backup_no_types_selected
                            BackupErrorType.IO_ERROR -> R.string.operation_failed
                        }
                        Toast.makeText(requireContext(), msgRes, Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Backup failed", e)
                if (isAdded) {
                    Toast.makeText(requireContext(), R.string.operation_failed, Toast.LENGTH_SHORT).show()
                }
            } finally {
                CustomProgressDialogFragment.hideProgressDialog("dialog", fm)
            }
        }
    }

    private fun startRestore(filePath: String, enableTarget: Boolean) {
        val ctx = mContext ?: return
        val fm = activity?.takeIf { !it.isFinishing }?.supportFragmentManager

        viewLifecycleOwner.lifecycleScope.launch {
            CustomProgressDialogFragment.showProgressDialog("dialog", fm)
            try {
                val report = ComponentBackupManager.restoreBackup(
                    context = ctx,
                    filePath = filePath,
                    enableTarget = enableTarget,
                    reasonProvider = ::formatRestoreReason
                )
                if (!isAdded) return@launch
                handleRestoreReport(report)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Restore failed", e)
                if (isAdded) {
                    Toast.makeText(requireContext(), R.string.operation_failed, Toast.LENGTH_SHORT).show()
                }
            } finally {
                CustomProgressDialogFragment.hideProgressDialog("dialog", fm)
            }
        }
    }

    private fun formatRestoreReason(key: ReasonKey, detail: String?): String {
        if (!isAdded) return detail.orEmpty()
        return when (key) {
            ReasonKey.APP_NOT_INSTALLED -> getString(R.string.restore_reason_app_not_installed)
            ReasonKey.COMPONENT_NOT_FOUND -> getString(R.string.restore_reason_component_not_found)
            ReasonKey.IFW_READ_FAILED -> getString(R.string.restore_reason_ifw_read_failed)
            ReasonKey.IFW_WRITE_FAILED -> getString(R.string.restore_reason_ifw_write_failed)
            ReasonKey.PROVIDER_UNSUPPORTED_IN_IFW -> getString(R.string.restore_reason_provider_unsupported)
            ReasonKey.CHANNEL_FAILED -> getString(R.string.restore_reason_channel_failed)
            ReasonKey.COMMAND_FAILED -> if (!detail.isNullOrBlank()) {
                detail
            } else {
                getString(R.string.restore_reason_command_failed)
            }
        }
    }

    private fun handleRestoreReport(report: RestoreReport) {
        val ctx = requireContext()
        val fatal = report.fatalError
        if (fatal != null) {
            val msgRes = when (fatal) {
                FatalRestoreError.INVALID_FILE -> R.string.failed_to_load_backup_file
                FatalRestoreError.MECHANISM_MISMATCH -> R.string.restore_mechanism_mismatch
                FatalRestoreError.ROOT_UNAVAILABLE -> R.string.failed_to_gain_root
                FatalRestoreError.SHIZUKU_UNAVAILABLE -> R.string.restore_shizuku_unavailable
                FatalRestoreError.IO_ERROR -> R.string.operation_failed
            }
            Toast.makeText(ctx, msgRes, Toast.LENGTH_LONG).show()
            return
        }

        if (report.issues.isEmpty()) {
            Toast.makeText(
                ctx,
                getString(R.string.restore_summary_ok, report.applied, report.skipped),
                Toast.LENGTH_LONG
            ).show()
            return
        }

        val details = buildString {
            append(
                getString(
                    R.string.restore_summary_with_issues,
                    report.applied,
                    report.skipped,
                    report.issues.size
                )
            )
            append("\n\n")
            report.issues.forEachIndexed { index, issue ->
                if (index > 0) append('\n')
                append("• ")
                append(issue.packageName)
                append('/')
                append(issue.className)
                append(" — ")
                append(issue.reason)
            }
        }

        AlertDialog.Builder(ctx)
            .setTitle(R.string.restore_report_title)
            .setMessage(details)
            .setPositiveButton(R.string.ok, null)
            .setNeutralButton(R.string.copy) { _, _ ->
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText(getString(R.string.restore_report_title), details))
                Toast.makeText(ctx, R.string.copy_toast, Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    override fun onDestroyView() {
        checkUpdatesBtn = null
        restoreBtn = null
        super.onDestroyView()
    }

    companion object {
        private const val TAG = "AboutFragment"
        private const val TAG_REPORT_DIALOG = "feedback_report_dialog"
        private const val TAG_UPDATE_DIALOG = "update_available_dialog"
    }
}
