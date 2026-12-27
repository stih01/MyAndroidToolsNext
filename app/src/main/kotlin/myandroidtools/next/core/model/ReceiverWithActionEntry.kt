package myandroidtools.next.core.model

import android.os.Parcel
import android.os.Parcelable
import android.os.Parcelable.Creator

class ReceiverWithActionEntry : ComponentEntry(), Parcelable {
    @JvmField
    var actions: String? = null

    @JvmField
    var appName: String? = null

    override fun hasSameContent(other: ComponentModel): Boolean {
        return super.hasSameContent(other) &&
            other is ReceiverWithActionEntry &&
            appName == other.appName &&
            actions == other.actions
    }

    override fun describeContents(): Int {
        return 0
    }

    override fun writeToParcel(out: Parcel, flags: Int) {
        out.writeString(packageName)
        out.writeString(className)
        out.writeString(appName)
        out.writeInt(if (enabled) 1 else 0)
        out.writeString(actions)
    }

    companion object {
        @JvmField
        val CREATOR: Creator<ReceiverWithActionEntry?> =
            object : Creator<ReceiverWithActionEntry?> {
                override fun newArray(size: Int): Array<ReceiverWithActionEntry?> {
                    return arrayOfNulls(size)
                }

                override fun createFromParcel(`in`: Parcel): ReceiverWithActionEntry {
                    val entry = ReceiverWithActionEntry()
                    entry.packageName = `in`.readString()
                    entry.className = `in`.readString()
                    entry.appName = `in`.readString()
                    entry.enabled = `in`.readInt() == 1
                    entry.actions = `in`.readString()
                    return entry
                }
            }
    }
}
