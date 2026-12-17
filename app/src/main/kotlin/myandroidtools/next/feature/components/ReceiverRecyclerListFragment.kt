package myandroidtools.next.feature.components

import android.content.Context
import android.content.res.AssetManager
import android.os.Bundle
import android.text.TextUtils
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.core.database.sqlite.transaction
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import myandroidtools.next.R
import myandroidtools.next.core.data.DBHelper.Companion.getInstance
import myandroidtools.next.core.data.DBHelper.Companion.updateReceiver
import myandroidtools.next.core.privileges.IfwUtil
import myandroidtools.next.core.model.ReceiverEntry
import myandroidtools.next.core.ui.list.AbstractComponentAdapter
import myandroidtools.next.core.ui.list.MultiSelectableViewHolder
import myandroidtools.next.core.ui.list.MultiSelectionUtils
import myandroidtools.next.core.ui.base.MultiSectionWithToolbarRecyclerFragment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.io.IOException
import java.util.Objects
import myandroidtools.next.core.privileges.RootUtil

class ReceiverRecyclerListFragment : MultiSectionWithToolbarRecyclerFragment<ReceiverEntry>() {
    private var adapter: ReceiverAdapter? = null
    private var packageName: String? = null
    private var mContext: Context? = null

    override fun onAttach(context: Context) {
        super.onAttach(context)
        mContext = context
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val data = arguments
        packageName = Objects.requireNonNull<Bundle?>(data).getString("packageName")
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setToolbarLogo(packageName)
    }

    override fun generateAdapter(): AbstractComponentAdapter<ReceiverEntry?> {
        adapter = ReceiverAdapter(mContext)
        @Suppress("UNCHECKED_CAST")
        return adapter as AbstractComponentAdapter<ReceiverEntry?>
    }

    override fun reloadData(vararg checkedItemPositions: Int?) {
        val context = mContext?.applicationContext
        val adapterRef = adapter
        val isIfw = context != null && RootUtil.isPmByIfw(context)
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val data = withContext(Dispatchers.IO) {
                    // В режиме IFW состояние ресиверов хранится в XML, а не в колонке
                    // enabled таблицы receiver — не искажаем кэш БД фиктивными значениями.
                    if (!isIfw && context != null) {
                        val db = getInstance(context).writableDatabase
                        db.transaction {
                            for (position in checkedItemPositions) {
                                val pos = position ?: continue
                                val entry = adapterRef?.getItem(pos) ?: continue
                                entry.enabled = !entry.enabled
                                updateReceiver(entry, this)
                            }
                        }
                    }
                    loadData()
                }
                if (isAdded) {
                    adapterRef?.setData(data)
                    reapplySearchFilterIfExpanded()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Reload receiver data failed", e)
            }
        }
    }

    override fun disableByIfw(vararg positions: Int?): Boolean {
        val pkg = packageName ?: return false
        val targetIfw = getOrReloadIfwEntry(pkg) ?: return false
        return IfwUtil.saveComponentIfw(
            mContext!!,
            pkg,
            targetIfw,
            adapter!!,
            IfwUtil.COMPONENT_FLAG_RECEIVER,
            *positions.filterNotNull().toIntArray()
        )
    }

    override val isSupportIfw: Boolean = true

    override fun loadData(): MutableList<ReceiverEntry?> {
        val isIfw = RootUtil.isPmByIfw(mContext!!)
        if (isIfw) {
            loadDataForIfw(packageName!!)
        }

        val pm = mContext!!.getPackageManager()
        val result: MutableList<ReceiverEntry?> = ArrayList()

        try {
            val targetContent = mContext!!.createPackageContext(packageName, 0)
            val assetManager = targetContent.assets
            val sourceDir = pm.getApplicationInfo(packageName!!, 0).sourceDir

            val addAssetPath = AssetManager::class.java.getMethod(
                "addAssetPath",
                String::class.java
            )
            val cookie = addAssetPath.invoke(assetManager, sourceDir) as Int
            val parser = assetManager.openXmlResourceParser(
                cookie, "AndroidManifest.xml"
            )
            val resources = targetContent.resources
            val innerDepth = parser.depth
            var type: Int
            while ((parser.next().also { type = it }) != XmlPullParser.END_DOCUMENT &&
                (type != XmlPullParser.END_TAG || parser.depth > innerDepth)
            ) {
                if (type == XmlPullParser.END_TAG || type == XmlPullParser.TEXT) {
                    continue
                }

                if ("receiver" == parser.name) {
                    val entry = ReceiverEntry()
                    entry.packageName = packageName
                    entry.className = ComponentInspector.getAttributeValueByName(parser, resources, "name")

                    if (entry.className == null) {
                        continue
                    }

                    if (!entry.className!!.contains(".")) {
                        entry.className = entry.packageName + "." + entry.className
                    } else if (entry.className!!.startsWith(".")) {
                        entry.className = entry.packageName + entry.className
                    }

                    entry.enabledInManifest =
                        parser.getAttributeBooleanValue(ANDROID_NAMESPACE, "enabled", true)
                    if (isIfw) {
                        entry.isIfwed = IfwUtil.isComponentInIfw(
                            packageName!!,
                            entry.className,
                            IfwUtil.COMPONENT_FLAG_RECEIVER,
                            mIfwEntry
                        )
                    } else {
                        entry.enabled = ComponentInspector.isComponentEnabled(entry, pm)
                    }

                    entry.actions = parseActions(parser)
                    result.add(entry)
                }
            }

            result.sortWith(Comparator { lhs: ReceiverEntry?, rhs: ReceiverEntry? ->
                val l = lhs!!.className!!.substring(
                    lhs.className!!
                        .lastIndexOf(".") + 1
                )
                val r = rhs!!.className!!.substring(
                    rhs.className!!
                        .lastIndexOf(".") + 1
                )
                l.compareTo(r)
            })
        } catch (e: Exception) {
            e.printStackTrace()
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

    private inner class ReceiverAdapter(context: Context?) :
        AbstractComponentAdapter<ReceiverEntry>(context!!) {
        override fun onCreateViewHolder(
            parent: ViewGroup,
            viewType: Int
        ): RecyclerView.ViewHolder {
            return ReceiverViewHolder(
                LayoutInflater.from(mContext)
                    .inflate(R.layout.item_receiver_list, parent, false)
            )
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val vHolder: ReceiverViewHolder = holder as ReceiverViewHolder
            val entry = getItem(position)

            if (entry == null) {
                vHolder.name.text = ""
                vHolder.checkBox.isChecked = false
                vHolder.actions.text = ""
                vHolder.itemView.isSelected = false
                return
            }

            if (isFullName) {
                vHolder.name.text = entry.className
            } else {
                vHolder.name.text = entry.className!!.substring(
                    entry.className!!
                        .lastIndexOf(".") + 1
                )
            }

            vHolder.checkBox.setChecked(entry.enabled)

            if (TextUtils.isEmpty(entry.actions)) {
                vHolder.actions.visibility = View.GONE
            } else {
                vHolder.actions.visibility = View.VISIBLE
                vHolder.actions.text = entry.actions
            }
            vHolder.itemView.isSelected = multiController!!.isSelectedAtPosition(position)

            if (RootUtil.isPmByIfw(mContext!!)) {
                vHolder.checkBox.visibility = View.GONE
                vHolder.wall.setVisibility(if (entry.isIfwed) View.VISIBLE else View.INVISIBLE)
                vHolder.name.setTextColor(primaryTextColor)
            } else {
                vHolder.checkBox.visibility = View.VISIBLE
                vHolder.wall.setVisibility(View.GONE)
                vHolder.name.setTextColor(if (entry.enabled) primaryTextColor else redTextColor)
            }
        }

        private inner class ReceiverViewHolder(itemView: View) :
            MultiSelectableViewHolder(itemView) {
            val actions: TextView = itemView.findViewById(R.id.actions)
            val name: TextView = itemView.findViewById(R.id.name)
            val checkBox: SwitchCompat = itemView.findViewById(R.id.checkbox)
            val wall: ImageView = itemView.findViewById(R.id.wall)

            override fun loadMultiController(): MultiSelectionUtils.Controller? {
                return multiController
            }
        }
    }


    companion object {
        private const val TAG = "ReceiverRecyclerLF"
        private const val ANDROID_NAMESPACE = "http://schemas.android.com/apk/res/android"

        @JvmStatic
        fun newInstance(bundle: Bundle?): ReceiverRecyclerListFragment {
            val f = ReceiverRecyclerListFragment()
            f.setArguments(bundle)
            return f
        }
    }
}
