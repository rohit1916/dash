plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// On GitHub, every build gets a higher version number automatically,
// and the app learns which repository to check for updates.
val runNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
val githubRepo = System.getenv("GITHUB_REPOSITORY") ?: ""

android {
    namespace = "com.hellorohit.dash"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.hellorohit.dash"
        // Android 5.0+ so it runs on older head units
        minSdk = 21
        targetSdk = 33
        versionCode = 100 + runNumber
        versionName = "2.0.$runNumber"
        buildConfigField("String", "GITHUB_REPO", "\"$githubRepo\"")
    }

    buildFeatures {
        buildConfig = true
    }

    // One fixed signing key, so each new version installs over the old one.
    // (Only used for this personal sideloaded app.)
    signingConfigs {
        create("dash") {
            storeFile = file("dash-signing.jks")
            storePassword = "dashdash"
            keyAlias = "dash"
            keyPassword = "dashdash"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("dash")
        }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("dash")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

// No extra libraries: only built-in Android APIs, so it stays small and fast on old head units.
