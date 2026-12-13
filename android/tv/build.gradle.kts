plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// CI builds are numbered 1000 + the GitHub run number, so every published build is
// newer than the last; the in-app updater compares these numbers.
val ciRun = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()
val buildNumber = if (ciRun != null) 1000 + ciRun else 1

android {
    namespace = "app.couchbox.tv"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.couchbox.tv"
        minSdk = 23
        targetSdk = 35
        versionCode = buildNumber
        versionName = "0.3.$buildNumber"
    }

    signingConfigs {
        getByName("debug") {
            storeFile = rootProject.file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":updater"))
}
