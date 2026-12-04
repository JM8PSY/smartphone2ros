plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "phoneros2.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "phoneros2.app"
        // zenoh-kotlin-androidが使うjava.lang.ref.Cleanerは、Android 13（API 33）から（docs/protocol-notes.md 1章）
        minSdk = 33
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        ndk.abiFilters += listOf("arm64-v8a", "x86_64") // 実機とエミュレータ
    }
    buildTypes {
        release {
            // ストアには出さず、自分でビルドして入れるためのもの。署名は、どの環境にもあるデバッグ用の鍵を使う
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    buildFeatures {
        buildConfig = true
        compose = true
    }
    testOptions.unitTests.all { it.useJUnitPlatform() }
    packaging.resources.excludes += "META-INF/{AL2.0,LGPL2.1}"
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":sensors"))
    implementation(libs.zenoh.android)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.core.ktx)
    implementation(libs.zxing.embedded) // QRコードの読み取り。Googleの開発者サービスがない端末でも動く
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.launcher)
}
