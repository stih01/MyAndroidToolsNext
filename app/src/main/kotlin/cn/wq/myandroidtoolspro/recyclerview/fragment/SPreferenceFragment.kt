package cn.wq.myandroidtoolspro.recyclerview.fragment

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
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
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import cn.wq.myandroidtoolspro.R
import cn.wq.myandroidtoolspro.helper.Utils
import cn.wq.myandroidtoolspro.recyclerview.toolbar.RecyclerWithToolbarFragment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

class SPreferenceFragment : RecyclerWithToolbarFragment() {
    private var mAdapter: SPrefsAdapter? = null
    private var clicked_pos = 0
    private var full_path: String? = null
    private var mContext: Context? = null

    override fun onAttach(context: Context) {
        super.onAttach(context)
        mContext = context
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setHasOptionsMenu(true)
    }

    override fun onCreateOptionsMenu(menu: Menu, inflater: MenuInflater) {
        super.onCreateOptionsMenu(menu, inflater)
        val menuItem = menu.add(0, R.id.ok, 0, R.string.add)
        menuItem.setIcon(R.drawable.ic_add_circle_white)
        menuItem.isVisible = false
        menuItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
    }

    override fun onPrepareOptionsMenu(menu: Menu) {
        super.onPrepareOptionsMenu(menu)
        val item = menu.findItem(R.id.ok)
        if (item != null) {
            item.isVisible = recyclerListView!!.isShown()
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == R.id.ok) {
            val f = AddDialogFragment()
            f.setTargetFragment(this, REQUEST_CODE_ADD_DIALOG)
            if (fragmentManager != null) f.show(requireFragmentManager(), "add")
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        mAdapter = SPrefsAdapter(mContext, this)
        setAdapter(mAdapter)

        val data = arguments
        if (data != null) {
            initActionbar(1, data.getString("name"))
            setToolbarLogo(data.getString("packageName"))

            full_path = data.getString("dir")
            if (!TextUtils.isEmpty(data.getString("name"))) {
                full_path = full_path + "/" + data.getString("name")
            }
            startLoadFile()
        }
    }

    private fun startLoadFile() {
        viewLifecycleOwner.lifecycleScope.launch {
            setListShown(shown = false, animate = true)
            try {
                val result = withContext(Dispatchers.IO) {
                    if (!Utils.isRootGrantedOrInit()) null else loadPreferencesInternal()
                }
                if (result == null) {
                    setEmptyText(getString(R.string.failed_to_gain_root))
                    mAdapter!!.setData(mutableListOf())
                    setListShown(true, isResumed)
                    return@launch
                }
                mAdapter!!.setData(result)
                setListShown(true, isResumed)
                if (activity != null) requireActivity().invalidateOptionsMenu()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Load preferences failed", e)
                setListShown(shown = true, animate = true)
            }
        }
    }

    @Throws(Exception::class)
    private fun loadPreferencesInternal(): MutableList<SPrefsEntry> {
        val targetCache = Utils.getTempSPfrefsPath(mContext!!)
        val prefix: String = suPrefix
        val cmd = (if (TextUtils.isEmpty(prefix)) "" else "$prefix'") +
                "cat " + full_path + " > " + targetCache +
                (if (TextUtils.isEmpty(prefix)) "" else "'")

        if (Utils.runRootCommand(cmd)) {
            val list: MutableList<SPrefsEntry> = ArrayList()
            val parser = Xml.newPullParser()
            FileInputStream(targetCache).use { `in` ->
                parser.setInput(`in`, "UTF-8")
                var type: Int
                while ((parser.next().also { type = it }) != XmlPullParser.END_DOCUMENT) {
                    if (type == XmlPullParser.START_TAG && "map" != parser.name) {
                        if ("set" == parser.name) {
                            list.add(parseStringSet(parser))
                        } else {
                            val entry = SPrefsEntry()
                            entry.type = parser.name
                            val attrCount = parser.attributeCount
                            for (i in 0..<attrCount) {
                                if ("name" == parser.getAttributeName(i)) {
                                    entry.name = parser.getAttributeValue(i)
                                } else if ("value" == parser.getAttributeName(i)) {
                                    entry.value = parser.getAttributeValue(i)
                                }
                            }
                            if (entry.value == null) {
                                entry.value = parser.nextText()
                            }
                            list.add(entry)
                        }
                    }
                }
            }
            return list
        } else {
            throw Exception("Failed to gain root")
        }
    }

    @Throws(XmlPullParserException::class, IOException::class)
    private fun parseStringSet(parser: XmlPullParser): SPrefsEntry {
        val entry = SPrefsEntry()
        entry.name = parser.getAttributeValue(0)
        val sb = StringBuilder()
        val depth = parser.depth
        var type: Int
        while ((parser.next().also { type = it }) != XmlPullParser.END_DOCUMENT &&
            (type != XmlPullParser.END_TAG || parser.depth > depth)
        ) {
            if (type == XmlPullParser.END_TAG || type == XmlPullParser.TEXT) continue
            sb.append(parser.nextText()).append("\n")
        }
        if (sb.isNotEmpty()) sb.deleteCharAt(sb.length - 1)
        entry.type = "set"
        entry.value = sb.toString()
        return entry
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (data == null) return
        if (requestCode == REQUEST_CODE_EDIT_DIALOG) {
            if (resultCode == Activity.RESULT_OK) {
                mAdapter!!.updateLine(clicked_pos, data.getStringExtra("value"))
                saveToFile()
            } else if (resultCode == Activity.RESULT_FIRST_USER) {
                mAdapter!!.deleteLine(clicked_pos)
                saveToFile()
            }
        } else if (requestCode == REQUEST_CODE_ADD_DIALOG && resultCode == Activity.RESULT_OK) {
            val value = data.getStringExtra("value")
            val name = data.getStringExtra("name")
            val type = data.getStringExtra("type")
            val list = mAdapter!!.list
            var isExists = false
            for (entry in list) {
                if (TextUtils.equals(name, entry.name)) {
                    entry.value = value
                    entry.type = type
                    isExists = true
                    break
                }
            }
            if (!isExists) {
                val entry = SPrefsEntry()
                entry.value = value
                entry.name = name
                entry.type = type
                list.add(entry)
            }
            mAdapter!!.setData(list)
            saveToFile()
        }
    }

    private fun saveToFile() {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val serializer = Xml.newSerializer()
                    val tempPath = Utils.getTempSPfrefsPath(mContext!!)
                    FileOutputStream(tempPath).use { out ->
                        serializer.setFeature(
                            "http://xmlpull.org/v1/doc/features.html#indent-output",
                            true
                        )
                        serializer.setOutput(out, "utf-8")
                        serializer.startDocument("utf-8", true)
                        serializer.startTag(null, "map")
                        for (entry in mAdapter!!.list) {
                            serializer.startTag(null, entry.type)
                            serializer.attribute(null, "name", entry.name)
                            when (entry.type) {
                                "set" -> {
                                    val strings: Array<String?> =
                                        entry.value!!.split("\n".toRegex())
                                            .dropLastWhile { it.isEmpty() }
                                            .toTypedArray()
                                    for (s in strings) {
                                        serializer.startTag(null, "string")
                                        serializer.text(s)
                                        serializer.endTag(null, "string")
                                    }
                                }

                                "string" -> {
                                    serializer.text(entry.value)
                                }

                                else -> {
                                    serializer.attribute(null, "value", entry.value)
                                }
                            }
                            serializer.endTag(null, entry.type)
                        }
                        serializer.endTag(null, "map")
                        serializer.endDocument()
                        out.flush()
                    }
                    val prefix: String = suPrefix
                    val cmd = (if (TextUtils.isEmpty(prefix)) "" else "$prefix'") +
                            "cat " + tempPath + " > " + full_path +
                            (if (TextUtils.isEmpty(prefix)) "" else "'")
                    if (!Utils.runRootCommand(cmd)) throw Exception("Save Failed")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Save failed", e)
                Toast.makeText(mContext, "Save Failed", Toast.LENGTH_SHORT).show()
            }
        }
    }

    class EditDialogFragment : DialogFragment() {
        private var editText: EditText? = null
        private var trueRadioButton: RadioButton? = null
        private var valueType = 0

        override fun onCreateView(
            inflater: LayoutInflater,
            container: ViewGroup?,
            savedInstanceState: Bundle?
        ): View? {
            if (dialog != null) dialog!!.setTitle(R.string.edit)
            val rootView = inflater.inflate(R.layout.dialog_spref_edit, container, false)

            val args = arguments ?: return rootView
            val typeString = args.getString("type")
            val mValue = args.getString("value")

            (rootView.findViewById<View?>(R.id.type) as TextView).text = getString(
                R.string.format_type,
                typeString
            )
            val nameTv = rootView.findViewById<TextView>(R.id.name)
            nameTv.text = getString(R.string.format_name, args.getString("name"))
            nameTv.setTextIsSelectable(true)

            editText = rootView.findViewById(R.id.value)
            val radioGroup = rootView.findViewById<RadioGroup>(R.id.boolChoose)

            when (typeString) {
                "int" -> valueType = 1
                "long" -> valueType = 2
                "float" -> valueType = 3
                "boolean" -> valueType = 4
            }

            val falseRadioButton: RadioButton
            if (dialog != null && dialog!!.window != null) dialog!!.window!!
                .setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
            if (valueType == 4) {
                editText!!.visibility = View.INVISIBLE
                radioGroup.visibility = View.VISIBLE
                trueRadioButton = rootView.findViewById(R.id.trueValue)
                falseRadioButton = rootView.findViewById(R.id.falseValue)
                if ("true" == mValue) trueRadioButton!!.setChecked(true)
                else falseRadioButton.setChecked(true)
            } else {
                if (valueType == 1 || valueType == 2) editText!!.setInputType(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED)
                else if (valueType == 3) editText!!.setInputType(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED or InputType.TYPE_NUMBER_FLAG_DECIMAL)
                editText!!.setText(mValue)
                editText!!.setSelection(editText!!.length())
            }
            rootView.findViewById<View?>(R.id.ok)
                .setOnClickListener { _: View? -> performOk() }
            rootView.findViewById<View?>(R.id.delete)
                .setOnClickListener { _: View? ->
                    if (targetFragment != null) targetFragment!!.onActivityResult(
                        getTargetRequestCode(),
                        Activity.RESULT_FIRST_USER,
                        null
                    )
                    dismiss()
                }
            rootView.findViewById<View?>(R.id.cancel)
                .setOnClickListener { _: View? -> dismiss() }
            return rootView
        }

        private fun performOk() {
            val valueString = editText!!.getText().toString().trim { it <= ' ' }
            try {
                when (valueType) {
                    1 -> {
                        valueString.toInt()
                        setTheResult(valueString)
                    }

                    2 -> {
                        valueString.toLong()
                        setTheResult(valueString)
                    }

                    3 -> {
                        valueString.toFloat()
                        setTheResult(valueString)
                    }

                    4 -> {
                        setTheResult(if (trueRadioButton!!.isChecked) "true" else "false")
                    }

                    else -> {
                        setTheResult(editText!!.getText().toString())
                    }
                }
            } catch (_: NumberFormatException) {
                editText!!.error = getString(R.string.input_error_int)
            }
        }

        private fun setTheResult(value: String?) {
            val data = Intent()
            data.putExtra("value", value)
            if (targetFragment != null) targetFragment!!.onActivityResult(
                getTargetRequestCode(),
                Activity.RESULT_OK,
                data
            )
            dismiss()
        }
    }

    class AddDialogFragment : DialogFragment() {
        private val typeValues: Array<String> =
            arrayOf("string", "int", "long", "float", "boolean")

        override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
            val rootView = LayoutInflater.from(requireContext())
                .inflate(R.layout.dialog_spref_add, null, false)
            val spinner = rootView.findViewById<Spinner>(R.id.type)
            val nameEtv = rootView.findViewById<EditText>(R.id.name)
            val valueEtv = rootView.findViewById<EditText>(R.id.value)
            val radioGroup = rootView.findViewById<RadioGroup>(R.id.boolChoose)
            val trueRadioButton = rootView.findViewById<RadioButton>(R.id.trueValue)
            val falseRadioButton = rootView.findViewById<RadioButton>(R.id.falseValue)

            val arrayAdapter = ArrayAdapter(
                requireContext(),
                android.R.layout.simple_spinner_item,
                typeValues
            )
            arrayAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            spinner.setAdapter(arrayAdapter)
            spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    parent: AdapterView<*>?,
                    view: View?,
                    position: Int,
                    id: Long
                ) {
                    radioGroup.visibility = if (position == 4) View.VISIBLE else View.INVISIBLE
                    valueEtv.visibility = if (position == 4) View.INVISIBLE else View.VISIBLE
                    valueEtv.getText().clear()
                    when (position) {
                        1, 2 -> valueEtv.setInputType(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED)
                        3 -> valueEtv.setInputType(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED or InputType.TYPE_NUMBER_FLAG_DECIMAL)
                        4 -> falseRadioButton.setChecked(true)
                    }
                }

                override fun onNothingSelected(parent: AdapterView<*>?) {
                }
            }

            return AlertDialog.Builder(requireContext()).setTitle(R.string.add)
                .setView(rootView)
                .setPositiveButton(
                    R.string.ok
                ) { _: DialogInterface?, _: Int ->
                    val spinnerPos = spinner.selectedItemPosition
                    val data = Intent()
                    data.putExtra("type", typeValues[spinnerPos])
                    data.putExtra("name", nameEtv.getText().toString())
                    data.putExtra(
                        "value",
                        if (spinnerPos == 4) (if (trueRadioButton.isChecked) "true" else "false") else valueEtv.getText()
                            .toString()
                    )
                    if (targetFragment != null) targetFragment!!.onActivityResult(
                        getTargetRequestCode(),
                        Activity.RESULT_OK,
                        data
                    )
                }
                .setNegativeButton(R.string.cancel, null)
                .create()
        }
    }

    private class SPrefsEntry {
        var type: String? = null
        var name: String? = null
        var value: String? = null
    }

    private class SPrefsAdapter(
        private val mContext: Context?,
        private val fragment: SPreferenceFragment
    ) :
        RecyclerView.Adapter<RecyclerView.ViewHolder?>() {
        private val mList: MutableList<SPrefsEntry> = ArrayList()

        fun setData(list: MutableList<SPrefsEntry>?) {
            mList.clear()
            if (list != null) mList.addAll(list)
            notifyDataSetChanged()
        }

        val list: MutableList<SPrefsEntry>
            get() = ArrayList(mList)

        fun updateLine(pos: Int, newValue: String?) {
            val entry = mList[pos]
            entry.value = newValue
            mList[pos] = entry
            notifyItemChanged(pos + 1)
        }

        fun deleteLine(pos: Int) {
            mList.removeAt(pos)
            notifyItemRemoved(pos + 1)
        }

        fun getItem(pos: Int): Any {
            return mList[pos]
        }

        override fun getItemViewType(position: Int): Int {
            return if (position == 0) TYPE_HEADER else TYPE_LIST
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            return VHolder(
                LayoutInflater.from(mContext).inflate(R.layout.item_sharedpref_row, parent, false),
                viewType == TYPE_HEADER,
                fragment,
                this@SPrefsAdapter
            )
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            if (getItemViewType(position) == TYPE_LIST) {
                val vHolder = holder as VHolder
                val entry = mList[position - 1]
                vHolder.type.text = entry.type
                vHolder.name.text = entry.name
                vHolder.value.text = entry.value
            }
        }

        override fun getItemCount(): Int {
            return mList.size + 1
        }

        private val TYPE_HEADER = 0
        private val TYPE_LIST = 1
    }

    private class VHolder(
        itemView: View,
        isHeader: Boolean,
        private val fragment: SPreferenceFragment,
        private val adapter: SPrefsAdapter
    ) : RecyclerView.ViewHolder(itemView) {
        val type: TextView = itemView.findViewById(R.id.type)
        val name: TextView = itemView.findViewById(R.id.name)
        val value: TextView = itemView.findViewById(R.id.value)

        init {

            if (isHeader) {
                itemView.setBackgroundColor(
                    ContextCompat.getColor(
                        itemView.context,
                        R.color.actionbar_color_light
                    )
                )
                type.setText(R.string.type)
                name.setText(R.string.name)
                value.setText(R.string.value)
            } else {
                itemView.setOnClickListener { _ ->
                    val pos = layoutPosition
                    if (pos == 0) return@setOnClickListener
                    val clickedPos = pos - 1
                    val entry: SPrefsEntry = adapter.getItem(clickedPos) as SPrefsEntry
                    val dialog = EditDialogFragment()
                    dialog.setTargetFragment(fragment, REQUEST_CODE_EDIT_DIALOG)
                    val args = Bundle()
                    args.putString("type", entry.type)
                    args.putString("name", entry.name)
                    args.putString("value", entry.value)
                    dialog.setArguments(args)
                    if (fragment.fragmentManager != null) dialog.show(
                        fragment.requireFragmentManager(),
                        "sp"
                    )
                }
            }
        }
    }

    companion object {
        private const val TAG = "SPreferenceFragment"
        private const val REQUEST_CODE_EDIT_DIALOG = 2
        private const val REQUEST_CODE_ADD_DIALOG = 3
        private var sSuPrefix: String? = null
        fun newInstance(args: Bundle?): SPreferenceFragment {
            val fragment = SPreferenceFragment()
            fragment.setArguments(args)
            return fragment
        }

        @get:Synchronized
        private val suPrefix: String
            get() {
                if (sSuPrefix == null) {
                    val mmDiag =
                        Utils.runRootCommandForResult("su -mm -c 'ls -1 /data/data 2>/dev/null'")
                    sSuPrefix =
                        if (mmDiag != null && mmDiag.size > 5) "su -mm -c " else ""
                }
                return sSuPrefix!!
            }
    }
}
