package myandroidtools.next.core.data

import android.content.SharedPreferences
import androidx.core.content.edit
import myandroidtools.next.core.model.ComponentEntry
import java.util.concurrent.ConcurrentHashMap

/**
 * Хранит в памяти и [SharedPreferences] историю переключений для компонентов с
 * `android:enabled="false"` в манифесте:
 * - [enabledKeys] — включённые вручную через MyAndroidToolsPro (показывается штрих «−»);
 * - [appEnabledKeys] — компоненты, которые изначально были включены самим приложением, а затем
 *   выключены пользователем (при обратном включении не помечаются как включённые вручную).
 */
object ManualEnableStore {
    private const val PREF_KEY_MANUAL_ENABLED = "manual_enabled_manifest_disabled_components"
    private const val PREF_KEY_APP_ENABLED = "app_enabled_manifest_disabled_components"

    data class Update(
        val packageName: String,
        val className: String,
        val enabled: Boolean,
        val enabledInManifest: Boolean,
        val wasEnabled: Boolean = false
    )

    private val enabledKeys: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val appEnabledKeys: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val writeLock = Any()

    @Volatile
    private var prefsRef: SharedPreferences? = null

    /** Загружает сохранённые наборы ключей в память при старте процесса (до StrictMode). */
    fun init(prefs: SharedPreferences) {
        synchronized(writeLock) {
            prefsRef = prefs
            enabledKeys.clear()
            prefs.getStringSet(PREF_KEY_MANUAL_ENABLED, null)?.let { saved ->
                enabledKeys.addAll(saved)
            }
            appEnabledKeys.clear()
            prefs.getStringSet(PREF_KEY_APP_ENABLED, null)?.let { saved ->
                appEnabledKeys.addAll(saved)
            }
        }
    }

    /** Возвращает `true`, если компонент был включён вручную через приложение. */
    fun isManuallyEnabled(packageName: String?, className: String?): Boolean {
        if (packageName.isNullOrEmpty() || className.isNullOrEmpty()) return false
        return enabledKeys.contains("$packageName/$className")
    }

    /**
     * Возвращает `true`, если на бегунке компонента нужно рисовать штрих «−»:
     * компонент выключен по умолчанию в манифесте и либо выключен сейчас, либо включён вручную.
     */
    fun shouldShowManifestDisabledMark(entry: ComponentEntry): Boolean =
        !entry.enabledInManifest &&
            (!entry.enabled || isManuallyEnabled(entry.packageName, entry.className))

    /** Фиксирует результаты ручного включения/выключения или восстановления бэкапа. */
    fun applyUpdates(updates: Iterable<Update>) {
        synchronized(writeLock) {
            var manualChanged = false
            var appChanged = false
            for (u in updates) {
                if (u.packageName.isEmpty() || u.className.isEmpty()) continue
                val key = "${u.packageName}/${u.className}"
                if (u.enabledInManifest) {
                    if (enabledKeys.remove(key)) manualChanged = true
                    if (appEnabledKeys.remove(key)) appChanged = true
                    continue
                }
                if (u.enabled) {
                    val wasAppEnabled = appEnabledKeys.remove(key)
                    if (wasAppEnabled) {
                        appChanged = true
                        if (enabledKeys.remove(key)) manualChanged = true
                    } else if (enabledKeys.add(key)) {
                        manualChanged = true
                    }
                } else {
                    val wasManuallyEnabled = enabledKeys.remove(key)
                    if (wasManuallyEnabled) {
                        manualChanged = true
                    } else if (u.wasEnabled && appEnabledKeys.add(key)) {
                        appChanged = true
                    }
                }
            }
            if (manualChanged) persistManualLocked()
            if (appChanged) persistAppLocked()
        }
    }

    /**
     * Удаляет устаревшие отметки для компонентов после загрузки списка из `PackageManager`.
     */
    fun reconcileLoadedComponents(entries: List<ComponentEntry?>) {
        if ((enabledKeys.isEmpty() && appEnabledKeys.isEmpty()) || entries.isEmpty()) return
        reconcileStates(entries.mapNotNull { entry ->
            if (entry == null) return@mapNotNull null
            Update(
                entry.packageName.orEmpty(),
                entry.className.orEmpty(),
                entry.enabled,
                entry.enabledInManifest
            )
        })
    }

    /**
     * Синхронизирует оба множества со свежими фактическими состояниями [updates]:
     * - если `enabledInManifest == true`, чистит оба множества;
     * - если компонент сейчас выключен (`!enabled`), удаляет только устаревшее ручное включение;
     * - если компонент снова включён (`enabled`), удаляет временную отметку из [appEnabledKeys].
     */
    fun reconcileStates(updates: Iterable<Update>) {
        if (enabledKeys.isEmpty() && appEnabledKeys.isEmpty()) return
        var hasStale = false
        for (u in updates) {
            if (u.packageName.isEmpty() || u.className.isEmpty()) continue
            val key = "${u.packageName}/${u.className}"
            val staleManual = (!u.enabled || u.enabledInManifest) && enabledKeys.contains(key)
            val staleApp = (u.enabled || u.enabledInManifest) && appEnabledKeys.contains(key)
            if (staleManual || staleApp) {
                hasStale = true
                break
            }
        }
        if (!hasStale) return

        synchronized(writeLock) {
            var manualChanged = false
            var appChanged = false
            for (u in updates) {
                if (u.packageName.isEmpty() || u.className.isEmpty()) continue
                val key = "${u.packageName}/${u.className}"
                if ((!u.enabled || u.enabledInManifest) && enabledKeys.remove(key)) {
                    manualChanged = true
                }
                if ((u.enabled || u.enabledInManifest) && appEnabledKeys.remove(key)) {
                    appChanged = true
                }
            }
            if (manualChanged) persistManualLocked()
            if (appChanged) persistAppLocked()
        }
    }

    /** Очищает сохранённую историю для заново установленного пакета. */
    fun clearPackage(packageName: String?) {
        if (packageName.isNullOrEmpty() || (enabledKeys.isEmpty() && appEnabledKeys.isEmpty())) {
            return
        }
        val prefix = "$packageName/"
        synchronized(writeLock) {
            if (enabledKeys.removeIf { it.startsWith(prefix) }) {
                persistManualLocked()
            }
            if (appEnabledKeys.removeIf { it.startsWith(prefix) }) {
                persistAppLocked()
            }
        }
    }

    /** Удаляет записи для пакетов, которые больше не установлены на устройстве. */
    fun pruneUninstalledPackages(installedPackagesProvider: () -> Set<String>) {
        if (enabledKeys.isEmpty() && appEnabledKeys.isEmpty()) return
        val installed = installedPackagesProvider()
        synchronized(writeLock) {
            if (enabledKeys.removeIf { !isPackageInstalled(it, installed) }) {
                persistManualLocked()
            }
            if (appEnabledKeys.removeIf { !isPackageInstalled(it, installed) }) {
                persistAppLocked()
            }
        }
    }

    private fun isPackageInstalled(key: String, installedPackages: Set<String>): Boolean {
        val slash = key.indexOf('/')
        return slash > 0 && installedPackages.contains(key.substring(0, slash))
    }

    private fun persistManualLocked() {
        prefsRef?.edit {
            putStringSet(PREF_KEY_MANUAL_ENABLED, HashSet(enabledKeys))
        }
    }

    private fun persistAppLocked() {
        prefsRef?.edit {
            putStringSet(PREF_KEY_APP_ENABLED, HashSet(appEnabledKeys))
        }
    }
}
