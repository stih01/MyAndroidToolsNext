package myandroidtools.next.feature.data

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.graphics.Paint
import android.os.Bundle
import android.text.TextUtils
import android.util.Base64
import android.util.Log
import android.util.SparseArray
import android.util.SparseBooleanArray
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
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.database.sqlite.transaction
import androidx.core.view.MenuProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import myandroidtools.next.R
import myandroidtools.next.core.ui.base.BaseFragment
import myandroidtools.next.core.ui.theme.showToast
import myandroidtools.next.feature.data.DataGrid.OnLongPressListener
import myandroidtools.next.feature.data.DataGrid.OnSelectChangedListener
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import myandroidtools.next.core.ui.dialog.EnsureDialogFragment
import myandroidtools.next.core.data.DataFileHelper
import myandroidtools.next.core.ui.theme.UiUtils

class TableSingleFragment : BaseFragment(), MenuProvider {
    private var progressContainer: View? = null
    private var emptyView: TextView? = null
    private var dataGridParent: View? = null
    private var filterBar: View? = null
    private var filterText: TextView? = null
    private var rowCountText: TextView? = null
    private var clearFilterBtn: ImageButton? = null
    private var operationParent: View? = null
    private var operationDivider: View? = null
    private var dataGrid: DataGrid? = null
    private var pageEditText: EditText? = null
    private var totalPageTv: TextView? = null
    private var previousBtn: ImageButton? = null
    private var nextBtn: ImageButton? = null
    private var firstBtn: ImageButton? = null
    private var lastBtn: ImageButton? = null

    private var tableFields: Array<String?>? = null
    private var rawTableName: String? = null
    private var tableSqlId: String? = null
    private var queryValue: String? = null
    private var queryStatement: String? = null
    private var fieldPos = 0
    private var operationPos = 0
    private var fullPath: String? = null
    private var selectedRow = -1
    private var currentPage = 1
    private var totalPage = 0
    private var totalRows = 0
    private var hasWal = false
    private var directFileAccess = false
    @Volatile
    private var hasUnsavedChanges = false
    private var loadJob: Job? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        requireActivity().addMenuProvider(this, viewLifecycleOwner, Lifecycle.State.RESUMED)

        val args = arguments
        if (args != null) {
            rawTableName = args.getString("table")
            fullPath = args.getString("fullPath")
            hasWal = args.getBoolean("hasWal", false)
            directFileAccess = args.getBoolean("directFileAccess", false)
            setToolbarLogo(args.getString("packageName"))
        }

        val safeTable = rawTableName.orEmpty()
        initActionbar(1, safeTable)
        tableSqlId = DataFileHelper.quoteSqlId(safeTable)

        registerDialogListeners()
        setupPaginationControls()
        setupGridListeners()
        updateFilterBar(0)
        startLoadData(queryStatement)
    }

    override fun onDestroyView() {
        loadJob?.cancel()
        loadJob = null
        progressContainer = null
        emptyView = null
        dataGridParent = null
        filterBar = null
        filterText = null
        rowCountText = null
        clearFilterBtn = null
        operationParent = null
        operationDivider = null
        dataGrid = null
        pageEditText = null
        totalPageTv = null
        previousBtn = null
        nextBtn = null
        firstBtn = null
        lastBtn = null
        super.onDestroyView()
    }

    private fun registerDialogListeners() {
        childFragmentManager.setFragmentResultListener(
            REQ_TABLE_QUERY,
            viewLifecycleOwner
        ) { _, bundle ->
            if (bundle.getBoolean(TableQueryDialogFragment.KEY_RESET, false)) {
                clearActiveFilter()
                return@setFragmentResultListener
            }
            fieldPos = bundle.getInt(TableQueryDialogFragment.KEY_FIELD_POS, 0)
            operationPos = bundle.getInt(TableQueryDialogFragment.KEY_OPERATION_POS, 0)
            queryValue = bundle.getString(TableQueryDialogFragment.KEY_QUERY_VALUE)
            queryStatement = bundle.getString(TableQueryDialogFragment.KEY_QUERY_STATEMENT)
            currentPage = 1
            startLoadData(queryStatement)
        }

        childFragmentManager.setFragmentResultListener(
            REQ_TABLE_EDIT,
            viewLifecycleOwner
        ) { _, bundle ->
            when (bundle.getString(TableEditDialogFragment.KEY_ACTION)) {
                TableEditDialogFragment.ACTION_EDIT -> {
                    val values = bundle.getStringArrayList(TableEditDialogFragment.KEY_VALUES)
                    val row = bundle.getInt(TableEditDialogFragment.KEY_ROW, -1)
                    if (row > 0) {
                        dataGrid?.updateLine(row, values)
                    }
                    saveToSourceData()
                }
                TableEditDialogFragment.ACTION_ADD -> {
                    startLoadData(queryStatement)
                    saveToSourceData()
                }
            }
        }

        childFragmentManager.setFragmentResultListener(
            REQ_DELETE_CUR_PAGE,
            viewLifecycleOwner
        ) { _, bundle ->
            if (bundle.getBoolean(EnsureDialogFragment.KEY_CONFIRMED, false)) {
                performDeleteCurrentPage()
            }
        }
    }

    private fun setupPaginationControls() {
        clearFilterBtn?.setOnClickListener { clearActiveFilter() }

        pageEditText?.let { edit ->
            edit.setSelection(edit.text.length)
            edit.setOnEditorActionListener { v, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                    val parsed = v.text.toString().trim().toIntOrNull()
                    val maxPage = totalPage.coerceAtLeast(1)
                    currentPage = (parsed ?: 1).coerceIn(1, maxPage)
                    val imm = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager?
                    imm?.hideSoftInputFromWindow(edit.windowToken, 0)
                    startLoadData(queryStatement)
                    return@setOnEditorActionListener true
                }
                false
            }
        }

        previousBtn?.setOnClickListener { goToPage(currentPage - 1) }
        nextBtn?.setOnClickListener { goToPage(currentPage + 1) }
        firstBtn?.setOnClickListener { goToPage(1) }
        lastBtn?.setOnClickListener { if (totalPage > 0) goToPage(totalPage) }
    }

    private fun goToPage(targetPage: Int) {
        val next = targetPage.coerceIn(1, totalPage.coerceAtLeast(1))
        if (next != currentPage) {
            currentPage = next
            startLoadData(queryStatement)
        }
    }

    private fun setupGridListeners() {
        dataGrid?.setOnLongPressListener(object : OnLongPressListener {
            override fun onLongPress(selectedRow: Int, value: ArrayList<String?>?) {
                showEditDialog(false, selectedRow, value)
            }
        })
        dataGrid?.setOnSelectChangedListener(object : OnSelectChangedListener {
            override fun onSelectChanged(selectedRow: Int, value: ArrayList<String?>?) {
                this@TableSingleFragment.selectedRow = selectedRow
                activity?.invalidateOptionsMenu()
            }
        })
    }

    private fun clearActiveFilter() {
        queryValue = null
        queryStatement = null
        fieldPos = 0
        operationPos = 0
        currentPage = 1
        startLoadData(null)
    }

    private fun updateFilterBar(totalRows: Int) {
        val activeQuery = queryStatement
        if (activeQuery.isNullOrEmpty()) {
            filterBar?.visibility = View.GONE
        } else {
            filterBar?.visibility = View.VISIBLE
            filterText?.text = getString(R.string.db_filter_label, activeQuery)
            rowCountText?.text = getString(R.string.db_row_count, totalRows)
        }
    }

    private fun setPaginationButtonEnabled(button: ImageButton?, enabled: Boolean) {
        button?.isEnabled = enabled
        button?.alpha = if (enabled) 1f else 0.35f
    }

    private fun updatePaginationButtons() {
        val canBack = currentPage > 1
        val canForward = currentPage < totalPage
        setPaginationButtonEnabled(firstBtn, canBack)
        setPaginationButtonEnabled(previousBtn, canBack)
        setPaginationButtonEnabled(nextBtn, canForward)
        setPaginationButtonEnabled(lastBtn, canForward)
    }

    private fun clearSelection() {
        selectedRow = -1
        activity?.invalidateOptionsMenu()
    }

    private inline fun <T> withTempDb(
        appContext: Context,
        flags: Int,
        block: (SQLiteDatabase) -> T
    ): T {
        return SQLiteDatabase.openDatabase(
            DataFileHelper.getTempDBPath(appContext),
            null,
            flags
        ).use(block)
    }

    private fun whereClause(query: String?): String {
        return if (query.isNullOrEmpty()) "" else " WHERE $query"
    }

    private fun startLoadData(query: String?) {
        val sqlTable = tableSqlId ?: return
        loadJob?.cancel()
        clearSelection()

        val appContext = requireContext().applicationContext
        val pageToLoad = currentPage.coerceAtLeast(1)

        loadJob = viewLifecycleOwner.lifecycleScope.launch {
            emptyView?.visibility = View.GONE
            dataGridParent?.visibility = View.INVISIBLE
            progressContainer?.visibility = View.VISIBLE
            try {
                val result = withContext(Dispatchers.IO) {
                    val dataResult = DataResult()
                    val density = resources.displayMetrics.density
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        textSize = 15f * density
                        fontFeatureSettings = "tnum"
                    }
                    val textPadding = (10 * density).toInt()
                    val maxCellWidth = (220 * density).toInt()
                    val minCellWidth = (56 * density).toInt()
                    val biggerThanMax = SparseBooleanArray()

                    withTempDb(appContext, SQLiteDatabase.OPEN_READONLY) { db ->
                        val filter = whereClause(query)
                        db.rawQuery("SELECT COUNT(*) FROM $sqlTable$filter", null).use { totalCursor ->
                            if (totalCursor.moveToFirst()) {
                                dataResult.totalRows = totalCursor.getInt(0)
                                dataResult.totalPage = ceil(dataResult.totalRows / NUM_PER_PAGE.toDouble()).toInt()
                            }
                        }

                        val resolvedPage = if (dataResult.totalPage > 0) {
                            pageToLoad.coerceIn(1, dataResult.totalPage)
                        } else {
                            1
                        }
                        dataResult.resolvedPage = resolvedPage

                        val offset = (resolvedPage - 1) * NUM_PER_PAGE
                        db.rawQuery("SELECT * FROM $sqlTable$filter LIMIT $offset,$NUM_PER_PAGE", null).use { cursor ->
                            val names = cursor.columnNames
                            tableFields = names.map { it }.toTypedArray()
                            for (i in names.indices) {
                                val measuredTitleWidth = (paint.measureText(names[i])).toInt() + textPadding * 2
                                val clamped = measuredTitleWidth.coerceAtLeast(minCellWidth)
                                if (clamped > maxCellWidth) biggerThanMax.put(i, true)
                                dataResult.widthList.add(clamped)
                            }
                            dataResult.maps.put(0, ArrayList(names.toList()))

                            var num = 0
                            val column = cursor.columnCount
                            while (cursor.moveToNext()) {
                                num++
                                val values = ArrayList<String?>(column)
                                for (i in 0 until column) {
                                    val value: String? = if (cursor.isNull(i)) {
                                        null
                                    } else {
                                        try {
                                            cursor.getString(i)
                                        } catch (_: SQLiteException) {
                                            val bytes = cursor.getBlob(i)
                                            if (bytes == null) null
                                            else Base64.encodeToString(bytes, Base64.DEFAULT)
                                        }
                                    }
                                    values.add(value)
                                    if (num <= 50) {
                                        val sample = value ?: "NULL"
                                        val nlPos = sample.indexOf('\n')
                                        val line = if (nlPos >= 0) sample.substring(0, nlPos) else sample
                                        val measureWidth = (paint.measureText(line)).toInt() + textPadding * 2
                                        if ((dataResult.widthList[i] ?: 0) < measureWidth) {
                                            dataResult.widthList[i] = measureWidth
                                        }
                                    }
                                }
                                dataResult.maps.put(num, values)
                            }
                            for (i in 0 until column) {
                                val cur = dataResult.widthList[i] ?: minCellWidth
                                val bounded = if (!biggerThanMax.get(i) && cur > maxCellWidth) maxCellWidth else cur
                                val prev = if (i == 0) 0 else (dataResult.widthList[i - 1] ?: 0)
                                dataResult.widthList[i] = prev + bounded
                            }
                        }
                    }
                    dataResult
                }

                currentPage = result.resolvedPage
                totalPage = result.totalPage
                totalRows = result.totalRows
                progressContainer?.visibility = View.INVISIBLE
                emptyView?.visibility = View.GONE
                dataGridParent?.visibility = View.VISIBLE

                (activity as? AppCompatActivity)?.supportActionBar?.subtitle =
                    getString(R.string.db_row_count, result.totalRows)
                updateFilterBar(result.totalRows)
                activity?.invalidateOptionsMenu()

                if (totalPage > 1) {
                    totalPageTv?.text = getString(R.string.pre_total_page, totalPage)
                    pageEditText?.setText(currentPage.toString())
                    pageEditText?.setSelection(pageEditText?.text?.length ?: 0)
                    operationParent?.visibility = View.VISIBLE
                    operationDivider?.visibility = View.VISIBLE
                    updatePaginationButtons()
                } else {
                    operationParent?.visibility = View.GONE
                    operationDivider?.visibility = View.GONE
                }

                dataGrid?.setData(result.maps, result.widthList)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Load data failed", e)
                if (!isAdded) return@launch
                totalRows = 0
                progressContainer?.visibility = View.INVISIBLE
                dataGridParent?.visibility = View.GONE
                updateFilterBar(0)
                activity?.invalidateOptionsMenu()
                val message = e.message ?: getString(R.string.spref_load_failed)
                emptyView?.text = message
                emptyView?.visibility = View.VISIBLE
                showToast(message)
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
        emptyView = rootView.findViewById(R.id.empty_view)
        dataGrid = rootView.findViewById(R.id.datagrid)
        dataGridParent = rootView.findViewById(R.id.datagrid_parent)
        filterBar = rootView.findViewById(R.id.filter_bar)
        filterText = rootView.findViewById(R.id.filter_text)
        rowCountText = rootView.findViewById(R.id.row_count_text)
        clearFilterBtn = rootView.findViewById(R.id.clear_filter)
        operationParent = rootView.findViewById(R.id.operation_parent)
        operationDivider = rootView.findViewById(R.id.operation_divider)
        pageEditText = rootView.findViewById(R.id.page)
        previousBtn = rootView.findViewById(R.id.page_previous)
        nextBtn = rootView.findViewById(R.id.page_next)
        firstBtn = rootView.findViewById(R.id.page_first)
        lastBtn = rootView.findViewById(R.id.page_last)
        totalPageTv = rootView.findViewById(R.id.total_page)
        return rootView
    }

    private fun deleteFromTable(
        where: String,
        fallbackLimitClause: String,
        logMessage: String,
        onSuccess: () -> Unit
    ) {
        val sqlTable = tableSqlId ?: return
        val appContext = requireContext().applicationContext
        val targetPath = fullPath
        val filter = whereClause(queryStatement)
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val deleted = withContext(Dispatchers.IO) {
                    val count = withTempDb(appContext, SQLiteDatabase.OPEN_READWRITE) { db ->
                        try {
                            db.delete(sqlTable, where, null)
                        } catch (e: SQLiteException) {
                            if (e.message?.contains("rowid", ignoreCase = true) != true) throw e
                            deleteRowsByPrimaryKey(db, sqlTable, filter, fallbackLimitClause, e)
                        }
                    }
                    if (count > 0 || hasUnsavedChanges) {
                        hasUnsavedChanges = true
                        DataFileHelper.saveTempDbToSource(appContext, targetPath, hasWal, directFileAccess)
                        hasUnsavedChanges = false
                    }
                    count
                }
                if (!isAdded) return@launch
                if (deleted > 0) {
                    onSuccess()
                } else {
                    startLoadData(queryStatement)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, logMessage, e)
                if (isAdded) {
                    showToast(e.message ?: getString(R.string.spref_save_failed))
                }
            }
        }
    }

    private fun getPrimaryKeyColumns(db: SQLiteDatabase, sqlTable: String): List<String> {
        val pks = ArrayList<Pair<Int, String>>()
        db.rawQuery("PRAGMA table_info($sqlTable)", null).use { cursor ->
            val nameIdx = cursor.getColumnIndexOrThrow("name")
            val pkIdx = cursor.getColumnIndexOrThrow("pk")
            while (cursor.moveToNext()) {
                val pkOrder = cursor.getInt(pkIdx)
                if (pkOrder > 0) {
                    pks.add(pkOrder to cursor.getString(nameIdx).orEmpty())
                }
            }
        }
        return pks.sortedBy { it.first }.map { it.second }
    }

    private fun deleteRowsByPrimaryKey(
        db: SQLiteDatabase,
        sqlTable: String,
        filter: String,
        limitClause: String,
        fallbackCause: SQLiteException
    ): Int {
        val pkCols = getPrimaryKeyColumns(db, sqlTable)
        if (pkCols.isEmpty()) throw fallbackCause

        val selectCols = pkCols.joinToString(", ") { DataFileHelper.quoteSqlId(it) }
        val rowsToDelete = ArrayList<List<Any?>>()
        db.rawQuery("SELECT $selectCols FROM $sqlTable$filter $limitClause", null).use { cursor ->
            while (cursor.moveToNext()) {
                val keyValues = ArrayList<Any?>(pkCols.size)
                for (i in pkCols.indices) {
                    keyValues.add(
                        when (cursor.getType(i)) {
                            Cursor.FIELD_TYPE_NULL -> null
                            Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(i)
                            Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(i)
                            Cursor.FIELD_TYPE_BLOB -> cursor.getBlob(i)
                            else -> cursor.getString(i)
                        }
                    )
                }
                rowsToDelete.add(keyValues)
            }
        }
        if (rowsToDelete.isEmpty()) return 0

        var deleted = 0
        val hasNullKey = rowsToDelete.any { row -> row.any { it == null } }
        db.transaction {
            if (!hasNullKey) {
                val whereClauseSql = pkCols.joinToString(" AND ") { "${DataFileHelper.quoteSqlId(it)} = ?" }
                compileStatement("DELETE FROM $sqlTable WHERE $whereClauseSql").use { stmt ->
                    for (row in rowsToDelete) {
                        stmt.clearBindings()
                        row.forEachIndexed { idx, value ->
                            val bindIdx = idx + 1
                            when (value) {
                                is Long -> stmt.bindLong(bindIdx, value)
                                is Double -> stmt.bindDouble(bindIdx, value)
                                is ByteArray -> stmt.bindBlob(bindIdx, value)
                                is String -> stmt.bindString(bindIdx, value)
                                else -> stmt.bindNull(bindIdx)
                            }
                        }
                        deleted += stmt.executeUpdateDelete()
                    }
                }
            } else {
                for (row in rowsToDelete) {
                    val parts = ArrayList<String>(pkCols.size)
                    val args = ArrayList<Any>(pkCols.size)
                    pkCols.forEachIndexed { idx, col ->
                        val colId = DataFileHelper.quoteSqlId(col)
                        val value = row[idx]
                        if (value == null) {
                            parts.add("$colId IS NULL")
                        } else {
                            parts.add("$colId = ?")
                            args.add(value)
                        }
                    }
                    compileStatement("DELETE FROM $sqlTable WHERE ${parts.joinToString(" AND ")}").use { stmt ->
                        args.forEachIndexed { idx, value ->
                            val bindIdx = idx + 1
                            when (value) {
                                is Long -> stmt.bindLong(bindIdx, value)
                                is Double -> stmt.bindDouble(bindIdx, value)
                                is ByteArray -> stmt.bindBlob(bindIdx, value)
                                is String -> stmt.bindString(bindIdx, value)
                            }
                        }
                        deleted += stmt.executeUpdateDelete()
                    }
                }
            }
        }
        return deleted
    }

    private fun performDeleteCurrentPage() {
        val sqlTable = tableSqlId ?: return
        if (totalRows <= 0) return
        if (selectedRow >= 0) {
            clearSelection()
        }
        val offset = (currentPage - 1) * NUM_PER_PAGE
        val where = "rowid IN (SELECT rowid FROM $sqlTable${whereClause(queryStatement)} LIMIT $offset,$NUM_PER_PAGE)"
        deleteFromTable(where, "LIMIT $offset,$NUM_PER_PAGE", "Delete current page failed") {
            showToast(R.string.db_deleted)
            startLoadData(queryStatement)
        }
    }

    override fun onCreateMenu(menu: Menu, inflater: MenuInflater) {
        inflater.inflate(R.menu.table, menu)
    }

    override fun onPrepareMenu(menu: Menu) {
        val hasSelection = selectedRow > 0
        menu.findItem(R.id.edit)?.isVisible = hasSelection
        menu.findItem(R.id.delete)?.isVisible = hasSelection
        menu.findItem(R.id.clone)?.isVisible = hasSelection
        menu.findItem(R.id.delete_current_page)?.isVisible = totalRows > 0
    }

    override fun onMenuItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.create_table_statement -> {
                showCreateTableStatement()
                return true
            }

            R.id.table_search -> {
                val queryDialog = TableQueryDialogFragment.newInstance(
                    requestKey = REQ_TABLE_QUERY,
                    fields = tableFields ?: emptyArray(),
                    fieldPos = fieldPos,
                    operationPos = operationPos,
                    queryValue = queryValue,
                    hasActiveFilter = !queryStatement.isNullOrEmpty()
                )
                queryDialog.show(childFragmentManager, "query")
                return true
            }

            R.id.edit if selectedRow > 0 -> {
                showEditDialog(false, selectedRow, dataGrid?.data?.get(selectedRow))
                return true
            }

            R.id.delete if selectedRow > 0 -> {
                performDeleteSelectedRow()
                return true
            }

            R.id.add -> {
                val dialog = TableEditDialogFragment.newAddInstance(
                    requestKey = REQ_TABLE_EDIT,
                    tableName = rawTableName.orEmpty()
                )
                dialog.show(childFragmentManager, "add")
                return true
            }

            R.id.delete_current_page -> {
                if (totalRows <= 0) return true
                EnsureDialogFragment.newInstance(
                    title = getString(R.string.warning),
                    message = getString(R.string.delete_current_page_warning),
                    requestKey = REQ_DELETE_CUR_PAGE,
                    positiveButtonRes = R.string.delete,
                    isDanger = true
                ).show(childFragmentManager, "delete_cur_page")
                return true
            }

            R.id.clone if selectedRow > 0 -> {
                showEditDialog(true, selectedRow, dataGrid?.data?.get(selectedRow))
                return true
            }

            else -> return false
        }
    }

    private fun showCreateTableStatement() {
        val rawName = rawTableName ?: return
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val sql = withContext(Dispatchers.IO) {
                    var sqlResult: String? = null
                    withTempDb(appContext, SQLiteDatabase.OPEN_READONLY) { db ->
                        db.rawQuery(
                            "SELECT sql FROM sqlite_master WHERE type='table' AND name=?",
                            arrayOf(rawName)
                        ).use { cursor ->
                            if (cursor.moveToFirst()) {
                                sqlResult = cursor.getString(0)
                            }
                        }
                    }
                    sqlResult.orEmpty()
                }
                if (TextUtils.isEmpty(sql)) return@launch

                val ctx = requireContext()
                val density = resources.displayMetrics.density
                val outerPad = (16 * density).toInt()
                val innerPad = (12 * density).toInt()

                val card = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundResource(R.drawable.bg_subcard_obsidian)
                    setPadding(innerPad, innerPad, innerPad, innerPad)
                }
                val tv = TextView(ctx).apply {
                    text = sql
                    textSize = 14f
                    typeface = android.graphics.Typeface.MONOSPACE
                    setTextColor(UiUtils.getColorFromAttr(ctx, R.attr.matTextPrimaryColor))
                    setTextIsSelectable(true)
                }
                card.addView(tv)

                val scroll = ScrollView(ctx).apply {
                    setPadding(outerPad, (4 * density).toInt(), outerPad, (8 * density).toInt())
                    addView(card)
                }

                AlertDialog.Builder(ctx)
                    .setTitle(R.string.create_table_statement)
                    .setView(scroll)
                    .setNeutralButton(R.string.copy) { _, _ ->
                        UiUtils.copyToClipboard(ctx, sql, label = "create_table_sql")
                    }
                    .setPositiveButton(R.string.ok, null)
                    .show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Show create statement failed", e)
            }
        }
    }

    private fun performDeleteSelectedRow() {
        val sqlTable = tableSqlId ?: return
        val rowToDelete = selectedRow
        val offset = (currentPage - 1) * NUM_PER_PAGE + rowToDelete - 1
        val where = "rowid = (SELECT rowid FROM $sqlTable${whereClause(queryStatement)} LIMIT 1 OFFSET $offset)"
        deleteFromTable(where, "LIMIT 1 OFFSET $offset", "Delete row failed") {
            dataGrid?.deleteLine(rowToDelete)
            totalRows = (totalRows - 1).coerceAtLeast(0)
            (activity as? AppCompatActivity)?.supportActionBar?.subtitle =
                getString(R.string.db_row_count, totalRows)
            updateFilterBar(totalRows)
            clearSelection()
        }
    }

    private fun showEditDialog(isClone: Boolean, row: Int, values: ArrayList<String?>?) {
        val dialog = TableEditDialogFragment.newEditInstance(
            requestKey = REQ_TABLE_EDIT,
            tableName = rawTableName.orEmpty(),
            row = row,
            page = currentPage,
            isClone = isClone,
            queryStatement = queryStatement,
            values = values
        )
        dialog.show(childFragmentManager, "edit")
    }

    private fun saveToSourceData() {
        val appContext = requireContext().applicationContext
        val targetPath = fullPath
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    hasUnsavedChanges = true
                    DataFileHelper.saveTempDbToSource(appContext, targetPath, hasWal, directFileAccess)
                    hasUnsavedChanges = false
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Save temp DB to source failed", e)
                showToast(R.string.spref_save_failed)
            }
        }
    }

    private class DataResult {
        var maps: SparseArray<ArrayList<String?>?> = SparseArray()
        var widthList: MutableList<Int?> = ArrayList()
        var totalPage: Int = 0
        var totalRows: Int = 0
        var resolvedPage: Int = 1
    }

    companion object {
        const val NUM_PER_PAGE: Int = 500
        private const val TAG = "TableSingleFragment"
        private const val REQ_TABLE_QUERY = "req_table_query"
        private const val REQ_TABLE_EDIT = "req_table_edit"
        private const val REQ_DELETE_CUR_PAGE = "req_delete_cur_page"

        fun newInstance(args: Bundle?): TableSingleFragment {
            return TableSingleFragment().apply { arguments = args }
        }
    }
}
