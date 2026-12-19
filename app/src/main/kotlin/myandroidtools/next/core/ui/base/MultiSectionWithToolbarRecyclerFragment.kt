package myandroidtools.next.core.ui.base

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewStub
import androidx.appcompat.app.ActionBar
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import myandroidtools.next.R
import myandroidtools.next.core.ui.theme.ToolbarStyleHelper
import myandroidtools.next.core.model.ComponentEntry
import myandroidtools.next.core.ui.list.MultiSelectionRecyclerListFragment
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

        // Если это дочерний фрагмент — заголовок устанавливает родительский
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
        if (mActionBar == null) {
            return
        }
        ToolbarStyleHelper.setToolbarLogo(view?.findViewById(R.id.toolbar), packageName)
    }

    override fun onDestroy() {
        super.onDestroy()
        closeActionMode() // иначе при переходе в drawer на другой экран actionMode не закроется
    }

    companion object {
        private const val TAG = "MultiSectionWithToolbarRecyclerFragment"
    }
}
