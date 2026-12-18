package myandroidtools.next.core.ui.list

import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.view.ActionMode
import myandroidtools.next.R
import myandroidtools.next.core.ui.theme.ToolbarStyleHelper
import myandroidtools.next.core.ui.list.RecyclerListView.OnRecyclerItemClickListener
import java.util.Objects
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
        var selectedItemsPosition: ArrayList<Int?>? = null
            private set
        private var mFragment: MultiSelectionRecyclerListFragment<*>? = null
        private var mSavedStatusBarColor: Int = 0
        private var mHasSavedStatusBarColor: Boolean = false
        private var mStatusGuardCleanup: (() -> Unit)? = null

        val isInActionMode: Boolean
            get() = mActionMode != null

        fun startActionMode() {
            if (mActionMode == null) {
                this.selectedItemsPosition = ArrayList()
                mActionMode = mActivity!!.startSupportActionMode(this)
                updateTitle()
            }
        }

        fun updateTitle() {
            val mode = mActionMode ?: return
            val count = selectedItemsPosition?.size ?: 0
            mode.title = mActivity?.getString(R.string.multi_select_count, count)
        }

        fun finish() {
            if (mActionMode != null) {
                mActionMode!!.finish()
                mActionMode = null
            }
        }

        fun release() {
            // Сначала завершаем активный ActionMode: его onDestroyActionMode() обращается
            // к mRecyclerListView/mActivity, поэтому ссылки обнуляем после finish().
            // selectedItemsPosition очищаем ДО finish(), чтобы цикл в onDestroyActionMode()
            // по selectedItemsPosition не обращался к уже освобождённому mRecyclerListView.
            if (mActionMode != null) {
                selectedItemsPosition = null
                mActionMode!!.finish()
                mActionMode = null
            }
            mRecyclerListView = null
            mFragment = null
            mActivity = null
            selectedItemsPosition = null
        }

        private val stateKey: String
            get() = MultiSelectionUtils::class.java.getSimpleName() + "_" + mRecyclerListView!!.id

        fun saveInstanceState(outState: Bundle) {
            if (mActionMode != null) {
                outState.putIntegerArrayList(this.stateKey, this.selectedItemsPosition)
            }
        }

        fun restoreInstanceState(savedInstanceState: Bundle?) {
            this.selectedItemsPosition = null
            if (savedInstanceState != null) {
                this.selectedItemsPosition = savedInstanceState.getIntegerArrayList(this.stateKey)
            }

            val adapter = mRecyclerListView!!.adapter
            if (this.selectedItemsPosition == null || adapter == null) {
                return
            }
            startActionMode()
        }

        fun onStateChanged(position: Int, selected: Boolean) {
            val index = selectedItemsPosition!!.indexOf(position)
            if (selected && index < 0) {
                selectedItemsPosition!!.add(position)
            } else if (!selected && index >= 0) {
                selectedItemsPosition!!.removeAt(index)
                if (selectedItemsPosition!!.isEmpty()) {
                    finish()
                    return
                }
            }
            updateTitle()
        }

        fun isSelectedAtPosition(position: Int): Boolean {
            return this.selectedItemsPosition != null && selectedItemsPosition!!.contains(position)
        }

        override fun onCreateActionMode(mode: ActionMode, menu: Menu?): Boolean {
            val window = mActivity!!.window
            mSavedStatusBarColor = window.statusBarColor
            mHasSavedStatusBarColor = true
            window.statusBarColor = UiUtils.getColorFromAttr(mActivity!!, R.attr.matHeaderGradStartColor)
            mStatusGuardCleanup?.invoke()
            mStatusGuardCleanup = ToolbarStyleHelper.attachActionModeStatusGuardSync(mActivity!!)
            val fragment = mFragment
            if (fragment != null && fragment.onCreateActionMode(mode, menu)) {
                if (this.selectedItemsPosition != null && !selectedItemsPosition!!.isEmpty()) {
                    for (i in selectedItemsPosition!!.indices) {
                        val viewHolder = mRecyclerListView!!.findViewHolderForLayoutPosition(
                            selectedItemsPosition!![i]!!
                        ) as MultiSelectableViewHolder?
                        Objects.requireNonNull<MultiSelectableViewHolder?>(viewHolder).isSelected =
                            true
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
                mActivity!!.window.statusBarColor = mSavedStatusBarColor
                mHasSavedStatusBarColor = false
            }
            val fragment = mFragment
            fragment?.onDestroyActionMode(mode)
            if (this.selectedItemsPosition != null && !selectedItemsPosition!!.isEmpty()) {
                for (i in selectedItemsPosition!!.indices) {
                    val viewHolder = mRecyclerListView!!.findViewHolderForLayoutPosition(
                        selectedItemsPosition!![i]!!
                    ) as MultiSelectableViewHolder?
                    if (viewHolder != null) {
                        viewHolder.isSelected = false
                    }
                }
                selectedItemsPosition!!.clear()
            }
            mActionMode = null
        }

        override fun onItemClick(position: Int, v: View?) {
            val fragment = mFragment
            fragment?.onItemClick(position, v)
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
