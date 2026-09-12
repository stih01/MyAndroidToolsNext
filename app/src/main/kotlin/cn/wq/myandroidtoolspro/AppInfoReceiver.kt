package cn.wq.myandroidtoolspro

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

class AppInfoReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, data: Intent?) {
        if (data == null) return

        val action = data.action
        if (ACTION_SHOW_APP_INFO == action) {
            val bundle = data.extras
            val packageName = bundle?.getString("packageName")

            if (packageName == null) {
                Log.e(TAG, "The intent must have a string data named \"packageName\".")
                return
            }

            val intent = Intent(context, AppInfoActivity::class.java)
            intent.putExtra("packageName", packageName)
            intent.putExtra("part", true)

            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
            context.startActivity(intent)
        }
    }

    companion object {
        private const val ACTION_SHOW_APP_INFO = "cn.wq.myandroidtoolspro.SHOW_APP_INFO"
        private const val TAG = "MyAndroidToolsPro"
    }
}
