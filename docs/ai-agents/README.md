# AI-агенты MyAndroidToolsPro

Набор промптов-«специалистов» для ИИ-ассистентов (Cline, Claude Code, Cursor и др.).
Цель — переключить ассистента из «универсальной модели» в режим эксперта, который
знает реальное устройство проекта и не ломает его архитектурные решения.

## Как пользоваться

**Cline**: Settings → Custom Instructions → вставьте текст нужного файла. Либо просто
прикрепите файл к задаче. Короткие общие правила уже в `.clinerules/` и `AGENTS.md`.

**Claude Code**: носит `.md` в `~/.claude/agents/` — но эти файлы нужно подготовить
с YAML-frontmatter (`name`, `description`, `tools`). Здесь они без frontmatter, поэтому
используются как вставка в инструкции/системный промпт.

## Состав

| Файл | Роль | Когда использовать |
|---|---|---|
| [codebase-guardian.md](codebase-guardian.md) | Страж кодовой базы | старт задачи, ревью плана, спорные решения |
| [kotlin-android-developer.md](kotlin-android-developer.md) | Основной разработчик | написание нового кода, фичи |
| [privileges-specialist.md](privileges-specialist.md) | Shizuku/root/IFW | всё, что трогает привилегии и `pm`/`dumpsys` |
| [coroutines-reviewer.md](coroutines-reviewer.md) | Ревью корутин | проверка паттернов корутин, ревью MR |
| [release-engineer.md](release-engineer.md) | Релиз и R8 | сборка release, proguard, выкладка |
| [i18n-maintainer.md](i18n-maintainer.md) | Локали en/ru | новые строки/массивы, перевод |
| [dead-code-sweeper.md](dead-code-sweeper.md) | Поиск мёртвого кода | перед релизом, расхламление проекта |

## Правила взаимодействия

- Факты в промптах сверены с кодом на момент создания. При изменении кода промпты
  могут устареть — обновляйте их вместе с изменениями.
- Промпты не содержат реальных паролей/секретов (signingConfig) — при работе с
  релизами соблюдайте осторожность (смотри `release-engineer.md`).
- Язык всех промптов — русский, как принято в проекте.