package myandroidtools.next.core.ui.helper

import myandroidtools.next.core.ui.util.UiUtils
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.text.TextUtils
import android.util.Log
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.ActionBar
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.content.res.AppCompatResources
import androidx.appcompat.widget.Toolbar
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import androidx.core.text.HtmlCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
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
        toolbar.popupTheme = if (UiUtils.isSystemNightMode(context)) {
            R.style.ObsidianPopupOverlay_Dark
        } else {
            R.style.ObsidianPopupOverlay_Light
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
        val iconColor = UiUtils.getColorFromAttr(toolbar.context, R.attr.matHeaderTextColor)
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
        val iconColor = UiUtils.getColorFromAttr(context, R.attr.matHeaderTextColor)
        for (i in 0 until menu.size()) {
            tintMenuItem(menu.getItem(i), iconColor)
        }
    }

    fun tintMenuItem(item: MenuItem?, context: Context) {
        if (item == null) return
        tintMenuItem(item, UiUtils.getColorFromAttr(context, R.attr.matHeaderTextColor))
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
            toolbar.setTitleTextColor(UiUtils.getColorFromAttr(context, R.attr.matHeaderTextColor))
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

        // Автоматически проверяем root только если он уже выдавался ранее
        // (чтобы не вызывать запрос su на первом старте и после отказа).
        if (channel != BaseActivity.PM_CHANNEL_SHIZUKU &&
            RootUtil.wasRootPreviouslyGranted() &&
            !RootUtil.isRootStateKnown()
        ) {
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

        val textColor = UiUtils.getColorFromAttr(context, R.attr.matTextPrimaryColor)
        val chevronColor = UiUtils.getColorFromAttr(context, R.attr.matTextSecondaryColor)
        badge.setTextColor(textColor)

        val isNight = UiUtils.isSystemNightMode(context)
        val statusColor = ContextCompat.getColor(
            context,
            when {
                isActive && isNight -> R.color.status_active_dark
                isActive -> R.color.status_active_light
                isNight -> R.color.status_inactive_dark
                else -> R.color.status_inactive_light
            }
        )
        val glyphColor = ContextCompat.getColor(
            context,
            if (isNight) R.color.status_glyph_dark else R.color.status_glyph_light
        )

        val statusIcon = createChannelStatusDrawable(context, isActive, statusColor, glyphColor)
        val trailing = AppCompatResources.getDrawable(context, trailingIconRes)
            ?.mutate()
            ?.let { DrawableCompat.wrap(it).also { d -> DrawableCompat.setTint(d, chevronColor) } }

        badge.setCompoundDrawablesRelativeWithIntrinsicBounds(statusIcon, null, trailing, null)
    }

    private fun createChannelStatusDrawable(
        context: Context,
        isActive: Boolean,
        bgColor: Int,
        glyphColor: Int
    ): Drawable? {
        val bg = AppCompatResources.getDrawable(context, R.drawable.ic_channel_status_circle)
            ?.mutate()
            ?.let { DrawableCompat.wrap(it).also { d -> DrawableCompat.setTint(d, bgColor) } }
            ?: return null
        val glyphRes = if (isActive) {
            R.drawable.ic_channel_status_check
        } else {
            R.drawable.ic_channel_status_cross
        }
        val glyph = AppCompatResources.getDrawable(context, glyphRes)
            ?.mutate()
            ?.let { DrawableCompat.wrap(it).also { d -> DrawableCompat.setTint(d, glyphColor) } }
            ?: return bg
        return LayerDrawable(arrayOf(bg, glyph))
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
                    if (which == BaseActivity.PM_CHANNEL_IFW) {
                        showIfwWarningIfNeeded(context)
                    }
                }
            }
            .setNeutralButton(R.string.channel_help_button) { dialog, _ ->
                dialog.dismiss()
                showChannelHelpDialog(context, badge, trailingIconRes, onChanged)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showChannelHelpDialog(
        context: Context,
        badge: TextView,
        trailingIconRes: Int,
        onChanged: (() -> Unit)?
    ) {
        val reopenPicker = {
            val activity = context as? Activity
            if (activity == null || (!activity.isFinishing && !activity.isDestroyed)) {
                showChannelPicker(context, badge, trailingIconRes, onChanged)
            }
        }
        val message = HtmlCompat.fromHtml(
            context.getString(R.string.channel_help_message),
            HtmlCompat.FROM_HTML_MODE_LEGACY
        )
        AlertDialog.Builder(context)
            .setTitle(R.string.channel_help_title)
            .setMessage(message)
            .setPositiveButton(R.string.channel_help_close) { _, _ -> reopenPicker() }
            .setOnCancelListener { reopenPicker() }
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
                    UiUtils.showToast(
                        appContext,
                        if (installed) R.string.shizuku_not_running
                        else R.string.shizuku_not_installed
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            } ?: UiUtils.showToast(appContext, R.string.shizuku_not_installed)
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
                        UiUtils.showToast(appContext, R.string.shizuku_auth_success)
                    } else {
                        UiUtils.showToast(appContext, R.string.shizuku_auth_failed)
                    }
                }
            }
        }
        try {
            Shizuku.addRequestPermissionResultListener(listener)
            Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
        } catch (_: Throwable) {
            Shizuku.removeRequestPermissionResultListener(listener)
            UiUtils.showToast(appContext, R.string.shizuku_not_running)
        }
    }

    private fun showIfwWarningIfNeeded(context: Context) {
        val prefs = MatApp.defaultPrefs
        if (prefs.getBoolean(PREFERENCE_IFW_WARNING_SHOWN, false)) return
        prefs.edit()
            .putBoolean(PREFERENCE_IFW_WARNING_SHOWN, true)
            .apply()
        AlertDialog.Builder(context)
            .setTitle(R.string.ifw_warning_title)
            .setMessage(R.string.ifw_warning_message)
            .setPositiveButton(R.string.ifw_warning_confirm, null)
            .show()
    }

    private fun verifyRootAccessIfUnknown(
        badge: TextView,
        trailingIconRes: Int,
        onChanged: (() -> Unit)?
    ) {
        if (RootUtil.isRootGrantedCached()) return
        val lifecycleOwner = badge.findViewTreeLifecycleOwner() ?: return
        lifecycleOwner.lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    RootUtil.refreshRootAccess(force = true)
                }
                updateChannelBadge(badge, trailingIconRes)
                onChanged?.invoke()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    fun attachActionBar(fragment: Fragment, toolbar: Toolbar?): ActionBar? {
        if (toolbar == null) return null
        val activity = fragment.activity as? AppCompatActivity ?: return null
        activity.setSupportActionBar(toolbar)
        val actionBar = activity.supportActionBar
        actionBar?.setDisplayHomeAsUpEnabled(true)
        setup(toolbar)
        return actionBar
    }

    fun initActionBar(
        actionBar: ActionBar?,
        toolbar: Toolbar?,
        iconType: Int,
        title: String?
    ) {
        if (actionBar == null) return
        if (title == null) {
            actionBar.setTitle(R.string.app_name)
        } else {
            actionBar.title = title
        }
        val indicatorRes = when (iconType) {
            1 -> R.drawable.ic_arrow_back_white_24dp
            2 -> R.drawable.ic_close_white_24dp
            else -> R.drawable.ic_menu_white
        }
        actionBar.setHomeAsUpIndicator(indicatorRes)
        tintToolbarIcons(toolbar)
    }

    fun setToolbarLogo(actionBar: ActionBar?, toolbar: Toolbar?, packageName: String?) {
        if (actionBar == null) return
        setToolbarLogo(toolbar, packageName)
    }

    private const val SHIZUKU_PERMISSION_REQUEST_CODE = 0
    private const val PREFERENCE_IFW_WARNING_SHOWN = "ifw_implicit_warning_shown"

    /**
     * Перекрашивает AppCompat statusGuard (по умолчанию чёрный/серый) в цвет начала градиента шапки
     * и выравнивает `action_mode_bar` под вырезы камеры, панель навигации и статус-бар в edge-to-edge.
     */
    fun attachActionModeStatusGuardSync(activity: Activity): (() -> Unit)? {
        val actionModeBar = activity.findViewById<View?>(androidx.appcompat.R.id.action_mode_bar)
        val subDecor = (actionModeBar?.parent as? ViewGroup)
            ?: (activity.findViewById<View?>(android.R.id.content)?.parent as? ViewGroup)
            ?: return null
        val headerStartColor = UiUtils.getColorFromAttr(activity, R.attr.matHeaderGradStartColor)
        var trackedBar: View? = null
        var initLeft = 0
        var initTop = 0
        var initRight = 0
        var initBottom = 0

        fun sync() {
            for (i in 0 until subDecor.childCount) {
                val child = subDecor.getChildAt(i)
                if (child.id == View.NO_ID && child !is ViewGroup && child.visibility == View.VISIBLE) {
                    if ((child.background as? ColorDrawable)?.color != headerStartColor) {
                        child.setBackgroundColor(headerStartColor)
                    }
                }
            }
            val bar = activity.findViewById<View?>(androidx.appcompat.R.id.action_mode_bar)
            val bars = ViewCompat.getRootWindowInsets(subDecor)?.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            if (bar != null && bars != null && bar.visibility == View.VISIBLE) {
                if (trackedBar !== bar) {
                    trackedBar = bar
                    initLeft = bar.paddingLeft
                    initTop = bar.paddingTop
                    initRight = bar.paddingRight
                    initBottom = bar.paddingBottom
                }
                val targetLeft = initLeft + bars.left
                val targetRight = initRight + bars.right
                if (bar.paddingLeft != targetLeft || bar.paddingRight != targetRight) {
                    bar.setPadding(targetLeft, initTop, targetRight, initBottom)
                }
                val lp = bar.layoutParams as? ViewGroup.MarginLayoutParams
                if (lp != null && lp.topMargin < bars.top) {
                    lp.topMargin = bars.top
                    bar.layoutParams = lp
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
            trackedBar?.let { bar ->
                bar.setPadding(initLeft, initTop, initRight, initBottom)
            }
        }
    }
}
