package myandroidtools.next.feature.data

import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.util.Log
import android.util.Xml
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Filter
import android.widget.Filterable
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import myandroidtools.next.R
import myandroidtools.next.core.ui.list.ListQueryFilter
import myandroidtools.next.core.ui.base.SearchWithToolbarRecyclerFragment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import myandroidtools.next.core.data.DataFileHelper
import myandroidtools.next.core.privileges.RootUtil
import myandroidtools.next.core.ui.theme.UiUtils

class SharedPreferencesFragment : SearchWithToolbarRecyclerFragment() {
    private var mAdapter: SPrefsAdapter? = null
    private var fullPath: String? = null
    private var pathText: TextView? = null
    private var countText: TextView? = null
    private var hasLoadedFile = false
    private var loadJob: Job? = null
    private var saveJob: Job? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.fragment_sprefs, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val ctx = requireContext()
        mAdapter = SPrefsAdapter(ctx, this)
        setAdapter(mAdapter)

        pathText = view.findViewById(R.id.path_text)
        countText = view.findViewById(R.id.count_text)
        setSearchHint(getString(R.string.spref_search_hint))

        val data = arguments
        if (data != null) {
            val fileName = data.getString("name")
            initActionbar(1, fileName)
            setToolbarLogo(data.getString("packageName"))

            var path = data.getString("dir")
            if (!TextUtils.isEmpty(fileName)) {
                path = "$path/$fileName"
            }
            fullPath = path
            pathText?.text = path
            pathText?.setOnClickListener {
                val valueToCopy = fullPath ?: return@setOnClickListener
                copyToClipboard(requireContext(), valueToCopy)
            }
        }

        registerDialogListeners()
        startLoadFile()
    }

    override fun onDestroyView() {
        loadJob?.cancel()
        loadJob = null
        saveJob?.cancel()
        saveJob = null
        pathText = null
        countText = null
        mAdapter = null
        super.onDestroyView()
    }

    private fun registerDialogListeners() {
        childFragmentManager.setFragmentResultListener(
            REQ_EDIT,
            viewLifecycleOwner
        ) { _, bundle ->
            val adapter = mAdapter ?: return@setFragmentResultListener
            val action = bundle.getString(KEY_ACTION) ?: return@setFragmentResultListener
            val targetName = bundle.getString(KEY_NAME)
            val targetType = bundle.getString(KEY_TYPE)
            val entries = adapter.allEntriesSnapshot()
            val idx = entries.indexOfFirst { it.name == targetName && it.type == targetType }
                .takeIf { it >= 0 }
                ?: bundle.getInt(KEY_INDEX, -1)
            if (idx !in entries.indices) return@setFragmentResultListener

            if (action == ACTION_SAVE) {
                entries[idx] = entries[idx].copy(value = bundle.getString(KEY_VALUE))
                saveUpdatedEntries(entries)
            } else if (action == ACTION_DELETE) {
                entries.removeAt(idx)
                saveUpdatedEntries(entries)
            }
        }

        childFragmentManager.setFragmentResultListener(
            REQ_ADD,
            viewLifecycleOwner
        ) { _, bundle ->
            val adapter = mAdapter ?: return@setFragmentResultListener
            val type = bundle.getString(KEY_TYPE) ?: return@setFragmentResultListener
            val name = bundle.getString(KEY_NAME) ?: return@setFragmentResultListener
            val value = bundle.getString(KEY_VALUE) ?: ""

            val entries = adapter.allEntriesSnapshot()
            val existingIndex = entries.indexOfFirst { TextUtils.equals(name, it.name) }
            val newEntry = SPrefsEntry(type = type, name = name, value = value)
            if (existingIndex >= 0) {
                entries[existingIndex] = newEntry
            } else {
                entries.add(newEntry)
            }
            saveUpdatedEntries(entries)
        }
    }

    override fun onCreateMenu(menu: Menu, inflater: MenuInflater) {
        super.onCreateMenu(menu, inflater)
        menu.add(0, R.id.spref_add, 0, R.string.add).apply {
            setIcon(R.drawable.ic_add_circle_white)
            isVisible = hasLoadedFile
            setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        }
        menu.add(0, R.id.spref_refresh, 1, R.string.refresh).apply {
            setIcon(R.drawable.ic_refresh_white)
            setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        }
    }

    override fun onPrepareMenu(menu: Menu) {
        super.onPrepareMenu(menu)
        menu.findItem(R.id.spref_add)?.isVisible = hasLoadedFile
    }

    override fun onMenuItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.spref_add -> {
                AddDialogFragment().show(childFragmentManager, "spref_add")
                true
            }
            R.id.spref_refresh -> {
                startLoadFile()
                true
            }
            else -> super.onMenuItemSelected(item)
        }
    }

    private fun startLoadFile() {
        val path = fullPath
        if (path.isNullOrEmpty()) {
            hasLoadedFile = false
            setEmptyText(getString(R.string.spref_load_failed))
            mAdapter?.setData(emptyList())
            updateStatusBar(0, 0)
            setListShown(shown = true, animate = false)
            return
        }

        loadJob?.cancel()
        val appContext = requireContext().applicationContext
        loadJob = viewLifecycleOwner.lifecycleScope.launch {
            hasLoadedFile = false
            activity?.invalidateOptionsMenu()
            setListShown(shown = false, animate = true)
            try {
                val result = withContext(Dispatchers.IO) {
                    if (!RootUtil.isRootGrantedOrInit()) LoadResult.NoRoot
                    else loadPreferencesInternal(appContext, path)
                }
                when (result) {
                    LoadResult.NoRoot -> {
                        hasLoadedFile = false
                        setEmptyText(getString(R.string.failed_to_gain_root))
                        mAdapter?.setData(emptyList())
                        updateStatusBar(0, 0)
                    }
                    LoadResult.Failed -> {
                        hasLoadedFile = false
                        setEmptyText(getString(R.string.spref_load_failed))
                        mAdapter?.setData(emptyList())
                        updateStatusBar(0, 0)
                    }
                    is LoadResult.Success -> {
                        hasLoadedFile = true
                        setEmptyText(getString(R.string.spref_empty_file))
                        mAdapter?.setData(result.entries)
                        val query = searchView?.query
                        if (!TextUtils.isEmpty(query)) {
                            mAdapter?.filter?.filter(query)
                        } else {
                            updateStatusBar(result.entries.size, result.entries.size)
                        }
                    }
                }
                setListShown(true, isResumed)
                activity?.invalidateOptionsMenu()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Load preferences failed", e)
                hasLoadedFile = false
                setEmptyText(getString(R.string.spref_load_failed))
                mAdapter?.setData(emptyList())
                updateStatusBar(0, 0)
                setListShown(shown = true, animate = true)
                activity?.invalidateOptionsMenu()
            }
        }
    }

    private sealed interface LoadResult {
        data object NoRoot : LoadResult
        data object Failed : LoadResult
        data class Success(val entries: List<SPrefsEntry>) : LoadResult
    }

    private fun loadPreferencesInternal(appContext: Context, path: String): LoadResult {
        val targetCache = DataFileHelper.getTempSPfrefsPath(appContext)
        val cmd = RootUtil.wrapRootFsCommand(
            "cat ${RootUtil.quoteSh(path)} > ${RootUtil.quoteSh(targetCache)}"
        )
        if (!RootUtil.runRootCommand(cmd)) return LoadResult.Failed

        return try {
            val list = ArrayList<SPrefsEntry>()
            val parser = Xml.newPullParser()
            FileInputStream(targetCache).use { input ->
                parser.setInput(input, "UTF-8")
                var eventType: Int
                while ((parser.next().also { eventType = it }) != XmlPullParser.END_DOCUMENT) {
                    if (eventType == XmlPullParser.START_TAG && "map" != parser.name) {
                        if ("set" == parser.name) {
                            list.add(parseStringSet(parser))
                        } else {
                            val type = parser.name ?: continue
                            var name = ""
                            var value: String? = null
                            val attrCount = parser.attributeCount
                            for (i in 0 until attrCount) {
                                when (parser.getAttributeName(i)) {
                                    "name" -> name = parser.getAttributeValue(i) ?: ""
                                    "value" -> value = parser.getAttributeValue(i)
                                }
                            }
                            if (value == null) {
                                value = parser.nextText()
                            }
                            list.add(SPrefsEntry(type = type, name = name, value = value ?: ""))
                        }
                    }
                }
            }
            LoadResult.Success(list)
        } catch (e: Exception) {
            Log.e(TAG, "Parse preferences XML failed", e)
            LoadResult.Failed
        }
    }

    @Throws(XmlPullParserException::class, IOException::class)
    private fun parseStringSet(parser: XmlPullParser): SPrefsEntry {
        var entryName = ""
        for (i in 0 until parser.attributeCount) {
            if ("name" == parser.getAttributeName(i)) {
                entryName = parser.getAttributeValue(i) ?: ""
                break
            }
        }
        val sb = StringBuilder()
        val depth = parser.depth
        var eventType: Int
        while ((parser.next().also { eventType = it }) != XmlPullParser.END_DOCUMENT &&
            (eventType != XmlPullParser.END_TAG || parser.depth > depth)
        ) {
            if (eventType == XmlPullParser.START_TAG) {
                if (sb.isNotEmpty()) sb.append('\n')
                sb.append(parser.nextText())
            }
        }
        return SPrefsEntry(type = "set", name = entryName, value = sb.toString())
    }

    private fun saveUpdatedEntries(candidateList: List<SPrefsEntry>) {
        val path = fullPath ?: return
        val appContext = requireContext().applicationContext
        saveJob?.cancel()
        saveJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val saved = withContext(Dispatchers.IO) {
                    writeEntriesToFile(appContext, path, candidateList)
                }
                if (saved) {
                    mAdapter?.setData(candidateList)
                    val query = searchView?.query
                    if (!TextUtils.isEmpty(query)) {
                        mAdapter?.filter?.filter(query)
                    } else {
                        setEmptyText(getString(R.string.spref_empty_file))
                        updateStatusBar(candidateList.size, candidateList.size)
                    }
                } else {
                    Toast.makeText(requireContext(), R.string.spref_save_failed, Toast.LENGTH_SHORT).show()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Save failed", e)
                if (isAdded) {
                    Toast.makeText(requireContext(), R.string.spref_save_failed, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun writeEntriesToFile(
        appContext: Context,
        path: String,
        entries: List<SPrefsEntry>
    ): Boolean {
        val tempPath = DataFileHelper.getTempSPfrefsPath(appContext)
        val serializer = Xml.newSerializer()
        FileOutputStream(tempPath).use { out ->
            serializer.setFeature(
                "http://xmlpull.org/v1/doc/features.html#indent-output",
                true
            )
            serializer.setOutput(out, "utf-8")
            serializer.startDocument("utf-8", true)
            serializer.startTag(null, "map")
            for (entry in entries) {
                serializer.startTag(null, entry.type)
                serializer.attribute(null, "name", entry.name)
                val valueStr = entry.value ?: ""
                when (entry.type) {
                    "set" -> {
                        val items = if (valueStr.isEmpty()) emptyList() else valueStr.split("\n")
                        for (s in items) {
                            serializer.startTag(null, "string")
                            serializer.text(s)
                            serializer.endTag(null, "string")
                        }
                    }
                    "string" -> serializer.text(valueStr)
                    else -> serializer.attribute(null, "value", valueStr)
                }
                serializer.endTag(null, entry.type)
            }
            serializer.endTag(null, "map")
            serializer.endDocument()
            out.flush()
        }
        val cmd = RootUtil.wrapRootFsCommand(
            "cat ${RootUtil.quoteSh(tempPath)} > ${RootUtil.quoteSh(path)}"
        )
        return RootUtil.runRootCommand(cmd)
    }

    private fun updateStatusBar(visibleCount: Int, totalCount: Int) {
        val tv = countText ?: return
        tv.text = if (visibleCount != totalCount) {
            getString(R.string.spref_count_filtered, visibleCount, totalCount)
        } else {
            getString(R.string.spref_count, totalCount)
        }
    }

    private fun onFilterApplied(visibleCount: Int, totalCount: Int, isFiltered: Boolean) {
        setEmptyText(
            getString(if (isFiltered) R.string.spref_nothing_found else R.string.spref_empty_file)
        )
        updateStatusBar(visibleCount, totalCount)
    }

    class EditDialogFragment : DialogFragment() {
        private var valueType = TYPE_STRING

        override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
            val ctx = requireContext()
            val rootView = LayoutInflater.from(ctx).inflate(R.layout.dialog_spref_edit, null, false)
            val args = arguments

            val typeString = args?.getString(KEY_TYPE) ?: "string"
            val nameString = args?.getString(KEY_NAME) ?: ""
            val valueString = args?.getString(KEY_VALUE) ?: ""
            val entryIndex = args?.getInt(KEY_INDEX, -1) ?: -1

            valueType = typeFromString(typeString)

            val typeView = rootView.findViewById<TextView>(R.id.type)
            typeView.text = typeString

            val nameView = rootView.findViewById<TextView>(R.id.name)
            nameView.text = nameString

            rootView.findViewById<View>(R.id.name_container).setOnClickListener {
                copyToClipboard(ctx, nameString)
            }

            val setHint = rootView.findViewById<TextView>(R.id.set_hint)
            val editText = rootView.findViewById<EditText>(R.id.value)
            val radioGroup = rootView.findViewById<RadioGroup>(R.id.boolChoose)
            val trueRadioButton = rootView.findViewById<RadioButton>(R.id.trueValue)
            val falseRadioButton = rootView.findViewById<RadioButton>(R.id.falseValue)

            if (valueType == TYPE_BOOLEAN) {
                editText.visibility = View.GONE
                setHint.visibility = View.GONE
                radioGroup.visibility = View.VISIBLE
                if ("true" == valueString) {
                    trueRadioButton.isChecked = true
                } else {
                    falseRadioButton.isChecked = true
                }
            } else {
                radioGroup.visibility = View.GONE
                editText.visibility = View.VISIBLE
                setHint.visibility = if (valueType == TYPE_SET) View.VISIBLE else View.GONE
                configureInputType(editText, valueType)
                editText.setText(valueString)
                editText.setSelection(editText.length())
            }

            val dialog = AlertDialog.Builder(ctx)
                .setTitle(R.string.spref_edit_title)
                .setView(rootView)
                .setPositiveButton(R.string.save, null)
                .setNegativeButton(R.string.cancel, null)
                .setNeutralButton(R.string.delete) { _, _ ->
                    parentFragmentManager.setFragmentResult(
                        REQ_EDIT,
                        Bundle().apply {
                            putString(KEY_ACTION, ACTION_DELETE)
                            putInt(KEY_INDEX, entryIndex)
                            putString(KEY_TYPE, typeString)
                            putString(KEY_NAME, nameString)
                        }
                    )
                }
                .create()

            if (valueType != TYPE_BOOLEAN) {
                dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
            }

            dialog.setOnShowListener {
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
                    ?.setTextColor(UiUtils.getColorFromAttr(ctx, R.attr.matDangerTextColor))

                dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
                    val validated = validateValue(editText, trueRadioButton, valueType)
                    if (validated == null) {
                        editText.error = getString(R.string.spref_error_invalid_number)
                        return@setOnClickListener
                    }
                    parentFragmentManager.setFragmentResult(
                        REQ_EDIT,
                        Bundle().apply {
                            putString(KEY_ACTION, ACTION_SAVE)
                            putInt(KEY_INDEX, entryIndex)
                            putString(KEY_TYPE, typeString)
                            putString(KEY_NAME, nameString)
                            putString(KEY_VALUE, validated)
                        }
                    )
                    dismiss()
                }
            }
            return dialog
        }
    }

    class AddDialogFragment : DialogFragment() {
        private val typeValues = arrayOf("string", "int", "long", "float", "boolean", "set")

        override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
            val ctx = requireContext()
            val rootView = LayoutInflater.from(ctx).inflate(R.layout.dialog_spref_add, null, false)
            val spinner = rootView.findViewById<Spinner>(R.id.type)
            val nameEtv = rootView.findViewById<EditText>(R.id.name)
            val valueEtv = rootView.findViewById<EditText>(R.id.value)
            val setHint = rootView.findViewById<TextView>(R.id.set_hint)
            val radioGroup = rootView.findViewById<RadioGroup>(R.id.boolChoose)
            val trueRadioButton = rootView.findViewById<RadioButton>(R.id.trueValue)
            val falseRadioButton = rootView.findViewById<RadioButton>(R.id.falseValue)

            val arrayAdapter = ArrayAdapter(ctx, R.layout.item_spinner_obsidian, typeValues)
            arrayAdapter.setDropDownViewResource(R.layout.item_spinner_obsidian)
            spinner.adapter = arrayAdapter

            var selectedType = TYPE_STRING
            spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    parent: AdapterView<*>?,
                    view: View?,
                    position: Int,
                    id: Long
                ) {
                    selectedType = typeFromString(typeValues[position])
                    valueEtv.error = null
                    if (selectedType == TYPE_BOOLEAN) {
                        valueEtv.visibility = View.GONE
                        setHint.visibility = View.GONE
                        radioGroup.visibility = View.VISIBLE
                        falseRadioButton.isChecked = true
                    } else {
                        radioGroup.visibility = View.GONE
                        valueEtv.visibility = View.VISIBLE
                        setHint.visibility = if (selectedType == TYPE_SET) View.VISIBLE else View.GONE
                        configureInputType(valueEtv, selectedType)
                        valueEtv.text.clear()
                    }
                }

                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }

            val dialog = AlertDialog.Builder(ctx)
                .setTitle(R.string.spref_add_title)
                .setView(rootView)
                .setPositiveButton(R.string.save, null)
                .setNegativeButton(R.string.cancel, null)
                .create()

            dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)

            dialog.setOnShowListener {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
                    val keyName = nameEtv.text.toString().trim()
                    if (keyName.isEmpty()) {
                        nameEtv.error = getString(R.string.spref_error_empty_name)
                        return@setOnClickListener
                    }
                    val validated = validateValue(valueEtv, trueRadioButton, selectedType)
                    if (validated == null) {
                        valueEtv.error = getString(R.string.spref_error_invalid_number)
                        return@setOnClickListener
                    }
                    val typeName = typeValues[spinner.selectedItemPosition]
                    parentFragmentManager.setFragmentResult(
                        REQ_ADD,
                        Bundle().apply {
                            putString(KEY_TYPE, typeName)
                            putString(KEY_NAME, keyName)
                            putString(KEY_VALUE, validated)
                        }
                    )
                    dismiss()
                }
            }
            return dialog
        }
    }

    private data class SPrefsEntry(
        val type: String,
        val name: String,
        val value: String?
    )

    private class SPrefsAdapter(
        private val context: Context,
        private val fragment: SharedPreferencesFragment
    ) : RecyclerView.Adapter<VHolder>(), Filterable {
        private val mLock = Any()
        private val allEntries: MutableList<SPrefsEntry> = ArrayList()
        private var visibleEntries: MutableList<SPrefsEntry> = ArrayList()
        private var mFilter: PrefsFilter? = null

        fun setData(list: List<SPrefsEntry>) {
            synchronized(mLock) {
                allEntries.clear()
                allEntries.addAll(list)
                visibleEntries = ArrayList(list)
            }
            notifyDataSetChanged()
        }

        fun allEntriesSnapshot(): MutableList<SPrefsEntry> {
            synchronized(mLock) {
                return ArrayList(allEntries)
            }
        }

        fun getItem(pos: Int): SPrefsEntry = visibleEntries[pos]

        fun indexOfInAll(entry: SPrefsEntry): Int {
            synchronized(mLock) {
                return allEntries.indexOfFirst { it.name == entry.name && it.type == entry.type }
            }
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VHolder {
            return VHolder(
                LayoutInflater.from(context).inflate(R.layout.item_sharedpref_row, parent, false),
                fragment,
                this
            )
        }

        override fun onBindViewHolder(holder: VHolder, position: Int) {
            val entry = visibleEntries[position]
            holder.name.text = entry.name
            holder.type.text = entry.type

            val ctx = holder.itemView.context
            val isTextType = entry.type == "string" || entry.type == "set"
            if (isTextType) {
                holder.type.setBackgroundResource(R.drawable.bg_chip_obsidian_idle)
                holder.type.setTextColor(UiUtils.getColorFromAttr(ctx, R.attr.matTextSecondaryColor))
            } else {
                holder.type.setBackgroundResource(R.drawable.bg_badge_tint)
                holder.type.setTextColor(UiUtils.getColorFromAttr(ctx, R.attr.matTintTextColor))
            }

            val rawValue = entry.value
            if (rawValue.isNullOrEmpty()) {
                holder.value.setText(R.string.spref_empty_value)
                holder.value.setTypeface(Typeface.MONOSPACE, Typeface.ITALIC)
                holder.value.setTextColor(UiUtils.getColorFromAttr(ctx, R.attr.matTextSecondaryColor))
            } else if (entry.type == "boolean" && rawValue == "true") {
                holder.value.text = rawValue
                holder.value.setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
                holder.value.setTextColor(UiUtils.getColorFromAttr(ctx, R.attr.matAccentColor))
            } else {
                holder.value.text = rawValue
                holder.value.setTypeface(Typeface.MONOSPACE, Typeface.NORMAL)
                holder.value.setTextColor(UiUtils.getColorFromAttr(ctx, R.attr.matTextSecondaryColor))
            }
        }

        override fun getItemCount(): Int = visibleEntries.size

        override fun getFilter(): Filter {
            if (mFilter == null) mFilter = PrefsFilter()
            return mFilter!!
        }

        private inner class PrefsFilter : Filter() {
            @Suppress("UNCHECKED_CAST")
            override fun publishResults(constraint: CharSequence?, results: FilterResults) {
                visibleEntries = (results.values as? MutableList<SPrefsEntry>) ?: ArrayList()
                notifyDataSetChanged()
                val totalCount = synchronized(mLock) { allEntries.size }
                val isFiltered = !TextUtils.isEmpty(constraint)
                fragment.onFilterApplied(visibleEntries.size, totalCount, isFiltered)
            }

            override fun performFiltering(constraint: CharSequence?): FilterResults {
                val snapshot = allEntriesSnapshot()
                val filtered = ListQueryFilter.filter(snapshot, constraint) { entry, query ->
                    entry.name.lowercase(Locale.getDefault()).contains(query) ||
                        (entry.value?.lowercase(Locale.getDefault())?.contains(query) == true) ||
                        entry.type.lowercase(Locale.getDefault()).contains(query)
                }
                return FilterResults().apply {
                    values = filtered.toMutableList()
                    count = filtered.size
                }
            }
        }
    }

    private class VHolder(
        itemView: View,
        private val fragment: SharedPreferencesFragment,
        private val adapter: SPrefsAdapter
    ) : RecyclerView.ViewHolder(itemView) {
        val type: TextView = itemView.findViewById(R.id.type)
        val name: TextView = itemView.findViewById(R.id.name)
        val value: TextView = itemView.findViewById(R.id.value)

        init {
            itemView.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos == RecyclerView.NO_POSITION) return@setOnClickListener
                val entry = adapter.getItem(pos)
                val indexInAll = adapter.indexOfInAll(entry)
                EditDialogFragment().apply {
                    arguments = Bundle().apply {
                        putInt(KEY_INDEX, indexInAll)
                        putString(KEY_TYPE, entry.type)
                        putString(KEY_NAME, entry.name)
                        putString(KEY_VALUE, entry.value ?: "")
                    }
                }.show(fragment.childFragmentManager, "spref_edit")
            }
        }
    }

    companion object {
        private const val TAG = "SharedPreferencesFragment"
        private const val REQ_EDIT = "spref_edit_result"
        private const val REQ_ADD = "spref_add_result"
        private const val KEY_ACTION = "action"
        private const val ACTION_SAVE = "save"
        private const val ACTION_DELETE = "delete"
        private const val KEY_INDEX = "index"
        private const val KEY_TYPE = "type"
        private const val KEY_NAME = "name"
        private const val KEY_VALUE = "value"

        private const val TYPE_STRING = 0
        private const val TYPE_INT = 1
        private const val TYPE_LONG = 2
        private const val TYPE_FLOAT = 3
        private const val TYPE_BOOLEAN = 4
        private const val TYPE_SET = 5

        fun newInstance(args: Bundle?): SharedPreferencesFragment {
            return SharedPreferencesFragment().apply {
                arguments = args
            }
        }

        private fun typeFromString(type: String): Int = when (type) {
            "int" -> TYPE_INT
            "long" -> TYPE_LONG
            "float" -> TYPE_FLOAT
            "boolean" -> TYPE_BOOLEAN
            "set" -> TYPE_SET
            else -> TYPE_STRING
        }

        private fun configureInputType(editText: EditText, valueType: Int) {
            when (valueType) {
                TYPE_INT, TYPE_LONG -> {
                    editText.inputType =
                        InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
                }
                TYPE_FLOAT -> {
                    editText.inputType =
                        InputType.TYPE_CLASS_NUMBER or
                            InputType.TYPE_NUMBER_FLAG_SIGNED or
                            InputType.TYPE_NUMBER_FLAG_DECIMAL
                }
                else -> {
                    editText.inputType =
                        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                }
            }
        }

        private fun validateValue(
            editText: EditText,
            trueRadioButton: RadioButton,
            valueType: Int
        ): String? {
            if (valueType == TYPE_BOOLEAN) {
                return if (trueRadioButton.isChecked) "true" else "false"
            }
            val raw = editText.text.toString()
            val trimmed = raw.trim()
            return when (valueType) {
                TYPE_INT -> if (trimmed.toIntOrNull() != null) trimmed else null
                TYPE_LONG -> if (trimmed.toLongOrNull() != null) trimmed else null
                TYPE_FLOAT -> {
                    val f = trimmed.toFloatOrNull()
                    if (f != null && f.isFinite()) trimmed else null
                }
                else -> raw
            }
        }

        private fun copyToClipboard(context: Context, text: String) {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager?
            cm?.setPrimaryClip(ClipData.newPlainText("preference", text))
            Toast.makeText(context, R.string.copy_toast, Toast.LENGTH_SHORT).show()
        }
    }
}
