package myandroidtools.next.core.ui.theme

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.drawable.ColorDrawable
import android.text.TextUtils
import android.util.Log
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.content.res.AppCompatResources
import androidx.appcompat.widget.Toolbar
import androidx.core.graphics.drawable.DrawableCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import myandroidtools.next.core.ui.base.BaseActivity
import myandroidtools.next.MatApp
import myandroidtools.next.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import myandroidtools.next.core.privileges.ShizukuUtil
import myandroidtools.next.core.privileges.RootUtil

/**
 * Единый helper для оформления Toolbar и кнопки канала доступа:
 * - окраска системных иконок (навигация, overflow, меню) под светлую/тёмную шапку;
 * - отображение канала (Root / Shizuku / IFW) с цветным индикатором фактического доступа;
 * - быстрое переключение канала по клику.
 */
object ToolbarStyleHelper {

    fun setup(toolbar: Toolbar?) {
        if (toolbar == null) return
        val context = toolbar.context
        if (UiUtils.isSystemNightMode(context)) {
            toolbar.popupTheme = R.style.ObsidianPopupOverlay_Dark
        } else {
            toolbar.popupTheme = R.style.ObsidianPopupOverlay_Light
        }

        tintToolbarIcons(toolbar)
    }

    fun bindChannelTrigger(
        clickTarget: View?,
        badge: TextView?,
        trailingIconRes: Int = R.drawable.ic_swap_vert_small,
        onChanged: (() -> Unit)? = null
    ) {
        if (clickTarget == null || badge == null) return
        updateChannelBadge(badge, trailingIconRes)
        clickTarget.setOnClickListener {
            showChannelPicker(clickTarget.context, badge, trailingIconRes, onChanged)
        }
    }

    fun tintToolbarIcons(toolbar: Toolbar?) {
        if (toolbar == null) return
        val iconColor = UiUtils.getColorFromAttr(toolbar.context, R.attr.matTextPrimaryColor)
        toolbar.navigationIcon?.let { icon ->
            val wrapped = DrawableCompat.wrap(icon.mutate())
            DrawableCompat.setTint(wrapped, iconColor)
            toolbar.navigationIcon = wrapped
        }
        toolbar.overflowIcon?.let { icon ->
            val wrapped = DrawableCompat.wrap(icon.mutate())
            DrawableCompat.setTint(wrapped, iconColor)
            toolbar.overflowIcon = wrapped
        }
        tintMenu(toolbar.menu, toolbar.context)
    }

    fun tintMenu(menu: Menu?, context: Context) {
        if (menu == null) return
        val iconColor = UiUtils.getColorFromAttr(context, R.attr.matTextPrimaryColor)
        for (i in 0 until menu.size()) {
            tintMenuItem(menu.getItem(i), iconColor)
        }
    }

    fun tintMenuItem(item: MenuItem?, context: Context) {
        if (item == null) return
        tintMenuItem(item, UiUtils.getColorFromAttr(context, R.attr.matTextPrimaryColor))
    }

    private fun tintMenuItem(item: MenuItem, iconColor: Int) {
        item.icon?.let { icon ->
            val wrapped = DrawableCompat.wrap(icon.mutate())
            DrawableCompat.setTint(wrapped, iconColor)
            item.icon = wrapped
        }
    }

    fun setToolbarLogo(toolbar: Toolbar?, packageName: String?) {
        if (toolbar == null || TextUtils.isEmpty(packageName)) return
        val context = toolbar.context
        try {
            val density = context.resources.displayMetrics.density
            val length = (density * 24).toInt()
            val gap = (density * 8).toInt()
            val icon = context.packageManager.getApplicationIcon(packageName!!)
            toolbar.setLogo(icon)
            toolbar.setTitleTextAppearance(context, R.style.ToolbarTitleCompact)
            toolbar.setTitleTextColor(UiUtils.getColorFromAttr(context, R.attr.matTextPrimaryColor))
            for (i in 0 until toolbar.childCount) {
                val child = toolbar.getChildAt(i)
                if (child is ImageView && child.drawable === icon) {
                    val params = child.layoutParams
                    params.height = length
                    params.width = length
                    if (params is ViewGroup.MarginLayoutParams) {
                        params.marginEnd = gap
                    }
                    child.layoutParams = params
                }
            }
        } catch (e: PackageManager.NameNotFoundException) {
            Log.e("ToolbarStyleHelper", "Package not found: $packageName", e)
        }
    }

    fun updateChannelBadge(
        badge: TextView?,
        trailingIconRes: Int = R.drawable.ic_swap_vert_small
    ) {
        if (badge == null) return
        val channel = currentChannel()
        val label = channelLabel(channel)
        val isActive = isChannelActiveNow(channel)
        applyBadgeVisuals(badge, label, isActive, trailingIconRes)

        // Если root ещё не проверялся в текущей сессии или ждёт обновления, проверяем в фоне без блокировки UI.
        if (channel != BaseActivity.PM_CHANNEL_SHIZUKU && !RootUtil.isRootStateKnown()) {
            badge.post {
                badge.findViewTreeLifecycleOwner()?.lifecycleScope?.launch {
                    try {
                        val granted = withContext(Dispatchers.IO) {
                            RootUtil.isRootGrantedOrInit()
                        }
                        if (currentChannel() == channel) {
                            applyBadgeVisuals(badge, label, granted, trailingIconRes)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Игнорируем ошибку проверки, индикатор останется серым.
                    }
                }
            }
        }
    }

    private fun currentChannel(): Int {
        return MatApp.defaultPrefs.getInt(
            BaseActivity.PREFERENCE_PM_CHANNER,
            BaseActivity.PM_CHANNEL_ROOT_COMMAND
        )
    }

    private fun channelLabel(channel: Int): String {
        return when (channel) {
            BaseActivity.PM_CHANNEL_SHIZUKU -> "Shizuku"
            BaseActivity.PM_CHANNEL_IFW -> "IFW"
            else -> "Root"
        }
    }

    private fun isChannelActiveNow(channel: Int): Boolean {
        return when (channel) {
            BaseActivity.PM_CHANNEL_SHIZUKU -> {
                try {
                    Shizuku.pingBinder() &&
                        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
                } catch (_: Throwable) {
                    false
                }
            }
            else -> RootUtil.isRootGrantedCached()
        }
    }

    private fun applyBadgeVisuals(
        badge: TextView,
        label: String,
        isActive: Boolean,
        trailingIconRes: Int
    ) {
        val context = badge.context
        badge.isSelected = isActive
        badge.text = label
        badge.visibility = View.VISIBLE

        val textColor = UiUtils.getColorFromAttr(
            context,
            if (isActive) R.attr.matTintTextColor else R.attr.matTextPrimaryColor
        )
        val dotColor = UiUtils.getColorFromAttr(
            context,
            if (isActive) R.attr.matAccentColor else R.attr.matTextSecondaryColor
        )
        val chevronColor = UiUtils.getColorFromAttr(
            context,
            if (isActive) R.attr.matTintTextColor else R.attr.matTextSecondaryColor
        )
        badge.setTextColor(textColor)

        val dot = AppCompatResources.getDrawable(context, R.drawable.ic_channel_dot)
            ?.mutate()
            ?.let { DrawableCompat.wrap(it).also { d -> DrawableCompat.setTint(d, dotColor) } }
        val trailing = AppCompatResources.getDrawable(context, trailingIconRes)
            ?.mutate()
            ?.let { DrawableCompat.wrap(it).also { d -> DrawableCompat.setTint(d, chevronColor) } }

        badge.setCompoundDrawablesRelativeWithIntrinsicBounds(dot, null, trailing, null)
    }

    private fun showChannelPicker(
        context: Context,
        badge: TextView,
        trailingIconRes: Int,
        onChanged: (() -> Unit)? = null
    ) {
        val current = currentChannel().coerceIn(0, 2)

        AlertDialog.Builder(context)
            .setTitle(R.string.pm_channel)
            .setSingleChoiceItems(R.array.pm_channel_options, current) { dialog, which ->
                dialog.dismiss()
                if (which == BaseActivity.PM_CHANNEL_SHIZUKU) {
                    selectShizukuChannel(context, badge, current, trailingIconRes, onChanged)
                } else {
                    if (which != current) {
                        applySelectedChannel(which, badge, trailingIconRes, onChanged)
                    }
                    verifyRootAccessIfUnknown(badge, trailingIconRes, onChanged)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun applySelectedChannel(
        channel: Int,
        badge: TextView,
        trailingIconRes: Int,
        onChanged: (() -> Unit)?
    ) {
        MatApp.defaultPrefs.edit()
            .putInt(BaseActivity.PREFERENCE_PM_CHANNER, channel)
            .apply()
        RootUtil.notifyChannelChanged(channel)
        updateChannelBadge(badge, trailingIconRes)
        onChanged?.invoke()
    }

    private fun selectShizukuChannel(
        context: Context,
        badge: TextView,
        currentChannel: Int,
        trailingIconRes: Int,
        onChanged: (() -> Unit)?
    ) {
        val appContext = context.applicationContext
        val lifecycleOwner = badge.findViewTreeLifecycleOwner() ?: (context as? LifecycleOwner)
        val binderAlive = try {
            Shizuku.pingBinder()
        } catch (_: Throwable) {
            false
        }
        if (!binderAlive) {
            lifecycleOwner?.lifecycleScope?.launch {
                try {
                    val installed = ShizukuUtil.isShizukuInstalled(appContext.packageManager)
                    Toast.makeText(
                        appContext,
                        if (installed) R.string.shizuku_not_running
                        else R.string.shizuku_not_installed,
                        Toast.LENGTH_SHORT
                    ).show()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            } ?: Toast.makeText(appContext, R.string.shizuku_not_installed, Toast.LENGTH_SHORT).show()
            return
        }

        val granted = try {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
        if (granted) {
            if (currentChannel != BaseActivity.PM_CHANNEL_SHIZUKU) {
                applySelectedChannel(BaseActivity.PM_CHANNEL_SHIZUKU, badge, trailingIconRes, onChanged)
            }
            return
        }

        val listener = object : Shizuku.OnRequestPermissionResultListener {
            override fun onRequestPermissionResult(requestCode: Int, grantResult: Int) {
                if (requestCode != SHIZUKU_PERMISSION_REQUEST_CODE) return
                Shizuku.removeRequestPermissionResultListener(this)
                badge.post {
                    if (grantResult == PackageManager.PERMISSION_GRANTED) {
                        applySelectedChannel(
                            BaseActivity.PM_CHANNEL_SHIZUKU,
                            badge,
                            trailingIconRes,
                            onChanged
                        )
                        Toast.makeText(appContext, R.string.shizuku_auth_success, Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(appContext, R.string.shizuku_auth_failed, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        try {
            Shizuku.addRequestPermissionResultListener(listener)
            Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
        } catch (_: Throwable) {
            Shizuku.removeRequestPermissionResultListener(listener)
            Toast.makeText(appContext, R.string.shizuku_not_running, Toast.LENGTH_SHORT).show()
        }
    }

    private fun verifyRootAccessIfUnknown(
        badge: TextView,
        trailingIconRes: Int,
        onChanged: (() -> Unit)?
    ) {
        if (RootUtil.isRootStateKnown()) return
        val lifecycleOwner = badge.findViewTreeLifecycleOwner() ?: return
        lifecycleOwner.lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    RootUtil.isRootGrantedOrInit()
                }
                updateChannelBadge(badge, trailingIconRes)
                onChanged?.invoke()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    private const val SHIZUKU_PERMISSION_REQUEST_CODE = 0

    /**
     * Перекрашивает AppCompat statusGuard (по умолчанию чёрный/серый) в цвет начала градиента шапки,
     * чтобы при активном ActionMode статус-бар в MainActivity (DrawerLayout с fitsSystemWindows) не чернел.
     */
    fun attachActionModeStatusGuardSync(activity: Activity): (() -> Unit)? {
        val actionModeBar = activity.findViewById<View?>(androidx.appcompat.R.id.action_mode_bar)
        val subDecor = (actionModeBar?.parent as? ViewGroup)
            ?: (activity.findViewById<View?>(android.R.id.content)?.parent as? ViewGroup)
            ?: return null
        val headerStartColor = UiUtils.getColorFromAttr(activity, R.attr.matHeaderGradStartColor)

        fun sync() {
            for (i in 0 until subDecor.childCount) {
                val child = subDecor.getChildAt(i)
                if (child.id == View.NO_ID && child !is ViewGroup && child.visibility == View.VISIBLE) {
                    if ((child.background as? ColorDrawable)?.color != headerStartColor) {
                        child.setBackgroundColor(headerStartColor)
                    }
                }
            }
        }

        val listener = ViewTreeObserver.OnPreDrawListener {
            sync()
            true
        }
        subDecor.viewTreeObserver.addOnPreDrawListener(listener)
        sync()
        return {
            val vto = subDecor.viewTreeObserver
            if (vto.isAlive) {
                vto.removeOnPreDrawListener(listener)
            }
        }
    }
}
