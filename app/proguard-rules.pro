# Add project specific ProGuard rules here.
# By default, the flags in this file are appended to flags specified
# in C:\Users\qi\Documents\软件\android\android-sdk-windows/tools/proguard/proguard-android.txt
# You can edit the include path and order by changing the proguardFiles
# directive in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# Add any project specific keep options here:

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# AndroidX migration — blanket-keep всего appcompat (и SearchView/LinearLayoutManager)
# удалён: R8 сжимает appcompat штатно через consumer-rules библиотеки,
# SearchView/LinearLayoutManager имеют прямые ссылки в коде

#picasso/okhttp — правил больше нет: этих библиотек в проекте нет
# JSR 305 annotations are for embedding nullability information.
-dontwarn javax.annotation.**

#mars-log удалён из проекта (заменён на android.util.Log), keep-правило больше не нужно

# library中的proguard无效：https://stackoverflow.com/a/10992604/1263423
# (AdHelperInterface удалён вместе с модулем :core — keep-правило больше не нужно)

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

# Добавлено R8 для подавления предупреждений о недостающих классах
-dontwarn myandroidtools.next.core.ui.theme.LanguageUtils
-dontwarn myandroidtools.next.core.ui.base.BaseActivity

# Сохраняем Android-компоненты, объявленные в манифесте.
# AGP/R8 автоматически сохраняет классы из AndroidManifest.xml,
# но эти обобщённые правила гарантируют защиту от рефлексивного доступа
# и обратную совместимость для всех Activity, Service, Receiver и Application.
-keep public class * extends android.app.Activity
-keep public class * extends android.app.Service
-keep public class * extends android.content.BroadcastReceiver
-keep public class * extends android.app.Application

# Сохраняем имена исходных файлов и номера строк в стектрейсах release-сборки,
# чтобы краш-логи от пользователей были читаемыми.
-keepattributes SourceFile,LineNumberTable
