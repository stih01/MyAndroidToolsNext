package myandroidtools.next.feature.components

import android.content.Context
import android.os.Bundle
import android.text.TextUtils
import android.util.Log
import android.view.View
import androidx.core.database.sqlite.transaction
import myandroidtools.next.R
import myandroidtools.next.core.data.DBHelper.Companion.getInstance
import myandroidtools.next.core.data.DBHelper.Companion.updateReceiver
import myandroidtools.next.core.model.ReceiverEntry
import myandroidtools.next.core.privileges.IfwUtil
import myandroidtools.next.core.privileges.RootUtil
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.io.IOException

class ReceiverRecyclerListFragment : PackageComponentListFragment<ReceiverEntry>() {

    override val itemLayoutRes: Int = R.layout.item_receiver_list
    override val ifwFlag: Int = IfwUtil.COMPONENT_FLAG_RECEIVER
    override val logTag: String = TAG

    override fun onAfterToggleIo(
        appContext: Context,
        updates: List<Pair<ReceiverEntry, Boolean>>
    ) {
        if (updates.isEmpty()) return
        val db = getInstance(appContext).writableDatabase
        db.transaction {
            for ((entry, enabled) in updates) {
                updateReceiver(entry.packageName, entry.className, enabled, this)
            }
        }
    }

    override suspend fun loadData(): MutableList<ReceiverEntry?> {
        val ctx = hostContext!!
        val pkg = packageName!!
        val isIfw = RootUtil.isPmByIfw(ctx)
        if (isIfw) {
            loadDataForIfw(pkg)
        }

        val pm = ctx.packageManager
        val result: MutableList<ReceiverEntry?> = ArrayList()
        try {
            ComponentInspector.openManifestXml(ctx, pkg)?.use { handle ->
                val parser = handle.parser
                val resources = handle.resources
                val innerDepth = parser.depth
                var type: Int
                while ((parser.next().also { type = it }) != XmlPullParser.END_DOCUMENT &&
                    (type != XmlPullParser.END_TAG || parser.depth > innerDepth)
                ) {
                    if (type == XmlPullParser.END_TAG || type == XmlPullParser.TEXT) {
                        continue
                    }

                    if ("receiver" == parser.name) {
                        val rawName = ComponentInspector.getAttributeValueByName(parser, resources, "name")
                            ?: continue
                        val entry = ReceiverEntry().apply {
                            packageName = pkg
                            className = ComponentInspector.normalizeClassName(pkg, rawName)
                            enabledInManifest = ComponentInspector.getAttributeBooleanByName(
                                parser, resources, "enabled", true, android.R.attr.enabled
                            )
                            if (isIfw) {
                                isIfwed = IfwUtil.isComponentInIfw(
                                    pkg,
                                    className,
                                    IfwUtil.COMPONENT_FLAG_RECEIVER,
                                    mIfwEntry
                                )
                            } else {
                                enabled = ComponentInspector.isComponentEnabled(this, pm)
                            }
                            actions = parseActions(parser)
                        }
                        result.add(entry)
                    }
                }

                result.sortWith { lhs, rhs ->
                    ComponentInspector.compareSimpleClassNames(lhs!!.className!!, rhs!!.className!!)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Load receiver data failed", e)
        }
        return result
    }

    @Throws(XmlPullParserException::class, IOException::class)
    private fun parseActions(parser: XmlPullParser): String {
        val builder = StringBuilder()
        val innerDepth = parser.depth
        var type: Int
        while ((parser.next().also { type = it }) != XmlPullParser.END_DOCUMENT &&
            (type != XmlPullParser.END_TAG || parser.depth > innerDepth)
        ) {
            if (type == XmlPullParser.END_TAG || type == XmlPullParser.TEXT) {
                continue
            }
            if ("action" == parser.name) {
                builder.append(parser.getAttributeValue(ANDROID_NAMESPACE, "name"))
                builder.append("\n")
            }
        }

        if (builder.isNotEmpty()) {
            builder.deleteCharAt(builder.length - 1)
        }
        return builder.toString()
    }

    override fun onBindNullEntry(holder: ComponentViewHolder) {
        super.onBindNullEntry(holder)
        holder.actions?.text = ""
    }

    override fun onBindExtra(holder: ComponentViewHolder, entry: ReceiverEntry, isIfwMode: Boolean) {
        val actionsView = holder.actions ?: return
        if (TextUtils.isEmpty(entry.actions)) {
            actionsView.visibility = View.GONE
        } else {
            actionsView.visibility = View.VISIBLE
            actionsView.text = entry.actions
        }
    }

    companion object {
        private const val TAG = "ReceiverRecyclerLF"
        private const val ANDROID_NAMESPACE = "http://schemas.android.com/apk/res/android"

        @JvmStatic
        fun newInstance(bundle: Bundle?): ReceiverRecyclerListFragment {
            return ReceiverRecyclerListFragment().apply { arguments = bundle }
        }
    }
}
