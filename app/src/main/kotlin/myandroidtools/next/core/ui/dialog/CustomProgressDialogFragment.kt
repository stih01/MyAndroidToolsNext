package myandroidtools.next.core.ui.dialog

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ProgressBar
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import myandroidtools.next.R
import myandroidtools.next.core.ui.theme.ThemeHelper
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import myandroidtools.next.core.ui.theme.UiUtils

class CustomProgressDialogFragment : DialogFragment() {
    private var dismissRequested = false
    private var hostTag: String? = null
    private var trackedFm: FragmentManager? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (dismissRequested) {
            // Запрос на закрытие поступил до коммита транзакции показа:
            // не создаём окно диалога, чтобы спиннер не мелькал и не зависал.
            showsDialog = false
        }
    }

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
        if (dismissRequested) return
        val progressBar = view.findViewById<ProgressBar>(R.id.progress_bar)
        ThemeHelper.applyProgressDrawable(
            progressBar,
            UiUtils.isSystemNightMode(requireContext())
        )
    }

    override fun onStart() {
        super.onStart()
        if (dismissRequested) {
            dismissAllowingStateLoss()
            return
        }
        // Убираем системное затемнение окна, чтобы при быстром открытии/закрытии
        // диалога ожидания светлый статус-бар и фон не мигали.
        dialog?.window?.apply {
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0f)
        }
    }

    override fun onDestroy() {
        clearTracking()
        super.onDestroy()
    }

    fun dismissSafely() {
        dismissRequested = true
        clearTracking()
        val fm = trackedFm ?: if (isAdded) parentFragmentManager else null
        if (fm != null && fm.isDestroyed) {
            return
        }
        try {
            dismissAllowingStateLoss()
        } catch (_: IllegalStateException) {
            // Диалог ещё не завершил привязку — закроется в onCreate/onStart.
        }
    }

    private fun clearTracking() {
        val fm = trackedFm ?: return
        val tag = hostTag ?: return
        val map = activeDialogs[fm] ?: return
        if (map[tag]?.get() === this) {
            map.remove(tag)
        }
    }

    companion object {
        private const val ARGS_MESSAGE = "MESSAGE"

        // Отслеживаем ещё не закоммиченные и активные диалоги по (FragmentManager, tag),
        // чтобы hideProgressDialog сработал даже если фоновая задача завершилась быстрее,
        // чем FragmentManager выполнил отложенную транзакцию показа.
        private val activeDialogs =
            WeakHashMap<FragmentManager, MutableMap<String, WeakReference<CustomProgressDialogFragment>>>()

        @JvmOverloads
        @JvmStatic
        fun showProgressDialog(
            tag: String,
            fm: FragmentManager?,
            message: String? = null,
            cancelable: Boolean = false
        ): CustomProgressDialogFragment? {
            if (fm == null || fm.isDestroyed) {
                return null
            }
            val map = activeDialogs.getOrPut(fm) { HashMap() }
            val existing = (fm.findFragmentByTag(tag) as? CustomProgressDialogFragment)
                ?: map[tag]?.get()
            if (existing != null && !existing.dismissRequested && !existing.isRemoving) {
                return existing
            }

            val f = CustomProgressDialogFragment().apply {
                if (message != null) {
                    arguments = Bundle().apply { putString(ARGS_MESSAGE, message) }
                }
                setStyle(STYLE_NO_TITLE, 0)
                isCancelable = cancelable
                hostTag = tag
                trackedFm = fm
            }
            map[tag] = WeakReference(f)
            try {
                fm.beginTransaction()
                    .add(f, tag)
                    .commitAllowingStateLoss()
            } catch (_: Exception) {
                if (map[tag]?.get() === f) {
                    map.remove(tag)
                }
                return null
            }
            return f
        }

        @JvmStatic
        fun hideProgressDialog(tag: String, fm: FragmentManager?) {
            if (fm == null) {
                return
            }
            val tracked = activeDialogs[fm]?.remove(tag)?.get()
            val byTag = fm.findFragmentByTag(tag) as? CustomProgressDialogFragment
            tracked?.dismissSafely()
            if (byTag != null && byTag !== tracked) {
                byTag.dismissSafely()
            }
        }
    }
}
