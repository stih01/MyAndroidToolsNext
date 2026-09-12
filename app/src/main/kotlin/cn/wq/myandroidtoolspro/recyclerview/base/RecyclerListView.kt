package cn.wq.myandroidtoolspro.recyclerview.base

import android.content.Context
import android.util.AttributeSet
import android.view.View
import androidx.recyclerview.widget.RecyclerView

class RecyclerListView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : RecyclerView(context, attrs, defStyle) {
    private var mEmptyView: View? = null
    private val mDataObserver: AdapterDataObserver = object : AdapterDataObserver() {
        override fun onChanged() {
            super.onChanged()
            updateEmptyView()
        }

        override fun onItemRangeChanged(positionStart: Int, itemCount: Int) {
            super.onItemRangeChanged(positionStart, itemCount)
            updateEmptyView()
        }

        override fun onItemRangeInserted(positionStart: Int, itemCount: Int) {
            super.onItemRangeInserted(positionStart, itemCount)
            updateEmptyView()
        }

        override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) {
            super.onItemRangeRemoved(positionStart, itemCount)
            updateEmptyView()
        }

        override fun onItemRangeMoved(fromPosition: Int, toPosition: Int, itemCount: Int) {
            super.onItemRangeMoved(fromPosition, toPosition, itemCount)
            updateEmptyView()
        }
    }

    private fun updateEmptyView() {
        val adapter = getAdapter()
        if (adapter != null && adapter.itemCount > 0) {
            visibility = VISIBLE
            if (mEmptyView != null) {
                mEmptyView!!.visibility = GONE
            }
        } else {
            visibility = GONE
            if (mEmptyView != null) {
                mEmptyView!!.visibility = VISIBLE
            }
        }
    }

    fun setEmptyView(v: View?) {
        mEmptyView = v
        updateEmptyView()
    }

    override fun setAdapter(adapter: Adapter<*>?) {
        val oldAdapter = getAdapter()
        if (oldAdapter != null) {
            try {
                oldAdapter.unregisterAdapterDataObserver(mDataObserver)
            } catch (ignored: IllegalStateException) {
            }
        }

        super.setAdapter(adapter)

        adapter?.registerAdapterDataObserver(mDataObserver)
        updateEmptyView()
    }

    interface OnRecyclerItemClickListener {
        fun onItemClick(position: Int, v: View?)
    }
}
