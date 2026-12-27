package myandroidtools.next.debug

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.view.View
import androidx.drawerlayout.widget.DrawerLayout
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentManager
import myandroidtools.next.R
import java.util.WeakHashMap

/**
 * Debug-реализация моста палитры: автоматически подключает плавающую кнопку
 * и применяет сохранённые переопределения цветов на всех Activity и Fragment.
 */
object DebugPaletteBridge {

    private val registeredActivities = WeakHashMap<FragmentActivity, Boolean>()
    private val drawerHookedActivities = WeakHashMap<Activity, Boolean>()

    fun init(app: Application) {
        DebugPaletteStore.init(app)

        val fragmentCallbacks = object : FragmentManager.FragmentLifecycleCallbacks() {
            override fun onFragmentViewCreated(
                fm: FragmentManager,
                f: Fragment,
                v: View,
                savedInstanceState: Bundle?
            ) {
                val act = f.activity ?: return
                act.window?.decorView?.post {
                    if (!act.isFinishing && !act.isDestroyed) {
                        DebugPaletteApplier.applyToActivity(act)
                    }
                }
            }

            override fun onFragmentResumed(fm: FragmentManager, f: Fragment) {
                val act = f.activity ?: return
                act.window?.decorView?.post {
                    if (!act.isFinishing && !act.isDestroyed) {
                        DebugPaletteApplier.applyToActivity(act)
                    }
                }
            }
        }

        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                if (activity is FragmentActivity && registeredActivities[activity] != true) {
                    registeredActivities[activity] = true
                    activity.supportFragmentManager.registerFragmentLifecycleCallbacks(
                        fragmentCallbacks,
                        true
                    )
                }
            }

            override fun onActivityResumed(activity: Activity) {
                val decor = activity.window?.decorView ?: return
                decor.post {
                    if (activity.isFinishing || activity.isDestroyed) return@post
                    DebugPaletteOverlay.attach(activity)
                    DebugPaletteApplier.applyToActivity(activity)
                    hookDrawerIfPresent(activity)
                }
            }

            override fun onActivityStarted(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }

    private fun hookDrawerIfPresent(activity: Activity) {
        if (drawerHookedActivities[activity] == true) return
        val drawer = activity.findViewById<DrawerLayout>(R.id.drawer_layout) ?: return
        drawerHookedActivities[activity] = true
        drawer.addDrawerListener(object : DrawerLayout.SimpleDrawerListener() {
            override fun onDrawerOpened(drawerView: View) {
                DebugPaletteApplier.applyToActivity(activity)
            }

            override fun onDrawerSlide(drawerView: View, slideOffset: Float) {
                if (slideOffset > 0.05f && slideOffset < 0.2f) {
                    DebugPaletteApplier.applyToActivity(activity)
                }
            }
        })
    }
}
