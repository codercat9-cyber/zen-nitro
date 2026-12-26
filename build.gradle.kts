// Корневой build-скрипт.
plugins {
    id("com.android.application") version "9.5.3" apply false
    // AGP 9.x содержит встроенную поддержку Kotlin — плагин
    // org.jetbrains.kotlin.android больше не применяется.
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
}
