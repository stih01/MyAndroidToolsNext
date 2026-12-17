# Контекст проекта: MyAndroidToolsPro

## Что это
Android-приложение для управления компонентами установленных приложений
(Activities, Services, Receivers, Providers) через Shizuku, IFW или Root (libsu).
Форк открытого кода `cn.wq.myandroidtoolspro` (перенесён в `myandroidtools.next`),
поддерживается и дорабатывается. Версия `2.0.0`. Язык ответов и коммитов — русский.

## Модули
- Единственный модуль `:app` — namespace / applicationId `myandroidtools.next`.
  Модули `:core` и `:GridNavigationView` слиты в `:app` и удалены.

## Ключевые файлы и пакеты (`app/src/main/kotlin/myandroidtools/next/`)
- Корень (`myandroidtools.next/`):
  - `MainActivity.kt` (точка входа), `MatApp.kt` (Application, кэш локали/prefs, краш-хендлер `[crash info]`), `PackageAddReceiver.kt`
- `core/model/`: модели данных (`AppEntry`, `ComponentEntry`, `ServiceEntry` и т.д.)
- `core/data/`: `DBHelper.kt`, `DataFileHelper.kt`
- `core/privileges/`: `RootUtil.kt`, `IfwUtil.kt`, `ShizukuUtil.kt` (libsu 6.0.0 + Shizuku 13.1.5)
- `core/system/`: `ApkIconLoader.kt`, `AppLog.kt`, `CrashReportHelper.kt`, `UpdateCheckerHelper.kt`, `StoragePermission.kt`, `ZipUtil.kt`
- `core/ui/`:
  - `base/`: `BaseActivity.kt` (локаль), `BaseFragment.kt`, `RecyclerListFragment.kt`, `SearchRecyclerListFragment.kt`, `RecyclerWithToolbarFragment.kt`, `SearchWithToolbarRecyclerFragment.kt`, `MultiSectionWithToolbarRecyclerFragment.kt`
  - `list/`: `RecyclerListView.kt`, `DividerItemDecoration.kt`, `AbstractComponentAdapter.kt`, `ListQueryFilter.kt`, `MultiSelectionRecyclerListFragment.kt`, `MultiSelectableViewHolder.kt`, `MultiSelectionUtils.kt`
  - `dialog/`: `EnsureDialogFragment.kt`, `CustomProgressDialogFragment.kt`, `ReportDialogFragment.kt`, `UpdateDialogFragment.kt`
  - `theme/`: `ThemeHelper.kt`, `ToolbarStyleHelper.kt`, `TabStyleHelper.kt`, `LanguageUtils.kt`, `UiUtils.kt`
  - `navigation/`: собственная мини-модель `DrawerMenu.kt` + `NavigationMenuPresenter.kt` + `GridNavigationView.kt` — БЕЗ внутренних классов `androidx.appcompat` (`MenuBuilder` и т.п. запрещены, см. lint `RestrictedApi`)
  - `view/`: `CheckableLinearLayout.kt`
- `feature/`:
  - `components/`: экраны компонентов (`ComponentInspector`, `ComponentParentFragment`, `ServiceRecyclerListFragment`, `ReceiverParentFragment`, `ReceiverRecyclerListFragment`, `ReceiverWithActionParentFragment`, `ReceiverWithActionListFragment`, `ActionRecyclerListFragment`, `ActivityRecyclerListFragment`, `ProviderRecyclerListFragment`, `AppForComponentRecyclerFragment`, `SearchComponentInAllFragment`)
  - `apps/`: управление приложениями (`AppManageParentFragment`, `AppForManageRecyclerFragment`, `AppInfoForManageFragment`, `UninstalledRecyclerListFragment`, `HandleDialogFragment`, `AppInfoActivity`, `ViewManifestActivity`)
  - `data/`: данные приложений (`AppListForDataFragment`, `DataFileListFragment`, `SharedPreferencesFragment`, `TableListFragment`, `TableSingleFragment`, `TableEditDialogFragment`, `TableQueryDialogFragment`, `FileChooseDialogFragment`, `DataGrid`)
  - `runtime/`: системный мониторинг (`ProcessFragment`, `LogFragment`, `UidFragment`, `current/` с `CurrentFragment`, `FragmentWatchingService`, `FloatingPermissionDialogFragment`, `NumberPickerDialog`)
  - `about/`: о приложении и бэкапы (`AboutFragment`, `BackupEditFragment`, `AboutChooseDialogFragment`, `RenameDialogFragment`)

## Технологии и сборка
- Gradle 9.7.0 (wrapper), AGP 9.3.1, Kotlin 2.2.10, JDK 17, Groovy DSL
- Версии зависимостей — ТОЛЬКО через `gradle/libs.versions.toml`
- compileSdk 37, targetSdk 37, minSdk 30 — проверки `Build.VERSION.SDK_INT` не нужны
- Все новые файлы класть только в `app/src/main/kotlin/myandroidtools/next/`
- Ключевые зависимости: Shizuku 13.1.5 (+ provider обязателен), libsu 6.0.0,
  `kotlinx-coroutines-android` + `androidx-lifecycle-runtime-ktx`,
  LeakCanary (только debug), androidx preference
- ABI: только `arm64-v8a`; локали: только `en` и `ru` (`resConfigs`) — строки держать
  синхронно в `values/` и `values-ru/`
- Репозитории: JitPack обязателен (libsu), али-зеркала — fallback.
  Новые репозитории добавлять только с `content { includeGroup ... }`

## Команды и версии
- `versionName` задаётся вручную (`2.0.0`), `versionCode` = дата `yyyyMMddHH` для release (для debug фиксированный `2100000000`).
- Локально `./gradlew` не запускать: пользователь собирает и ставит APK через Build + Install в VS Code.

## Корутины
- Только корутины (`lifecycleScope` / `repeatOnLifecycle`); RxJava2 полностью удалена.
- Паттерн: `viewLifecycleOwner.lifecycleScope.launch {
  try { val r = withContext(Dispatchers.IO) { ... } /* дальше на main */ }
  catch (e: CancellationException) { throw e } catch (e: Exception) { /* лог */ } }`
- `CancellationException` перевыбрасывать ВСЕГДА перед `catch(Exception)` — иначе
  отмена корутины уйдёт в общий catch и код тронет мёртвый view.
- `lifecycleScope` (`viewLifecycleOwner`) отменяет задачи сам — `CompositeDisposable`
  и `clear()` в `onDestroy` не нужны. В классах-не-фрагментах держать свой scope
  (например, `SupervisorJob + Dispatchers.Main.immediate`) с явной отменой.

## Анализ и ревью кода
Файл разбирать в контексте проекта, а не изолированно:
1. Вызывающие/использующие: grep по `app/src/main` (методы, `R.id`/`R.string`/`R.drawable`,
   `layout`/`menu`) — выводы только после проверки.
2. Ресурсы: строки синхронно в `values/` и `values-ru/`; меню фрагментов часто создаются
   кодом, а `res/menu/*.xml` проверять перед удалением.
3. История: «странные» места (форматы вывода команд, ключи SharedPreferences с опечатками,
   старые ветки API) объяснять через `git log -S` / `git show`, а не объявлять ошибкой автора.
4. Эталоны: сравнивать с соседними файлами того же паттерна (фрагменты, адаптеры, фильтры).
5. Выводы «мёртвый код»/«избыточная синхронизация»/«баг» — только после grep + git-истории
   + сверки с этим файлом и `AGENTS.md`.

## Важные ограничения
- release-сборка с R8: `minifyEnabled true` + `shrinkResources` — новые классы,
  вызываемые через рефлексию/сериализацию, проверять в `proguard-rules.pro`
- `proguard-rules.pro` почищен: blanket-keep `androidx.appcompat.**`, правила mars и
  AIDL (`IPackageStatsObserver`) удалены. Новые `-keep` добавлять только за реальной
  надобностью (например, для классов, используемых через рефлексию).
- Проект на View + RecyclerView + Fragments, БЕЗ Compose и Navigation Component —
  новые экраны делать в том же стиле
- Логирование через `android.util.Log` (mars-xlog удалён из проекта; краш-хендлер
  в `MatApp.kt` пишет `[crash info]` в logcat)
