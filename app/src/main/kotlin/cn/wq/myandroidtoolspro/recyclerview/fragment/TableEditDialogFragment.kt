package cn.wq.myandroidtoolspro.recyclerview.fragment

import android.app.Activity
import android.app.Dialog
import android.content.ContentValues
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.graphics.BitmapFactory
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.util.Base64
import android.util.SparseBooleanArray
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import cn.wq.myandroidtoolspro.R
import cn.wq.myandroidtoolspro.helper.Utils
import java.util.Locale
import java.util.Objects

/**
 * Created by wangqi on 2017/8/18.
 */
class TableEditDialogFragment : DialogFragment(), View.OnClickListener {
    private var table_name: String? = null
    private var titles: Array<String?> = emptyArray()
    private var isPrimaryKey: SparseBooleanArray? = null

    //		private SparseBooleanArray isBlob;
    private var query_statement: String? = null
    private var row = 0
    private var page = 0

    //        private final String[] typesConstant=new String[]{"integer","numeric","real","blob","text"};
    private var types: Array<String?> = emptyArray()
    private var isAddMode = false
    private var isCloneMode = false
    private var valueList: ArrayList<String?>? = null

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        val args = arguments
        //			titles = args.getStringArray("titles");
        table_name = Objects.requireNonNull<Bundle?>(args).getString("table_name")
        row = args!!.getInt("row", -1)
        page = args.getInt("page", 1)
        isCloneMode = args.getBoolean("isClone", false)
        if (row < 0) {  //新增模式
            isAddMode = true
            Objects.requireNonNull<Dialog?>(dialog).setTitle(R.string.add)
        } else {
            if (isCloneMode) { //clone模式
                Objects.requireNonNull<Dialog?>(dialog).setTitle(R.string.clone_record)
            } else {    //edit模式
                Objects.requireNonNull<Dialog?>(dialog).setTitle("Row:#$row")
            }
            query_statement = args.getString("query_statement")
        }

        valueList = args.getStringArrayList("value")

        isPrimaryKey = SparseBooleanArray()

        //			isBlob = new SparseBooleanArray();
        val db = SQLiteDatabase.openDatabase(Utils.getTempDBPath(requireContext()), null, 0)
        val typeCursor = db.rawQuery("PRAGMA table_info($table_name)", null)
        types = arrayOfNulls(typeCursor.count)
        titles = arrayOfNulls(typeCursor.count)
        var index = 0
        while (typeCursor.moveToNext()) {
            if (typeCursor.getInt(typeCursor.getColumnIndexOrThrow("pk")) > 0) {
//                isPrimaryKey.put(typeCursor.getPosition(), true);
                isPrimaryKey!!.put(index, true)
            }
            types[index] = typeCursor.getString(typeCursor.getColumnIndexOrThrow("type"))
            titles[index++] = typeCursor.getString(typeCursor.getColumnIndexOrThrow("name"))
        }
        typeCursor.close()
        db.close()

        val rootView = inflater.inflate(R.layout.dialog_table_edit, null)
        rootView.findViewById<View?>(R.id.cancel).setOnClickListener(this)
        dialog!!.window!!.setSoftInputMode( //pro默认显示键盘
            WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
        )
        rootView.findViewById<View?>(R.id.ok).setOnClickListener(this)

        val content = rootView.findViewById<LinearLayout>(R.id.content)
        content.setPadding(15, 15, 15, 15)
        val size = titles.size
        for (i in 0..<size) {
            val t = TextView(context)
            t.text = titles[i] + ":"
            content.addView(t)
            val isBlob = "blob".equals(types[i], ignoreCase = true)
            if (isBlob) {
                if (isAddMode) {
                    val tv = TextView(context)
                    tv.text = "   **ignoe blob type**"
                    tv.setId(i)
                    content.addView(tv)
                } else {
                    var isImage = false
                    val encodeStr = getValue(i)

                    if (!TextUtils.isEmpty(encodeStr) && encodeStr!!.length > 8) {
                        val bytes = Base64.decode(encodeStr, Base64.DEFAULT)

                        val len = bytes.size
                        if ((bytes[0].toInt() == -1 && bytes[1].toInt() == -40 && bytes[len - 2].toInt() == -1 && bytes[len - 1].toInt() == -39) || (bytes[0].toInt() == -119 && bytes[1].toInt() == 80 && bytes[2].toInt() == 78 && bytes[3].toInt() == 71 && bytes[4].toInt() == 13 && bytes[5].toInt() == 10 && bytes[6].toInt() == 26 && bytes[7].toInt() == 10)) {
                            isImage = true
                            val imageView = ImageView(context)
                            imageView.setId(i)
                            imageView.setImageBitmap(
                                BitmapFactory.decodeByteArray(
                                    bytes, 0, bytes.size
                                )
                            )
                            content.addView(imageView)
                        }
                    }
                    if (!isImage) {
                        val tv = TextView(context)
                        tv.setId(i)
                        tv.text = if (TextUtils.isEmpty(encodeStr)) "" else "   *(BLOB data)*"
                        content.addView(tv)
                    }
                }
            } else {
                val v = EditText(context)
                v.setId(i)
                v.textSize = 18f
                if (!isAddMode) {
                    v.setText(getValue(i))
                }
                setInputType(types[i]!!, v)


                //不能修改
                content.addView(v)
            }
        }

        return rootView
    }

    private fun getValue(index: Int): String? {
        if (valueList == null || index < 0 || index >= valueList!!.size) {
            return ""
        }
        return valueList!![index]
    }

    private fun setInputType(type: String, editText: EditText) {
        when (type.lowercase(Locale.getDefault())) {
            "integer", "numeric" -> editText.setInputType(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED)
            "real" -> editText.setInputType(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED or InputType.TYPE_NUMBER_FLAG_DECIMAL)
            else -> {}
        }
    }

    override fun onClick(view: View) {
        val id = view.id
        if (id == R.id.ok) {
            if (getView() == null) {
                dismiss()
                return
            }
            val values = ArrayList<String?>()
            val db = SQLiteDatabase.openDatabase(Utils.getTempDBPath(requireContext()), null, 0)
            val cv = ContentValues()
            val size = titles.size
            for (i in 0..<size) {
                val v = requireView().findViewById<View?>(i) ?: continue
                //修改模式 忽略主键
                val isIgnoreToChange = !isAddMode && !isCloneMode && isPrimaryKey!!.get(i)

                if (v is EditText) {
                    values.add(v.getText().toString())
                    if (!isIgnoreToChange && !"blob".equals(types[i], ignoreCase = true)) {
                        cv.put(titles[i], v.getText().toString())
                    }
                } else if (v is TextView || v is ImageView) { //blob（图片）
                    val value = requireArguments().getStringArrayList("value")
                    val encodeStr = value!![i]
                    values.add(encodeStr)
                    if (!isIgnoreToChange) {
                        if (!TextUtils.isEmpty(encodeStr)) {
                            val bytes = Base64.decode(encodeStr, Base64.DEFAULT)
                            cv.put(titles[i], bytes)
                        } else {
                            cv.putNull(titles[i])
                        }
                    }
                }
            }

            try {
                if (isAddMode || isCloneMode) {
//                            db.insert(table_name, null, cv);
                    db.insertOrThrow(table_name!!, null, cv)
                    Objects.requireNonNull<Fragment?>(targetFragment)
                        .onActivityResult(getTargetRequestCode(), Activity.RESULT_OK, null)
                    dismiss()
                } else {
                    val sb = StringBuilder()
                    sb.append("rowid = (select rowid from ")
                    sb.append(table_name)
                    if (query_statement != null) {
                        sb.append(" where ")
                        sb.append(query_statement)
                    }
                    sb.append(" limit 1 offset ")
                    //                        sb.append(row - 1);
                    sb.append((page - 1) * TableSingleFragment.NUM_PER_PAGE + row - 1)
                    sb.append(")")
                    // fixme: 2018/8/16 isPrimaryKey已排除了主键，可能还需要提示unique字段
                    db.update(table_name!!, cv, sb.toString(), null)
                    val data = Intent()
                    data.putStringArrayListExtra("values", values)
                    data.putExtra("row", row)
                    Objects.requireNonNull<Fragment?>(targetFragment)
                        .onActivityResult(getTargetRequestCode(), Activity.RESULT_OK, data)
                    dismiss()
                }
            } catch (e: Exception) {
                e.printStackTrace()
                Toast.makeText(context, e.message, Toast.LENGTH_SHORT).show()
            }
            db.close()
        } else if (id == R.id.cancel) {
            dismiss()
        }
    }
}