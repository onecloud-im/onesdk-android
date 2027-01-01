import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "im.onecloud.onesdk.sample"
    compileSdk = 36

    defaultConfig {
        applicationId = "im.onecloud.onesdk.sample"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "4.0"
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
    }
}

dependencies {
    // 내 앱에서는 im.onecloud:onesdk-android-chat-ui:<버전>
    implementation(project(":onesdk-chat-ui"))
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    // 라이브 영상(HLS)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
}
