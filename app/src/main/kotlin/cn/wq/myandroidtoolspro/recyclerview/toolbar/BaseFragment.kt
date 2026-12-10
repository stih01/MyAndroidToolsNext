package cn.wq.myandroidtoolspro.recyclerview.toolbar

import android.content.pm.PackageManager
import android.os.Bundle
import android.text.TextUtils
import android.util.Log
import android.view.View
import android.widget.ImageView
import androidx.appcompat.app.ActionBar
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.fragment.app.Fragment
import cn.wq.myandroidtoolspro.R
import cn.wq.myandroidtoolspro.helper.ToolbarStyleHelper
import cn.wq.myandroidtoolspro.helper.Utils

open class BaseFragment : Fragment() {
    private var mActionBar: ActionBar? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val toolbar = view.findViewById<Toolbar?>(R.id.toolbar)
        if (toolbar != null) {
            val activity = activity as AppCompatActivity?
            if (activity != null) {
                activity.setSupportActionBar(toolbar)
                mActionBar = activity.supportActionBar
            }
            if (mActionBar != null) {
                mActionBar!!.setDisplayHomeAsUpEnabled(true)
            }
            ToolbarStyleHelper.setup(toolbar)
        }
    }


    override fun onDestroyView() {
        mActionBar = null
        super.onDestroyView()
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
            1 -> {
                mActionBar!!.setHomeAsUpIndicator(R.drawable.ic_arrow_back_white_24dp)
            }

            2 -> {
                mActionBar!!.setHomeAsUpIndicator(R.drawable.ic_close_white_24dp)
            }

            else -> {
                mActionBar!!.setHomeAsUpIndicator(R.drawable.ic_menu_white)
            }
        }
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
                val toolbar = view.findViewById<Toolbar?>(R.id.toolbar)
                if (toolbar != null) {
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
            }
        } catch (e: PackageManager.NameNotFoundException) {
            Log.e(TAG, "Package not found: $packageName", e)
        }
    }

    companion object {
        private const val TAG = "BaseFragment"
    }
}
