// Google's mirror of Maven Central comes first: it is not rate limited.
val centralMirror = "https://maven-central.storage-download.googleapis.com/maven2/"

pluginManagement {
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        google()
        maven(centralMirror)
        mavenCentral()
    }
}
rootProject.name = "RawOs"
include(":app")
