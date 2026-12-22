package myandroidtools.next.core.model

class ReceiverEntry : ComponentEntry() {
    @JvmField
    var actions: String? = null

    override fun hasSameContent(other: ComponentModel): Boolean {
        return super.hasSameContent(other) &&
            other is ReceiverEntry &&
            actions == other.actions
    }
}
