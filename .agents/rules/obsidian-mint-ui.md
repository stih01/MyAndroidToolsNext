---
description: Дизайн-система Obsidian Mint (Light + Dark Nordic Charcoal) и рабочий процесс UI-правок
---

# Дизайн-система Obsidian Mint

1. **Темы и цвета**:
   - Светлая тема + тёмная **Nordic Charcoal** (`#161B22`).
   - Использовать только семантические атрибуты `?attr/mat*` (`matTextPrimaryColor`, `matTextSecondaryColor`, `matAccentColor`, `matOnAccentColor`, `matTintBgColor`, `matTintBorderColor`, `matTintTextColor`, `matBorderColor`, `matDividerColor`, `matSegSurfaceColor`, `matDangerBgColor`, `matDangerBorderColor`, `matDangerTextColor`).
   - Разделители: `1dp` с `?attr/matDividerColor`. Условные разделители класть внутрь скрываемого контейнера строки.

2. **Компоненты и типографика**:
   - Карточки: `bg_subcard_obsidian` (`12dp`, `matSegSurfaceColor` + `1dp matBorderColor`). Подсказки: `bg_hint_card`. Пилюли/бейджи: `bg_badge_tint`.
   - Кнопки (`AppCompatButton`): `textAllCaps="false"`, `stateListAnimator="@null"`. Стили: `bg_btn_primary_obsidian` (текст `?attr/matOnAccentColor`), `bg_btn_tonal_obsidian` (`?attr/matTintTextColor`), `bg_btn_outline_obsidian` (`?attr/matTextPrimaryColor`), `bg_btn_danger_obsidian` (`?attr/matDangerTextColor`).
   - Вкладки (`TabStyleHelper`): единый шрифт `16sp` (`tab_soft_tint.xml`), для всех `MODE_SCROLLABLE` вкладок (в т.ч. `4+`) горизонтальный padding `14dp`.
   - Числовые значения, версии, счётчики: `android:fontFeatureSettings="tnum"`.
   - Диалоги: `ObsidianAlertDialog.Light` / `.Dark` (пробрасывают все `?attr/mat*`).

3. **Сборка и проверка**:
   - Целевое устройство: Redmi Note 12 4G (`1080x2400`).
   - **Не запускать `./gradlew` самостоятельно**: пользователь собирает и ставит APK локально через **Build + Install** в VS Code и присылает скриншоты.
