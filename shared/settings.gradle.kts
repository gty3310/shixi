pluginManagement {
    repositories {
        // 官方源会限流（429），谷歌的 Maven Central 镜像放前面
        maven("https://maven-central.storage-download.googleapis.com/maven2")
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        // 官方源会限流（429），谷歌的 Maven Central 镜像放前面
        maven("https://maven-central.storage-download.googleapis.com/maven2")
        mavenCentral()
    }
}
rootProject.name = "shared"
