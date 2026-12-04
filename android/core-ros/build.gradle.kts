plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    api(project(":core-cdr"))
    // JVM版とAndroid版はAPIが同じ。アプリは実行時にAndroid版を、テストはJVM版を使う
    compileOnly(libs.zenoh.jvm)

    testImplementation(libs.zenoh.jvm)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.kotlinx.serialization.json)
    testRuntimeOnly(libs.junit.launcher)
}

tasks.test {
    useJUnitPlatform()
}
