// Вспомогательный проигрыватель для проверки на эмуляторе. В основной APK не входит.
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "tv.nomusic.testplayer"
    compileSdk = 35
    defaultConfig { applicationId = "tv.nomusic.testplayer"; minSdk = 28; targetSdk = 34; versionCode = 1; versionName = "1" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
