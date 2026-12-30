package myandroidtools.next.core.ui.dialog

import android.app.Dialog
import android.graphics.Paint
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.LeadingMarginSpan
import android.text.style.LineHeightSpan
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import myandroidtools.next.R
import myandroidtools.next.core.system.UpdateCheckerHelper
import myandroidtools.next.core.system.UpdateCheckerHelper.UpdateInfo
import myandroidtools.next.core.ui.theme.UiUtils
import kotlin.math.ceil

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
            changelogView.text = formatChangelog(changelog, changelogView)
        }

        val dialog = AlertDialog.Builder(ctx)
            .setTitle(getString(R.string.update_available_title, version))
            .setView(view)
            .setPositiveButton(R.string.update_open_github) { _, _ ->
                if (!UpdateCheckerHelper.openDownloadPage(ctx, url)) {
                    UiUtils.showToast(ctx, R.string.update_open_failed)
                }
            }
            .setNegativeButton(R.string.update_skip_version) { _, _ ->
                UpdateCheckerHelper.skipVersion(ctx.applicationContext, version)
            }
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
                ?.setTextColor(UiUtils.getColorFromAttr(ctx, R.attr.matTextSecondaryColor))
        }

        return dialog
    }

    private fun formatChangelog(raw: String, textView: TextView): CharSequence {
        val items = raw.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (items.isEmpty()) return raw

        val bulletPrefix = "•  "
        val bulletIndentPx = ceil(textView.paint.measureText(bulletPrefix)).toInt()
        val itemGapPx = (ITEM_SPACING_DP * textView.resources.displayMetrics.density).toInt()
        val builder = SpannableStringBuilder()

        items.forEachIndexed { index, line ->
            val match = BULLET_REGEX.matchEntire(line)
            val isBulleted = match != null
            val body = match?.groupValues?.get(1) ?: line
            val isLast = index == items.lastIndex

            val start = builder.length
            if (isBulleted) {
                builder.append(bulletPrefix)
            }
            builder.append(body)
            if (!isLast) {
                builder.append('\n')
            }
            val end = builder.length

            if (isBulleted) {
                builder.setSpan(
                    LeadingMarginSpan.Standard(0, bulletIndentPx),
                    start,
                    end,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
            if (!isLast && itemGapPx > 0) {
                builder.setSpan(
                    ParagraphGapSpan(end, itemGapPx),
                    start,
                    end,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }
        return builder
    }

    private class ParagraphGapSpan(
        private val paragraphEnd: Int,
        private val gapPx: Int
    ) : LineHeightSpan {
        override fun chooseHeight(
            text: CharSequence,
            start: Int,
            end: Int,
            spanstartv: Int,
            v: Int,
            fm: Paint.FontMetricsInt
        ) {
            if (end == paragraphEnd) {
                fm.descent += gapPx
                fm.bottom += gapPx
            }
        }
    }

    companion object {
        private const val ARG_VERSION = "version"
        private const val ARG_URL = "url"
        private const val ARG_CHANGELOG = "changelog"
        private const val ITEM_SPACING_DP = 6
        private val BULLET_REGEX = Regex("^[•\\-*]\\s+(.+)$")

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
