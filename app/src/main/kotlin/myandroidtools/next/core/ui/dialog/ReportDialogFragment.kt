package myandroidtools.next.core.ui.dialog

import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import myandroidtools.next.MatApp
import myandroidtools.next.R
import myandroidtools.next.core.system.CrashReportHelper
import myandroidtools.next.core.system.CrashReportHelper.FeedbackInvalidReason
import myandroidtools.next.core.system.CrashReportHelper.ReportType
import myandroidtools.next.core.system.CrashReportHelper.SubmitLimitStatus

/**
 * Единый диалог-конструктор для отправки отчёта об автоматическом сбое ([ReportType.CRASH])
 * и ручного сообщения о неисправности ([ReportType.FEEDBACK]).
 */
class ReportDialogFragment : DialogFragment() {
    private var mode: ReportType = ReportType.FEEDBACK
    private var crashReportText: String = ""
    private var diagnosticsText: String? = null
    private var isPreviewExpanded = false
    private var includeDiagnostics = true
    private var hasSendError = false
    private var hasScreenshotUploadError = false
    private var isSending = false
    private var screenshotUri: Uri? = null
    private var pendingReportId: String? = null

    private var messageView: TextView? = null
    private var inputContainer: View? = null
    private var feedbackInput: EditText? = null
    private var validationErrorView: TextView? = null
    private var screenshotSection: View? = null
    private var attachScreenshotBtn: TextView? = null
    private var screenshotPreviewRow: View? = null
    private var screenshotThumbnail: ImageView? = null
    private var removeScreenshotBtn: TextView? = null
    private var diagnosticsRow: View? = null
    private var diagnosticsCheckbox: CheckBox? = null
    private var toggleDiagnosticsBtn: TextView? = null
    private var previewScroll: View? = null
    private var previewTextView: TextView? = null
    private var errorBanner: View? = null
    private var errorTextView: TextView? = null

    private var positiveButton: Button? = null
    private var neutralButton: Button? = null
    private var negativeButton: Button? = null

    private val pickScreenshotLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            screenshotUri = uri
            hasScreenshotUploadError = false
            updateScreenshotUi()
            updateOutsideTouchPolicy()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val args = requireArguments()
        mode = if (args.getString(ARG_MODE) == MODE_CRASH) {
            ReportType.CRASH
        } else {
            ReportType.FEEDBACK
        }
        crashReportText = args.getString(ARG_CRASH_TEXT).orEmpty()

        if (savedInstanceState != null) {
            diagnosticsText = savedInstanceState.getString(STATE_DIAGNOSTICS)
            isPreviewExpanded = savedInstanceState.getBoolean(STATE_PREVIEW_EXPANDED, false)
            includeDiagnostics = savedInstanceState.getBoolean(STATE_INCLUDE_DIAGNOSTICS, true)
            hasSendError = savedInstanceState.getBoolean(STATE_HAS_SEND_ERROR, false)
            hasScreenshotUploadError = savedInstanceState.getBoolean(STATE_HAS_SCREENSHOT_ERROR, false)
            pendingReportId = savedInstanceState.getString(STATE_PENDING_REPORT_ID)
            screenshotUri = savedInstanceState.getString(STATE_SCREENSHOT_URI)?.let { Uri.parse(it) }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_DIAGNOSTICS, diagnosticsText)
        outState.putBoolean(STATE_PREVIEW_EXPANDED, isPreviewExpanded)
        outState.putBoolean(
            STATE_INCLUDE_DIAGNOSTICS,
            diagnosticsCheckbox?.isChecked ?: includeDiagnostics
        )
        outState.putBoolean(STATE_HAS_SEND_ERROR, hasSendError)
        outState.putBoolean(STATE_HAS_SCREENSHOT_ERROR, hasScreenshotUploadError)
        outState.putString(STATE_PENDING_REPORT_ID, pendingReportId)
        outState.putString(STATE_SCREENSHOT_URI, screenshotUri?.toString())
    }

    override fun onDestroyView() {
        messageView = null
        inputContainer = null
        feedbackInput = null
        validationErrorView = null
        screenshotSection = null
        attachScreenshotBtn = null
        screenshotPreviewRow = null
        screenshotThumbnail = null
        removeScreenshotBtn = null
        diagnosticsRow = null
        diagnosticsCheckbox = null
        toggleDiagnosticsBtn = null
        previewScroll = null
        previewTextView = null
        errorBanner = null
        errorTextView = null
        positiveButton = null
        neutralButton = null
        negativeButton = null
        super.onDestroyView()
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val ctx = requireContext()
        val remoteEnabled = CrashReportHelper.isRemoteSubmitEnabled()
        val view = layoutInflater.inflate(R.layout.dialog_crash_report, null)
        bindViews(view)
        configureModeUi()

        val titleRes = if (mode == ReportType.CRASH) {
            R.string.crash_report_title
        } else {
            R.string.feedback_title
        }
        val positiveRes = when {
            !remoteEnabled -> R.string.crash_report_share
            hasSendError -> R.string.report_retry
            else -> R.string.crash_report_send
        }

        val dialog = AlertDialog.Builder(ctx)
            .setTitle(titleRes)
            .setView(view)
            .setPositiveButton(positiveRes, null)
            .setNeutralButton(R.string.crash_report_copy, null)
            .setNegativeButton(R.string.crash_report_close) { _, _ ->
                if (mode == ReportType.CRASH) {
                    val appCtx = ctx.applicationContext
                    MatApp.appScope.launch(Dispatchers.IO) {
                        CrashReportHelper.clearPendingCrash(appCtx)
                    }
                }
            }
            .create()

        dialog.setOnShowListener {
            positiveButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            neutralButton = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
            negativeButton = dialog.getButton(AlertDialog.BUTTON_NEGATIVE)

            neutralButton?.setOnClickListener {
                handleCopyClick()
            }
            positiveButton?.setOnClickListener {
                handlePositiveClick(remoteEnabled)
            }
            updateOutsideTouchPolicy()
            updateSendingUi()
        }

        if (mode == ReportType.FEEDBACK && diagnosticsText == null) {
            loadDiagnostics(ctx.applicationContext)
        }

        return dialog
    }

    private fun bindViews(view: View) {
        messageView = view.findViewById(R.id.crash_message)
        inputContainer = view.findViewById(R.id.feedback_input_container)
        feedbackInput = view.findViewById(R.id.feedback_input)
        validationErrorView = view.findViewById(R.id.feedback_validation_error)
        screenshotSection = view.findViewById(R.id.screenshot_section)
        attachScreenshotBtn = view.findViewById(R.id.btn_attach_screenshot)
        screenshotPreviewRow = view.findViewById(R.id.screenshot_preview_row)
        screenshotThumbnail = view.findViewById(R.id.screenshot_thumbnail)
        removeScreenshotBtn = view.findViewById(R.id.btn_remove_screenshot)
        diagnosticsRow = view.findViewById(R.id.diagnostics_toggle_row)
        diagnosticsCheckbox = view.findViewById(R.id.checkbox_diagnostics)
        toggleDiagnosticsBtn = view.findViewById(R.id.btn_toggle_diagnostics)
        previewScroll = view.findViewById(R.id.preview_scroll)
        previewTextView = view.findViewById(R.id.crash_preview)
        errorBanner = view.findViewById(R.id.report_error_banner)
        errorTextView = view.findViewById(R.id.report_error_text)
    }

    private fun configureModeUi() {
        if (mode == ReportType.CRASH) {
            messageView?.setText(R.string.crash_report_message)
            inputContainer?.visibility = View.GONE
            screenshotSection?.visibility = View.GONE
            diagnosticsRow?.visibility = View.GONE
            previewScroll?.visibility = View.VISIBLE
            previewTextView?.text = crashReportText
        } else {
            messageView?.setText(R.string.feedback_message)
            inputContainer?.visibility = View.VISIBLE
            screenshotSection?.visibility = View.VISIBLE
            diagnosticsRow?.visibility = View.VISIBLE
            diagnosticsCheckbox?.isChecked = includeDiagnostics
            updateScreenshotUi()
            updateDiagnosticsPreviewUi()

            attachScreenshotBtn?.setOnClickListener {
                if (!isSending) {
                    pickScreenshotLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                }
            }

            removeScreenshotBtn?.setOnClickListener {
                if (!isSending) {
                    screenshotUri = null
                    hasScreenshotUploadError = false
                    if (pendingReportId != null) {
                        dismissAllowingStateLoss()
                        return@setOnClickListener
                    }
                    updateScreenshotUi()
                    updateOutsideTouchPolicy()
                }
            }

            diagnosticsCheckbox?.setOnCheckedChangeListener { _, isChecked ->
                includeDiagnostics = isChecked
                if (!isChecked) {
                    isPreviewExpanded = false
                }
                updateDiagnosticsPreviewUi()
            }

            toggleDiagnosticsBtn?.setOnClickListener {
                isPreviewExpanded = !isPreviewExpanded
                updateDiagnosticsPreviewUi()
            }

            feedbackInput?.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    if (validationErrorView?.visibility == View.VISIBLE) {
                        validationErrorView?.visibility = View.GONE
                    }
                    updateOutsideTouchPolicy()
                }
            })
        }

        if (hasScreenshotUploadError) {
            errorBanner?.visibility = View.VISIBLE
            errorTextView?.setText(R.string.feedback_screenshot_upload_failed)
        } else if (hasSendError) {
            errorBanner?.visibility = View.VISIBLE
            errorTextView?.setText(R.string.crash_report_send_failed)
        } else {
            errorBanner?.visibility = View.GONE
        }
    }

    private fun updateScreenshotUi() {
        val uri = screenshotUri
        if (uri == null) {
            attachScreenshotBtn?.visibility = View.VISIBLE
            screenshotPreviewRow?.visibility = View.GONE
            screenshotThumbnail?.setImageDrawable(null)
            return
        }
        attachScreenshotBtn?.visibility = View.GONE
        screenshotPreviewRow?.visibility = View.VISIBLE
        screenshotThumbnail?.setImageDrawable(null)

        val appCtx = context?.applicationContext ?: return
        lifecycleScope.launch {
            try {
                val bitmap = CrashReportHelper.loadScreenshotThumbnail(appCtx, uri)
                if (!isAdded || screenshotUri != uri) return@launch
                if (bitmap != null) {
                    screenshotThumbnail?.setImageBitmap(bitmap)
                } else {
                    Log.e(TAG, "Failed to decode screenshot thumbnail uri=$uri")
                    screenshotUri = null
                    attachScreenshotBtn?.visibility = View.VISIBLE
                    screenshotPreviewRow?.visibility = View.GONE
                    updateOutsideTouchPolicy()
                    context?.let {
                        Toast.makeText(it, R.string.feedback_screenshot_read_failed, Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to preview screenshot URI", e)
                if (!isAdded || screenshotUri != uri) return@launch
                screenshotUri = null
                attachScreenshotBtn?.visibility = View.VISIBLE
                screenshotPreviewRow?.visibility = View.GONE
                updateOutsideTouchPolicy()
                context?.let {
                    Toast.makeText(it, R.string.feedback_screenshot_read_failed, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun loadDiagnostics(appContext: Context) {
        lifecycleScope.launch {
            try {
                val diag = CrashReportHelper.buildDiagnostics(appContext)
                diagnosticsText = diag
                if (isAdded) {
                    updateDiagnosticsPreviewUi()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to collect diagnostics", e)
            }
        }
    }

    private fun updateDiagnosticsPreviewUi() {
        if (mode != ReportType.FEEDBACK) return
        val checked = diagnosticsCheckbox?.isChecked ?: includeDiagnostics
        toggleDiagnosticsBtn?.visibility = if (checked) View.VISIBLE else View.GONE
        toggleDiagnosticsBtn?.setText(
            if (isPreviewExpanded) R.string.feedback_hide_diagnostics
            else R.string.feedback_show_diagnostics
        )
        previewScroll?.visibility = if (checked && isPreviewExpanded) View.VISIBLE else View.GONE
        if (checked && isPreviewExpanded) {
            previewTextView?.text = diagnosticsText ?: getString(R.string.feedback_loading_diagnostics)
        }
    }

    private fun updateOutsideTouchPolicy() {
        if (isSending) {
            isCancelable = false
            dialog?.setCanceledOnTouchOutside(false)
            return
        }
        isCancelable = true
        val hasText = mode == ReportType.FEEDBACK && !feedbackInput?.text.isNullOrBlank()
        val hasShot = mode == ReportType.FEEDBACK && screenshotUri != null
        dialog?.setCanceledOnTouchOutside(!hasText && !hasShot)
    }

    private fun updateSendingUi() {
        val enabled = !isSending
        val textAlreadySent = pendingReportId != null
        feedbackInput?.isEnabled = enabled && !textAlreadySent
        diagnosticsCheckbox?.isEnabled = enabled && !textAlreadySent
        toggleDiagnosticsBtn?.isEnabled = enabled
        attachScreenshotBtn?.isEnabled = enabled
        removeScreenshotBtn?.isEnabled = enabled
        neutralButton?.isEnabled = enabled
        negativeButton?.isEnabled = enabled
        positiveButton?.isEnabled = enabled

        if (isSending) {
            positiveButton?.setText(R.string.crash_report_sending)
        } else if (CrashReportHelper.isRemoteSubmitEnabled()) {
            positiveButton?.setText(
                if (hasSendError || hasScreenshotUploadError) R.string.report_retry else R.string.crash_report_send
            )
        } else {
            positiveButton?.setText(R.string.crash_report_share)
        }
        updateOutsideTouchPolicy()
    }

    private fun buildEffectiveReportText(requireInputValidation: Boolean): String? {
        if (mode == ReportType.CRASH) {
            return crashReportText
        }
        val rawUserText = feedbackInput?.text?.toString().orEmpty()
        if (requireInputValidation) {
            val invalidReason = CrashReportHelper.validateFeedbackInput(rawUserText)
            if (invalidReason != null) {
                validationErrorView?.text = when (invalidReason) {
                    FeedbackInvalidReason.TOO_SHORT -> getString(
                        R.string.feedback_validation_too_short,
                        CrashReportHelper.MIN_FEEDBACK_LENGTH
                    )
                    FeedbackInvalidReason.MEANINGLESS -> getString(
                        R.string.feedback_validation_meaningless
                    )
                }
                validationErrorView?.visibility = View.VISIBLE
                feedbackInput?.requestFocus()
                return null
            }
        }
        val cleanPreview = CrashReportHelper.sanitizeUserInput(rawUserText)
        val attachDiag = diagnosticsCheckbox?.isChecked ?: includeDiagnostics
        val diag = if (attachDiag) diagnosticsText else null
        if (cleanPreview.isEmpty() && diag.isNullOrBlank()) {
            validationErrorView?.text = getString(
                R.string.feedback_validation_too_short,
                CrashReportHelper.MIN_FEEDBACK_LENGTH
            )
            validationErrorView?.visibility = View.VISIBLE
            return null
        }
        return CrashReportHelper.composeFeedbackReport(rawUserText, diag)
    }

    private fun handleCopyClick() {
        if (isSending) return
        val ctx = context ?: return
        val report = buildEffectiveReportText(requireInputValidation = false) ?: return
        CrashReportHelper.copyToClipboard(ctx, report, mode)
        Toast.makeText(ctx, R.string.crash_report_copied, Toast.LENGTH_SHORT).show()
    }

    private fun handleShareClick(requireValidation: Boolean) {
        if (isSending) return
        val ctx = context ?: return
        val report = buildEffectiveReportText(requireInputValidation = requireValidation) ?: return
        val appCtx = ctx.applicationContext
        lifecycleScope.launch {
            try {
                val chooser = CrashReportHelper.createShareIntent(
                    appCtx,
                    report,
                    mode,
                    if (mode == ReportType.FEEDBACK) screenshotUri else null
                )
                if (isAdded) {
                    startActivity(chooser)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: ActivityNotFoundException) {
                CrashReportHelper.copyToClipboard(ctx, report, mode)
                Toast.makeText(ctx, R.string.crash_report_copied, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Log.e(TAG, "Failed to share report", e)
                CrashReportHelper.copyToClipboard(ctx, report, mode)
                Toast.makeText(ctx, R.string.crash_report_copied, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun handlePositiveClick(remoteEnabled: Boolean) {
        if (isSending) return
        if (!remoteEnabled) {
            handleShareClick(requireValidation = mode == ReportType.FEEDBACK)
            return
        }

        val ctx = context ?: return
        val existingReportId = pendingReportId
        val selectedShot = if (mode == ReportType.FEEDBACK) screenshotUri else null

        // Если текст отчёта уже сохранён на сервере, повторяем только загрузку скриншота.
        if (existingReportId != null && selectedShot != null) {
            hasSendError = false
            hasScreenshotUploadError = false
            errorBanner?.visibility = View.GONE
            isSending = true
            updateSendingUi()

            val appCtx = ctx.applicationContext
            lifecycleScope.launch {
                try {
                    val shotResult = CrashReportHelper.uploadScreenshot(appCtx, existingReportId, selectedShot)
                    if (shotResult.isSuccess) {
                        if (isAdded) {
                            Toast.makeText(requireContext(), R.string.feedback_screenshot_sent, Toast.LENGTH_SHORT).show()
                            dismissAllowingStateLoss()
                        }
                    } else if (isAdded) {
                        Log.e(TAG, "Screenshot retry failed for $existingReportId", shotResult.exceptionOrNull())
                        isSending = false
                        hasScreenshotUploadError = true
                        errorTextView?.setText(R.string.feedback_screenshot_upload_failed)
                        errorBanner?.visibility = View.VISIBLE
                        updateSendingUi()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Unexpected error uploading screenshot", e)
                    if (isAdded) {
                        isSending = false
                        hasScreenshotUploadError = true
                        errorTextView?.setText(R.string.feedback_screenshot_upload_failed)
                        errorBanner?.visibility = View.VISIBLE
                        updateSendingUi()
                    }
                }
            }
            return
        }

        when (val limitStatus = CrashReportHelper.getSubmitLimitStatus(ctx, mode)) {
            SubmitLimitStatus.Allowed -> Unit
            is SubmitLimitStatus.Cooldown -> {
                val msg = if (limitStatus.remainingSec >= 60) {
                    val mins = (limitStatus.remainingSec + 59) / 60
                    getString(R.string.feedback_cooldown_wait_min, mins)
                } else {
                    getString(R.string.feedback_cooldown_wait, limitStatus.remainingSec)
                }
                showLimitWarning(msg)
                return
            }
            SubmitLimitStatus.DailyLimitReached -> {
                showLimitWarning(
                    getString(
                        R.string.feedback_daily_limit_reached,
                        CrashReportHelper.MAX_FEEDBACK_PER_DAY
                    )
                )
                return
            }
        }

        val report = buildEffectiveReportText(
            requireInputValidation = mode == ReportType.FEEDBACK
        ) ?: return

        hasSendError = false
        errorBanner?.visibility = View.GONE
        isSending = true
        updateSendingUi()

        val appCtx = ctx.applicationContext
        lifecycleScope.launch {
            try {
                // В FEEDBACK-режиме, если пользователь нажал «Отправить» до завершения
                // фонового сбора диагностики, дособираем её перед отправкой.
                val finalReport = if (
                    mode == ReportType.FEEDBACK &&
                    (diagnosticsCheckbox?.isChecked ?: includeDiagnostics) &&
                    diagnosticsText == null
                ) {
                    val collected = CrashReportHelper.buildDiagnostics(appCtx)
                    diagnosticsText = collected
                    CrashReportHelper.composeFeedbackReport(
                        feedbackInput?.text?.toString().orEmpty(),
                        collected
                    )
                } else {
                    report
                }

                val result = CrashReportHelper.sendToRemote(finalReport, mode)
                if (result.isSuccess) {
                    val reportId = result.getOrThrow()
                    CrashReportHelper.markReportSent(appCtx, mode)
                    if (mode == ReportType.CRASH) {
                        CrashReportHelper.clearPendingCrash(appCtx)
                    }

                    if (selectedShot != null) {
                        val shotResult = CrashReportHelper.uploadScreenshot(appCtx, reportId, selectedShot)
                        if (shotResult.isFailure) {
                            Log.e(TAG, "Screenshot upload failed for $reportId", shotResult.exceptionOrNull())
                            if (isAdded) {
                                pendingReportId = reportId
                                isSending = false
                                hasScreenshotUploadError = true
                                errorTextView?.setText(R.string.feedback_screenshot_upload_failed)
                                errorBanner?.visibility = View.VISIBLE
                                updateSendingUi()
                            }
                            return@launch
                        }
                    }

                    if (isAdded) {
                        val toastRes = if (mode == ReportType.CRASH) {
                            R.string.crash_report_sent
                        } else {
                            R.string.feedback_sent
                        }
                        Toast.makeText(requireContext(), toastRes, Toast.LENGTH_SHORT).show()
                        dismissAllowingStateLoss()
                    }
                } else if (isAdded) {
                    isSending = false
                    hasSendError = true
                    errorTextView?.setText(R.string.crash_report_send_failed)
                    errorBanner?.visibility = View.VISIBLE
                    updateSendingUi()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Unexpected error sending report", e)
                if (isAdded) {
                    isSending = false
                    hasSendError = true
                    errorTextView?.setText(R.string.crash_report_send_failed)
                    errorBanner?.visibility = View.VISIBLE
                    updateSendingUi()
                }
            }
        }
    }

    private fun showLimitWarning(message: String) {
        if (mode == ReportType.FEEDBACK) {
            validationErrorView?.text = message
            validationErrorView?.visibility = View.VISIBLE
        } else {
            errorTextView?.text = message
            errorBanner?.visibility = View.VISIBLE
        }
    }

    companion object {
        private const val TAG = "ReportDialogFragment"
        private const val ARG_MODE = "mode"
        private const val ARG_CRASH_TEXT = "crash_text"
        private const val MODE_CRASH = "crash"
        private const val MODE_FEEDBACK = "feedback"

        private const val STATE_DIAGNOSTICS = "state_diagnostics"
        private const val STATE_PREVIEW_EXPANDED = "state_preview_expanded"
        private const val STATE_INCLUDE_DIAGNOSTICS = "state_include_diagnostics"
        private const val STATE_HAS_SEND_ERROR = "state_has_send_error"
        private const val STATE_HAS_SCREENSHOT_ERROR = "state_has_screenshot_error"
        private const val STATE_PENDING_REPORT_ID = "state_pending_report_id"
        private const val STATE_SCREENSHOT_URI = "state_screenshot_uri"

        fun newCrashInstance(reportText: String): ReportDialogFragment {
            return ReportDialogFragment().apply {
                arguments = Bundle().apply {
                    putString(ARG_MODE, MODE_CRASH)
                    putString(ARG_CRASH_TEXT, reportText)
                }
            }
        }

        fun newFeedbackInstance(): ReportDialogFragment {
            return ReportDialogFragment().apply {
                arguments = Bundle().apply {
                    putString(ARG_MODE, MODE_FEEDBACK)
                }
            }
        }
    }
}
