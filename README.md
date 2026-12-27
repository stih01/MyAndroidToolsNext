# MyAndroidTools (`myandroidtools.next`)

**Версия:** `2.0.0` · **Android:** 11+ (API 30–37) · **ABI:** `arm64-v8a` · **Языки:** Русский, English

Современный форк открытого проекта [wangqi060934/MyAndroidToolsPro](https://github.com/wangqi060934/MyAndroidToolsPro) для управления компонентами установленных приложений, их данными и системной диагностикой.

---

## Возможности

- **Управление компонентами** — включение и отключение **Services**, **Broadcast Receivers**, **Activities** и **Content Providers** (по отдельным приложениям и через общий список «Все компоненты» с вкладками «Общие» / «Системные»).
- **Три режима привилегий**:
  - **Root** (`libsu`) — полный доступ к компонентам, данным приложений, очистке кэша и журналам;
  - **Shizuku** — управление компонентами и чтение запущенных сервисов без root;
  - **Intent Firewall (IFW)** — блокировка компонентов через правила IFW (требуется root).
- **Управление приложениями** — просмотр информации, `AndroidManifest.xml`, очистка кэша/данных, резервное копирование и восстановление списка отключённых компонентов.
- **Данные приложений (Root)** — просмотр и редактирование `SharedPreferences` и таблиц SQLite.
- **Диагностика** — процессы, UID, журналы (`logcat`), определение текущей Activity/Fragment (поверх других окон).
- **Оформление** — светлая и тёмная темы, выбор цветового акцента (Мятный / Синий).
- **Обновления и обратная связь** — проверка обновлений по HTTPS JSON-манифесту и диалог отправки отчётов о сбоях (с возможностью прикрепить скриншот).

## Требования

- Android **11.0 (API 30)** или выше, архитектура `arm64-v8a`.
- Для изменения компонентов: **Root** (Magisk / KernelSU / APatch) **или** установленный и запущенный **Shizuku**.
- Для работы с данными приложений, IFW и системным кэшем требуется **Root**.
- Для функции «Текущее приложение / фрагмент» — разрешение поверх других окон (`SYSTEM_ALERT_WINDOW`) и доступ к статистике использования (`PACKAGE_USAGE_STATS`).
- Для резервного копирования и просмотра файлов — доступ ко всем файлам (`MANAGE_EXTERNAL_STORAGE`).

## Сборка

Проект собирается с **JDK 17** в Android Studio или через Gradle.

Необязательные параметры в `local.properties` (не попадает в git):

```properties
release.storeFile=/path/to/keystore.jks
release.storePassword=...
release.keyAlias=...
release.keyPassword=...
report.baseUrl=https://your-report-server.example
report.apiToken=...
update.manifestUrl=https://example.com/update.json
```

- Если `release.*` заданы, `assembleRelease` автоматически подписывает APK (с R8 `minifyEnabled` + `shrinkResources`) и копирует `MyAndroidToolsNext_<versionName>.apk` и `mapping_<versionName>.txt` в `output/`.
- Если `report.baseUrl` не задан — отчёт об ошибке доступен только через «Поделиться» и «Скопировать» (`report.apiToken` опционален).
- Если `update.manifestUrl` не задан — проверка обновлений отключена.

> **Примечание:** у `debug`-сборки фиксированный `versionCode = 2100000000`, а у `release` — дата `yyyyMMddHH`. Перед установкой release поверх debug удалите debug-версию.

## Происхождение и лицензия

Форк создан на основе открытого исходного кода [wangqi060934/MyAndroidToolsPro](https://github.com/wangqi060934/MyAndroidToolsPro) (`cn.wq.myandroidtoolspro`), опубликованного под лицензией **The Unlicense** (общественное достояние).

Данный форк распространяется под лицензией **MIT** — подробности в файле [LICENSE](LICENSE).

---

# English

**Version:** `2.0.0` · **Android:** 11+ (API 30–37) · **ABI:** `arm64-v8a` · **Languages:** English, Russian

A maintained fork of the open-source [wangqi060934/MyAndroidToolsPro](https://github.com/wangqi060934/MyAndroidToolsPro) app for managing Android app components, app data, and runtime diagnostics.

## Features

- **Component management** — enable/disable **Services**, **Broadcast Receivers**, **Activities**, and **Content Providers** per app or in the global "All components" lists with **User** / **System** tabs.
- **Three privilege modes**:
  - **Root** (`libsu`) — full control over components, app data, cache clearing, and logs;
  - **Shizuku** — manage components and inspect running services without root;
  - **Intent Firewall (IFW)** — block components using IFW rules (requires root).
- **App management** — app details, `AndroidManifest.xml` viewer, cache/data clearing, backup and restore of disabled component lists.
- **App data (Root)** — browse and edit `SharedPreferences` and SQLite tables.
- **Runtime tools** — processes, UID list, `logcat` viewer, and current Activity/Fragment overlay.
- **Theming** — light and dark themes with selectable accent colors (Mint / Blue).
- **Updates & feedback** — HTTPS JSON update checker and built-in crash/feedback dialog (with optional screenshot attachment).

## Requirements

- Android **11.0 (API 30)** or higher (`arm64-v8a`).
- **Root** (Magisk / KernelSU / APatch) **or** running **Shizuku** to manage components.
- **Root** is required for app data editing, IFW rules, and full cache clearing.
- Optional permissions: `SYSTEM_ALERT_WINDOW` and `PACKAGE_USAGE_STATS` (for current Activity/Fragment overlay), `MANAGE_EXTERNAL_STORAGE` (for backups and file browsing).

## Build

Requires **JDK 17**. Optional keys in `local.properties` (git-ignored):

```properties
release.storeFile=/path/to/keystore.jks
release.storePassword=...
release.keyAlias=...
release.keyPassword=...
report.baseUrl=https://your-report-server.example
report.apiToken=...
update.manifestUrl=https://example.com/update.json
```

When signing keys are configured, `assembleRelease` produces a signed, R8-minified APK and copies `MyAndroidToolsNext_<versionName>.apk` and `mapping_<versionName>.txt` into `output/`. If `report.baseUrl` is not set, feedback falls back to Share / Copy (`report.apiToken` is optional). If `update.manifestUrl` is not set, update checking is disabled.

> **Note:** `debug` builds use a fixed `versionCode = 2100000000`, while `release` builds use `yyyyMMddHH`. Uninstall the debug build before installing release.

## Credits & License

Forked from [wangqi060934/MyAndroidToolsPro](https://github.com/wangqi060934/MyAndroidToolsPro) (`cn.wq.myandroidtoolspro`), released into the public domain under **The Unlicense**.

This fork is distributed under the **MIT License** — see [LICENSE](LICENSE).
