package myandroidtools.next.core.model

class ServiceEntry : ComponentEntry() {
    @JvmField
    var isRunning: Boolean = false

    override fun hasSameContent(other: ComponentModel): Boolean {
        return super.hasSameContent(other) &&
            other is ServiceEntry &&
            isRunning == other.isRunning
    }
}
