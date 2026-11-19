// «Охотник» — отдельное маленькое приложение: раз в N минут гоняет мимо
// туннеля серию проверок и ловит почерк ТСПУ (сброс, тишина, заморозка на
// ~16 КБ, вероятностные решения). Без Compose — чтобы был лёгким.
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.zen.trap"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.zen.trap"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "0.1"
    }
    buildTypes { release { isMinifyEnabled = false } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
