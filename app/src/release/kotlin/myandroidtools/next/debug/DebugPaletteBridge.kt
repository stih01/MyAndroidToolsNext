package myandroidtools.next.debug

import android.app.Application

/**
 * Release-заглушка: отладочная палитра подбора цветов доступна только в debug-сборках.
 */
object DebugPaletteBridge {
    fun init(app: Application) {
        // No-op in release
    }
}
