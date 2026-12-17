package myandroidtools.next.core.system

import android.util.Log

/**
 * Условное отладочное логирование (выключено в продакшене флагом [isDebugForUser]).
 */
object AppLog {
    private const val TAG = "MyAndroidTools"

    val isDebugForUser: Boolean
        get() = false

    fun debug(tag: String?, msg: String?) {
        if (isDebugForUser && !msg.isNullOrEmpty()) {
            Log.d(tag ?: TAG, msg)
        }
    }

    fun err(tag: String?, msg: String?, e: Exception?) {
        if (isDebugForUser && !msg.isNullOrEmpty()) {
            Log.e(tag ?: TAG, msg, e)
        }
    }
}
