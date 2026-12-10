package cn.wq.myandroidtoolspro.recyclerview.toolbar

import android.content.pm.PackageManager
import android.os.Bundle
import android.text.TextUtils
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewStub
import android.widget.ImageView
import androidx.appcompat.app.ActionBar
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import cn.wq.myandroidtoolspro.R
import cn.wq.myandroidtoolspro.helper.ToolbarStyleHelper
import cn.wq.myandroidtoolspro.model.ComponentEntry
import cn.wq.myandroidtoolspro.recyclerview.multi.MultiSelectionRecyclerListFragment
import java.util.Objects

abstract class MultiSectionWithToolbarRecyclerFragment<T : ComponentEntry>
    : MultiSelectionRecyclerListFragment<T>() {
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

        val toolbar = view.findViewById<Toolbar?>(R.id.toolbar) ?: return
        val activity = activity as AppCompatActivity?
        Objects.requireNonNull<AppCompatActivity?>(activity).setSupportActionBar(toolbar)
        mActionBar = activity!!.supportActionBar
        if (mActionBar != null) {
            mActionBar!!.setDisplayHomeAsUpEnabled(true)
        }
        ToolbarStyleHelper.setup(toolbar)

        //是子fragment时让父fragment设置title就行了
        if (args != null && !args.getBoolean("part")) {
            initActionbar(args.getString("title"))
        }
    }


    protected fun initActionbar(title: String?) {
        if (mActionBar == null) {
            return
        }
        if (title == null) {
            mActionBar!!.setTitle(R.string.app_name)
        } else {
            mActionBar!!.title = title
        }

        mActionBar!!.setHomeAsUpIndicator(R.drawable.ic_arrow_back_white_24dp)
        ToolbarStyleHelper.tintToolbarIcons(view?.findViewById(R.id.toolbar))
    }

    protected fun setToolbarLogo(packageName: String?) {
        if (mActionBar == null || TextUtils.isEmpty(packageName)) {
            return
        }
        try {
            val length = (resources.displayMetrics.density * 24).toInt()
            val icon = requireContext().packageManager.getApplicationIcon(packageName!!)
            val view = getView()
            if (view != null) {
                val toolbar = view.findViewById<Toolbar>(R.id.toolbar)
                toolbar.setLogo(icon)
                for (i in 0..<toolbar.childCount) {
                    val child = toolbar.getChildAt(i)
                    if (child is ImageView) {
                        if (child.getDrawable() === icon) {
                            val params = child.layoutParams
                            params.height = length
                            params.width = params.height
                        }
                    }
                }
            }
        } catch (e: PackageManager.NameNotFoundException) {
            Log.e(TAG, "Failed to load application icon", e)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        closeActionMode() //actionMode时在drawer里面调到其它页面不会消失
    }

    companion object {
        private const val TAG = "MultiSectionWithToolbarRecyclerFragment"
    }
}
