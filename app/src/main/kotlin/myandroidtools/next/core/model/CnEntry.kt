package myandroidtools.next.core.model

class CnEntry : ComponentEntry() {
    @JvmField
    var isSystem: Boolean = false

    @JvmField
    var label: String? = null

    override fun hasSameContent(other: ComponentModel): Boolean {
        return super.hasSameContent(other) &&
            other is CnEntry &&
            isSystem == other.isSystem &&
            label == other.label
    }
}