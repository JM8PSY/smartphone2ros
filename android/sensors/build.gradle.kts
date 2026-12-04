plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "phoneros2.sensors"
    compileSdk = 36
    defaultConfig.minSdk = 30
    testOptions.unitTests.all { it.useJUnitPlatform() }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    api(project(":core-ros"))
    api(libs.arcore) // インストールの確認に、画面側でも使う
    implementation(libs.usb.serial)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.launcher)
}
