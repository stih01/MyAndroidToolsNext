package cn.wq.myandroidtoolspro.recyclerview.toolbar

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewStub
import androidx.appcompat.app.ActionBar
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import cn.wq.myandroidtoolspro.R
import cn.wq.myandroidtoolspro.helper.ToolbarStyleHelper
import cn.wq.myandroidtoolspro.recyclerview.base.RecyclerListFragment
import java.util.Objects

open class RecyclerWithToolbarFragment : RecyclerListFragment() {
    private var mActionBar: ActionBar? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.recycler_with_toolbar_list_fragment, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val args = arguments
        if (args != null && args.getBoolean("ignoreToolbar")) {
            return
        }

        val viewStub = view.findViewById<ViewStub>(R.id.view_stub)
        viewStub.inflate()

        val toolbar = view.findViewById<Toolbar?>(R.id.toolbar)
        val activity = activity as AppCompatActivity?
        Objects.requireNonNull<AppCompatActivity?>(activity).setSupportActionBar(toolbar)
        mActionBar = activity!!.supportActionBar
        if (mActionBar != null) {
            mActionBar!!.setDisplayHomeAsUpEnabled(true)
        }
        ToolbarStyleHelper.setup(toolbar)
    }

    protected fun initActionbar(iconType: Int, title: String?) {
        if (mActionBar == null) {
            return
        }
        if (title == null) {
            mActionBar!!.setTitle(R.string.app_name)
        } else {
            mActionBar!!.title = title
        }

        when (iconType) {
            1 -> mActionBar!!.setHomeAsUpIndicator(R.drawable.ic_arrow_back_white_24dp)
            2 -> mActionBar!!.setHomeAsUpIndicator(R.drawable.ic_close_white_24dp)
            else -> mActionBar!!.setHomeAsUpIndicator(R.drawable.ic_menu_white)
        }
        ToolbarStyleHelper.tintToolbarIcons(view?.findViewById(R.id.toolbar))
    }

    protected fun setToolbarLogo(packageName: String?) {
        if (mActionBar == null) {
            return
        }
        ToolbarStyleHelper.setToolbarLogo(view?.findViewById(R.id.toolbar), packageName)
    }

    companion object {
        private const val TAG = "RecyclerWithToolbarFragment"
    }
}
