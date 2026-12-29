package myandroidtools.next.core.system

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache
import android.widget.ImageView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Единый загрузчик иконок приложений (синглтон — см. [ApkIconLoader.instance]).
 *
 * Scope процессный (живёт всё время работы приложения, не отменяется): корутины
 * короткие (один PackageManager-вызов), защита от установки иконки в переиспользованный
 * holder — через tag-проверку в load(). Отмена scope при закрытии экрана, как раньше
 * делал clear(), при общем инстансе убила бы загрузки на всех остальных экранах.
 */
class ApkIconLoader private constructor() {
    private val mScope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    // Кэш ограничен по объёму в килобайтах (16 МБ): на Android 8+ пиксели Bitmap
    // хранятся в Native Heap, поэтому лимит в штуках не ограничивал реальный расход RAM.
    private val mIconCache = object : LruCache<String, Drawable>(MAX_CACHE_SIZE_KB) {
        override fun sizeOf(key: String, value: Drawable): Int = estimateDrawableKb(value)
    }

    @Volatile
    private var mPlaceholderDeferred: Deferred<Drawable?>? = null

    @Volatile
    private var mPlaceholder: Drawable? = null

    fun load(
        context: Context?,
        packageName: String?,
        imageView: ImageView?,
        flags: Int = 0
    ) {
        if (context == null || imageView == null) {
            return
        }
        val appContext = context.applicationContext
        if (packageName == null) {
            imageView.tag = null
            applyPlaceholderOrAwait(appContext, imageView, expectedTag = null)
            return
        }
        val cached = mIconCache.get(packageName)
        if (cached != null) {
            imageView.tag = packageName
            imageView.setImageDrawable(cached)
            return
        }
        imageView.tag = packageName
        val placeholder = mPlaceholder
        imageView.setImageDrawable(placeholder)
        val placeholderDeferred = if (placeholder == null) {
            getOrStartPlaceholderDeferred(appContext)
        } else {
            null
        }
        mScope.launch {
            try {
                val icon = withContext(Dispatchers.IO) { getDrawable(appContext, packageName, flags) }
                if (icon != null) {
                    mIconCache.put(packageName, icon)
                    if (imageView.tag == packageName) {
                        imageView.setImageDrawable(icon)
                    }
                } else {
                    val resolvedPlaceholder = mPlaceholder ?: placeholderDeferred?.await()
                    if (resolvedPlaceholder != null && imageView.tag == packageName) {
                        imageView.setImageDrawable(resolvedPlaceholder)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Игнорируем ошибки загрузки иконки (совпадает с оригиналом:
                // Consumer { _: Throwable? -> })
            }
        }
    }

    /**
     * Sets a cheap non-themed placeholder instead of setImageResource():
     * inflating android.R.drawable.sym_def_app_icon goes through MIUI
     * ThemeResources/IconCustomizer and performs disk IO on the calling thread.
     * The themed default icon is prepared once on a background thread and reused.
     */
    private fun applyPlaceholderOrAwait(
        appContext: Context,
        imageView: ImageView,
        expectedTag: String?
    ) {
        val placeholder = mPlaceholder
        if (placeholder != null) {
            imageView.setImageDrawable(placeholder)
            return
        }
        imageView.setImageDrawable(null)
        val deferred = getOrStartPlaceholderDeferred(appContext)
        mScope.launch {
            try {
                val resolved = deferred.await()
                if (resolved != null && imageView.tag == expectedTag) {
                    imageView.setImageDrawable(resolved)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    private fun getOrStartPlaceholderDeferred(appContext: Context): Deferred<Drawable?> {
        mPlaceholderDeferred?.let { return it }
        return synchronized(this) {
            mPlaceholderDeferred ?: mScope.async(Dispatchers.IO) {
                try {
                    appContext.getDrawable(android.R.drawable.sym_def_app_icon)
                        .also { mPlaceholder = it }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    mPlaceholderDeferred = null
                    null
                }
            }.also { mPlaceholderDeferred = it }
        }
    }

    fun getDrawable(context: Context?, packageName: String?, flags: Int = 0): Drawable? {
        if (packageName == null || context == null) {
            return null
        }
        val cached = mIconCache.get(packageName)
        if (cached != null) {
            return cached
        }
        return try {
            val pm = context.packageManager
            // getApplicationInfo + loadIcon — эквивалент getApplicationIcon(pkg),
            // но с поддержкой флагов: MATCH_UNINSTALLED_PACKAGES позволяет
            // получить иконку пакета, удалённого для пользователя (pm uninstall
            // --user 0), пока его APK физически остаётся в системе.
            pm.getApplicationInfo(packageName, flags).loadIcon(pm).also { drawable ->
                mIconCache.put(packageName, drawable)
            }
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
    }

    /** Сокращает или сбрасывает кэш иконок по сигналу системы о памяти. */
    fun trimMemory(level: Int) {
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> {
                mIconCache.evictAll()
            }
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> {
                mIconCache.trimToSize(MAX_CACHE_SIZE_KB / 2)
            }
        }
    }

    /** Полностью очищает кэш иконок. */
    fun clearCache() {
        mIconCache.evictAll()
    }

    companion object {
        private const val MAX_CACHE_SIZE_KB = 16 * 1024
        private const val DEFAULT_DRAWABLE_KB = 16

        @Volatile
        private var sInstance: ApkIconLoader? = null

        /** Общий инстанс: один кэш иконок на всё приложение (см. комментарий к классу). */
        val instance: ApkIconLoader
            get() = sInstance ?: synchronized(this) {
                sInstance ?: ApkIconLoader().also { sInstance = it }
            }

        /** Вызывает [trimMemory], не инициализируя загрузчик, если он ещё не создавался. */
        fun trimMemoryIfCreated(level: Int) {
            sInstance?.trimMemory(level)
        }

        /** Вызывает [clearCache], не инициализируя загрузчик, если он ещё не создавался. */
        fun clearCacheIfCreated() {
            sInstance?.clearCache()
        }

        private fun estimateDrawableKb(drawable: Drawable, depth: Int = 0): Int {
            if (depth > 2) return DEFAULT_DRAWABLE_KB
            return when (drawable) {
                is BitmapDrawable -> ((drawable.bitmap?.allocationByteCount ?: 0) / 1024).coerceAtLeast(1)
                is AdaptiveIconDrawable -> {
                    val bgKb = drawable.background?.let { estimateDrawableKb(it, depth + 1) } ?: 0
                    val fgKb = drawable.foreground?.let { estimateDrawableKb(it, depth + 1) } ?: 0
                    (bgKb + fgKb).coerceAtLeast(DEFAULT_DRAWABLE_KB)
                }
                else -> DEFAULT_DRAWABLE_KB
            }
        }
    }
}
