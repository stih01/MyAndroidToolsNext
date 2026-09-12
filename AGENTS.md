# AGENTS.md — контекст проекта MyAndroidToolsPro

> Единая точка входа для ИИ-ассистентов (Cline, Claude Code, Cursor и т.п.).
> Полный и актуальный контекст проекта поддерживается в `.clinerules/project-context.md`
> (его читает Cline автоматически) — при расхождении источник истины `.clinerules/project-context.md`.

## Паспорт проекта (кратко)

- **Приложение**: MyAndroidToolsPro, версия `1.6.9-r2`. Форк открытого кода `cn.wq.myandroidtoolspro`, дорабатывается и поддерживается. Язык ответов и коммитов — **русский**.
- **Назначение**: управление компонентами установленных приложений (Activities, Services, Receivers, Providers) и их данными через **Shizuku** или **Root (libsu)**.
- **Единственный модуль**: `:app`, namespace `cn.wq.myandroidtoolspro`. Модули `:core` и `:GridNavigationView` слиты в `:app` и удалены.
- **Стек**: Kotlin 2.2.10 · AGP 9.3.1 · Gradle 9.7.0 · JDK 17 · Groovy DSL · minSdk 30 / targetSdk 37 / compileSdk 37 → проверки `Build.VERSION.SDK_INT` не нужны.
- **Архитектура UI**: View + RecyclerView + Fragments. БЕЗ Compose и Navigation Component — новые экраны делать в том же стиле.
- **Данные**: `model/`, база `helper/DBHelper.kt`, меню-drawer — собственная модель `cn.wq.navigationview.DrawerMenu` (без внутренних классов androidx.appcompat, lint RestrictedApi).

## Жёсткие правила

| Правило | Подробность |
|---|---|
| Корутины | Только `lifecycleScope`; новый код без RxJava2. Паттерн: `try { withContext(Dispatchers.IO) {…} } catch (e: CancellationException) { throw e } catch (e: Exception) { /*лог*/ }`. `CancellationException` перевыбрасывать ВСЕГДА перед `catch(Exception)`. |
| Жизненный цикл | `viewLifecycleOwner.lifecycleScope` отменяет задачи сам; `CompositeDisposable`/`clear()` не нужны. В не-фрагментах — свой scope (SupervisorJob + Main.immediate) с явной отменой. |
| Зависимости | Версии — ТОЛЬКО через `gradle/libs.versions.toml`. JitPack обязателен (libsu); новые репозитории только с `content { includeGroup … }`. |
| Привилегии | Shizuku 13.1.5 (+ provider обязателен), libsu 6.0.0. `Shizuku.newProcess` вызывается через рефлексию — в proguard-rules.pro есть keep. |
| Сборка | release: R8 `minifyEnabled` + `shrinkResources`. Новые `-keep` — только за реальной надобностью (рефлексия/сериализация). `versionCode` = дата `yyyyMMddHH`, `versionName` вручную. |
| Локали | Только `en` и `ru` (`resConfigs`). Строки держать синхронно в `values/` и `values-ru/` (strings.xml, arrays.xml). |
| ABI | Только `arm64-v8a`. |
| Логи | `android.util.Log` (mars-xlog удалён). Краш-хендлер `MatApp` пишет `[crash info]` в logcat. |
| Производительность | StrictMode включён: дисковые операции на главном потоке недопустимы. Пути (`externalCacheDir`, temp DB) кэшируются в `Utils`/`MatApp`. |

## Роли-специалисты (промпты)

Каталог `docs/ai-agents/` содержит готовые промпты для работы в режиме «эксперта». Вставьте нужный файл в инструкции Cline (Settings → Custom Instructions) или скормите как вложение:

| Файл | Роль |
|---|---|
| [`docs/ai-agents/codebase-guardian.md`](docs/ai-agents/codebase-guardian.md) | Страж кодовой базы: что запрещено, что удалено, где что лежит |
| [`docs/ai-agents/kotlin-android-developer.md`](docs/ai-agents/kotlin-android-developer.md) | Основной разработчик: правила Kotlin/Android/UI/корутин |
| [`docs/ai-agents/privileges-specialist.md`](docs/ai-agents/privileges-specialist.md) | Shizuku + root: каналы команд, `dumpsys`, `pm`, рефлексия, keep-правила |
| [`docs/ai-agents/coroutines-reviewer.md`](docs/ai-agents/coroutines-reviewer.md) | Ревью корутинного кода |
| [`docs/ai-agents/release-engineer.md`](docs/ai-agents/release-engineer.md) | Релиз: R8/proguard, подпись, версии, выкладка |
| [`docs/ai-agents/i18n-maintainer.md`](docs/ai-agents/i18n-maintainer.md) | Синхронизация en/ru-строк и ресурсов |
| [`docs/ai-agents/dead-code-sweeper.md`](docs/ai-agents/dead-code-sweeper.md) | Поиск и удаление мёртвого кода по всему проекту |