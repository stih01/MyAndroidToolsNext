package myandroidtools.next.core.model

import android.graphics.drawable.Drawable

class ProcessEntry {
    @JvmField
    var processName: String? = null

    @JvmField
    var pid: Int = 0

    @JvmField
    var uid: Int = 0

    @JvmField
    var memory: Int = 0

    @JvmField
    var icon: Drawable? = null

    @JvmField
    var pkgName: String? = null

    @JvmField
    var metaText: String? = null
}
