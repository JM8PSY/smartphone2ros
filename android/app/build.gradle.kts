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
        // リリースのときは、タグから渡す（docs/releasing.md）
        versionCode = (System.getenv("PHONE_ROS2_VERSION_CODE") ?: "1").toInt()
        versionName = System.getenv("PHONE_ROS2_VERSION_NAME") ?: "0.1.0"
        ndk.abiFilters += listOf("arm64-v8a", "x86_64") // 実機とエミュレータ
    }
    // ストアには出さない。配布するAPKは、リポジトリの持ち主が持つ鍵で署名する（docs/releasing.md）。
    // 鍵を渡さずにビルドしたときは、どの環境にもあるデバッグ用の鍵になる。これは手元で試すためのもので、
    // 配布してはいけない（デバッグ用の鍵は環境ごとに違うので、受け取った人が次の版を上書き更新できない）。
    val keystorePath: String? = System.getenv("PHONE_ROS2_KEYSTORE")
    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("PHONE_ROS2_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("PHONE_ROS2_KEY_ALIAS")
                keyPassword = System.getenv("PHONE_ROS2_KEY_PASSWORD")
            }
        }
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.getByName(if (keystorePath != null) "release" else "debug")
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
