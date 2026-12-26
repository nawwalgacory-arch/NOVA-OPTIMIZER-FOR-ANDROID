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
        versionCode = 2
        versionName = "1.1.0"
    }
    flavorDimensions += "edition"
    productFlavors {
        create("user") {
            dimension = "edition"
            resValue("string", "app_name", "NOVA FPS BOOSTER")
            buildConfigField("Boolean", "DEV_EDITION", "false")
            buildConfigField("String", "DEV_ACCESS_KEY", "\"\"")
            buildConfigField("String", "SUPPORT_ACCESS_KEY", "\"\"")
        }
        create("dev") {
            dimension = "edition"
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
            resValue("string", "app_name", "NOVA FPS BOOSTER DEV")
            buildConfigField("Boolean", "DEV_EDITION", "true")
            buildConfigField("String", "DEV_ACCESS_KEY", "\"DEVELOPER_NOVA_BOOSTER\"")
            buildConfigField("String", "SUPPORT_ACCESS_KEY", "\"SUPPORT_NOVA_BOOSTER\"")
        }
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
