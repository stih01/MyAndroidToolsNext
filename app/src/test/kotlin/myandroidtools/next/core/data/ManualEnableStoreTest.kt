package myandroidtools.next.core.data

import android.content.SharedPreferences
import myandroidtools.next.core.model.ComponentEntry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ManualEnableStoreTest {

    private lateinit var prefs: InMemorySharedPreferences

    @Before
    fun setUp() {
        prefs = InMemorySharedPreferences()
        ManualEnableStore.init(prefs)
    }

    @Test
    fun manualEnableAndDisablePersistAcrossReinit() {
        ManualEnableStore.applyUpdates(
            listOf(
                ManualEnableStore.Update(
                    packageName = "com.example.app",
                    className = "com.example.app.DisabledInManifestReceiver",
                    enabled = true,
                    enabledInManifest = false
                )
            )
        )

        assertTrue(
            ManualEnableStore.isManuallyEnabled(
                "com.example.app",
                "com.example.app.DisabledInManifestReceiver"
            )
        )

        // Имитируем перезапуск процесса и чтение сохранённого набора из SharedPreferences.
        ManualEnableStore.init(prefs)
        assertTrue(
            ManualEnableStore.isManuallyEnabled(
                "com.example.app",
                "com.example.app.DisabledInManifestReceiver"
            )
        )

        ManualEnableStore.applyUpdates(
            listOf(
                ManualEnableStore.Update(
                    packageName = "com.example.app",
                    className = "com.example.app.DisabledInManifestReceiver",
                    enabled = false,
                    enabledInManifest = false,
                    wasEnabled = true
                )
            )
        )
        assertFalse(
            ManualEnableStore.isManuallyEnabled(
                "com.example.app",
                "com.example.app.DisabledInManifestReceiver"
            )
        )
    }

    @Test
    fun disableThenReenableAppEnabledComponentDoesNotAddManualMark() {
        val pkg = "com.yandex.browser"
        val cls = "com.yandex.quasar.QuasarShareProxyActivity"

        // Компонент был выключен в манифесте, но уже включён самим приложением (wasEnabled = true).
        ManualEnableStore.applyUpdates(
            listOf(
                ManualEnableStore.Update(
                    packageName = pkg,
                    className = cls,
                    enabled = false,
                    enabledInManifest = false,
                    wasEnabled = true
                )
            )
        )
        assertFalse(ManualEnableStore.isManuallyEnabled(pkg, cls))

        // Пользователь включает его обратно — штрих ручного включения не должен появиться.
        ManualEnableStore.applyUpdates(
            listOf(
                ManualEnableStore.Update(
                    packageName = pkg,
                    className = cls,
                    enabled = true,
                    enabledInManifest = false
                )
            )
        )
        assertFalse(ManualEnableStore.isManuallyEnabled(pkg, cls))

        // Если позже перезагрузить состояние как выключенное, отметка appEnabled уже снята,
        // поэтому последующее включение снова считается ручным.
        ManualEnableStore.applyUpdates(
            listOf(
                ManualEnableStore.Update(
                    packageName = pkg,
                    className = cls,
                    enabled = false,
                    enabledInManifest = false,
                    wasEnabled = false
                ),
                ManualEnableStore.Update(
                    packageName = pkg,
                    className = cls,
                    enabled = true,
                    enabledInManifest = false
                )
            )
        )
        assertTrue(ManualEnableStore.isManuallyEnabled(pkg, cls))
    }

    @Test
    fun enabledInManifestClearsManualAndAppMarks() {
        val pkg = "com.example.app"
        val cls = "com.example.app.FeatureActivity"

        ManualEnableStore.applyUpdates(
            listOf(
                ManualEnableStore.Update(pkg, cls, enabled = true, enabledInManifest = false)
            )
        )
        assertTrue(ManualEnableStore.isManuallyEnabled(pkg, cls))

        // После обновления приложения компонент стал enabled="true" в манифесте.
        ManualEnableStore.applyUpdates(
            listOf(
                ManualEnableStore.Update(pkg, cls, enabled = true, enabledInManifest = true)
            )
        )
        assertFalse(ManualEnableStore.isManuallyEnabled(pkg, cls))
    }

    @Test
    fun reconcileLoadedComponentsDropsStaleEntriesAndKeepsActiveOnes() {
        val pkg = "com.example.app"
        val stillEnabled = "com.example.app.StillEnabled"
        val disabledExternally = "com.example.app.DisabledExternally"
        val becameManifestEnabled = "com.example.app.BecameManifestEnabled"

        ManualEnableStore.applyUpdates(
            listOf(
                ManualEnableStore.Update(pkg, stillEnabled, enabled = true, enabledInManifest = false),
                ManualEnableStore.Update(pkg, disabledExternally, enabled = true, enabledInManifest = false),
                ManualEnableStore.Update(pkg, becameManifestEnabled, enabled = true, enabledInManifest = false)
            )
        )

        ManualEnableStore.reconcileLoadedComponents(
            listOf(
                componentEntry(pkg, stillEnabled, enabled = true, enabledInManifest = false),
                componentEntry(pkg, disabledExternally, enabled = false, enabledInManifest = false),
                componentEntry(pkg, becameManifestEnabled, enabled = true, enabledInManifest = true)
            )
        )

        assertTrue(ManualEnableStore.isManuallyEnabled(pkg, stillEnabled))
        assertFalse(ManualEnableStore.isManuallyEnabled(pkg, disabledExternally))
        assertFalse(ManualEnableStore.isManuallyEnabled(pkg, becameManifestEnabled))
    }

    @Test
    fun clearPackageAndPruneUninstalledPackagesOnlyTouchTargetPackages() {
        ManualEnableStore.applyUpdates(
            listOf(
                ManualEnableStore.Update("com.pkg.a", "com.pkg.a.C1", enabled = true, enabledInManifest = false),
                ManualEnableStore.Update("com.pkg.b", "com.pkg.b.C1", enabled = true, enabledInManifest = false),
                ManualEnableStore.Update("com.pkg.c", "com.pkg.c.C1", enabled = true, enabledInManifest = false)
            )
        )

        ManualEnableStore.clearPackage("com.pkg.a")
        assertFalse(ManualEnableStore.isManuallyEnabled("com.pkg.a", "com.pkg.a.C1"))
        assertTrue(ManualEnableStore.isManuallyEnabled("com.pkg.b", "com.pkg.b.C1"))
        assertTrue(ManualEnableStore.isManuallyEnabled("com.pkg.c", "com.pkg.c.C1"))

        ManualEnableStore.pruneUninstalledPackages { setOf("com.pkg.b") }
        assertTrue(ManualEnableStore.isManuallyEnabled("com.pkg.b", "com.pkg.b.C1"))
        assertFalse(ManualEnableStore.isManuallyEnabled("com.pkg.c", "com.pkg.c.C1"))
    }

    @Test
    fun shouldShowManifestDisabledMarkMatchesDisplayRules() {
        val pkg = "com.example.app"
        assertFalse(
            ManualEnableStore.shouldShowManifestDisabledMark(
                componentEntry(pkg, "$pkg.ManifestEnabled", enabled = false, enabledInManifest = true)
            )
        )
        assertTrue(
            ManualEnableStore.shouldShowManifestDisabledMark(
                componentEntry(pkg, "$pkg.ManifestDisabledOff", enabled = false, enabledInManifest = false)
            )
        )
        assertFalse(
            ManualEnableStore.shouldShowManifestDisabledMark(
                componentEntry(pkg, "$pkg.AppEnabled", enabled = true, enabledInManifest = false)
            )
        )

        ManualEnableStore.applyUpdates(
            listOf(ManualEnableStore.Update(pkg, "$pkg.ManualOn", enabled = true, enabledInManifest = false))
        )
        assertTrue(
            ManualEnableStore.shouldShowManifestDisabledMark(
                componentEntry(pkg, "$pkg.ManualOn", enabled = true, enabledInManifest = false)
            )
        )
    }

    private fun componentEntry(
        pkg: String,
        cls: String,
        enabled: Boolean,
        enabledInManifest: Boolean
    ): ComponentEntry = ComponentEntry().apply {
        this.packageName = pkg
        this.className = cls
        this.enabled = enabled
        this.enabledInManifest = enabledInManifest
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = LinkedHashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = HashMap(data)

        override fun getString(key: String?, defValue: String?): String? =
            (data[key] as? String) ?: defValue

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(
            key: String?,
            defValues: MutableSet<String>?
        ): MutableSet<String>? {
            val saved = data[key] as? Set<String> ?: return defValues
            return HashSet(saved)
        }

        override fun getInt(key: String?, defValue: Int): Int =
            (data[key] as? Int) ?: defValue

        override fun getLong(key: String?, defValue: Long): Long =
            (data[key] as? Long) ?: defValue

        override fun getFloat(key: String?, defValue: Float): Float =
            (data[key] as? Float) ?: defValue

        override fun getBoolean(key: String?, defValue: Boolean): Boolean =
            (data[key] as? Boolean) ?: defValue

        override fun contains(key: String?): Boolean = data.containsKey(key)

        override fun edit(): SharedPreferences.Editor = EditorImpl()

        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) = Unit

        private inner class EditorImpl : SharedPreferences.Editor {
            private var clearAll = false
            private val pending = LinkedHashMap<String, Any?>()

            override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putStringSet(
                key: String?,
                values: MutableSet<String>?
            ): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = values?.let { HashSet(it) }
            }

            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun remove(key: String?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = REMOVE_SENTINEL
            }

            override fun clear(): SharedPreferences.Editor = apply {
                clearAll = true
                pending.clear()
            }

            override fun commit(): Boolean {
                applyChanges()
                return true
            }

            override fun apply() {
                applyChanges()
            }

            private fun applyChanges() {
                if (clearAll) data.clear()
                for ((k, v) in pending) {
                    if (v === REMOVE_SENTINEL || v == null) {
                        data.remove(k)
                    } else {
                        data[k] = v
                    }
                }
            }
        }

        private companion object {
            val REMOVE_SENTINEL = Any()
        }
    }
}
