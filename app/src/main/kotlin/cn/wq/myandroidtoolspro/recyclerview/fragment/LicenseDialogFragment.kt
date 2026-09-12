package cn.wq.myandroidtoolspro.recyclerview.fragment

import android.app.Dialog
import android.os.Bundle
import android.webkit.WebView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import cn.wq.myandroidtoolspro.R

class LicenseDialogFragment : DialogFragment() {
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val webView = WebView(requireContext())
        webView.loadUrl("file:///android_asset/licenses.html")
        return AlertDialog.Builder(requireContext())
            .setTitle(R.string.open_lincense)
            .setView(webView)
            .create()
    }
}
