pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io") {
            content { includeModule("com.github.mik3y", "usb-serial-for-android") } // ここにしかない
        }
    }
}

rootProject.name = "phone-ros2-sensor"
include(":core-cdr", ":core-ros", ":sensors", ":app")
