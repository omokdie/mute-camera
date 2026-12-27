pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "mute-camera"
include(":app")
include(":devicetest")     // 가상 기기에서 완성된 APK 를 사람처럼 눌러 보는 시험
