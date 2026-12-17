package myandroidtools.next.core.model

open class ComponentModel {
    @JvmField
    var className: String? = null

    @JvmField
    var packageName: String? = null

    @JvmField
    var enabledInManifest: Boolean = true //manifest中默认的enabled状态

    @JvmField
    var isIfwed: Boolean = false //是否在ifw中
}
