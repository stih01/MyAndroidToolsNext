package cn.wq.myandroidtoolspro.recyclerview.fragment

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.graphics.Paint
import android.os.Bundle
import android.text.TextUtils
import android.util.Base64
import android.util.Log
import android.util.SparseArray
import android.util.SparseBooleanArray
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import android.widget.TextView.OnEditorActionListener
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.view.MenuProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import cn.wq.myandroidtoolspro.R
import cn.wq.myandroidtoolspro.helper.Utils
import cn.wq.myandroidtoolspro.recyclerview.toolbar.BaseFragment
import cn.wq.myandroidtoolspro.views.DataGrid
import cn.wq.myandroidtoolspro.views.DataGrid.OnLongPressListener
import cn.wq.myandroidtoolspro.views.DataGrid.OnSelectChangedListener
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Arrays
import kotlin.math.ceil
import kotlin.math.max

class TableSingleFragment : BaseFragment(), MenuProvider {
    private var progressContainer: View? = null
    private var dataGridParent: View? = null
    private var operationParent: View? = null
    private var dataGrid: DataGrid? = null
    private var pageEditText: EditText? = null
    private var totalPageTv: TextView? = null
    private var previousBtn: ImageButton? = null
    private var nextBtn: ImageButton? = null
    private var firstBtn: ImageButton? = null
    private var lastBtn: ImageButton? = null
    private var tableFields: Array<String?>? = null
    private var table_name: String? = null
    private var query_value: String? = null
    private var query_statement: String? = null
    private var field_pos = 0
    private var operation_pos = 0
    private var fullPath: String? = null
    private var selected_row = -1
    private var currentPage = 1
    private var totalPage = 0
    private var mContext: Context? = null
    private var hasWal = false

    override fun onAttach(context: Context) {
        super.onAttach(context)
        mContext = context
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        requireActivity().addMenuProvider(this, getViewLifecycleOwner(), Lifecycle.State.RESUMED)

        val args = arguments
        if (args != null) {
            table_name = args.getString("table")
            fullPath = args.getString("fullPath")
            hasWal = args.getBoolean("hasWal")
            setToolbarLogo(args.getString("packageName"))
        }

        initActionbar(1, table_name)
        table_name = "`" + table_name + "`"

        startLoadData(query_statement)

        pageEditText!!.setSelection(pageEditText!!.getText().length)
        pageEditText!!.setOnEditorActionListener(OnEditorActionListener { v: TextView?, actionId: Int, event: KeyEvent? ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                val text = v!!.getText().toString()
                currentPage = if (TextUtils.isEmpty(text)) 1 else max(1, text.toInt())
                val imm =
                    mContext!!.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager?
                imm?.hideSoftInputFromWindow(pageEditText!!.windowToken, 0)
                startLoadData(query_statement)
                return@OnEditorActionListener true
            }
            false
        })
        previousBtn!!.setOnClickListener { v: View? ->
            if (currentPage > 1) {
                currentPage--
                startLoadData(query_statement)
            }
        }
        nextBtn!!.setOnClickListener { v: View? ->
            if (currentPage < totalPage) {
                currentPage++
                startLoadData(query_statement)
            }
        }
        firstBtn!!.setOnClickListener { v: View? ->
            if (currentPage != 1) {
                currentPage = 1
                startLoadData(query_statement)
            }
        }
        lastBtn!!.setOnClickListener { v: View? ->
            if (currentPage != totalPage) {
                currentPage = totalPage
                startLoadData(query_statement)
            }
        }
    }

    private fun startLoadData(query: String?) {
        viewLifecycleOwner.lifecycleScope.launch {
            dataGridParent?.visibility = View.INVISIBLE
            progressContainer?.visibility = View.VISIBLE
            try {
                val result = withContext(Dispatchers.IO) {
                    val dataResult = DataResult()
                    val density = resources.displayMetrics.density
                    val paint = Paint()
                    paint.textSize = 14 * density
                    val textPadding = (10 * density).toInt()
                    val maxCellWidth = (200 * density).toInt()
                    val biggerThanMax = SparseBooleanArray()

                    SQLiteDatabase.openDatabase(
                        Utils.getTempDBPath(mContext!!),
                        null,
                        SQLiteDatabase.OPEN_READONLY
                    ).use { db ->
                        val totalSql = StringBuilder("SELECT COUNT(*) FROM ").append(table_name)
                        if (!TextUtils.isEmpty(query)) totalSql.append(" WHERE ").append(query)
                        db.rawQuery(totalSql.toString(), null).use { totalCursor ->
                            if (totalCursor != null && totalCursor.moveToFirst()) {
                                dataResult.totalPage =
                                    ceil((totalCursor.getInt(0) / NUM_PER_PAGE.toFloat()).toDouble()).toInt()
                            }
                        }
                        val sb = StringBuilder("SELECT * FROM ").append(table_name)
                        if (query != null) sb.append(" WHERE ").append(query)
                        sb.append(" LIMIT ")
                            .append((currentPage - 1) * NUM_PER_PAGE)
                            .append(",")
                            .append(NUM_PER_PAGE)

                        dataResult.maps = SparseArray()
                        dataResult.widthList = ArrayList()
                        db.rawQuery(sb.toString(), null).use { cursor ->
                            if (cursor != null) {
                                val names = cursor.columnNames
                                tableFields = names
                                for (i in names.indices) {
                                    val measuredTitleWidth =
                                        (paint.measureText(names[i])).toInt() + textPadding * 2
                                    if (measuredTitleWidth > maxCellWidth) biggerThanMax.put(
                                        i,
                                        true
                                    )
                                    dataResult.widthList.add(measuredTitleWidth)
                                }
                                val titles = ArrayList<String?>(Arrays.asList(*names))
                                dataResult.maps.put(0, titles)

                                var num = 0
                                val column = cursor.columnCount
                                while (cursor.moveToNext()) {
                                    num++
                                    val values = ArrayList<String?>()
                                    for (i in 0..<column) {
                                        var value: String
                                        if (cursor.isNull(i)) value = ""
                                        else {
                                            try {
                                                value = cursor.getString(i)
                                            } catch (e: SQLiteException) {
                                                val bytes = cursor.getBlob(i)
                                                value =
                                                    if (bytes == null) "" else Base64.encodeToString(
                                                        bytes,
                                                        Base64.DEFAULT
                                                    )
                                            }
                                        }
                                        values.add(value)
                                        if (num <= 50) {
                                            val measureValue =
                                                if (value.contains("\n")) value.substring(
                                                    0,
                                                    value.indexOf("\n")
                                                ) else value
                                            val measureWidth =
                                                (paint.measureText(measureValue)).toInt() + textPadding * 2
                                            if (dataResult.widthList[i]!! < measureWidth) dataResult.widthList[i] =
                                                measureWidth
                                        }
                                    }
                                    dataResult.maps.put(num, values)
                                }
                                for (i in 0..<column) {
                                    if (!biggerThanMax.get(i) && dataResult.widthList[i]!! > maxCellWidth) dataResult.widthList[i] =
                                        maxCellWidth
                                    dataResult.widthList[i] =
                                        (if (i == 0) 0 else dataResult.widthList[i - 1])!! + dataResult.widthList[i]!!
                                }
                            }
                        }
                    }
                    dataResult
                }
                dataGridParent?.visibility = View.VISIBLE
                progressContainer?.visibility = View.INVISIBLE
                totalPage = result.totalPage
                if (totalPage > 1) {
                    totalPageTv?.text = getString(R.string.pre_total_page, totalPage)
                    pageEditText?.setText(currentPage.toString())
                    operationParent?.visibility = View.VISIBLE
                } else {
                    operationParent?.visibility = View.GONE
                }
                dataGrid?.setData(result.maps, result.widthList)
                dataGrid?.setOnLongPressListener(object : OnLongPressListener {
                    override fun onLongPress(selectedRow: Int, values: ArrayList<String?>?) {
                        this@TableSingleFragment.showEditDialog(selectedRow, values)
                    }
                })
                dataGrid?.setOnSelectChangedListener(object : OnSelectChangedListener {
                    override fun onSelectChanged(selectedRow: Int, value: ArrayList<String?>?) {
                        selected_row = selectedRow
                        if (activity != null) requireActivity().invalidateOptionsMenu()
                    }
                })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Load data failed", e)
                progressContainer?.visibility = View.INVISIBLE
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val rootView = inflater.inflate(R.layout.datagrid_with_toolbar_fragment, container, false)
        progressContainer = rootView.findViewById(R.id.progressContainer)
        dataGrid = rootView.findViewById(R.id.datagrid)
        dataGridParent = rootView.findViewById(R.id.datagrid_parent)
        operationParent = rootView.findViewById(R.id.operation_parent)
        pageEditText = rootView.findViewById(R.id.page)
        previousBtn = rootView.findViewById(R.id.page_previous)
        nextBtn = rootView.findViewById(R.id.page_next)
        firstBtn = rootView.findViewById(R.id.page_first)
        lastBtn = rootView.findViewById(R.id.page_last)
        totalPageTv = rootView.findViewById(R.id.total_page)
        return rootView
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != Activity.RESULT_OK || data == null) return
        when (requestCode) {
            REQUEST_CODE_QUERY -> {
                field_pos = data.getIntExtra("field_pos", 0)
                operation_pos = data.getIntExtra("operation_pos", 0)
                query_value = data.getStringExtra("query_value")
                query_statement = data.getStringExtra("query_statement")
                currentPage = 1
                startLoadData(query_statement)
            }

            REQUEST_CODE_EDIT -> {
                val values = data.getStringArrayListExtra("values")
                val row = data.getIntExtra("row", 0)
                dataGrid!!.updateLine(row, values)
                saveToSourceData()
            }

            REQUEST_CODE_ADD -> {
                startLoadData(query_statement)
                saveToSourceData()
            }

            REQUEST_CODE_DELETE_CUR_PAGE -> {
                performDeleteCurrentPage()
            }
        }
    }

    private fun performDeleteCurrentPage() {
        if (selected_row >= 0) {
            selected_row = -1
            if (activity != null) requireActivity().invalidateOptionsMenu()
        }
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val sb = StringBuilder()
                    sb.append("rowid in (select rowid from ").append(table_name)
                    if (query_statement != null) sb.append(" where ").append(query_statement)
                    sb.append(" limit ")
                        .append((currentPage - 1) * NUM_PER_PAGE).append(",")
                        .append(NUM_PER_PAGE).append(");")
                    SQLiteDatabase.openDatabase(
                        Utils.getTempDBPath(mContext!!),
                        null,
                        SQLiteDatabase.OPEN_READWRITE
                    ).use { db ->
                        db.delete(table_name!!.replace("`", ""), sb.toString(), null)
                    }
                    saveToSourceDataInternal()
                }
                Toast.makeText(mContext, "Deleted", Toast.LENGTH_SHORT).show()
                startLoadData(query_statement)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Delete current page failed", e)
            }
        }
    }

    override fun onCreateMenu(menu: Menu, inflater: MenuInflater) {
        inflater.inflate(R.menu.table, menu)
    }

    override fun onPrepareMenu(menu: Menu) {
        menu.findItem(R.id.edit).isVisible = selected_row > 0
        menu.findItem(R.id.delete).isVisible = selected_row > 0
        menu.findItem(R.id.clone).isVisible = selected_row > 0
    }

    override fun onMenuItemSelected(item: MenuItem): Boolean {
        when (val id = item.itemId) {
            R.id.create_table_statement -> {
                showCreateTableStatement()
                return true
            }

            R.id.table_search -> {
                val query = TableQueryDialogFragment()
                query.setTargetFragment(this, REQUEST_CODE_QUERY)
                val args = Bundle()
                args.putStringArray("fields", tableFields)
                args.putInt("field_pos", field_pos)
                args.putInt("operation_pos", operation_pos)
                args.putString("query_value", query_value)
                query.setArguments(args)
                if (fragmentManager != null) query.show(requireFragmentManager(), "query")
                return true
            }

            R.id.edit if selected_row > 0 -> {
                showEditDialog(
                    selected_row,
                    dataGrid!!.data?.get(selected_row) as? ArrayList<String?>?
                )
                return true
            }

            R.id.delete if selected_row > 0 -> {
                performDeleteSelectedRow()
                return true
            }

            R.id.add -> {
                val dialog = TableEditDialogFragment()
                dialog.setTargetFragment(this, REQUEST_CODE_ADD)
                val args = Bundle()
                args.putString("table_name", table_name)
                dialog.setArguments(args)
                if (fragmentManager != null) dialog.show(requireFragmentManager(), "add")
                return true
            }

            R.id.delete_current_page -> {
                val dialog = EnsureDialogFragment.newInstance(
                    getString(R.string.warning),
                    getString(R.string.delete_current_page_warning)
                )
                dialog.setTargetFragment(this, REQUEST_CODE_DELETE_CUR_PAGE)
                if (fragmentManager != null) dialog.show(
                    requireFragmentManager(),
                    "delete_cur_page"
                )
                return true
            }

            R.id.clone if selected_row > 0 -> {
                showEditDialog(
                    true,
                    selected_row,
                    dataGrid!!.data?.get(selected_row) as? ArrayList<String?>?
                )
                return true
            }

            else -> return false
        }
    }

    private fun showCreateTableStatement() {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val sql = withContext(Dispatchers.IO) {
                    val sb =
                        StringBuilder("SELECT sql FROM sqlite_master WHERE type='table' AND name= ")
                    DatabaseUtils.appendEscapedSQLString(sb, table_name!!.replace("`", ""))
                    var sqlResult: String? = null
                    SQLiteDatabase.openDatabase(
                        Utils.getTempDBPath(mContext!!),
                        null,
                        SQLiteDatabase.OPEN_READONLY
                    ).use { db ->
                        db.rawQuery(sb.toString(), null).use { cursor ->
                            if (cursor != null && cursor.moveToFirst()) sqlResult =
                                cursor.getString(0)
                        }
                    }
                    sqlResult ?: ""
                }
                if (TextUtils.isEmpty(sql)) return@launch
                val tv = TextView(mContext)
                tv.textSize = 14f
                val padding = (16 * resources.displayMetrics.density).toInt()
                tv.setPadding(padding, padding, padding, padding)
                tv.setTextIsSelectable(true)
                tv.text = sql
                AlertDialog.Builder(mContext!!).setTitle(R.string.create_table_statement)
                    .setView(tv).setPositiveButton(R.string.ok, null).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Show create statement failed", e)
            }
        }
    }

    private fun performDeleteSelectedRow() {
        val rowToDelete = selected_row
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val sb = StringBuilder()
                    sb.append("rowid = (select rowid from ").append(table_name)
                    if (query_statement != null) sb.append(" where ").append(query_statement)
                    sb.append(" limit 1 offset ")
                        .append((currentPage - 1) * NUM_PER_PAGE + rowToDelete - 1)
                        .append(");")
                    SQLiteDatabase.openDatabase(
                        Utils.getTempDBPath(mContext!!),
                        null,
                        SQLiteDatabase.OPEN_READWRITE
                    ).use { db ->
                        db.delete(table_name!!.replace("`", ""), sb.toString(), null)
                    }
                    saveToSourceDataInternal()
                }
                dataGrid?.deleteLine(rowToDelete)
                selected_row = -1
                if (activity != null) requireActivity().invalidateOptionsMenu()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Delete row failed", e)
            }
        }
    }

    private fun showEditDialog(selectedRow: Int, values: ArrayList<String?>?) {
        showEditDialog(false, selectedRow, values)
    }

    private fun showEditDialog(isClone: Boolean, selectedRow: Int, values: ArrayList<String?>?) {
        val dialog = TableEditDialogFragment()
        dialog.setTargetFragment(this, if (isClone) REQUEST_CODE_ADD else REQUEST_CODE_EDIT)
        val args = Bundle()
        args.putStringArrayList("value", values)
        args.putString("table_name", table_name)
        args.putInt("row", selectedRow)
        args.putInt("page", currentPage)
        args.putBoolean("isClone", isClone)
        args.putString("query_statement", query_statement)
        dialog.setArguments(args)
        if (fragmentManager != null) dialog.show(requireFragmentManager(), "edit")
    }

    private fun saveToSourceData() {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    saveToSourceDataInternal()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (mContext != null) Toast.makeText(mContext, "Save Failed", Toast.LENGTH_SHORT)
                    .show()
            }
        }
    }

    @Throws(Exception::class)
    private fun saveToSourceDataInternal() {
        Utils.saveTempDbToSource(mContext!!, suPrefix, fullPath, hasWal)
    }

    private class DataResult {
        var maps: SparseArray<ArrayList<String?>?> = SparseArray()
        var widthList: MutableList<Int?> = ArrayList()
        var totalPage: Int = 0
    }

    companion object {
        const val NUM_PER_PAGE: Int = 500
        private const val TAG = "TableSingleFragment"
        private const val REQUEST_CODE_QUERY = 0
        private const val REQUEST_CODE_EDIT = 1
        private const val REQUEST_CODE_ADD = 2
        private const val REQUEST_CODE_DELETE_CUR_PAGE = 3
        private var sSuPrefix: String? = null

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

        fun newInstance(args: Bundle?): TableSingleFragment {
            val fragment = TableSingleFragment()
            fragment.setArguments(args)
            return fragment
        }
    }
}
