plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.rawos.launcher"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.rawos.launcher"
        minSdk = 26
        targetSdk = 35
        versionCode = 15
        versionName = "0.0.6"
    }

    // Sideload key, committed on purpose so every build can update the previous one.
    // It is NOT a secret: use a private key before publishing on a store.
    signingConfigs {
        create("sideload") {
            storeFile = file("sideload.keystore")
            storePassword = "android"
            keyAlias = "rawos"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug { signingConfig = signingConfigs["sideload"] }
        release {
            signingConfig = signingConfigs["sideload"]
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
        // With notification access, for the messages. Only installs from a computer, with adb.
        create("full") { initWith(getByName("release")) }
    }
    sourceSets["full"].manifest.srcFile("src/debug/AndroidManifest.xml")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    testOptions.unitTests {
        isIncludeAndroidResources = true
        all {
            it.systemProperty("robolectric.dependency.repo.id", "central-mirror")
            it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
            it.systemProperty("robolectric.pixelCopyRenderMode", "hardware")
            it.maxHeapSize = "2g"
            it.maxParallelForks = 3
        }
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16")
}
