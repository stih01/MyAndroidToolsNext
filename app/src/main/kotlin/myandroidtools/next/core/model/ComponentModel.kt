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

    /** Стабильный ключ компонента для DiffUtil и выделения. */
    fun stableKey(): String = "${packageName.orEmpty()}/${className.orEmpty()}"

    /** Сравнение содержимого для DiffUtil (переопределяется в подклассах). */
    open fun hasSameContent(other: ComponentModel): Boolean {
        return javaClass == other.javaClass &&
            packageName == other.packageName &&
            className == other.className &&
            enabledInManifest == other.enabledInManifest &&
            isIfwed == other.isIfwed
    }
}
