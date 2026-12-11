package cn.wq.myandroidtoolspro.recyclerview.fragment

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import cn.wq.myandroidtoolspro.R
import cn.wq.myandroidtoolspro.helper.Utils

class CustomProgressDialogFragment : DialogFragment() {
    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val v = inflater.inflate(R.layout.dialog_progress, container, false)
        val args = arguments
        if (args != null && args.containsKey(ARGS_MESSAGE)) {
            val msgTv = v.findViewById<TextView>(R.id.message)
            msgTv.text = args.getString(ARGS_MESSAGE)
        }
        return v
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        if (Utils.isSystemNightMode(requireContext())) {
            val progressBar = view.findViewById<ProgressBar>(R.id.progress_bar)
            progressBar.indeterminateDrawable = ContextCompat.getDrawable(
                requireContext(), R.drawable.progress_dark
            )
        }
    }

    override fun onStart() {
        super.onStart()
        // Убираем системное затемнение окна, чтобы при быстром открытии/закрытии
        // диалога ожидания светлый статус-бар и фон не мигали.
        dialog?.window?.apply {
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0f)
        }
    }

    companion object {
        private const val ARGS_MESSAGE = "MESSAGE"

        @JvmStatic
        fun showProgressDialog(tag: String, fm: FragmentManager?, message: String?) {
            if (fm == null) {
                return
            }
            val bundle = Bundle()
            bundle.putString(ARGS_MESSAGE, message)

            val f = CustomProgressDialogFragment()
            f.setArguments(bundle)
            f.show(fm, tag)
        }

        @JvmStatic
        fun showProgressDialog(tag: String, fm: FragmentManager?) {
            if (fm == null) {
                return
            }
            val f = CustomProgressDialogFragment()
            f.show(fm, tag)
        }

        @JvmStatic
        fun hideProgressDialog(tag: String, fm: FragmentManager?) {
            if (fm == null) {
                return
            }
            val f =
                fm.findFragmentByTag(tag) as CustomProgressDialogFragment?
            f?.dismissAllowingStateLoss()
        }
    }
}
