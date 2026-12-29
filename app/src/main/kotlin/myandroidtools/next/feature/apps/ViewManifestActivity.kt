package myandroidtools.next.feature.apps

import android.annotation.SuppressLint
import android.os.Bundle
import android.text.TextUtils
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ProgressBar
import androidx.appcompat.view.ActionMode
import androidx.appcompat.widget.Toolbar
import androidx.core.view.MenuProvider
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import myandroidtools.next.core.ui.theme.ThemeHelper
import myandroidtools.next.core.ui.theme.ToolbarStyleHelper
import myandroidtools.next.core.ui.theme.UiUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import myandroidtools.next.core.ui.base.BaseActivity
import myandroidtools.next.R
import myandroidtools.next.core.system.AppLog
import myandroidtools.next.feature.components.ComponentInspector

class ViewManifestActivity : BaseActivity() {
    private var packageName: String? = null
    private var mWebView: WebView? = null
    private var mProgressBar: ProgressBar? = null
    private var isDarkTheme = false
    private var mStatusGuardCleanup: (() -> Unit)? = null

    private val mActionModeCallback: ActionMode.Callback = object : ActionMode.Callback {
        private var mEditText: EditText? = null

        override fun onCreateActionMode(mode: ActionMode, menu: Menu?): Boolean {
            window.statusBarColor = UiUtils.getColorFromAttr(
                this@ViewManifestActivity,
                R.attr.matHeaderGradStartColor
            )
            mStatusGuardCleanup?.invoke()
            mStatusGuardCleanup =
                ToolbarStyleHelper.attachActionModeStatusGuardSync(this@ViewManifestActivity)
            @SuppressLint("InflateParams")
            val view = LayoutInflater.from(this@ViewManifestActivity)
                .inflate(R.layout.actionmode_search, null)
            val editText = view.findViewById<EditText>(R.id.edittext)
            mEditText = editText
            val prev = view.findViewById<ImageButton>(R.id.previous)
            val next = view.findViewById<ImageButton>(R.id.next)

            editText.postDelayed({
                if (isFinishing) return@postDelayed
                editText.requestFocus()
                val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager?
                imm?.showSoftInput(editText, InputMethodManager.SHOW_IMPLICIT)
            }, 100)

            editText.doAfterTextChanged { editable ->
                val query = editable?.toString().orEmpty()
                if (query.isEmpty()) {
                    mWebView?.clearMatches()
                } else {
                    mWebView?.findAllAsync(query)
                }
            }

            editText.setOnEditorActionListener { _, actionId, event ->
                val isEnter = actionId == EditorInfo.IME_ACTION_SEARCH ||
                    (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
                if (isEnter) {
                    val query = editText.text.toString()
                    if (query.isNotEmpty()) {
                        mWebView?.findAllAsync(query)
                    }
                    true
                } else {
                    false
                }
            }

            prev.setOnClickListener { mWebView?.findNext(false) }
            next.setOnClickListener { mWebView?.findNext(true) }

            mode.customView = view
            return true
        }

        override fun onPrepareActionMode(mode: ActionMode?, menu: Menu?): Boolean = false

        override fun onActionItemClicked(mode: ActionMode?, item: MenuItem?): Boolean = false

        override fun onDestroyActionMode(mode: ActionMode?) {
            mStatusGuardCleanup?.invoke()
            mStatusGuardCleanup = null
            mEditText?.let { edit ->
                val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager?
                imm?.hideSoftInputFromWindow(edit.windowToken, 0)
            }
            mEditText = null
            window.statusBarColor = UiUtils.getColorFromAttr(
                this@ViewManifestActivity,
                R.attr.matHeaderGradStartColor
            )
            mWebView?.clearMatches()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        isDarkTheme = UiUtils.isSystemNightMode(this)
        setTheme(ThemeHelper.getMainThemeRes(isDarkTheme))

        super.onCreate(savedInstanceState)

        packageName = intent.extras?.getString("packageName")

        setContentView(R.layout.activity_view_manifest2)
        val rootView = findViewById<View>(R.id.manifest_root)
        val statusBarSpacer = findViewById<View>(R.id.status_bar_inset)
        val headerContainer = findViewById<View>(R.id.manifest_header_container)
        val contentContainer = findViewById<View>(R.id.manifest_content_container)
        UiUtils.applySystemBarInsets(
            activity = this,
            isDark = isDarkTheme,
            rootView = rootView,
            statusBarSpacer = statusBarSpacer,
            headerContainer = headerContainer,
            contentContainer = contentContainer,
            handleIme = true
        )

        mWebView = findViewById(R.id.webview)
        mProgressBar = findViewById(R.id.progress_bar)

        ThemeHelper.applyProgressDrawable(mProgressBar, isDarkTheme)

        val toolbar = findViewById<Toolbar?>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.apply {
            title = "AndroidManifest.xml"
            subtitle = packageName
            setDisplayHomeAsUpEnabled(true)
            setHomeAsUpIndicator(R.drawable.ic_arrow_back_white_24dp)
        }
        toolbar?.setSubtitleTextAppearance(this, R.style.ToolbarSubtitleCompact)
        ToolbarStyleHelper.setToolbarLogo(toolbar, packageName)
        ToolbarStyleHelper.setup(toolbar)

        addMenuProvider(object : MenuProvider {
            override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
                val item = menu.add(0, R.id.search, 0, R.string.search)
                item.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                item.setIcon(R.drawable.ic_search_white_24dp)
                ToolbarStyleHelper.tintMenu(menu, this@ViewManifestActivity)
            }

            override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
                return when (menuItem.itemId) {
                    android.R.id.home -> {
                        finish()
                        true
                    }
                    R.id.search -> {
                        startSupportActionMode(mActionModeCallback)
                        true
                    }
                    else -> false
                }
            }
        }, this, Lifecycle.State.RESUMED)

        lifecycleScope.launch {
            if (isFinishing) return@launch
            try {
                val xmlContent = withContext(Dispatchers.IO) { readManifest() }
                if (isFinishing) return@launch
                if (xmlContent == null) {
                    UiUtils.showToast(this@ViewManifestActivity, R.string.operation_failed)
                    finish()
                    return@launch
                }

                val webView = mWebView ?: return@launch
                webView.settings.javaScriptEnabled = true
                webView.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String) {
                        super.onPageFinished(view, url)
                        if (url.startsWith("file:///android_asset/")) {
                            mWebView?.visibility = View.VISIBLE
                            mProgressBar?.visibility = View.GONE
                        }
                    }
                }
                webView.setBackgroundColor(0)
                val data = buildManifestHtml(xmlContent, isDarkTheme)
                webView.loadDataWithBaseURL(
                    "file:///android_asset/",
                    data,
                    "text/html",
                    "utf-8",
                    null
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                if (isFinishing) return@launch
                UiUtils.showToast(this@ViewManifestActivity, R.string.operation_failed)
                finish()
            }
        }
    }

    private fun buildManifestHtml(escapedXml: String, dark: Boolean): String {
        val bg = if (dark) "#2E2E2E" else "#FFFFFF"
        val gutterBorder = if (dark) "rgba(255, 255, 255, 0.08)" else "rgba(15, 23, 42, 0.09)"
        val lineNumColor = if (dark) "#7B8794" else "#94A3B8"
        val tagColor = when (ThemeHelper.getAccent()) {
            ThemeHelper.Accent.BLUE -> if (dark) "#6F9BB1" else "#175E83"
            ThemeHelper.Accent.MINT -> if (dark) "#6FB1A6" else "#126557"
        }
        val attrNameColor = if (dark) "#E6EDF3" else "#0F172A"
        val attrValColor = if (dark) "#FBBF24" else "#B45309"
        val punctColor = if (dark) "#9CA7B8" else "#64748B"
        val textColor = if (dark) "#E6EDF3" else "#0F172A"

        return """
            <html>
            <head>
                <meta name="viewport" content="width=device-width, initial-scale=1.0" />
                <script src="./run_prettify.js"></script>
                <style>
                    body { margin: 0; background: $bg; color: $textColor; font-family: monospace; }
                    pre.prettyprint {
                        display: inline-block;
                        min-width: 100%;
                        margin: 0;
                        padding: 8px 0;
                        border: 0;
                        background: $bg;
                        font-size: 12.5px;
                        line-height: 1.5;
                    }
                    ol.linenums {
                        margin: 0;
                        padding: 0;
                        list-style: none;
                        counter-reset: linenum;
                    }
                    ol.linenums li {
                        counter-increment: linenum;
                        position: relative;
                        padding: 0 12px 0 58px;
                        background: transparent;
                    }
                    ol.linenums li::before {
                        content: counter(linenum);
                        position: absolute;
                        left: 0;
                        top: 0;
                        bottom: 0;
                        width: 48px;
                        box-sizing: border-box;
                        padding: 0 8px 0 4px;
                        text-align: right;
                        color: $lineNumColor;
                        border-right: 1px solid $gutterBorder;
                        user-select: none;
                    }
                    .tag { color: $tagColor; font-weight: 600; }
                    .atn { color: $attrNameColor; }
                    .atv { color: $attrValColor; }
                    .pun { color: $punctColor; }
                    .pln { color: $textColor; }
                    .com { color: $lineNumColor; font-style: italic; }
                </style>
            </head>
            <body><pre class="prettyprint linenums">$escapedXml</pre></body>
            </html>
        """.trimIndent()
    }

    private fun readManifest(): String? {
        val pkg = packageName
        if (pkg.isNullOrEmpty()) return null
        try {
            ComponentInspector.openManifestXml(this, pkg)?.use { handle ->
                val parser = handle.parser
                val resources = handle.resources
                val resultBuilder = StringBuilder()
                var type: Int
                while (parser.next().also { type = it } != XmlPullParser.END_DOCUMENT) {
                    if (type == XmlPullParser.TEXT || parser.depth == 0) {
                        continue
                    }

                    if (type == XmlPullParser.END_TAG) {
                        appendTab(resultBuilder, parser.depth - 1)
                        resultBuilder.append("&lt;/").append(escapeHtml(parser.name)).append("&gt;\r\n")
                        continue
                    }

                    appendTab(resultBuilder, parser.depth - 1)
                    resultBuilder.append("&lt;").append(escapeHtml(parser.name))

                    val attrCount = parser.attributeCount
                    if (attrCount > 0) {
                        resultBuilder.append("\r\n")
                        for (i in 0 until attrCount) {
                            var attrName = parser.getAttributeName(i)
                            if (TextUtils.isEmpty(attrName)) {
                                val res = parser.getAttributeNameResource(i)
                                if (res != 0) {
                                    attrName = resources.getResourceEntryName(res)
                                }
                            }

                            var ns = parser.getAttributeNamespace(i)
                            if (!TextUtils.isEmpty(ns)) {
                                val lastIdx = ns.lastIndexOf('/')
                                if (lastIdx != -1) {
                                    ns = if (lastIdx == ns.length - 1) {
                                        val secondLast = ns.lastIndexOf('/', lastIdx - 1)
                                        if (secondLast != -1) {
                                            ns.substring(secondLast + 1, lastIdx)
                                        } else {
                                            ns.substring(0, lastIdx)
                                        }
                                    } else {
                                        ns.substring(lastIdx + 1)
                                    }
                                }
                            }

                            var value = parser.getAttributeValue(i)
                            if (value != null && value.startsWith("@")) {
                                try {
                                    val resId = value.substring(1).toInt()
                                    value = "@" + resources.getResourceTypeName(resId) + "/" +
                                        resources.getResourceEntryName(resId)
                                } catch (_: Exception) {
                                }
                            }

                            appendTab(resultBuilder, parser.depth)
                            if (!TextUtils.isEmpty(ns)) {
                                resultBuilder.append(escapeHtml(ns)).append(':')
                            }
                            resultBuilder.append(escapeHtml(attrName.orEmpty()))
                                .append("=\"")
                                .append(escapeHtml(value.orEmpty()))
                                .append('"')
                            if (i == attrCount - 1) {
                                resultBuilder.append("&gt;")
                            }
                            resultBuilder.append("\r\n")
                        }
                    } else {
                        resultBuilder.append("&gt;\r\n")
                    }
                }
                return resultBuilder.toString()
            }
        } catch (e: Exception) {
            AppLog.err(TAG, "Read manifest failed", e)
        }
        return null
    }

    private fun escapeHtml(raw: String): String {
        return raw
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
    }

    private fun appendTab(sb: StringBuilder, depth: Int) {
        repeat(depth.coerceAtLeast(0)) {
            sb.append("   ")
        }
    }

    override fun onDestroy() {
        mStatusGuardCleanup?.invoke()
        mStatusGuardCleanup = null
        try {
            mWebView?.let { webView ->
                (webView.parent as? ViewGroup)?.removeView(webView)
                webView.stopLoading()
                webView.settings.javaScriptEnabled = false
                webView.clearHistory()
                webView.clearCache(true)
                webView.removeAllViews()
                webView.destroy()
            }
        } catch (_: Exception) {
        }
        mWebView = null
        mProgressBar = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "ViewManifestActivity"
    }
}
