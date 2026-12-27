pluginManagement {
    repositories {
        google()
        // 구글이 두는 메이븐 중앙 저장소 사본. 본점은 GitHub Actions 처럼 여럿이 쓰는 곳에서 자주 429(너무 많은 요청)를 준다
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
    }
}

rootProject.name = "mute-camera"
include(":app")
include(":devicetest")     // 가상 기기에서 완성된 APK 를 사람처럼 눌러 보는 시험
