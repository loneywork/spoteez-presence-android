plugins {
    id("com.android.application")
}

android {
    namespace = "cc.spoteez.testplayer"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    defaultConfig {
        applicationId = providers.gradleProperty("playerId").getOrElse("cc.spoteez.testplayer")
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
