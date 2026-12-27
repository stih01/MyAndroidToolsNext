package myandroidtools.next.core.model

class BackupEntry : ComponentEntry() {
    var appName: String? = null

    @JvmField
    var cType: Int = 0

    var isSystem: Boolean = false
}