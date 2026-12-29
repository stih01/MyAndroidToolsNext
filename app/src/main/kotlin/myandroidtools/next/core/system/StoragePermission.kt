package myandroidtools.next.core.system

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Environment
import android.provider.Settings
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.net.toUri
import androidx.fragment.app.Fragment
import myandroidtools.next.R
import myandroidtools.next.core.ui.theme.UiUtils
import myandroidtools.next.core.ui.theme.showToast

/**
 * Общий для AppListForDataFragment и AboutFragment доступ к системному экрану
 * «Доступ ко всем файлам» (MANAGE_EXTERNAL_STORAGE): раньше одинаковые блоки
 * storagePermissionLauncher + launchStoragePermissionRequest были скопированы
 * в три фрагмента.
 *
 * Системный экран прав не возвращает информативный результат (RESULT_CANCELED
 * и при выдаче, и при отказе) — после возврата проверяем фактическое состояние.
 *
 * ВАЖНО: registerForActivityResult() обязан вызываться до перехода фрагмента
 * в состояние CREATED — [registerStoragePermissionLauncher] вызывайте из
 * property-инициализатора фрагмента, не из onViewCreated.
 */
fun Fragment.registerStoragePermissionLauncher(): ActivityResultLauncher<Intent> =
    registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (!Environment.isExternalStorageManager()) {
            showToast(R.string.permission_request_failed)
        }
    }

/**
 * Варианты системных экранов для выдачи права «Все файлы» (Android 11+),
 * в порядке предпочтения: экран конкретного приложения, затем общий список
 * приложений.
 *
 * Чистая функция: только строит интенты, ничего не запускает. Вызывающий
 * код пробует их по очереди через ActivityResultLauncher, перехватывая
 * ActivityNotFoundException.
 */
fun createStoragePermissionIntents(context: Context): MutableList<Intent> {
    val intents = ArrayList<Intent>()
    intents.add(
        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
            .setData(("package:" + context.packageName).toUri())
    )
    intents.add(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
    return intents
}

/**
 * Проверяет, примонтирован ли внешний накопитель и выдано ли право MANAGE_EXTERNAL_STORAGE.
 */
fun checkSDcard(context: Context?): Boolean {
    if (Environment.getExternalStorageState() != Environment.MEDIA_MOUNTED) {
        UiUtils.showToast(context, R.string.media_not_mounted, Toast.LENGTH_LONG)
        return false
    }
    return Environment.isExternalStorageManager()
}

/**
 * Пробует по очереди варианты экрана прав ([createStoragePermissionIntents]);
 * если ни один не открылся — сообщение об ошибке. [launcher] — тот, что вернул
 * [registerStoragePermissionLauncher].
 */
fun Fragment.launchStoragePermissionRequest(launcher: ActivityResultLauncher<Intent>) {
    for (intent in createStoragePermissionIntents(requireContext())) {
        try {
            launcher.launch(intent)
            return
        } catch (_: ActivityNotFoundException) {
            // Пробуем следующий вариант экрана.
        }
    }
    showToast(R.string.permission_request_failed)
}
