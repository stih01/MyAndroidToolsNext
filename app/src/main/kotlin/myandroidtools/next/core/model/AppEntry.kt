package myandroidtools.next.core.model


class AppEntry {
    @JvmField
    var packageName: String? = null

    @JvmField
    var label: String? = null

    @JvmField
    var totalNum: Int = 0

    @JvmField
    var disabledNum: Int = 0

    @JvmField
    var runningNum: Int = 0
}
