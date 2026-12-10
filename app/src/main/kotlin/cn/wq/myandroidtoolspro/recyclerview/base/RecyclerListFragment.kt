package cn.wq.myandroidtoolspro.recyclerview.base

import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AnimationUtils
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.wq.myandroidtoolspro.R
import cn.wq.myandroidtoolspro.helper.Utils

open class RecyclerListFragment : Fragment() {
    var recyclerAdapter: RecyclerView.Adapter<*>? = null
        protected set
    private var mProgressContainer: View? = null
    private var mProgressBar: ProgressBar? = null
    private var mListContainer: View? = null
    private var mEmptyTv: TextView? = null
    var recyclerListView: RecyclerListView? = null
        private set
    private var mListShown = false
    private var mContext: Context? = null
    private var isDark = false

    override fun onAttach(context: Context) {
        super.onAttach(context)
        mContext = context
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isDark = Utils.isSystemNightMode(requireContext())
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.recycler_list_fragment, container, false)
    }

    protected open fun getDividerInsetStart(): Int = 0

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        ensureList()
    }

    private fun ensureList() {
        if (this.recyclerListView != null) {
            return
        }
        val view = view ?: return
        mProgressContainer = view.findViewById(R.id.progressContainer)
        mListContainer = view.findViewById(R.id.listContainer)
        mEmptyTv = view.findViewById(android.R.id.empty)
        this.recyclerListView = view.findViewById(android.R.id.list)
        mProgressBar = view.findViewById(R.id.progress_bar)
        if (mProgressBar != null && isDark) {
            mProgressBar!!.indeterminateDrawable = ContextCompat.getDrawable(
                view.context,
                R.drawable.progress_dark
            )
        }

        recyclerListView!!.setLayoutManager(
            LinearLayoutManager(
                view.context,
                LinearLayoutManager.VERTICAL,
                false
            )
        )
        recyclerListView!!.addItemDecoration(
            DividerItemDecoration(view.context, getDividerInsetStart())
        )


        if (mEmptyTv != null) {
            recyclerListView!!.setEmptyView(mEmptyTv)
        }

        if (this.recyclerAdapter != null) {
            val adapter =
                this.recyclerAdapter

            this.recyclerAdapter = null
            setAdapter(adapter)
        } else {
            setListShown(shown = false, animate = false)
        }
    }

    override fun onDestroyView() {
        // Разрываем связь RecyclerView -> adapter -> fragment.
        // Система (InputMethodManager.mScrollContainers) может кэшировать View списка,
        // и через mAdapter внутренний класс-адаптер удерживал бы фрагмент живым.
        recyclerListView?.adapter = null
        mEmptyTv = null
        mProgressContainer = null
        mListContainer = null
        mProgressBar = null
        this.recyclerListView = null
        mListShown = false
        super.onDestroyView()
    }

    fun setAdapter(adapter: RecyclerView.Adapter<*>?) {
        val hasAdapter = this.recyclerAdapter != null
        this.recyclerAdapter = adapter
        if (this.recyclerListView != null) {
            recyclerListView!!.setAdapter(adapter)
            if (!mListShown && !hasAdapter) {
                setListShown(
                    true,
                    requireView().windowToken != null
                )
            }
        }
    }

    fun setListShown(shown: Boolean, animate: Boolean) {
        ensureList()
        if (shown == mListShown || mListContainer == null) {
            return
        }
        mListShown = shown
        if (shown) {
            if (animate) {
                mProgressContainer!!.startAnimation(
                    AnimationUtils.loadAnimation(
                        mContext,
                        android.R.anim.fade_out
                    )
                )
                mListContainer!!.startAnimation(
                    AnimationUtils.loadAnimation(
                        mContext,
                        android.R.anim.fade_in
                    )
                )
            } else {
                mProgressContainer!!.clearAnimation()
                mListContainer!!.clearAnimation()
            }
            mProgressContainer!!.visibility = View.GONE
            mListContainer!!.visibility = View.VISIBLE
        } else {
            if (animate) {
                mProgressContainer!!.startAnimation(
                    AnimationUtils.loadAnimation(
                        mContext,
                        android.R.anim.fade_in
                    )
                )
                mListContainer!!.startAnimation(
                    AnimationUtils.loadAnimation(
                        mContext,
                        android.R.anim.fade_out
                    )
                )
            } else {
                mProgressContainer!!.clearAnimation()
                mListContainer!!.clearAnimation()
            }
            mProgressContainer!!.visibility = View.VISIBLE
            mListContainer!!.visibility = View.GONE
        }
    }

    fun scrollToPosition(position: Int) {
        if (this.recyclerListView != null) {
            recyclerListView!!.scrollToPosition(position)
        }
    }

    fun setEmptyText(text: CharSequence?) {
        if (mEmptyTv != null) {
            mEmptyTv!!.text = text
        }
    }
}
