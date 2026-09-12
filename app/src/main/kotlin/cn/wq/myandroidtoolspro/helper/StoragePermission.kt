package cn.wq.myandroidtoolspro.helper

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Environment
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import cn.wq.myandroidtoolspro.R

/**
 * Общий для AppListForDataFragment, AboutFragment и LogFragment доступ к системному экрану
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
            Toast.makeText(
                requireContext(),
                R.string.permission_request_failed,
                Toast.LENGTH_SHORT
            ).show()
        }
    }

/**
 * Пробует по очереди варианты экрана прав (Utils.createStoragePermissionIntents);
 * если ни один не открылся — сообщение об ошибке. [launcher] — тот, что вернул
 * [registerStoragePermissionLauncher].
 */
fun Fragment.launchStoragePermissionRequest(launcher: ActivityResultLauncher<Intent>) {
    for (intent in Utils.createStoragePermissionIntents(requireContext())) {
        try {
            launcher.launch(intent)
            return
        } catch (_: ActivityNotFoundException) {
            // Пробуем следующий вариант экрана.
        }
    }
    Toast.makeText(requireContext(), R.string.permission_request_failed, Toast.LENGTH_SHORT).show()
}
