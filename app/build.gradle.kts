plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}


android {
    namespace = "com.nova.fpsbooster"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.nova.fpsbooster"
        minSdk = 31
        targetSdk = 35
        versionCode = 3
        versionName = "1.2.0"
        resValue("string", "app_name", "NOVA FPS BOOSTER")
        buildConfigField("Boolean", "DEV_EDITION", "false")
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}
