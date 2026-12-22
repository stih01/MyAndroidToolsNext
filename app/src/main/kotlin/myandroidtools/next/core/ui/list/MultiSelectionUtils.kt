package myandroidtools.next.core.ui.list

import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.view.ActionMode
import myandroidtools.next.R
import myandroidtools.next.core.ui.list.RecyclerListView.OnRecyclerItemClickListener
import myandroidtools.next.core.ui.theme.ToolbarStyleHelper
import myandroidtools.next.core.ui.theme.UiUtils

object MultiSelectionUtils {
    @JvmStatic
    fun attach(fragment: MultiSelectionRecyclerListFragment<*>): Controller {
        return Controller.attach(fragment)
    }

    class Controller private constructor() : ActionMode.Callback, OnRecyclerItemClickListener {
        private var mRecyclerListView: RecyclerListView? = null
        private var mActivity: AppCompatActivity? = null
        private var mActionMode: ActionMode? = null
        private val mSelectedKeys: LinkedHashSet<String> = LinkedHashSet()
        private var mFragment: MultiSelectionRecyclerListFragment<*>? = null
        private var mSavedStatusBarColor: Int = 0
        private var mHasSavedStatusBarColor: Boolean = false
        private var mStatusGuardCleanup: (() -> Unit)? = null

        val isInActionMode: Boolean
            get() = mActionMode != null

        val selectedKeys: Set<String>
            get() = mSelectedKeys

        val selectedCount: Int
            get() = mSelectedKeys.size

        fun startActionMode() {
            if (mActionMode == null) {
                mSelectedKeys.clear()
                mActionMode = mActivity?.startSupportActionMode(this)
                updateTitle()
            }
        }

        fun updateTitle() {
            val mode = mActionMode ?: return
            mode.title = mActivity?.getString(R.string.multi_select_count, mSelectedKeys.size)
        }

        fun finish() {
            mActionMode?.finish()
            mActionMode = null
        }

        fun release() {
            // Очищаем ключи ДО finish(), чтобы onDestroyActionMode() не обращался
            // к уже освобождаемому mRecyclerListView.
            mSelectedKeys.clear()
            if (mActionMode != null) {
                mActionMode!!.finish()
                mActionMode = null
            }
            mRecyclerListView = null
            mFragment = null
            mActivity = null
        }

        private val stateKey: String
            get() = MultiSelectionUtils::class.java.simpleName + "_" + (mRecyclerListView?.id ?: 0)

        fun saveInstanceState(outState: Bundle) {
            if (mActionMode != null && mSelectedKeys.isNotEmpty()) {
                outState.putStringArrayList(stateKey, ArrayList(mSelectedKeys))
            }
        }

        fun restoreInstanceState(savedInstanceState: Bundle?) {
            mSelectedKeys.clear()
            val restored = savedInstanceState?.getStringArrayList(stateKey) ?: return
            if (restored.isEmpty() || mRecyclerListView?.adapter == null) {
                return
            }
            mSelectedKeys.addAll(restored)
            if (mActionMode == null) {
                mActionMode = mActivity?.startSupportActionMode(this)
                updateTitle()
            }
        }

        private fun adapter(): AbstractComponentAdapter<*>? {
            return mRecyclerListView?.adapter as? AbstractComponentAdapter<*>
        }

        private fun keyForPosition(position: Int): String? {
            return adapter()?.getItemKey(position)
        }

        fun isSelected(key: String?): Boolean {
            return key != null && mSelectedKeys.contains(key)
        }

        fun isSelectedAtPosition(position: Int): Boolean {
            return isSelected(keyForPosition(position))
        }

        /** Переключает выделение элемента на позиции [position] и возвращает новое состояние. */
        fun toggleAtPosition(position: Int): Boolean {
            val key = keyForPosition(position) ?: return false
            val nowSelected = if (mSelectedKeys.contains(key)) {
                mSelectedKeys.remove(key)
                false
            } else {
                mSelectedKeys.add(key)
                true
            }
            if (mSelectedKeys.isEmpty()) {
                finish()
            } else {
                updateTitle()
            }
            return nowSelected
        }

        fun setSelectedAtPosition(position: Int, selected: Boolean) {
            val key = keyForPosition(position) ?: return
            if (selected) {
                mSelectedKeys.add(key)
            } else {
                mSelectedKeys.remove(key)
            }
        }

        fun clearSelectionAndFinish() {
            val rv = mRecyclerListView
            val adapter = adapter()
            if (rv != null && adapter != null) {
                for (i in 0 until adapter.itemCount) {
                    val holder = rv.findViewHolderForAdapterPosition(i) as? MultiSelectableViewHolder
                    holder?.isSelected = false
                }
            }
            mSelectedKeys.clear()
            finish()
        }

        fun selectAllVisible() {
            val rv = mRecyclerListView ?: return
            val adapter = adapter() ?: return
            for (i in 0 until adapter.itemCount) {
                val key = adapter.getItemKey(i) ?: continue
                mSelectedKeys.add(key)
                val holder = rv.findViewHolderForAdapterPosition(i) as? MultiSelectableViewHolder
                holder?.isSelected = true
            }
            updateTitle()
        }

        /** Возвращает актуальные позиции видимых выбранных элементов (с учётом фильтра/сортировки). */
        fun resolveSelectedPositions(): Array<Int?> {
            val adapter = adapter() ?: return emptyArray()
            if (mSelectedKeys.isEmpty()) return emptyArray()
            val positions = ArrayList<Int?>(mSelectedKeys.size)
            for (i in 0 until adapter.itemCount) {
                val key = adapter.getItemKey(i)
                if (key != null && mSelectedKeys.contains(key)) {
                    positions.add(i)
                }
            }
            return positions.toTypedArray()
        }

        /** Возвращает true, если выбраны все видимые элементы списка. */
        fun areAllVisibleSelected(): Boolean {
            val adapter = adapter() ?: return false
            val count = adapter.itemCount
            if (count == 0) return false
            for (i in 0 until count) {
                val key = adapter.getItemKey(i) ?: continue
                if (!mSelectedKeys.contains(key)) return false
            }
            return true
        }

        override fun onCreateActionMode(mode: ActionMode, menu: Menu?): Boolean {
            val activity = mActivity ?: return false
            val window = activity.window
            mSavedStatusBarColor = window.statusBarColor
            mHasSavedStatusBarColor = true
            window.statusBarColor = UiUtils.getColorFromAttr(activity, R.attr.matHeaderGradStartColor)
            mStatusGuardCleanup?.invoke()
            mStatusGuardCleanup = ToolbarStyleHelper.attachActionModeStatusGuardSync(activity)
            val fragment = mFragment
            if (fragment != null && fragment.onCreateActionMode(mode, menu)) {
                val rv = mRecyclerListView
                val adapter = adapter()
                if (rv != null && adapter != null && mSelectedKeys.isNotEmpty()) {
                    for (i in 0 until adapter.itemCount) {
                        val key = adapter.getItemKey(i)
                        if (key != null && mSelectedKeys.contains(key)) {
                            val viewHolder =
                                rv.findViewHolderForAdapterPosition(i) as? MultiSelectableViewHolder
                            viewHolder?.isSelected = true
                        }
                    }
                }
                return true
            }
            return false
        }

        override fun onPrepareActionMode(mode: ActionMode?, menu: Menu?): Boolean {
            val fragment = mFragment
            return fragment != null && fragment.onPrepareActionMode(mode, menu)
        }

        override fun onActionItemClicked(mode: ActionMode?, item: MenuItem): Boolean {
            val fragment = mFragment
            return fragment != null && fragment.onActionItemClicked(mode, item)
        }

        override fun onDestroyActionMode(mode: ActionMode?) {
            mStatusGuardCleanup?.invoke()
            mStatusGuardCleanup = null
            if (mHasSavedStatusBarColor) {
                mActivity?.window?.statusBarColor = mSavedStatusBarColor
                mHasSavedStatusBarColor = false
            }
            val fragment = mFragment
            fragment?.onDestroyActionMode(mode)
            val rv = mRecyclerListView
            val adapter = adapter()
            if (rv != null && adapter != null && mSelectedKeys.isNotEmpty()) {
                for (i in 0 until adapter.itemCount) {
                    val key = adapter.getItemKey(i)
                    if (key != null && mSelectedKeys.contains(key)) {
                        val viewHolder =
                            rv.findViewHolderForAdapterPosition(i) as? MultiSelectableViewHolder
                        viewHolder?.isSelected = false
                    }
                }
            }
            mSelectedKeys.clear()
            mActionMode = null
        }

        override fun onItemClick(position: Int, v: View?) {
            mFragment?.onItemClick(position, v)
        }

        companion object {
            internal fun attach(fragment: MultiSelectionRecyclerListFragment<*>): Controller {
                val controller = Controller()
                controller.mActivity = fragment.activity as AppCompatActivity?
                controller.mRecyclerListView = fragment.recyclerListView
                controller.mFragment = fragment
                return controller
            }
        }
    }
}
