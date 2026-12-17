# AGENTS.md — контекст проекта MyAndroidToolsPro

> Единая точка входа для ИИ-ассистентов.
> Подробный контекст проекта также поддерживается в `.clinerules/project-context.md`.

## Паспорт проекта (кратко)

- **Приложение**: MyAndroidToolsPro, версия `2.0.0`. Форк открытого кода `cn.wq.myandroidtoolspro` (пакет перенесён в `myandroidtools.next`), дорабатывается и поддерживается. Язык ответов и коммитов — **русский**.
- **Назначение**: управление компонентами установленных приложений (Activities, Services, Receivers, Providers) и их данными через **Shizuku**, **IFW** или **Root (libsu)**.
- **Единственный модуль**: `:app`, namespace / applicationId `myandroidtools.next`. Модули `:core` и `:GridNavigationView` слиты в `:app` и удалены.
- **Стек**: Kotlin 2.2.10 · AGP 9.3.1 · Gradle 9.7.0 · JDK 17 · Groovy DSL · minSdk 30 / targetSdk 37 / compileSdk 37 → проверки `Build.VERSION.SDK_INT` не нужны.
- **Архитектура UI**: View + RecyclerView + Fragments. БЕЗ Compose и Navigation Component — новые экраны делать в том же стиле.
- **Структура `app/src/main/kotlin/myandroidtools/next/`**:
  - корень: `MatApp.kt`, `MainActivity.kt`, `PackageAddReceiver.kt`;
  - `core/model/`: модели данных (`AppEntry`, `ComponentEntry`, `ServiceEntry` и т.д.);
  - `core/data/`: `DBHelper.kt`, `DataFileHelper.kt`;
  - `core/privileges/`: `RootUtil.kt`, `IfwUtil.kt`, `ShizukuUtil.kt`;
  - `core/system/`: `ApkIconLoader.kt`, `AppLog.kt`, `CrashReportHelper.kt`, `UpdateCheckerHelper.kt`, `StoragePermission.kt`, `ZipUtil.kt`;
  - `core/ui/`: `base/` (`BaseActivity`, `BaseFragment`, `RecyclerListFragment` и др.), `list/` (`RecyclerListView`, `AbstractComponentAdapter`, `MultiSelectionRecyclerListFragment` и др.), `dialog/` (`EnsureDialogFragment`, `CustomProgressDialogFragment`, `ReportDialogFragment`, `UpdateDialogFragment`), `theme/` (`ThemeHelper`, `ToolbarStyleHelper`, `TabStyleHelper`, `LanguageUtils`, `UiUtils`), `navigation/` (собственная модель `DrawerMenu` + `GridNavigationView` без внутренних классов `androidx.appcompat`, lint `RestrictedApi`), `view/` (`CheckableLinearLayout`);
  - `feature/`: `components/` (Activities/Services/Receivers/Providers + поиск компонентов + `ComponentInspector`), `apps/` (`AppManageParentFragment`, `AppInfoForManageFragment`, `AppInfoActivity`, `ViewManifestActivity`, `HandleDialogFragment`, `UninstalledRecyclerListFragment`), `data/` (`AppListForDataFragment`, `DataFileListFragment`, `SharedPreferencesFragment`, `TableListFragment`, `TableSingleFragment`, `TableEditDialogFragment`, `TableQueryDialogFragment`, `FileChooseDialogFragment`, `DataGrid`), `runtime/` (`ProcessFragment`, `LogFragment`, `UidFragment`, `current/` с `CurrentFragment` и `FragmentWatchingService`), `about/` (`AboutFragment`, `BackupEditFragment`, `AboutChooseDialogFragment`, `RenameDialogFragment`).

## Жёсткие правила

| Правило | Подробность |
|---|---|
| Корутины | Только корутины (`lifecycleScope` / `repeatOnLifecycle`); RxJava2 полностью удалена. Паттерн: `try { withContext(Dispatchers.IO) {…} } catch (e: CancellationException) { throw e } catch (e: Exception) { /*лог*/ }`. `CancellationException` перевыбрасывать ВСЕГДА перед `catch(Exception)`. |
| Жизненный цикл | `viewLifecycleOwner.lifecycleScope` отменяет задачи сам; `CompositeDisposable`/`clear()` не нужны. В не-фрагментах — свой scope (`SupervisorJob + Main.immediate`) с явной отменой. |
| Зависимости | Версии — ТОЛЬКО через `gradle/libs.versions.toml`. JitPack обязателен (libsu); новые репозитории только с `content { includeGroup … }`. |
| Привилегии | Shizuku 13.1.5 (+ provider обязателен), libsu 6.0.0. `Shizuku.newProcess` вызывается через рефлексию — в `proguard-rules.pro` есть keep. |
| Сборка | release: R8 `minifyEnabled` + `shrinkResources`. Новые `-keep` — только за реальной надобностью (рефлексия/сериализация). `versionCode` = дата `yyyyMMddHH` для release (в debug фиксированный `2100000000`), `versionName` вручную. Локально `./gradlew` не запускать — сборка через Build + Install у пользователя. |
| Локали | Только `en` и `ru` (`resConfigs`). Строки держать синхронно в `values/` и `values-ru/` (`strings.xml`, `arrays.xml`). |
| ABI | Только `arm64-v8a`. |
| Логи | `android.util.Log` (mars-xlog удалён). Краш-хендлер `MatApp` пишет `[crash info]` в logcat. |
| Производительность | StrictMode включён: дисковые операции на главном потоке недопустимы. Пути (`externalCacheDir`, temp DB) кэшируются в `DataFileHelper`/`MatApp`. |
