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

// goldenはcore-cdrと共有する
sourceSets.test {
    resources.srcDir(project(":core-cdr").file("src/test/resources"))
}

tasks.test {
    useJUnitPlatform()
}

/** tools/interop が DesktopPhone を java コマンドで動かすためのクラスパスを書き出す。 */
tasks.register("writeDesktopClasspath") {
    val classpath = sourceSets.test.get().runtimeClasspath
    val output = layout.buildDirectory.file("desktop-classpath.txt")
    inputs.files(classpath)
    outputs.file(output)
    doLast { output.get().asFile.writeText(classpath.asPath) }
}
