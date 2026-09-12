# Контекст проекта: MyAndroidToolsPro

## Что это
Android-приложение для управления компонентами установленных приложений
(Activities, Services, Receivers, Providers) через Shizuku или Root (libsu).
Форк открытого кода cn.wq.myandroidtoolspro, поддерживается и дорабатывается.
Версия 1.6.9-r2. Язык ответов и коммитов — русский.

## Модули
- Единственный модуль `:app` — namespace cn.wq.myandroidtoolspro.
  Модули :core и :GridNavigationView слиты в :app и удалены
  (BaseActivity/LanguageUtils — в cn.wq.myandroidtoolspro(.helper),
  кастомный NavigationView — в подпакете cn.wq.navigationview, пакет сохранён)

## Ключевые файлы
- Точка входа: app/src/main/kotlin/cn/wq/myandroidtoolspro/MainActivity.kt
- Application-класс: MatApp.kt (краш-хендлер: пишет crash-info в logcat)
- Базовая Activity: cn/wq/myandroidtoolspro/BaseActivity.kt (локаль), helper/LanguageUtils.kt
- Привилегии: helper/ShizukuUtil.kt (Shizuku), libsu для root-операций
- Модели данных: model/ (AppEntry, ComponentEntry, ServiceEntry и т.д.)
- UI: recyclerview/fragment/ — все основные экраны (фрагменты на RecyclerView)
- Меню-drawer: собственная мини-модель DrawerMenu.kt + NavigationMenuPresenter
  (в cn.wq.navigationview) — БЕЗ внутренних классов androidx.appcompat
  (MenuBuilder и т.п. запрещены, см. lint RestrictedApi)
- База данных: helper/DBHelper.kt

## Технологии и сборка
- Gradle 9.7.0 (wrapper), AGP 9.3.1, Kotlin 2.2.10, JDK 17, Groovy DSL
- Версии зависимостей — ТОЛЬКО через gradle/libs.versions.toml
- compileSdk 37, targetSdk 37, minSdk 30 — проверки Build.VERSION.SDK_INT не нужны
- Все новые файлы класть только в src/main/kotlin/
- Ключевые зависимости: Shizuku 13.1.5 (+ provider обязателен), libsu 6.0.0,
  kotlinx-coroutines-android + androidx-lifecycle-runtime-ktx (миграция с RxJava2),
  LeakCanary (только debug), androidx preference
- ABI: только arm64-v8a; локали: только en и ru (resConfigs) — строки держать
  синхронно в values/ и values-ru/
- Репозитории: JitPack обязателен (libsu), али-зеркала — fallback.
  Новые репозитории добавлять только с content { includeGroup ... }

## Команды
- versionName задаётся вручную, versionCode = дата (yyyyMMddHH)

## Корутины (миграция с RxJava2)
- Новый код — только корутины (lifecycleScope); RxJava2 в новом коде не добавлять.
- Паттерн: viewLifecycleOwner.lifecycleScope.launch {
  try { val r = withContext(Dispatchers.IO) { ... } /* дальше на main */ }
  catch (e: CancellationException) { throw e } catch (e: Exception) { /* лог */ } }
- CancellationException перевыбрасывать ВСЕГДА перед catch(Exception) — иначе
  отмена корутины уйдёт в общий catch и код тронет мёртвый view.
- lifecycleScope (viewLifecycleOwner) отменяет задачи сам — CompositeDisposable
  и clear() в onDestroy не нужны. В классах-не-фрагментах держать свой scope
  (например, SupervisorJob + Dispatchers.Main.immediate) с явной отменой.
- RxJava2 из libs.versions.toml удалять ТОЛЬКО после полной миграции всех файлов.

## Анализ и ревью кода
Файл разбирать в контексте проекта, а не изолированно:
1. Вызывающие/использующие: grep по app/src/main (методы, R.id/R.string/R.drawable,
   layout/menu) — выводы только после проверки.
2. Ресурсы: строки синхронно в values/ и values-ru/; меню фрагментов часто создаются
   кодом, а res/menu/*.xml может оказаться неиспользуемым дублем — проверять перед удалением.
3. История: «странные» места (форматы вывода команд, ключи SharedPreferences с опечатками,
   старые ветки API) объяснять через git log -S / git show, а не объявлять ошибкой автора.
4. Эталоны: сравнивать с соседними файлами того же паттерна (фрагменты, адаптеры, фильтры).
5. Выводы «мёртвый код»/«избыточная синхронизация»/«баг» — только после grep + git-истории
   + сверки с этим файлом и AGENTS.md.

## Важные ограничения
- release-сборка с R8: minifyEnabled true + shrinkResources — новые классы,
  вызываемые через рефлексию/сериализацию, проверять в proguard-rules.pro
- proguard-rules.pro почищен: blanket-keep androidx.appcompat.**, правила mars и
  AIDL (IPackageStatsObserver) удалены. Новые -keep добавлять только за реальной
  надобностью (например, для классов, используемых через рефлексию).
- Проект на View + RecyclerView + Fragments, БЕЗ Compose и Navigation Component —
  новые экраны делать в том же стиле
- Логирование через android.util.Log (mars-xlog удалён из проекта; краш-хендлер
  в MatApp.kt пишет crash-info в logcat)

## Роли (docs/ai-agents/)
Роли — опциональные промпты-«линзы» для специфичных задач (AGENTS.md → таблица ролей).
Пользователю НЕ нужно вручную выбирать роль: при обычном описании задачи агент сам
читает нужный файл ниже, если его проверки релевантны типу задачи. README.md — индекс ролей.

| Тип задачи | Роль (файл для чтения) |
|---|---|
| Строки, переводы, ресурсы, `values/` ↔ `values-ru/` | `docs/ai-agents/i18n-maintainer.md` |
| Корутины, гонки, `lifecycleScope`, `CancellationException` | `docs/ai-agents/coroutines-reviewer.md` |
| Shizuku, root, `dumpsys`, `pm`, рефлексия, proguard-keep | `docs/ai-agents/privileges-specialist.md` |
| Новый экран/фрагмент/адаптер/код (UI, RecyclerView, корутины) | `docs/ai-agents/kotlin-android-developer.md` |
| Сборка, релиз, R8/proguard, подпись, версии | `docs/ai-agents/release-engineer.md` |
| Ревью кода, «что это», «можно ли удалить», архитектура проекта | `docs/ai-agents/codebase-guardian.md` |
| Поиск/удаление мёртвого кода по всему проекту | `docs/ai-agents/dead-code-sweeper.md` |