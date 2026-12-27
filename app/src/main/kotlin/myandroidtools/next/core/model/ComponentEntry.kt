package myandroidtools.next.core.model

open class ComponentEntry : ComponentModel() {
    @JvmField
    var enabled: Boolean = false

    override fun hasSameContent(other: ComponentModel): Boolean {
        return super.hasSameContent(other) &&
            other is ComponentEntry &&
            enabled == other.enabled
    }
}
