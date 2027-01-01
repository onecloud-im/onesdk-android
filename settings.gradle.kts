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
    }
}

rootProject.name = "onesdk-android"
include(":onesdk")
// 채팅 · 피드 화면 키트 (Compose)
include(":onesdk-chat-ui")
// 채팅 샘플 앱 (배포하지 않는다)
include(":sample")
