package myandroidtools.next

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import myandroidtools.next.core.data.ManualEnableStore
import myandroidtools.next.feature.apps.AppInfoActivity
import myandroidtools.next.feature.components.ComponentInspector

class PackageAddReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, data: Intent) {
        // Проверяем action, чтобы предотвратить обработку поддельных intent-ов
        if (Intent.ACTION_PACKAGE_ADDED == data.action) {
            handleAppAdd(context, data)
        }
    }

    companion object {
        private const val TAG = "PackageAddReceiver"

        fun handleAppAdd(context: Context, data: Intent) {
            val action = data.action
            if (Intent.ACTION_PACKAGE_ADDED == action) {
                val dataString = data.dataString
                if (dataString != null && dataString.length > 7) {
                    val packageName = dataString.substring(8)
                    ComponentInspector.invalidatePackageCache(packageName)
                    if (!data.getBooleanExtra(Intent.EXTRA_REPLACING, false)) {
                        ManualEnableStore.clearPackage(packageName)
                    }

                    var label = packageName
                    try {
                        val pm = context.packageManager
                        val aInfo = pm.getApplicationInfo(packageName, 0)
                        label = aInfo.loadLabel(pm) as String
                    } catch (e: PackageManager.NameNotFoundException) {
                        Log.e(TAG, "PackageAddReceiver error for package: $packageName", e)
                    }
                    val intent = Intent(context, AppInfoActivity::class.java)
                    intent.putExtra("packageName", packageName)
                    intent.putExtra("title", label)
                    intent.putExtra("part", true)
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
                    context.startActivity(intent)
                } else {
                    Log.e(TAG, "PackageAddReceiver data not match:$dataString")
                }
            }
        }
    }
}
