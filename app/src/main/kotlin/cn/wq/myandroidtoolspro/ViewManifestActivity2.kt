package cn.wq.myandroidtoolspro

import android.annotation.SuppressLint
import android.content.res.AssetManager
import android.os.Bundle
import android.text.TextUtils
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.Menu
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
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.view.ActionMode
import androidx.appcompat.widget.Toolbar
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import cn.wq.myandroidtoolspro.helper.ToolbarStyleHelper
import cn.wq.myandroidtoolspro.helper.Utils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser

class ViewManifestActivity2 : BaseActivity() {
    private var packageName: String? = null
    private var mWebView: WebView? = null
    private val mActionModeCallback: ActionMode.Callback = object : ActionMode.Callback {
        private var mEditText: EditText? = null

        override fun onCreateActionMode(mode: ActionMode, menu: Menu?): Boolean {
            window.statusBarColor = ContextCompat.getColor(
                this@ViewManifestActivity2,
                R.color.blue_grey_700
            )
            @SuppressLint("InflateParams") val view =
                LayoutInflater.from(this@ViewManifestActivity2)
                    .inflate(R.layout.actionmode_search, null)
            mEditText = view.findViewById(R.id.edittext)
            val prev = view.findViewById<ImageButton>(R.id.previous)
            val next = view.findViewById<ImageButton>(R.id.next)

            mEditText!!.postDelayed({
                mEditText!!.requestFocus()
                val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager?
                imm?.showSoftInput(mEditText, InputMethodManager.SHOW_IMPLICIT)
            }, 100)

            mEditText!!.setOnEditorActionListener { _: TextView?, actionId: Int, _: KeyEvent? ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                    val query = mEditText!!.getText().toString()
                    if (!TextUtils.isEmpty(query)) {
                        mWebView!!.findAllAsync(query)
                    }
                    true
                } else {
                    false
                }
            }

            prev.setOnClickListener { _: View? -> mWebView!!.findNext(false) }
            next.setOnClickListener { _: View? -> mWebView!!.findNext(true) }

            mode.customView = view
            return true
        }

        override fun onPrepareActionMode(mode: ActionMode?, menu: Menu?): Boolean {
            return false
        }

        override fun onActionItemClicked(mode: ActionMode?, item: MenuItem?): Boolean {
            return false
        }

        override fun onDestroyActionMode(mode: ActionMode?) {
            window.statusBarColor = Utils.getColorFromAttr(
                this@ViewManifestActivity2,
                androidx.appcompat.R.attr.colorPrimaryDark
            )
            mWebView!!.clearMatches()
        }
    }
    private var mProgressBar: ProgressBar? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        if (Utils.isSystemNightMode(this)) {
            setTheme(R.style.AppBaseThemeDark)
        } else {
            setTheme(R.style.AppBaseTheme)
        }

        super.onCreate(savedInstanceState)

        val args = intent.extras
        if (args != null) {
            packageName = args.getString("packageName")
        }

        setContentView(R.layout.activity_view_manifest2)
        mWebView = findViewById(R.id.webview)
        mProgressBar = findViewById(R.id.progress_bar)

        if (Utils.isSystemNightMode(this)) {
            mProgressBar!!.indeterminateDrawable = ContextCompat.getDrawable(
                this,
                R.drawable.progress_dark
            )
        }

        val toolbar = findViewById<Toolbar?>(R.id.toolbar)
        setSupportActionBar(toolbar)

        val actionBar = supportActionBar
        if (actionBar != null) {
            actionBar.title = "Manifest"
            actionBar.setDisplayHomeAsUpEnabled(true)
        }
        ToolbarStyleHelper.setup(toolbar)

        lifecycleScope.launch {
            if (isFinishing) return@launch
            try {
                val s = withContext(Dispatchers.IO) {
                    readManifest()
                }
                if (isFinishing) return@launch
                if (s == null) {
                    Toast.makeText(
                        this@ViewManifestActivity2,
                        R.string.operation_failed,
                        Toast.LENGTH_SHORT
                    ).show()
                    finish()
                    return@launch
                }

                mWebView?.settings?.javaScriptEnabled = true
                mWebView?.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String) {
                        super.onPageFinished(view, url)
                        if (url.startsWith("file:///android_asset/")) {
                            mWebView?.visibility = View.VISIBLE
                            mProgressBar?.visibility = View.GONE
                        }
                    }
                }
                mWebView?.setBackgroundColor(0)
                val data =
                    ("<html><head><script src=\"./run_prettify.js?skin=sons-of-obsidian\"></script></head>"
                            + "<body bgcolor=\"#000\"><pre class=\"prettyprint linenums\">"
                            + s + "</pre></body></html>")
                mWebView?.loadDataWithBaseURL(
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
                Toast.makeText(
                    this@ViewManifestActivity2,
                    R.string.operation_failed,
                    Toast.LENGTH_SHORT
                ).show()
                finish()
            }
        }
    }

    private fun readManifest(): String? {
        try {
            val pm = packageManager
            val targetContext = createPackageContext(packageName, 0)
            val assetManager = targetContext.assets
            val sourceDir = pm.getApplicationInfo(packageName!!, 0).sourceDir

            val addAssetPath =
                AssetManager::class.java.getMethod("addAssetPath", String::class.java)
            val cookieResult = addAssetPath.invoke(assetManager, sourceDir) as Int?
            val cookie = cookieResult ?: 0
            if (cookie == 0) {
                return null
            }
            val parser = assetManager.openXmlResourceParser(cookie, "AndroidManifest.xml")
            val resources = targetContext.resources

            val resultBuilder = StringBuilder()
            var type: Int
            while ((parser.next().also { type = it }) != XmlPullParser.END_DOCUMENT) {
                if (type == XmlPullParser.TEXT || parser.depth == 0) {
                    continue
                }

                if (type == XmlPullParser.END_TAG) {
                    appendTab(resultBuilder, parser.depth - 1)
                    resultBuilder.append("&lt;/").append(parser.name).append("&gt;")
                        .append("\r\n")
                    continue
                }

                appendTab(resultBuilder, parser.depth - 1)
                resultBuilder.append("&lt;").append(parser.name)

                val attrCount = parser.attributeCount
                if (attrCount > 0) {
                    resultBuilder.append("\r\n")
                    for (i in 0..<attrCount) {
                        var attrName = parser.getAttributeName(i)
                        if (TextUtils.isEmpty(attrName)) {
                            val res = parser.getAttributeNameResource(i)
                            if (res != 0) {
                                attrName = resources.getResourceEntryName(res)
                            }
                        }

                        var ns = parser.getAttributeNamespace(i)
                        if (!TextUtils.isEmpty(ns)) {
                            val lastIdx = ns!!.lastIndexOf("/")
                            if (lastIdx != -1) {
                                if (lastIdx == ns.length - 1) {
                                    val secondLast = ns.lastIndexOf("/", lastIdx - 1)
                                    ns = if (secondLast != -1) ns.substring(
                                        secondLast + 1,
                                        lastIdx
                                    ) else ns.substring(0, lastIdx)
                                } else {
                                    ns = ns.substring(lastIdx + 1)
                                }
                            }
                        }

                        var value = parser.getAttributeValue(i)
                        if (value != null && value.startsWith("@")) {
                            try {
                                val resId = value.substring(1).toInt()
                                value =
                                    "@" + resources.getResourceTypeName(resId) + "/" + resources.getResourceEntryName(
                                        resId
                                    )
                            } catch (_: Exception) {
                            }
                        }

                        appendTab(resultBuilder, parser.depth)
                        if (!TextUtils.isEmpty(ns)) {
                            resultBuilder.append(ns).append(":")
                        }
                        resultBuilder.append(attrName).append("=\"").append(value).append("\"")
                        if (i == attrCount - 1) {
                            resultBuilder.append("&gt;")
                        }
                        resultBuilder.append("\r\n")
                    }
                } else {
                    resultBuilder.append("&gt;").append("\r\n")
                }
            }
            return resultBuilder.toString()
        } catch (e: Exception) {
            Utils.err(TAG, "Read manifest failed", e)
        }
        return null
    }

    private fun appendTab(sb: StringBuilder, depth: Int) {
        for (i in 0..<depth) {
            sb.append("   ")
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        val item = menu.add(0, R.id.search, 0, R.string.search)
        item.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        item.setIcon(R.drawable.ic_search_white_24dp)
        return super.onCreateOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            finish()
            return true
        } else if (item.itemId == R.id.search) {
            startSupportActionMode(mActionModeCallback)
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    override fun onDestroy() {
        // Освобождаем WebView до удаления Activity, чтобы не держать ресурсы
        // (кэш, JS, context) после закрытия экрана манифеста.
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
        super.onDestroy()
    }

    companion object {
        private const val TAG = "ViewManifestActivity2"
    }
}
