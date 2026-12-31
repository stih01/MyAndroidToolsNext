# Проектные правила ProGuard / R8 (дополняют proguard-android-optimize.txt)

-dontwarn javax.annotation.**
-dontwarn moe.shizuku.**

# Shizuku.newProcess приватный в api 13.1.x, вызывается рефлексией из
# myandroidtools.next.core.privileges.ShizukuUtil.newShizukuProcess().
# Без keep-правила R8 переименует метод (см. mapping_1.6.9: newProcess -> b),
# и рефлексия по имени упадёт с NoSuchMethodException в release-сборке.
-keepclassmembers class rikka.shizuku.Shizuku {
    private static *** newProcess(java.lang.String[], java.lang.String[], java.lang.String);
}

# ShizukuProvider создаётся фреймворком по android:name из AndroidManifest.xml,
# прямых ссылок из кода нет, поэтому R8 должен сохранить класс в release-сборке.
-keep class rikka.shizuku.ShizukuProvider

# Сохраняем имена исходных файлов и номера строк в стектрейсах release-сборки,
# чтобы краш-логи от пользователей были читаемыми.
-keepattributes SourceFile,LineNumberTable
