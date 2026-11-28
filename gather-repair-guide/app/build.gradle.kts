plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.gatherguide"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.gatherrepairguide"
        // takeScreenshotOfWindow() が API 34 (Android 14) から
        minSdk = 34
        targetSdk = 35
        versionCode = 1
        versionName = "0.1"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // 自分用なのでデバッグ鍵で署名
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    // 出力する APK のファイル名を GatherRepairGuide.apk にする
    applicationVariants.all {
        outputs.all {
            (this as com.android.build.gradle.internal.api.BaseVariantOutputImpl).outputFileName =
                "GatherRepairGuide.apk"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    // 日本語の文字認識（モデルをアプリに同梱するので、オフラインで動作する）
    implementation("com.google.mlkit:text-recognition-japanese:16.0.1")
}
