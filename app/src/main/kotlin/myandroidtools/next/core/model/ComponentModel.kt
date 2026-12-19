package myandroidtools.next.core.model

open class ComponentModel {
    @JvmField
    var className: String? = null

    @JvmField
    var packageName: String? = null

    @JvmField
    var enabledInManifest: Boolean = true // состояние enabled по умолчанию в манифесте

    @JvmField
    var isIfwed: Boolean = false // заблокирован ли компонент через IFW
}
